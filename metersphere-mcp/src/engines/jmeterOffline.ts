import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { lstat, mkdir, readFile, rename, rmdir, writeFile } from "node:fs/promises";
import { isAbsolute, join } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";

const digest = (data: Buffer) => createHash("sha256").update(data).digest("hex");
const jar = "9c18010142b88cba2659a8471be414b34dd993e181bb10d6218fbab3e7b8712b";
const samplerJar = "db08dca730452d63bdc1c11e071713db87c0ee490804a022bb2cb702ac81fc08";
const uuid = /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/;
const ceiling = 30000;
const samples = 10;

// No task values, URLs, external plans, scripts, listeners or user-defined classes.
const plan = `<?xml version="1.0" encoding="UTF-8"?>
<jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
 <hashTree>
  <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="Offline sample">
   <elementProp name="TestPlan.user_defined_variables" elementType="Arguments"><collectionProp name="Arguments.arguments"/></elementProp>
  </TestPlan>
  <hashTree>
   <ThreadGroup guiclass="ThreadGroupGui" testclass="ThreadGroup" testname="Offline">
    <intProp name="ThreadGroup.num_threads">1</intProp>
    <intProp name="ThreadGroup.ramp_time">1</intProp>
    <elementProp name="ThreadGroup.main_controller" elementType="LoopController">
     <boolProp name="LoopController.continue_forever">false</boolProp>
     <stringProp name="LoopController.loops">${samples}</stringProp>
    </elementProp>
   </ThreadGroup>
   <hashTree>
    <JavaSampler guiclass="JavaTestSamplerGui" testclass="JavaSampler" testname="Local sleep">
     <elementProp name="arguments" elementType="Arguments"><collectionProp name="Arguments.arguments">
      <elementProp name="SleepTime" elementType="Argument"><stringProp name="Argument.name">SleepTime</stringProp><stringProp name="Argument.value">100</stringProp></elementProp>
      <elementProp name="SleepMask" elementType="Argument"><stringProp name="Argument.name">SleepMask</stringProp><stringProp name="Argument.value">0</stringProp></elementProp>
     </collectionProp></elementProp>
     <stringProp name="classname">org.apache.jmeter.protocol.java.test.SleepTest</stringProp>
    </JavaSampler>
    <hashTree/>
   </hashTree>
  </hashTree>
 </hashTree>
</jmeterTestPlan>`;

const safeFile = { flag: "wx", mode: 0o600 };
const receipt = z.object({
  runId: z.string().regex(uuid), started: z.number().int().positive(), updated: z.number().int().positive(),
  timeoutMs: z.number().int().min(1).max(ceiling),
  status: z.enum(["PREPARING", "RUNNING", "COMPLETED", "STOPPED", "FAILED"]),
  reason: z.enum(["TIMEOUT", "USER_STOP", "ENGINE_FAILED", "PREPARE_FAILED", "JTL_INVALID"]).optional(),
  exitConfirmed: z.boolean(),
  report: z.object({ sha256: z.string().regex(/^[a-f0-9]{64}$/), count: z.literal(samples),
    failed: z.number().int().min(0).max(samples), averageMs: z.number().min(0).max(ceiling) }).optional(),
});
type Receipt = z.infer<typeof receipt>;

class Failure extends Error {}
function configured(key: string): string {
  const path = process.env[key];
  if (!path || !isAbsolute(path) || /^[\\/]{2}/.test(path)) throw new Failure("CONFIG_INVALID");
  return path;
}

async function toolchain() {
  const home = configured("MS_JMETER_HOME");
  const java = join(configured("JAVA_HOME"), "bin", process.platform === "win32" ? "java.exe" : "java");
  const entry = join(home, "bin", "ApacheJMeter.jar");
  if (!(await lstat(java)).isFile() || digest(await readFile(entry)) !== jar ||
      digest(await readFile(join(home, "lib", "ext", "ApacheJMeter_java.jar"))) !== samplerJar)
    throw new Failure("INSTALLATION_MISMATCH");
  return { java, entry };
}

async function bounded(path: string) {
  const stat = await lstat(path);
  if (!stat.isFile() || stat.size > 65536) throw new Failure("ARTIFACT_INVALID");
  return readFile(path);
}

