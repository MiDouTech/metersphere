import { setTimeout as wait } from "node:timers/promises";
import { performance } from "node:perf_hooks";
import { z } from "zod";
import { MsApiError } from "./client.js";

const finalStates = ["SUCCESS", "PARTIAL_SUCCESS", "FAILED", "CANCELED", "EXPIRED"] as const;
const terminal = new Set<string>(finalStates);
const count = z.number().int().min(0).max(2147483647).nullish();
const task = z.object({
  id: z.string(), projectId: z.string(), createUser: z.string(),
  taskOrigin: z.literal("PERSONAL_MCP"), executorChannel: z.literal("EXTERNAL_MCP_AGENT"),
  status: z.enum(["CREATED", "RESOLVING_SCOPE", "WAITING_CONFIRMATION", "QUEUED", "PREPARING_BROWSER",
    "WAITING_LOGIN", "WAITING_HUMAN", "RUNNING", "PAUSED", "WRITING_BACK", ...finalStates]),
  verdict: z.preprocess(value => value === "" ? undefined : value, z.enum(["PASSED", "PRODUCT_FAILED", "ENV_FAILED", "DATA_FAILED", "AGENT_FAILED", "BLOCKED",
    "INCONCLUSIVE", "AUTH_FAILED", "LOCATOR_FAILED", "ASSERTION_FAILED", "AGENT_PLAN_FAILED",
    "RUNNER_FAILED", "NEEDS_REVIEW", "CANCELED"]).nullish()),
  attemptCount: count, totalCount: count, successCount: count, failedCount: count,
  blockedCount: count, skippedCount: count, unexecutedCount: count,
});
type Actor = { userId: string; projectId: string };
type Reader<T> = (signal: AbortSignal) => Promise<T>;

// Preserve the client's normal per-request limit even for a long watch. Abort an in-flight fetch on Ctrl+C.
async function query<T>(read: Reader<T>, signal: AbortSignal) {
  signal.throwIfAborted();
  const controller = new AbortController();
  const abort = () => controller.abort();
  const timer = setTimeout(abort, 30000);
  signal.addEventListener("abort", abort, { once: true });
  try {
    return await read(controller.signal);
  } finally {
    signal.removeEventListener("abort", abort);
    clearTimeout(timer);
  }
}

export async function watchTask(taskId: string, watch: boolean, budget: number, identify: Reader<Actor>,
  get: Reader<unknown>, out: typeof console.log, err: typeof console.error) {
  const controller = new AbortController();
  const { signal } = controller;
  const deadline = performance.now() + budget;
  const timer = setTimeout(() => controller.abort("timeout"), budget);
  const interrupt = () => controller.abort("interrupted");
  process.on("SIGINT", interrupt);
  process.on("SIGTERM", interrupt);
  let stage = "identity";
  const diagnostic = (code: string, message: string, traceId?: string) => {
    err(JSON.stringify({ time: new Date().toISOString(), stage, code, message, traceId }));
    return 1;
  };
  let actor: Actor | undefined;
  let last = "";
  let interval = 1000;
  let failures = 0;
  try {
    while (!signal.aborted && performance.now() < deadline) {
      try {
        stage = "identity";
        const current = await query(identify, signal);
        if (actor && (current.userId !== actor.userId || current.projectId !== actor.projectId)) {
          return diagnostic("IDENTITY_CHANGED", "身份或项目已变化，已停止查询。");
        }
        actor = current;
        if (signal.aborted || performance.now() >= deadline) break;
        stage = "status";
        const value = await query(get, signal);
        if (signal.aborted || performance.now() >= deadline) break;
        const { id, projectId, createUser, taskOrigin, executorChannel, ...fields } = task.parse(value);
        if (id !== taskId || projectId !== actor.projectId || createUser !== actor.userId) {
          return diagnostic("TASK_NOT_OWNED", "无法确认任务归属，已停止查询。");
        }
        const ended = terminal.has(fields.status);
        const line = JSON.stringify({ taskId, ...fields, terminal: ended });
        if (line !== last) {
          out(line);
          last = line;
          interval = 1000;
        }
        if (!watch || ended) return 0;
        failures = 0;
      } catch (error) {
        if (signal.aborted || performance.now() >= deadline) break;
        if (!(error instanceof MsApiError)) return diagnostic("RESPONSE_INVALID", "无法核实任务状态或当前身份。");
        const traceId = error.traceId && /^[a-f0-9-]{16,36}$/i.test(error.traceId) ? error.traceId : undefined;
        if (error.status === 401 || error.status === 403 ||
            ["TOKEN_EXPIRED", "ACCESS_DENIED", "AUTHENTICATION_REQUIRED", "PERMISSION_DENIED"].includes(error.code)) {
          return diagnostic("ACCESS_DENIED", "身份已失效或无权读取，请核对当前身份、角色和项目。", traceId);
        }
        const transient = error.code === "MCP_TRANSPORT_ERROR" || [502, 503, 504].includes(error.status);
        if (!watch || !transient || ++failures > 3) {
          return diagnostic("TASK_QUERY_FAILED", "任务查询失败，请检查连接、服务状态和访问权限。", traceId);
        }
        diagnostic("QUERY_BACKOFF", "服务暂不可用，稍后重新查询。", traceId);
      }
      stage = "wait";
      try {
        await wait(Math.max(1, Math.min(interval, Math.ceil(deadline - performance.now()))), undefined, { signal });
      } catch (error) {
        if (!signal.aborted) throw error;
      }
      interval = Math.min(8000, interval * 2);
    }
    if (signal.reason === "interrupted") {
      diagnostic("QUERY_INTERRUPTED", "已中止本地查询，未改变任务状态。");
      return 130;
    }
    diagnostic("QUERY_TIMEOUT", "等待超时，请稍后用 task status 查询当前状态。");
    return 124;
  } finally {
    clearTimeout(timer);
    process.off("SIGINT", interrupt);
    process.off("SIGTERM", interrupt);
  }
}
