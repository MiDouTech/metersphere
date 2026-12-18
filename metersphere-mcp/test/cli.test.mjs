import test from "node:test";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { runCli } from "../dist/cli.js";
import { managedExecutionTools } from "../dist/tools/managedExecution.js";

import { executionPackageTools } from "../dist/tools/executionPackages.js";
const def = { contentHash: "a".repeat(64), supported: true, case: { caseId: "c", projectId: "p1",
  steps: [{ id: "raw-secret", desc: "raw-secret", expected: "raw-secret" }] } };
const preparation = { planId: "plan", dataVerified: false, hasMore: false,
  requirements: [{ caseId: "c", caseName: "raw-secret", status: "UNDECLARED" }] };
const prepare = ["test", "prepare", "--case", "c"];

test("case preparation is read only and never prints source text", async t => {
  const { state, invoke, calls, launches, output } = await local(t);
  delete process.env.MS_TEST_PLAN_ID;
  state.contract = def;
  assert.equal(await invoke(prepare), 0);
  assert.equal(JSON.parse(output[0]).planChecked, false);
  process.env.MS_TEST_PLAN_ID = "plan";
  assert.equal(await invoke(prepare), 1);
  state.contract = { ...def, preparation };
  assert.equal(await invoke(prepare), 3);
  assert.equal(calls.at(-1).arguments.planId, "plan");
  assert.equal(JSON.parse(output[1]).dataVerified, false);
  assert.equal(await invoke([...prepare, "--plan", "other"]), 1);
  assert.equal(await invoke([...prepare, "--plan", "msat_bad"]), 2);
  assert.equal(await invoke(["test","prepare","--case","raw-secret"]), 1);
  state.contract = { ...def, preparation, case: { ...def.case, projectId: "other" } };
  assert.equal(await invoke(prepare), 1);
  state.contract = { ...def, preparation, supported: false,
    case: { ...def.case, caseEditType: "TEXT", steps: [{ desc: "raw-secret" }] } };
  assert.equal(await invoke(prepare), 3);
  assert.equal(JSON.parse(output.at(-1)).guidance, "DRAFT_STEPS_FROM_TEXT_FOR_REVIEW");
  assert.deepEqual(JSON.parse(output.at(-1)).clarifySteps, [{ step: 1, issues: ["MISSING_EXPECTATION"] }]);
  assert.equal(launches.length, 0);
  assert.ok(calls.every(c => ["metersphere.project.permissions.get","metersphere.functional.execution.contract_v2"].includes(c.name)));
});

test("plan hint binds rows to case and rejects missing or inconsistent responses", async () => {
  const tool = executionPackageTools.find(t => t.name.endsWith(".contract_v2"));
  const request = page => tool.handler({callNativeTool: async () => ({
    content: [{ type:"text", text: JSON.stringify({ ...def, preparation: page }) }]
  })}, {projectId:"p1",caseId:"c",planId:"plan"});
  const result = await request(preparation);
  const hint = JSON.parse(result.content[1].text).localExecutionHint;
  assert.equal(hint.next, "CHECK_PREREQUISITE_WITHOUT_ASSUMING_DATA");
  for (const [page, next] of [
    [{...preparation,hasMore:true},"CHECK_REMAINING_REQUIREMENTS"],
    [{...preparation,requirements:[{caseId:"c",status:"STALE_CASE"}]},"REVIEW_UPDATED_CASE"],
    [{...preparation,requirements:[{caseId:"c",status:"REUSABLE",assetId:"a",revision:2,declaredRevision:"2",
      quantity:1,versionId:"v",currentVersionId:"v"}]},"VERIFY_DATA_BEFORE_ACTION"],
  ]) {
    const advice = JSON.parse((await request(page)).content[1].text).localExecutionHint;
    assert.equal(advice.next, next);
    assert.equal(advice.planData.dataVerified,false);
  }
  assert.deepEqual(hint.planData.pageRowsOneBased.CHECK_PREREQUISITE_WITHOUT_ASSUMING_DATA, [1]);
  for (const page of [undefined, {...preparation,dataVerified:true}, {...preparation,requirements:[]},
    {...preparation,requirements:[{caseId:"other",status:"UNDECLARED"}]}]) {
    const failed = await request(page);
    assert.equal(failed.isError,true);
    assert.doesNotMatch(JSON.stringify(failed),/raw-secret/);
  }
});

const run = ["task", "run", "t1", "--agent", "codex"];
const actor = { userId: "u1", projectId: "p1", permissions: { private: true } };
const task = { id: "t1", projectId: "p1", createUser: "u1", status: "QUEUED",
  taskOrigin: "PERSONAL_MCP", executorChannel: "EXTERNAL_MCP_AGENT",
  prompt: "raw-secret", leaseToken: "raw-secret", targetUrl: "https://raw-secret" };

