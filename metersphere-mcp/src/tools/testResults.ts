import { z } from "zod";
import type { MeterSphereClient } from "../client.js";
import { executionPackageTools } from "./executionPackages.js";

type Args = Record<string, unknown>;
type Reply = Awaited<ReturnType<MeterSphereClient["callNativeTool"]>>;
const id = z.string().min(1).max(64).refine(v => v.trim() === v);
const sha = z.string().regex(/^[0-9a-f]{64}$/);
const source = { projectId:id, sourceType:z.enum(["TASK","EXTERNAL_SESSION"]), sourceId:id };
const ownerKey = z.string().min(32).max(128);
const revision = z.number().int().safe().nonnegative();
const submit = "metersphere.functional.execution.submit_v2";
const progress = "metersphere.execution_progress.";
const schemaFor = (name:string) => z.object(executionPackageTools.find(t => t.name === name)!.inputSchema as z.ZodRawShape).strict();
const submission = schemaFor(submit).omit({projectId:true});
const rowIdentity = z.object({caseId:id, requestId:z.string().regex(/^[A-Za-z0-9_.:-]{1,128}$/)});
const row = rowIdentity.extend({
  contentHash:sha, policyHash:sha, evidenceIds:z.array(id).min(1).max(10),
  intent:z.object({goal:z.string().refine(s => !!s.trim())}),
  assertionResults:z.array(z.object({
    assertionId:z.string().refine(s => !!s.trim()), actual:z.string().refine(s => !!s.trim()), status:z.string(),
    evidenceIds:z.array(id).optional(), reason:z.string().optional(), originalStepNums:z.array(z.number()),
    stepRefs:z.array(sha).optional(),
  }).strict()).refine(assertions => {
    const refs = assertions.some(a => a.stepRefs);
    return new Set(assertions.map(a => a.assertionId)).size === assertions.length &&
      assertions.every(a => (!refs || a.stepRefs?.length === a.originalStepNums.length) &&
        (["PASS","FAIL"].includes(a.status) ? !!a.evidenceIds?.length : !!a.reason?.trim()));
  }),
});
const receipt = z.object({
  submissionId:id, caseId:id, policyHash:sha, gateStatus:z.literal("ACCEPTED"), publishStatus:z.literal("PUBLISHED"),
  result:z.enum(["SUCCESS","ERROR","BLOCKED","PENDING","SKIP"]), validationMode:z.literal("INTENT_COVERAGE_V2"),
  evidenceIds:z.array(id).min(1),
});
// Surface the existing contract to MCP clients without rejecting a whole batch for one bad row.
const batch = z.object({projectId:id, results:z.array(z.unknown().describe(
  "One submit_v2 row without projectId. Use caseId, requestId, contentHash, policyHash, intent.goal, evidenceIds, optional sessionId and assertionResults with assertionId, originalStepNums, stepRefs, status, actual, reason and evidenceIds."
)).min(1).max(20)}).strict();
const format = (value:Args, error=false): Reply => ({
  ...(error ? {isError:true} : {}), content:[{type:"text",text:JSON.stringify(value)}],
});
const invalid = () => format({code:"INVALID_ARGUMENTS",message:"请核对项目、来源和操作参数。"},true);
function read(reply:Reply): unknown {
  const item = reply.content?.[0];
  if (item?.type !== "text") return;
  try { return JSON.parse(item.text); } catch { return; }
}

function failure(value:unknown) {
  const body = z.record(z.unknown()).safeParse(value).data;
  const info = z.record(z.unknown()).safeParse(body?.data).data ?? body;
  const code = z.string().regex(/^[A-Z][A-Z0-9_]{2,80}$/).safeParse(info?.code).data ?? "UNCONFIRMED_RECEIPT";
  const traceId = z.string().regex(/^[A-Za-z0-9_-]{1,64}$/).safeParse(info?.traceId).data;
  if (["UNCONFIRMED_RECEIPT","MCP_TRANSPORT_ERROR","MCP_HTTP_ERROR","INTERNAL_ERROR"].includes(code))
    return {status:"UNKNOWN",code,traceId,next:"RETRY_IDENTICAL_ROW_WITH_SAME_TOKEN"};
  const next = code.includes("IDEMPOTENCY") ? "CHECK_ORIGINAL_REQUEST" :
    code.includes("EVIDENCE") ? "CHECK_CASE_EVIDENCE" :
    code.includes("VERSION") ? "REFRESH_CONTRACT" :
    /DENIED|FORBIDDEN|UNAUTHORIZED/.test(code) ? "CHECK_PERMISSION" : "REVIEW_REJECTED_ROW";
  return {status:"REJECTED",code,traceId,next};
}

async function writeOne(client:MeterSphereClient, projectId:string, input:unknown) {
  const checked = row.safeParse(input);
  const validated = submission.safeParse(input);
  if (!checked.success || !validated.success) {
    const error = !validated.success ? validated.error : !checked.success ? checked.error : undefined;
    return {status:"INVALID",code:"INVALID_RESULT",next:"CHECK_SUBMISSION_FIELDS",
      field:error?.issues[0]?.path.join(".") || "result"};
  }
  const args = {projectId,...validated.data};
  let reply: Reply;
  try { reply = await client.callNativeTool(submit,args); }
  catch { return failure({code:"MCP_TRANSPORT_ERROR"}); }
  const body = read(reply);
  if (reply.isError) return failure(body);
  const accepted = receipt.safeParse(body).data;
  const values = checked.data;
  const expected = new Set([...values.evidenceIds,...values.assertionResults.flatMap(a => a.evidenceIds ?? [])]);
  if (!accepted || accepted.caseId !== values.caseId || accepted.policyHash !== values.policyHash ||
      expected.size !== accepted.evidenceIds.length || !accepted.evidenceIds.every(ref => expected.delete(ref)))
    return failure(undefined);
  return {status:"PUBLISHED",...accepted};
}