async function report(dir: string) {
  const bytes = await bounded(join(dir, "samples.jtl"));
  const [header, ...rows] = bytes.toString("utf8").trimEnd().split(/\r?\n/);
  const columns = header.split(",");
  const [time, elapsed, success] = ["timeStamp", "elapsed", "success"].map(key => columns.indexOf(key));
  if (rows.length !== samples || Math.min(time, elapsed, success) < 0 || new Set(columns).size !== columns.length)
    throw new Failure("JTL_INVALID");
  let total = 0, failed = 0;
  const evidence = ["timeStamp,elapsed,success"];
  for (const row of rows) {
    const fields = row.split(",");
    if (fields.length !== columns.length || !/^\d{13}$/.test(fields[time])
        || !/^\d{1,5}$/.test(fields[elapsed]) || +fields[elapsed] > ceiling
        || !/^(true|false)$/.test(fields[success])) throw new Failure("JTL_INVALID");
    total += +fields[elapsed];
    evidence.push([fields[time], fields[elapsed], fields[success]].join(","));
    if (fields[success] === "false") failed++;
  }
  return { summary: { sha256: digest(bytes), count: samples, failed, averageMs: total / samples },
    csv: evidence.join("\n") } as const;
}

async function save(dir: string, state: Receipt) {
  state.updated = Date.now();
  const path = join(dir, "state.json");
  await writeFile(path + ".new", JSON.stringify(state), safeFile);
  // Windows can briefly deny replacement while another terminal reads a receipt.
  for (let attempt = 0; ; attempt++) {
    try {
      await rename(path + ".new", path);
      return;
    } catch (error) {
      if (attempt >= 8 || !["EPERM", "EACCES", "EBUSY"].includes((error as NodeJS.ErrnoException).code ?? ""))
        throw new Failure("RECEIPT_WRITE_FAILED");
      await delay(25 * (attempt + 1));
    }
  }
}

async function load(dir: string, runId: string) {
  if (!(await lstat(dir)).isDirectory()) throw new Failure("RUN_INVALID");
  const state = receipt.parse(JSON.parse((await bounded(join(dir, "state.json"))).toString("utf8")));
  if (state.runId !== runId) throw new Failure("RUN_INVALID");
  return state;
}

function active(state: Receipt) {
  return state.status === "PREPARING" || state.status === "RUNNING";
}

async function execute(dir: string, state: Receipt, tools: Awaited<ReturnType<typeof toolchain>>) {
  const child = spawn(tools.java, ["-Xms24m", "-Xmx96m", "-XX:ActiveProcessorCount=1", "-XX:+UseSerialGC",
    "-Djava.io.tmpdir=.", "-Duser.home=.", "-jar", tools.entry, "-n", "-p", "offline.properties",
    "-t", "sleep.jmx", "-l", "samples.jtl", "-j", "engine.log"], {
    cwd: dir, windowsHide: true, stdio: "ignore",
    env: { SystemRoot: process.env.SystemRoot, TEMP: dir, TMP: dir, HOME: dir, USERPROFILE: dir },
  });
  let reason: "USER_STOP" | "TIMEOUT" | undefined;
  let closed = false;
  const stop = (kind: "USER_STOP" | "TIMEOUT") => {
    if (closed || reason) return;
    reason = kind;
    child.kill("SIGKILL");
  };
  const interrupt = () => stop("USER_STOP");
  const timeout = setTimeout(() => stop("TIMEOUT"), state.timeoutMs);
  const poll = setInterval(() => {
    lstat(join(dir, "stop.request")).then(interrupt, error => {
      if (error.code !== "ENOENT") interrupt();
    });
  }, 100);
  process.on("SIGINT", interrupt);
  process.on("SIGTERM", interrupt);
  let spawnError = false;
  const exit = await new Promise<number | null>(resolve => {
    child.on("error", () => { spawnError = true; });
    child.once("close", code => { closed = true; resolve(code); });
  });
  clearTimeout(timeout);
  clearInterval(poll);
  process.off("SIGINT", interrupt);
  process.off("SIGTERM", interrupt);
  state.exitConfirmed = child.pid !== undefined;
  if (!state.exitConfirmed || spawnError) {
    state.status = "FAILED";
    state.reason = "ENGINE_FAILED";
  } else if (reason) {
    state.status = "STOPPED";
    state.reason = reason;
  } else if (exit !== 0) {
    state.status = "FAILED";
    state.reason = "ENGINE_FAILED";
  } else {
    try {
      state.report = (await report(dir)).summary;
      state.status = "COMPLETED";
    } catch {
      state.status = "FAILED";
      state.reason = "JTL_INVALID";
    }
  }
}

