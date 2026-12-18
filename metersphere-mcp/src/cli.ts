import { execFile } from "node:child_process";
import { join } from "node:path";
import { promisify } from "node:util";
import { z } from "zod";
import { prepareCase } from "./executionHints.js";
import { watchTask } from "./taskWatch.js";
import { benchmarkCommand } from "./benchmark.js";
import { wechatCommand } from "./engines/wechat.js";
import { offlineCommand } from "./engines/jmeterOffline.js";
import { jmeterCommand } from "./engines/jmeter.js";
import { apifoxCommand, readApifoxCommand } from "./engines/apifox.js";
import { loadConfig, MeterSphereClient, MsApiError } from "./client.js";

const usage = "msp whoami | msp test prepare --case <id> [--plan <id>] | msp benchmark compare <file> | msp task list | msp task status <id> | msp task watch <id> [--timeout-ms N] | msp task run <id> --agent codex | msp apifox run <approval-sha256> --confirm | msp apifox status|result <approval-sha256> | msp jmeter inspect <path> | msp jmeter offline <uuid-v4> --confirm [--timeout-ms N] | msp jmeter status|stop|result|evidence <uuid-v4> | msp wechat inspect <project> | msp wechat assert-route <project> --port <port> --route <route>";
const id = z.string().regex(/^[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$/);
const identity = z.object({ projectId: id, userId: id });
const queue = z.object({ items: z.array(z.object({
  id, projectId: id, createUser: id, status: z.literal("QUEUED"),
  taskOrigin: z.literal("PERSONAL_MCP"), executorChannel: z.literal("EXTERNAL_MCP_AGENT"),
})).max(100) });

async function openCodex(uri: string) {
  // Don't pass the CLI's credentials or model configuration to the desktop launcher.
  const env: NodeJS.ProcessEnv = {};
  for (const key of ["SystemRoot", "USERPROFILE", "LOCALAPPDATA", "APPDATA", "HOME",
    "DISPLAY", "WAYLAND_DISPLAY", "XDG_RUNTIME_DIR", "DBUS_SESSION_BUS_ADDRESS", "XAUTHORITY"]) {
    if (process.env[key]) env[key] = process.env[key];
  }
  const options = { env, windowsHide: true, timeout: 10000 };
  const run = promisify(execFile);
  if (process.platform === "win32") {
    await run(join(env.SystemRoot!, "System32", "rundll32.exe"), ["url.dll,FileProtocolHandler", uri], options);
  } else {
    env.PATH = "/usr/bin:/bin";
    await run(process.platform === "darwin" ? "/usr/bin/open" : "/usr/bin/xdg-open", [uri], options);
  }
}

async function read(client: MeterSphereClient, name: string, args: Record<string, string>, signal?: AbortSignal) {
  const result = await client.callNativeTool(name, args, signal);
  const item = result.content[0];
  if (item?.type !== "text") throw new Error();
  const body = JSON.parse(item.text);
  if (result.isError) throw new MsApiError(Number.isInteger(body.status) ? body.status : 400, item.text);
  return body;
}

export async function runCli(argv: string[], launch = openCodex, out = console.log, err = console.error) {
  const [command, action, taskId, flag, agent] = argv;
  if (argv.length === 1 && command === "--help") {
    out(usage);
    return 0;
  }
  if (argv.length === 3 && command === "benchmark" && action === "compare") return benchmarkCommand(taskId, out, err);
  if (command === "wechat") return wechatCommand(argv.slice(1), out, err);
  if (argv.length === 3 && command === "jmeter" && action === "inspect") return jmeterCommand(taskId, out, err);
  if (command === "jmeter") return offlineCommand(argv.slice(1), out, err);
  if (argv.length === 3 && command === "apifox" && (action === "result" || action === "status") && /^[a-f0-9]{64}$/.test(taskId)) {
    return readApifoxCommand(action, taskId, out, err);
  }
  if (argv.length === 4 && command === "apifox" && action === "run" && /^[a-f0-9]{64}$/.test(taskId) && flag === "--confirm") {
    return apifoxCommand(taskId, out, err);
  }
  const who = argv.length === 1 && command === "whoami";
  const list = argv.length === 2 && command === "task" && action === "list";
  const run = argv.length === 5 && command === "task" && action === "run"
    && id.safeParse(taskId).success && flag === "--agent" && agent === "codex";
  const status = command === "task" && action === "status" && argv.length === 3;
  const watch = command === "task" && action === "watch" && (argv.length === 3 ||
    argv.length === 5 && flag === "--timeout-ms" && /^[1-9]\d{0,5}$/.test(agent) && +agent <= 900000);
  const observe = (status || watch) && id.safeParse(taskId).success && !taskId.startsWith("msat_");
  const validRef = (ref: string) => /^[A-Za-z0-9_][A-Za-z0-9_-]{0,63}$/.test(ref) && !ref.startsWith("msat_");
  const prepare = command === "test" && action === "prepare" && taskId === "--case" && validRef(flag) &&
    (argv.length === 4 || (argv.length === 6 && agent === "--plan" && validRef(argv[5])));
  if (!who && !list && !run && !observe && !prepare) {
    err(usage);
    return 2;
  }

  let stage = "config";
  const fail = (code: string, message: string, traceId?: string) => {
    err(JSON.stringify({ time: new Date().toISOString(), stage, code, message, traceId }));
    return 1;
  };
  try {
    const config = loadConfig();
    const url = new URL(config.baseUrl);
    if (!id.safeParse(config.projectId).success || !config.agentToken.trim() || url.username || url.password
        || url.search || url.hash || !["http:", "https:"].includes(url.protocol)) throw new Error();
    const client = new MeterSphereClient(config);
    const { projectId } = config;
    if (observe) {
      if (taskId === config.agentToken) return fail("TASK_ID_INVALID", "请仅提供任务编号。");
      const budget = watch ? Number(agent ?? 60000) : 30000;
      return await watchTask(taskId, watch, budget, async signal => {
        const response = await read(client, "metersphere.project.permissions.get", { projectId }, signal);
        const actor = identity.parse(response);
        if (actor.projectId !== projectId) throw new Error();
        return actor;
      }, signal => read(client, "metersphere.task.get", { taskId }, signal), out, err);
    }
    const planId = argv[5] ?? config.testPlanId;
    if (prepare && (flag === config.agentToken || (planId !== undefined &&
        (!validRef(planId) || planId === config.agentToken)))) return fail("INVALID_REFERENCE", "请核对用例和计划编号。");
    stage = "identity";
    const actor = identity.parse(await read(client, "metersphere.project.permissions.get", { projectId }));
    if (actor.projectId !== projectId) throw new Error();
    if (who) {
      out(JSON.stringify(actor));
      return 0;
    }

    if (prepare) {
      stage = "prepare";
      const data = await read(client, "metersphere.functional.execution.contract_v2",
        { projectId, caseId: flag, ...(planId ? { planId } : {}) });
      const hint = prepareCase(data, flag, planId, projectId);
      if (!hint) return fail("PREPARATION_UNAVAILABLE", "未获取匹配的用例和数据需求，请核对计划、用例及服务版本。");
      const { steps, planData, next, preparation, guidance } = hint;
      const clarifySteps = steps?.filter(s => s.needsClarification).map(s => ({ step: s.originalStepNum, issues: s.issues }));
      out(JSON.stringify({ next, guidance, preparation, stepCount: steps?.length, clarifySteps,
        planChecked: !!planData, planData, dataVerified: false,
        ...(data.dataPreparation?.requiresTask === false ? { requiresTask:false,
          preparationRoutes:["AI_UI_DB","BATCH_API"] } : {}) }));
      return next === "VERIFY_DATA_BEFORE_ACTION" ? 0 : 3;
    }
    stage = "search";
    const { items } = queue.parse(await read(client, "metersphere.task.search",
      run ? { projectId, taskId } : { projectId }));
    if (items.some(t => t.projectId !== projectId || t.createUser !== actor.userId)) throw new Error();
    if (list) {
      out(JSON.stringify({ projectId, items: items.map(({ id, status }) => ({ id, status })) }));
      return 0;
    }
    if (!items.some(t => t.id === taskId)) return fail("TASK_UNAVAILABLE", "未找到本人可领取任务，请刷新任务列表。");

    // Claim only from the authenticated MCP session that will own and renew the lease.
    stage = "handoff";
    const prompt = `请通过 MSP MCP 核对项目 ${projectId} 的当前用户为 ${actor.userId}，不一致请停止。查询本人待领取任务 ${taskId}，核对范围、能力及所需确认后仅调用一次 metersphere.task.claim（projectId=${projectId}，taskId=${taskId}）。回执不明时用 metersphere.task.get 核实，禁止重复领取。仅按已授权的冻结任务执行并回传步骤、证据及结果，不展示租约凭证。`;
    let requested = true;
    try {
      await launch("codex://new?prompt=" + encodeURIComponent(prompt));
    } catch {
      requested = false;
    }
    out(JSON.stringify({ taskId, launchRequested: requested, prompt,
      message: "尚未领取。请在 Codex 核对后发送，若客户端未打开请复制 prompt。" }));
    return requested ? 0 : 1;
  } catch (error) {
    if (error instanceof MsApiError) return fail(error.code, error.message, error.traceId);
    if (stage === "config") return fail("CONFIG_INVALID", "请检查 MS_BASE_URL、MS_AGENT_TOKEN 和 MS_PROJECT_ID。");
    return fail("RESPONSE_INVALID", "无法核实身份或任务，请检查服务版本、权限与项目。");
  }
}