async function local(t) {
  const calls = [], launches = [], output = [], errors = [];
  const state = { actor, items: [task] };
  const server = createServer(async (req, res) => {
    let raw = "";
    for await (const part of req) raw += part;
    const { id, params } = JSON.parse(raw);
    calls.push({ path: req.url, auth: req.headers.authorization, ...params });
    res.setHeader("content-type", "application/json");
    if (state.denied) {
      res.writeHead(403);
      return res.end(JSON.stringify({ code: "ACCESS_DENIED", traceId: "tr_1", message: "raw-secret" }));
    }
    if (state.rpcError) return res.end(JSON.stringify({ id, error: {
      code: -32000, message: "raw-secret", data: { code: "TOKEN_EXPIRED", traceId: "tr_2" },
    }}));
    const data = params.name === "metersphere.functional.execution.contract_v2" ? state.contract :
      params.name === "metersphere.task.search" ? { items: state.items } : state.actor;
    res.end(JSON.stringify({ jsonrpc: "2.0", id, result: { content: [{ type: "text", text: JSON.stringify(data) }] }}));
  });
  await new Promise(resolve => server.listen(0, "127.0.0.1", resolve));
  const previous = process.env;
  process.env = { ...previous, MS_AGENT_TOKEN: "raw-secret", MS_PROJECT_ID: "p1",
    MS_BASE_URL: "http://127.0.0.1:" + server.address().port };
  t.after(() => {
    process.env = previous;
    server.close();
    server.closeAllConnections();
    assert.doesNotMatch(JSON.stringify([output, launches, errors]), /raw-secret|leaseToken|permissions/);
  });
  const invoke = args => runCli(args, async uri => {
    launches.push(decodeURIComponent(uri));
    if (state.noDesktop) throw Error("raw-secret");
  }, line => output.push(line), line => errors.push(line));
  return { state, invoke, calls, launches, output, errors };
}

test("binary whoami uses existing token and native endpoint, no scope flag", async t => {
  const ctx = await local(t);
  const { stdout } = await promisify(execFile)(process.execPath, ["dist/msp.js", "whoami"]);
  assert.deepEqual(JSON.parse(stdout), { userId: "u1", projectId: "p1" });
  assert.deepEqual(ctx.calls, [{ path: "/api/mcp", auth: "Bearer raw-secret",
    name: "metersphere.project.permissions.get", arguments: { projectId: "p1" } }]);
});

test("list only projects own references, empty queue and revocation are distinct", async t => {
  const ctx = await local(t);
  const list = ["task", "list"];
  assert.equal(await ctx.invoke(list), 0);
  assert.deepEqual(JSON.parse(ctx.output[0]).items, [{ id: "t1", status: "QUEUED" }]);
  ctx.state.items = [];
  assert.equal(await ctx.invoke(list), 0);
  assert.deepEqual(JSON.parse(ctx.output[1]).items, []);
  ctx.state.denied = true;
  assert.equal(await ctx.invoke(list), 1);
  assert.equal(JSON.parse(ctx.errors[0]).traceId, "tr_1");
  ctx.state.denied = false;
  ctx.state.rpcError = true;
  assert.equal(await ctx.invoke(run), 1);
  assert.equal(JSON.parse(ctx.errors[1]).code, "TOKEN_EXPIRED");
  assert.equal(ctx.launches.length, 0);
});

test("run requests user confirmation in Codex, no pre-claim or shell input", async t => {
  const ctx = await local(t);
  assert.equal(await ctx.invoke(run), 0);
  assert.deepEqual(ctx.calls[1].arguments, { projectId: "p1", taskId: "t1" });
  assert.match(ctx.launches[0], /^codex:\/\/new\?prompt=.*metersphere.task.claim.*projectId=p1.*taskId=t1/);
  ctx.state.noDesktop = true;
  assert.equal(await ctx.invoke(run), 1);
  assert.equal(JSON.parse(ctx.output[1]).launchRequested, false);
  assert.equal(JSON.parse(ctx.output[1]).prompt, JSON.parse(ctx.output[0]).prompt);
  assert.ok(ctx.calls.every(c => !c.name.endsWith(".claim")));
});

test("reject malformed CLI, missing configuration and stale or foreign task", async t => {
  const ctx = await local(t);
  for (const args of [[...run, "raw-secret"], ["task","run","t1&start","--agent","codex"],
    ["task","run","t1","--agent","raw-secret"]]) assert.equal(await ctx.invoke(args), 2);
  assert.equal(ctx.calls.length, 0);
  for (const patch of [{ id: "t2" }, { projectId: "p2" }, { createUser: "u2" }, { status: "DONE" }]) {
    ctx.state.items = [{ ...task, ...patch }];
    assert.equal(await ctx.invoke(run), 1);
  }
  delete process.env.MS_AGENT_TOKEN;
  assert.equal(await ctx.invoke(run), 1);
  assert.equal(JSON.parse(ctx.errors.at(-1)).code, "CONFIG_INVALID");
  assert.equal(ctx.launches.length, 0);
});

test("MCP forwards handoff and task state once without changing credentials", async () => {
  for (const [name, args] of [["metersphere.handoff.claim", { reference: "ref" }],
    ["metersphere.task.get", { taskId: "t1" }], ["metersphere.task.claim", { projectId: "p1", taskId: "t1" }]]) {
    const calls = [];
    await managedExecutionTools.find(tool => tool.name === name)
      .handler({ callNativeTool: (...a) => calls.push(a) }, args);
    assert.deepEqual(calls, [[name, args]]);
  }
});
