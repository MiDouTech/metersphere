import test from "node:test";
import assert from "node:assert/strict";
import { WebSocketServer } from "ws";
import { once } from "node:events";
import { mkdtemp, mkdir, rm, writeFile } from "node:fs/promises";
import { resolve, join } from "node:path";
import { runCli } from "../dist/cli.js";

const appid = "wx1234567890123456";
const target = "private/entry/index";
const json = (dir, file, value) => writeFile(join(dir, file), JSON.stringify(value));
async function setup(t) {
  const root = await mkdtemp(resolve("node_modules", "wechat-test-"));
  await mkdir(join(root, "mini"));
  await json(root, "project.config.json", { appid, miniprogramRoot: "mini/" });
  await json(root, "mini/app.json", { pages: ["pages/home"], subPackages: [{ root: "private/", pages: ["entry/index"] }] });
  const wss = new WebSocketServer({ host: "127.0.0.1", port: 0 });
  t.after(async () => {
    for (const client of wss.clients) client.terminate();
    wss.close();
    await rm(root, { recursive: true, force: true });
  });
  await once(wss, "listening");
  const port = String(wss.address().port);
  const commands = [];
  const state = { path: target, info: { SDKVersion: "3.0.1", appId: appid } };
  wss.on("connection", socket => {
    socket.on("message", data => {
      const message = JSON.parse(data.toString());
      commands.push(message.method);
      assert.deepEqual(message.params, {});
      assert.deepEqual(Object.keys(message).sort(), ["id", "method", "params"]);
      if (state.close) return socket.close();
      if (state.timeout) return;
      if (state.broken) return socket.send("raw-secret");
      socket.send(JSON.stringify({ method: "App.log", params: "raw-secret" }));
      const result = message.method === "Tool.getInfo" ? state.info : { path: state.path, query: { token: "raw-secret" } };
      socket.send(JSON.stringify({ id: message.id, result }));
    });
  });
  const call = async (...args) => {
    const lines = [];
    const record = s => lines.push(s);
    const exit = await runCli(["wechat", ...args], () => assert.fail(), record, record);
    assert.equal(lines.length, 1);
    assert.doesNotMatch(lines[0], /wx1234567890123456|raw-secret|private|pages\/home|wechat-test-|127\.0\.0\.1/);
    return { exit, result: exit === 2 ? null : JSON.parse(lines[0]) };
  };
  const check = (route = target, endpoint = port) => call("assert-route", root, "--port", endpoint, "--route", route);
  return { call, check, root, state, commands };
}

test("manifest and route checks never launch, navigate, expose data or claim real device evidence", async t => {
  const { call, check, root, state, commands } = await setup(t);
  const info = await call("inspect", root);
  assert.equal(info.result.pageCount, 2);
  assert.equal(info.result.subpackageCount, 1);
  assert.deepEqual(commands, []);
  const observed = await check("/" + target);
  assert.equal(observed.exit, 0);
  assert.equal(observed.result.routeMatched, true);
  assert.equal(observed.result.identity, "APP_ID_MATCH");
  assert.equal(observed.result.source, "DEVTOOLS_AUTOMATION");
  assert.equal(observed.result.realDeviceEvidence, false);
  assert.equal(observed.result.businessVerdict, "UNASSESSED");
  state.path = "pages/home";
  state.info = { SDKVersion: "dev" };
  const mismatch = await check();
  assert.equal(mismatch.exit, 3);
  assert.equal(mismatch.result.identity, "UNVERIFIED");
  assert.equal(mismatch.result.routeMatched, false);
  assert.deepEqual(commands, ["Tool.getInfo", "App.getCurrentPage", "Tool.getInfo", "App.getCurrentPage"]);
});

test("reject absent routes, untrusted ports, path escape and wrong project before page read", async t => {
  const { check, root, state, commands } = await setup(t);
  assert.equal((await check("other")).result.code, "WECHAT_ROUTE_UNDECLARED");
  for (const port of ["ws://example.org", "1234/path", "22", "65536"]) assert.equal((await check(target, port)).exit, 2);
  assert.deepEqual(commands, []);
  state.info.appId = "raw-secret";
  assert.equal((await check()).result.code, "WECHAT_PROJECT_MISMATCH");
  await json(root, "project.config.json", { miniprogramRoot: "../" });
  assert.equal((await check()).exit, 1);
  assert.deepEqual(commands, ["Tool.getInfo"]);
});

test("unsupported SDK, malformed transport, disconnect and timeout fail closed", async t => {
  const { check, state } = await setup(t);
  state.info.SDKVersion = "2.7.2";
  assert.equal((await check()).result.code, "WECHAT_REPLY_INVALID");
  state.broken = true;
  assert.equal((await check()).result.code, "WECHAT_REPLY_INVALID");
  state.close = true;
  assert.equal((await check()).result.code, "WECHAT_CONNECTION_FAILED");
  state.close = false;
  state.timeout = true;
  assert.equal((await check()).result.code, "WECHAT_TIMEOUT");
});
