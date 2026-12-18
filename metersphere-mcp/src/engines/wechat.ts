import { randomUUID } from "node:crypto";
import { lstat, readFile } from "node:fs/promises";
import { isAbsolute, join, parse, resolve } from "node:path";
import { WebSocket } from "ws";
import { z } from "zod";

class InspectionError extends Error {
  constructor(readonly code: string, message: string) { super(message); }
}
const rejectProject = (): never => {
  throw new InspectionError("WECHAT_PROJECT_INVALID", "请检查本机工程目录、工程配置及页面声明。");
};

function route(path: string) {
  const value = path.replace(/^\//, "");
  if (!/^[\p{L}\p{N}_.-]+(?:\/[\p{L}\p{N}_.-]+)*$/u.test(value) || value.length > 512
      || value.split("/").some(part => part.endsWith("."))) rejectProject();
  return value;
}

async function directory(root: string, segments: string[]) {
  for (const segment of segments) {
    if (!segment || segment === ".") continue;
    if (/[:\x00-\x1f]/.test(segment) || /[. ]$/.test(segment)) rejectProject();
    root = join(root, segment);
    if (!(await lstat(root)).isDirectory()) rejectProject();
  }
  return root;
}

async function json(root: string, file: string) {
  const path = join(root, file);
  const stat = await lstat(path);
  if (!stat.isFile() || stat.size > 1024 * 1024) rejectProject();
  return JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(await readFile(path)));
}

const packages = z.array(z.object({ root: z.string(), pages: z.array(z.string()) }));
async function inspectProject(path: string) {
  if (!isAbsolute(path) || /^[\\/]{2}/.test(path) || path.split(/[\\/]/).includes("..")) rejectProject();
  const absolute = resolve(path);
  const { root } = parse(absolute);
  const base = await directory(root, absolute.slice(root.length).split(/[\\/]/));
  const config = z.object({
    compileType: z.literal("miniprogram").optional(),
    miniprogramRoot: z.string().default(""),
    appid: z.string().min(1).max(128).optional(),
  }).parse(await json(base, "project.config.json"));
  const source = config.miniprogramRoot;
  if (/^[\\/]/.test(source)) rejectProject();
  const dir = await directory(base, source.split(/[\\/]/));
  const manifest = z.object({ pages: z.array(z.string()).min(1),
    subpackages: packages.optional(), subPackages: packages.optional(),
  }).parse(await json(dir, "app.json"));
  if (manifest.subPackages && manifest.subpackages) rejectProject();
  const subs = manifest.subpackages ?? manifest.subPackages ?? [];
  const routes = [...manifest.pages.map(route), ...subs.flatMap(pkg =>
    pkg.pages.map(page => route(pkg.root.replace(/\/$/, "") + "/" + page)))];
  const pages = new Set(routes);
  if (pages.size !== routes.length) rejectProject();
  return { pages, appid: config.appid, summary: { pageCount: pages.size, subpackageCount: subs.length } };
}

// Only the two read calls used by miniprogram-automator 0.13.0. No SDK protocol logging or project launch.
function currentPage(port: number, appid?: string) {
  return new Promise<{ path: string; identity: "APP_ID_MATCH" | "UNVERIFIED" }>((accept, reject) => {
    const socket = new WebSocket("ws://127.0.0.1:" + port, {
      agent: false, handshakeTimeout: 3000, followRedirects: false, perMessageDeflate: false, maxPayload: 128 * 1024,
    });
    const infoId = randomUUID();
    const pageId = randomUUID();
    let expected = infoId;
    let identity: "APP_ID_MATCH" | "UNVERIFIED" = "UNVERIFIED";
    let finished = false;
    const done = (error?: InspectionError, path?: string) => {
      if (finished) return;
      finished = true;
      clearTimeout(timer);
      socket.terminate();
      if (error) reject(error);
      else accept({ path: path!, identity });
    };
    const disconnected = () => done(new InspectionError("WECHAT_CONNECTION_FAILED", "请核对开发者工具自动化端口与连接状态。"));
    const invalid = () => done(new InspectionError("WECHAT_REPLY_INVALID", "无法核实开发者工具版本或当前页面，请检查工程状态。"));
    const timer = setTimeout(() => done(new InspectionError("WECHAT_TIMEOUT", "开发者工具响应超时，请检查当前页面。")), 5000);
    socket.on("error", disconnected).on("close", disconnected);
    socket.once("open", () => {
      socket.send(JSON.stringify({ id: infoId, method: "Tool.getInfo", params: {} }));
    });
    socket.on("message", (data, binary) => {
      if (finished || binary) return invalid();
      try {
        const response = JSON.parse(data.toString());
        if (response.id !== expected) return; // Ignore unsolicited console events and unrelated replies.
        if (response.error) return invalid();
        const result = response.result;
        if (expected === infoId) {
          const version = result.SDKVersion;
          if (version !== "dev") {
            if (typeof version !== "string" || !/^\d{1,4}\.\d{1,4}\.\d{1,4}$/.test(version)) return invalid();
            const [major, minor, patch] = version.split(".").map(Number);
            if (major < 2 || major === 2 && (minor < 7 || minor === 7 && patch < 3)) return invalid();
          }
          const remote = result.appid ?? result.appId;
          if (appid && remote) {
            if (remote !== appid) return done(new InspectionError("WECHAT_PROJECT_MISMATCH", "当前工具与工程的应用标识不一致。"));
            if (/^wx[a-f0-9]{16}$/i.test(appid)) identity = "APP_ID_MATCH";
          }
          expected = pageId;
          socket.send(JSON.stringify({ id: pageId, method: "App.getCurrentPage", params: {} }));
          return;
        }
        if (typeof result.path !== "string") return invalid();
        done(undefined, route(result.path));
      } catch {
        invalid();
      }
    });
  });
}

export async function wechatCommand(args: string[], out: typeof console.log, err: typeof console.error) {
  const [action, path, portKey, port, routeKey, target] = args;
  const inspect = action === "inspect" && args.length === 2;
  if (!inspect && !(action === "assert-route" && args.length === 6 && portKey === "--port" && routeKey === "--route"
      && /^[1-9]\d{3,4}$/.test(port) && +port >= 1024 && +port <= 65535)) {
    err("msp wechat inspect <project> | msp wechat assert-route <project> --port <port> --route <route>");
    return 2;
  }
  let stage = "project";
  const evidence = { eventId: randomUUID(), realDeviceEvidence: false, businessVerdict: "UNASSESSED" };
  try {
    const project = await inspectProject(path);
    if (inspect) {
      out(JSON.stringify({ ...evidence, time: new Date().toISOString(), source: "LOCAL_MANIFEST", ...project.summary }));
      return 0;
    }
    stage = "route";
    const expected = route(target);
    if (!project.pages.has(expected)) throw new InspectionError("WECHAT_ROUTE_UNDECLARED", "预期页面未在本机工程中声明。");
    stage = "automation";
    const actual = await currentPage(+port, project.appid);
    const match = actual.path === expected;
    out(JSON.stringify({ ...evidence, time: new Date().toISOString(), source: "DEVTOOLS_AUTOMATION",
      identity: actual.identity, routeMatched: match, currentRouteDeclared: project.pages.has(actual.path) }));
    return match ? 0 : 3;
  } catch (error) {
    const safe = error instanceof InspectionError ? error
      : new InspectionError("WECHAT_CHECK_FAILED", "请检查本机工程配置与自动化连接。");
    err(JSON.stringify({ ...evidence, time: new Date().toISOString(), stage, code: safe.code, message: safe.message }));
    return 1;
  }
}