async function submitResults(client:MeterSphereClient, args:Args) {
  const parsed = batch.safeParse(args);
  if (!parsed.success) return invalid();
  const {projectId,results} = parsed.data;
  const keys = results.map(input => rowIdentity.safeParse(input).data);
  const rows = [];
  for (const [index,input] of results.entries()) {
    const key = keys[index];
    const duplicate = key && keys.some((other,j) => index !== j &&
      (other?.caseId === key.caseId || other?.requestId === key.requestId));
    const outcome = duplicate ? {status:"INVALID",code:"DUPLICATE_CASE_OR_REQUEST",next:"DISAMBIGUATE_ROWS"} :
      await writeOne(client,projectId,input);
    rows.push({row:index+1,...key,...outcome});
  }
  const published = rows.filter(r => r.status === "PUBLISHED").length;
  const retrySameRequestRows = rows.filter(r => r.status === "UNKNOWN").map(r => r.row);
  const reviewRows = rows.filter(r => ["INVALID","REJECTED"].includes(r.status)).map(r => r.row);
  return format({published,rows,retrySameRequestRows,reviewRows},published !== results.length);
}

const progressInput = z.object({
  ...source,action:z.enum(["GET","SAVE","EVENTS","RELEASE"]),
  afterRevision:revision.optional(), requestId:z.string().optional(), expectedRevision:revision.optional(),
  state:z.record(z.unknown()).optional(), ownerKey:ownerKey.optional(), leaseId:id.optional(),
  leaseToken:z.string().min(1).max(256).optional(),
}).strict();

async function track(client:MeterSphereClient, args:Args) {
  const parsed = progressInput.safeParse(args);
  if (!parsed.success) return invalid();
  const {action,...input} = parsed.data;
  const name = progress + action.toLowerCase();
  if (!schemaFor(name).safeParse(input).success) return invalid();
  if (action === "SAVE" && (input.sourceType === "TASK"
      ? !input.leaseId || !input.leaseToken || input.ownerKey !== undefined
      : !input.ownerKey || input.leaseId !== undefined || input.leaseToken !== undefined)) return invalid();
  return client.callNativeTool(name,input);
}

const resumeInput = z.object({...source,ownerKey:ownerKey.optional()}).strict();
const saved = z.object({revision,state:z.record(z.unknown()),requiresReconciliation:z.array(z.string().min(1))});
async function resume(client:MeterSphereClient, args:Args) {
  const parsed = resumeInput.safeParse(args);
  if (!parsed.success) return invalid();
  const {ownerKey,...identity} = parsed.data;
  let expireTime: number | undefined;
  if (ownerKey) {
    if (identity.sourceType !== "EXTERNAL_SESSION") return invalid();
    const claim = await client.callNativeTool(progress+"claim",parsed.data);
    if (claim.isError) return claim;
    const lease = z.object({sourceId:id,expireTime:revision}).safeParse(read(claim)).data;
    if (!lease || lease.sourceId !== identity.sourceId || lease.expireTime <= Date.now())
      return format({code:"CLAIM_UNCONFIRMED",message:"请使用原持有者标识重新核对会话占用。"},true);
    expireTime = lease.expireTime;
  }
  const reply = await client.callNativeTool(progress+"get",identity);
  if (reply.isError) return reply;
  const state = saved.safeParse(read(reply)).data;
  if (expireTime && expireTime <= Date.now())
    return format({code:"CLAIM_EXPIRED",message:"读取进度期间会话占用已过期，请先重新领取。"},true);
  if (!state) return format({code:"PROGRESS_UNCONFIRMED",message:"无法核实进度，请重新查询后再恢复。"},true);
  const next = state.requiresReconciliation.length ? "RECONCILE_SIDE_EFFECTS_FIRST" :
    !state.revision ? "NO_SAVED_PROGRESS" : "RECHECK_ENVIRONMENT_AND_CURRENT_STEP";
  const hint = {next,revision:state.revision,expireTime,automaticReplay:false};
  return {...reply,content:[...reply.content,...format({localExecutionHint:hint}).content]};
}

export const testResultTools = [
  {name:"metersphere.test.result",inputSchema:batch.shape,handler:submitResults,
    description:"Submit 1–20 results independently. Each row is functional.execution.submit_v2 without projectId, with its own caseId, requestId, frozen hashes, intent, assertionResults, evidenceIds and optional sessionId. Keep stepRefs and evidence. PUBLISHED does not mean passed. Retry only retrySameRequestRows unchanged under the same token. Inspect reviewRows separately."},
  {name:"metersphere.test.progress",inputSchema:progressInput.shape,handler:track,
    description:"GET progress, EVENTS afterRevision, SAVE state with requestId and expectedRevision or RELEASE external ownership. SAVE requires TASK leaseId and leaseToken or EXTERNAL_SESSION ownerKey. No automatic retries."},
  {name:"metersphere.test.resume",inputSchema:resumeInput.shape,handler:resume,
    description:"Read progress. Optionally supply a private ownerKey to claim an EXTERNAL_SESSION first. Reconcile uncertain effects before further execution. No automatic actions or task lease renewal."},
];
