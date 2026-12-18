import { createHash, randomUUID } from "node:crypto";
import { execFile } from "node:child_process";
import { link, lstat, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { isAbsolute, join } from "node:path";
import { fileURLToPath } from "node:url";
import { z } from "zod";

const digest = (data: Buffer) => createHash("sha256").update(data).digest("hex");
const label = z.string().min(1).max(128).regex(/^[\p{L}\p{N}_. -]+$/u);
const snapshotSchema = z.object({
  apifoxCli: z.literal("1.1"),
  info: z.object({ name: label }).strict(),
  item: z.array(z.object({
    name: label,
    item: z.array(z.object({
      name: label,
      metaInfo: z.object({ type: z.literal("http") }).strict(),
      request: z.object({ method: z.literal("GET"), url: z.string().max(2048) }).strict(),
    }).strict()).min(1).max(100),
  }).strict()).length(1),
}).strict();

export interface ApifoxApproval {
  /** Trusted node configuration, never populated from task arguments. */
  cliEntry: string;
  expectedBusinessCode?: string | number;
  privateWorkRoot: string;
  snapshotSha256: string;
  projectId: string;
  scenarioId: string;
  environmentId: string;
  allowedUrls: readonly string[];
  expiresAt: number;
  timeoutMs: number;
}

const id = z.string().regex(/^[A-Za-z0-9_-]{1,128}$/);

function validate(bytes: Buffer, approval: ApifoxApproval) {
  if (bytes.length > 1024 * 1024 || digest(bytes) !== approval.snapshotSha256 ||
      !isAbsolute(approval.cliEntry) || !isAbsolute(approval.privateWorkRoot) ||
      ![approval.projectId, approval.scenarioId, approval.environmentId].every(v => id.safeParse(v).success) ||
      !Number.isSafeInteger(approval.timeoutMs) || approval.timeoutMs < 1 || approval.timeoutMs > 300000 ||
      !Number.isSafeInteger(approval.expiresAt) || approval.expiresAt <= Date.now()) throw Error();
  const snapshot = snapshotSchema.parse(JSON.parse(bytes.toString("utf8")));
  const steps = snapshot.item[0].item;
  for (const { request } of steps) {
    const url = new URL(request.url);
    if (url.href !== request.url || !approval.allowedUrls.includes(request.url)
        || url.username || url.password || url.hash || url.search || /[%{}$?#]/.test(request.url)
        || url.protocol !== "http:" || url.hostname !== "127.0.0.1" || !url.port) throw Error();
  }
  return { snapshot, count: steps.length };
}

const count = z.number().int().min(0).max(1000000);
const metric = z.object({ total: count, failed: count, pending: count.optional() })
  .refine(v => v.failed + (v.pending ?? 0) <= v.total);
const report = z.object({
  result: z.object({
    stats: z.object({ steps: metric, assertions: metric, requests: metric }),
    failures: z.array(z.unknown()),
    error: z.unknown(),
    executions: z.array(z.object({
      response: z.object({ id, code: z.number().int().min(100).max(599) }).nullish(),
    })).max(100),
  }),
  responseDetails: z.array(z.object({ id, body: z.string().optional() })).max(100),
});

function checkBusiness(body?: string, expected?: number | string) {
  if (!body || expected === undefined) return "UNKNOWN";
  try {
    const value = JSON.parse(body);
    if (typeof value?.code !== "string" && typeof value?.code !== "number") return "UNKNOWN";
    return value.code === expected ? "MATCH" : "MISMATCH";
  } catch {
    return "UNKNOWN";
  }
}

/** Parse CLI 2.2.12 verbose JSON. Never return headers, bodies, URLs, or failure descriptions. */
export function parseApifoxReport(bytes: Buffer, expectedBusinessCode?: string | number) {
  try {
    if (bytes.length > 8 * 1024 * 1024) throw Error();
    const { result, responseDetails } = report.parse(JSON.parse(bytes.toString("utf8")));
    const { stats, failures, executions } = result;
    const bodies = new Map(responseDetails.map(row => [row.id, row.body]));
    if (bodies.size !== responseDetails.length) throw Error();
    const responseIds = executions.flatMap(({ response }) => response ? [response.id] : []);
    if (new Set(responseIds).size !== responseIds.length) throw Error();
    const steps = executions.map(({ response }) => ({
      httpStatus: response?.code ?? null,
      businessCode: checkBusiness(response ? bodies.get(response.id) : undefined, expectedBusinessCode),
    }));
    const incomplete = !steps.length || stats.steps.total !== steps.length || stats.requests.total !== steps.length
      || Object.values(stats).some(m => m.pending) || steps.some(s => s.httpStatus === null);
    return { reportSha256: digest(bytes), stats, steps, failureCount: failures.length, incomplete,
      engineError: Boolean(result.error) };
  } catch {
    throw Error("APIFOX_REPORT_INVALID");
  }
}

// Only the reviewed JS entry is launchable. Install the CLI with its dependencies on an isolated worker.
const cliSha256 = "6d0ccf0697ba36e96cdd9390a14c4154005a0567b987b224d7986baa95ebcefd";
function execute(entry: string, cwd: string, ports: string[], timeout: number, signal?: AbortSignal) {
  const env = { MSP_LOOPBACK_PORTS: JSON.stringify(ports), SystemRoot: process.env.SystemRoot, HOME: cwd, USERPROFILE: cwd, APPDATA: cwd,
    LOCALAPPDATA: cwd, TMP: cwd, TEMP: cwd, TMPDIR: cwd };
  return new Promise<number>((resolve, reject) => {
    const guard = fileURLToPath(new URL("./apifoxLoopback.cjs", import.meta.url));
    execFile(process.execPath, ["--require", guard, entry, "--verbose", "run", "task.json", "--ignore-redirects", "-n", "1",
      "-r", "json", "--out-file", "offline"], {
      cwd, env, timeout, signal, killSignal: "SIGKILL", windowsHide: true, maxBuffer: 1024 * 1024,
    }, error => {
      if (!error) resolve(0);
      else if (typeof error.code === "number") resolve(error.code);
      else reject(Error(signal?.aborted ? "APIFOX_CANCELLED" : error.killed ? "APIFOX_TIMEOUT" : "APIFOX_LAUNCH_FAILED"));
    });
  });
}

/**
 * Worker entry. The scheduler must supply its own approved policy and a non-writable CLI installation.
 * Enforce an outbound allowlist and storage quotas at worker level. Never accept policy from an MCP caller.
 * Use a dedicated private work root. Cleanup failure requires reconciliation, never automatic re-execution.
 */
export async function runApifox(input: Buffer, approval: ApifoxApproval, signal?: AbortSignal) {
  let directory: string | undefined;
  let category = "APIFOX_POLICY_REJECTED";
  try {
    const policy = { ...approval };
    const { snapshot, count } = validate(input, policy);
    category = "APIFOX_CLI_UNAVAILABLE";
    if (digest(await readFile(policy.cliEntry)) !== cliSha256) throw Error();
    category = "APIFOX_PREPARE_FAILED";
    directory = await mkdtemp(join(policy.privateWorkRoot, "apifox-"));
    await writeFile(join(directory, "task.json"), JSON.stringify(snapshot), { mode: 0o600, flag: "wx" });
    category = "APIFOX_POLICY_EXPIRED";
    const timeout = Math.min(policy.timeoutMs, policy.expiresAt - Date.now());
    if (timeout <= 0) throw Error();
    if (signal?.aborted) {
      category = "APIFOX_CANCELLED";
      throw Error();
    }
    category = "APIFOX_LAUNCH_FAILED";
    const ports = snapshot.item[0].item.map(step => new URL(step.request.url).port);
    const exitCode = await execute(policy.cliEntry, directory, ports, timeout, signal).catch(error => {
      if (["APIFOX_CANCELLED", "APIFOX_TIMEOUT"].includes(error.message)) category = error.message;
      throw Error();
    });
    category = "APIFOX_REPORT_INVALID";
    const path = join(directory, "apifox-reports", "offline.json");
    const stat = await lstat(path);
    if (!stat.isFile() || stat.size > 8 * 1024 * 1024) throw Error();
    const summary = parseApifoxReport(await readFile(path), policy.expectedBusinessCode);
    const incomplete = summary.incomplete || summary.steps.length !== count;
    const nodeFailure = summary.engineError || (exitCode !== 0 && !summary.failureCount);
    return { ...summary, incomplete, exitCode, nodeFailure, projectId: policy.projectId, scenarioId: policy.scenarioId,
      environmentId: policy.environmentId, snapshotSha256: policy.snapshotSha256, cliSha256 };
  } catch {
    throw Error(category);
  } finally {
    if (directory) await rm(directory, { recursive: true, force: true, maxRetries: 3 })
      .catch(() => { throw Error("APIFOX_CLEANUP_FAILED"); });
  }
}

const manifest = z.object({
  projectId: id, scenarioId: id, environmentId: id,
  snapshotSha256: z.string().regex(/^[a-f0-9]{64}$/),
  allowedUrls: z.array(z.string().max(2048)).min(1).max(100),
  expectedBusinessCode: z.union([z.number().int().safe(), z.string().min(1).max(128)]),
  expiresAt: z.number().int().safe(), timeoutMs: z.number().int().positive().max(300000),
}).strict();

async function readLimited(path: string, maxBytes: number) {
  const stat = await lstat(path);
  if (!stat.isFile() || stat.size > maxBytes) throw Error();
  return readFile(path);
}

const hash = z.string().regex(/^[a-f0-9]{64}$/);
const intentSchema = z.object({
  version: z.literal(1), approvalHash: hash, projectId: id, scenarioId: id, environmentId: id,
  snapshotSha256: hash, startedAt: z.number().int().positive().safe(), expectedSteps: count.min(1).max(100),
}).strict();
type Intent = z.infer<typeof intentSchema>;
const storedMetric = z.object({total: count, failed: count, pending: count.optional()}).strict()
  .refine(v => v.failed + (v.pending ?? 0) <= v.total);
const safeSummary = z.object({
  projectId: id, scenarioId: id, environmentId: id, approvalHash: hash, snapshotSha256: hash,
  reportSha256: hash, cliSha256: z.literal(cliSha256),
  stats: z.object({steps:storedMetric, assertions:storedMetric, requests:storedMetric}).strict(),
  steps: z.array(z.object({
    httpStatus: z.number().int().min(100).max(599).nullable(),
    businessCode: z.enum(["MATCH","MISMATCH","UNKNOWN"]),
  }).strict()).max(100),
  exitCode: count, failureCount: count, engineError: z.boolean(), incomplete: z.boolean(), nodeFailure:z.boolean(),
}).strict();
type Summary = z.infer<typeof safeSummary>;
const failureCode = z.enum(["APIFOX_POLICY_REJECTED","APIFOX_CLI_UNAVAILABLE","APIFOX_PREPARE_FAILED",
  "APIFOX_POLICY_EXPIRED","APIFOX_CANCELLED","APIFOX_LAUNCH_FAILED","APIFOX_TIMEOUT","APIFOX_REPORT_INVALID",
  "APIFOX_CLEANUP_FAILED","APIFOX_ERROR"]);
const receiptSchema = z.object({
  intentSha256: hash, finishedAt:z.number().int().positive().safe(),
  result:z.discriminatedUnion("status",[
    z.object({status:z.literal("COMPLETED"),summary:safeSummary}).strict(),
    z.object({status:z.literal("UNCONFIRMED"),code:failureCode}).strict(),
  ]),
}).strict();
const encode = (value: unknown) => Buffer.from(JSON.stringify(value));
function checkSummary(intent: Intent, value: unknown) {
  const data = safeSummary.parse(value);
  for (const key of ["projectId","scenarioId","environmentId","approvalHash","snapshotSha256"] as const)
    if (data[key] !== intent[key]) throw Error();
  const incomplete = data.steps.length !== intent.expectedSteps || data.steps.some(s => s.httpStatus === null)
    || Object.values(data.stats).some(m => m.pending) || data.stats.steps.total !== data.steps.length
    || data.stats.requests.total !== data.steps.length;
  if (data.steps.some(s => s.httpStatus === null && s.businessCode !== "UNKNOWN") ||
      incomplete !== data.incomplete || data.nodeFailure !== (data.engineError || (!!data.exitCode && !data.failureCount)))
    throw Error();
  return data;
}
function exitFor(data: Summary) {
  if (data.nodeFailure || data.incomplete) return 1;
  if (data.exitCode || data.failureCount || Object.values(data.stats).some(m => m.failed)
      || data.steps.some(s => !s.httpStatus || s.httpStatus < 200 || s.httpStatus >= 300
        || s.businessCode !== "MATCH")) return 3;
  return 0;
}

async function publish(root:string, intent:Intent, result:z.infer<typeof receiptSchema>["result"]) {
  const path = join(root,intent.approvalHash+".receipt.json");
  const temp = path+"."+randomUUID()+".tmp";
  try {
    const body = receiptSchema.parse({intentSha256:digest(encode(intent)),finishedAt:Date.now(),result});
    const encoded = encode({body,sha256:digest(encode(body))});
    if (encoded.length > 65536) throw Error();
    await writeFile(temp,encoded,{flag:"wx",mode:0o600});
    try {
      // Publish only a complete file. A previous receipt must never be replaced.
      await link(temp,path);
    } finally { await rm(temp); }
  } catch { throw Error("APIFOX_RECEIPT_UNCONFIRMED"); }
}

export async function readApifoxCommand(action:"status"|"result", approvalHash:string,
    out:typeof console.log, err:typeof console.error) {
  let code = "APIFOX_INTENT_UNAVAILABLE";
  try {
    const root = process.env.MS_APIFOX_WORK_ROOT;
    if (!root || !isAbsolute(root) || !hash.safeParse(approvalHash).success || !(await lstat(root)).isDirectory())
      throw Error();
    const raw = await readLimited(join(root,approvalHash+".started"),4096);
    const intent = intentSchema.parse(JSON.parse(raw.toString("utf8")));
    if (!encode(intent).equals(raw) || intent.approvalHash !== approvalHash || intent.projectId !== process.env.MS_PROJECT_ID)
      throw Error();
    code = "APIFOX_RECEIPT_UNCONFIRMED";
    const file = await readLimited(join(root,approvalHash+".receipt.json"),65536);
    code = "APIFOX_RECEIPT_INVALID";
    const envelope = z.object({body:receiptSchema,sha256:hash}).strict().parse(JSON.parse(file.toString("utf8")));
    const {body} = envelope;
    if (!encode(envelope).equals(file) || envelope.sha256 !== digest(encode(body)) ||
        body.intentSha256 !== digest(raw) || body.finishedAt < intent.startedAt) throw Error();
    const {result}=body;
    if (result.status === "UNCONFIRMED") {
      if (action==="status") {
        out(JSON.stringify({status:result.status,approvalHash,startedAt:intent.startedAt,
          finishedAt:body.finishedAt,code:result.code,checkExitCode:1}));
        return 1;
      }
      code=result.code;
      throw Error();
    }
    const summary = checkSummary(intent,result.summary);
    const checkExitCode = exitFor(summary);
    out(JSON.stringify(action==="result" ? summary : {status:result.status,approvalHash,
      startedAt:intent.startedAt,finishedAt:body.finishedAt,checkExitCode}));
    return checkExitCode;
  } catch {
    err(JSON.stringify({time:new Date().toISOString(),stage:"apifox-"+action,code,status:"UNCONFIRMED",
      message:"无法确认本次执行结果，请核实项目、审批编号和本机记录。不会重新执行。"}));
    return 1;
  }
}

export async function runApprovedApifox(approvalHash: string, signal?: AbortSignal) {
  const root = process.env.MS_APIFOX_WORK_ROOT;
  const cliEntry = process.env.MS_APIFOX_CLI_ENTRY;
  let category = "APIFOX_APPROVAL_INVALID";
  let policy: ApifoxApproval;
  let snapshot: Buffer;
  let intent: Intent;
  try {
    if (!root || !cliEntry || !isAbsolute(root) || !isAbsolute(cliEntry)
        || !/^[a-f0-9]{64}$/.test(approvalHash) || !(await lstat(root)).isDirectory()) throw Error();
    const raw = await readLimited(join(root, "approval.json"), 64 * 1024);
    if (digest(raw) !== approvalHash) throw Error();
    const approved = manifest.parse(JSON.parse(raw.toString("utf8")));
    if (approved.projectId !== process.env.MS_PROJECT_ID) throw Error();
    policy = { ...approved, cliEntry, privateWorkRoot: root };
    snapshot = await readLimited(join(root, "snapshot.json"), 1024 * 1024);
    const {count:expectedSteps} = validate(snapshot, policy);
    intent = intentSchema.parse({version:1,approvalHash,projectId:policy.projectId,scenarioId:policy.scenarioId,
      environmentId:policy.environmentId,snapshotSha256:policy.snapshotSha256,startedAt:Date.now(),expectedSteps});
    category = "APIFOX_APPROVAL_LOCKED";
    // Keep the intent even if no report is received. A changed expiry requires renewed approval.
    const prior = await lstat(join(root,approvalHash+".receipt.json")).catch(e => {
      if (e.code !== "ENOENT") throw e;
      return undefined;
    });
    if (prior) throw Error();
    await writeFile(join(root, approvalHash + ".started"), encode(intent), { flag: "wx", mode: 0o600 });
  } catch {
    throw Error(category);
  }
  let summary: Summary;
  try {
    summary = checkSummary(intent,{...await runApifox(snapshot,policy,signal),approvalHash});
  } catch (error) {
    const failure = failureCode.safeParse(error instanceof Error ? error.message : "");
    const code = failure.success ? failure.data : "APIFOX_ERROR";
    await publish(root,intent,{status:"UNCONFIRMED",code});
    throw Error(code);
  }
  await publish(root,intent,{status:"COMPLETED",summary});
  return summary;
}

export async function apifoxCommand(hash: string, out: typeof console.log, err: typeof console.error) {
  const controller = new AbortController();
  const stop = () => controller.abort();
  process.once("SIGINT", stop);
  process.once("SIGTERM", stop);
  try {
    const summary = await runApprovedApifox(hash, controller.signal);
    out(JSON.stringify(summary));
    return exitFor(summary);
  } catch (error) {
    const code = error instanceof Error && /^APIFOX_[A-Z_]{1,48}$/.test(error.message)
      ? error.message : "APIFOX_ERROR";
    err(JSON.stringify({ code, time: new Date().toISOString(), stage: "apifox", approvalHash: hash,
      message: "请核对本机审批、执行器和运行记录，结果不明时勿重新发起。" }));
    return 1;
  } finally {
    process.off("SIGINT", stop);
    process.off("SIGTERM", stop);
  }
}