async function start(root: string, dir: string, runId: string, timeoutMs: number) {
  const tools = await toolchain();
  const lock = join(root, ".active");
  try { await mkdir(lock, { mode: 0o700 }); }
  catch { throw new Failure("WORKSPACE_LOCKED"); }
  try {
    try { await mkdir(dir, { mode: 0o700 }); }
    catch { throw new Failure("RUN_ID_LOCKED"); }
    const state: Receipt = { runId, started: Date.now(), updated: Date.now(), timeoutMs, status: "PREPARING", exitConfirmed: false };
    await save(dir, state);
    try {
      await writeFile(join(dir, "sleep.jmx"), plan, safeFile);
      await writeFile(join(dir, "offline.properties"), [
        "jmeterengine.nongui.port=0", "sampleresult.timestamp.start=true", "jmeter.save.saveservice.output_format=csv",
        "jmeter.save.saveservice.timestamp_format=ms", "jmeter.save.saveservice.print_field_names=true",
      ].join("\n"), safeFile);
    } catch {
      state.status = "FAILED";
      state.reason = "PREPARE_FAILED";
      await save(dir, state);
      return state;
    }
    state.status = "RUNNING";
    await save(dir, state);
    await execute(dir, state, tools);
    await save(dir, state);
    return state;
  } finally {
    await rmdir(lock);
  }
}

export async function offlineCommand(args: string[], out: typeof console.log, err: typeof console.error) {
  const [action, runId, confirm, key, value] = args;
  const run = action === "offline" && confirm === "--confirm" && (args.length === 3 ||
    args.length === 5 && key === "--timeout-ms" && /^[1-9]\d{0,4}$/.test(value) && +value <= ceiling);
  if (!uuid.test(runId) || !(run || args.length === 2 && ["status", "result", "stop", "evidence"].includes(action))) {
    err("msp jmeter offline <uuid-v4> --confirm [--timeout-ms 1..30000] | msp jmeter status|stop|result|evidence <uuid-v4>");
    return 2;
  }
  try {
    const root = configured("MS_JMETER_WORK_ROOT");
    if (!(await lstat(root)).isDirectory()) throw new Failure("CONFIG_INVALID");
    const dir = join(root, runId);
    let state = run ? await start(root, dir, runId, value ? +value : ceiling) : await load(dir, runId);
    if (action === "stop" && active(state)) {
      await writeFile(join(dir, "stop.request"), "STOP", safeFile).catch(error => {
        if (error.code !== "EEXIST") throw error;
      });
      const deadline = Date.now() + 10000;
      while (active(state) && Date.now() < deadline) {
        await delay(100);
        state = await load(dir, runId);
      }
      if (active(state)) throw new Failure("STOP_UNCONFIRMED");
    }
    if (action === "result" || action === "evidence") {
      if (state.status !== "COMPLETED" || !state.exitConfirmed || !state.report) throw new Failure("RESULT_UNAVAILABLE");
      const {summary: checked, csv} = await report(dir);
      if (state.report.sha256 !== checked.sha256 || state.report.count !== checked.count ||
          state.report.failed !== checked.failed || state.report.averageMs !== checked.averageMs)
        throw new Failure("RESULT_CHANGED");
      if (action === "evidence") {
        out(csv);
        return checked.failed ? 3 : 0;
      }
      state.report = checked;
    }
    const stale = active(state) && Date.now() > state.updated + state.timeoutMs + 3000;
    out(JSON.stringify({ ...state, status: stale ? "UNCONFIRMED" : state.status,
      source: "OFFLINE_SLEEP_TEST", concurrency: 1, sampleBudget: samples, businessVerdict: "UNASSESSED",
      jtl: action === "result" ? runId + "/samples.jtl" : undefined }));
    return stale || state.status === "FAILED" || (run && state.status === "STOPPED") ||
      (action === "stop" && state.status !== "STOPPED") || state.report?.failed ? 3 : 0;
  } catch (error) {
    err(JSON.stringify({ code: error instanceof Failure ? error.message : "OFFLINE_IO_FAILED",
      stage: action, time: new Date().toISOString(), runId, message: "请检查运行记录、安装版本与工作目录，状态不明时不要再次启动。" }));
    return 1;
  }
}
