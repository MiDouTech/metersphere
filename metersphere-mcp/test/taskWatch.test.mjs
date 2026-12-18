import test from "node:test";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { runCli } from "../dist/cli.js";

const status = ["task", "status", "t1"];
const watch = ["task", "watch", "t1"];
const actor = { userId: "u1", projectId: "p1" };
const task = {
  id: "t1", status: "RUNNING", createUser: "u1", projectId: "p1", taskOrigin: "PERSONAL_MCP",
  executorChannel: "EXTERNAL_MCP_AGENT", totalCount: 4, successCount: 1, failedCount: 0,
  prompt: "private-text", credentialReferenceId: "private-text", leaseToken: "private-text",
  cases: [{ name: "private-text" }], traceId: "private-text", verdictReason: "private-text",
};
const identity = "metersphere.project.permissions.get";
const get = "metersphere.task.get";

async function harness(t) {
  const calls = [], output = [], errors = [];
  const state = { identify: () => actor, read: () => task };
  const server = createServer(async (req, res) => {
    let payload = "";
    for await (const part of req) payload += part;
    const { params, id } = JSON.parse(payload);
    calls.push(params);
    const value = params.name === identity ? state.identify() : state.read();
    if (!value) return;
    if (value.http) {
      res.writeHead(value.http);
      return res.end(JSON.stringify({ message: "private-text", traceId: "private-text", code: "RAW_SECRET" }));
    }
    const content = [{ type: "text", text: JSON.stringify(value) }];
    res.end(JSON.stringify({ id, jsonrpc: "2.0", result: { content } }));
  });
  await new Promise(done => server.listen(0, "127.0.0.1", done));
  const previous = process.env;
  process.env = { ...previous, MS_AGENT_TOKEN: "private-text", MS_PROJECT_ID: "p1",
    MS_BASE_URL: "http://127.0.0.1:" + server.address().port };
  const originalHandlers = process.listeners("SIGINT");
  const invoke = args => runCli(args, () => assert.fail(), line => output.push(line), line => errors.push(line));
  t.after(() => {
    process.env = previous;
    server.close();
    server.closeAllConnections();
    assert.deepEqual(process.listeners("SIGINT"), originalHandlers);
    for (const {name, arguments: args} of calls) {
      assert.ok([identity, get].includes(name));
      assert.deepEqual(args, name === identity ? { projectId: "p1" } : { taskId: "t1" });
    }
    assert.doesNotMatch(JSON.stringify([output, errors]), /private-text|RAW_SECRET|leaseToken|prompt|cases|credentialReferenceId|verdictReason/);
  });
  return { state, calls, invoke, output, errors, originalHandlers };
}

test("status emits only authorized task counts and keeps outcome separate from terminal state", async t => {
  const { state, invoke, output } = await harness(t);
  assert.equal(await invoke(status), 0);
  assert.deepEqual(JSON.parse(output.shift()), {
    taskId: "t1", status: "RUNNING", totalCount: 4, successCount: 1, failedCount: 0, terminal: false,
  });
  for (const end of ["SUCCESS", "PARTIAL_SUCCESS", "CANCELED", "EXPIRED", "FAILED"]) {
    state.read = () => ({ ...task, status: end, verdict: "PRODUCT_FAILED" });
    assert.equal(await invoke(watch), 0);
    const result = JSON.parse(output.shift());
    assert.deepEqual([result.status, result.terminal, result.verdict], [end, true, "PRODUCT_FAILED"]);
  }
});

test("watch refreshes actor, ignores identical progress and exits on authoritative terminal state", async t => {
  const { state, invoke, calls, output } = await harness(t);
  const times = [];
  state.read = () => {
    times.push(performance.now());
    return times.length < 3 ? task : { ...task, status: "SUCCESS", successCount: 4 };
  };
  assert.equal(await invoke(watch), 0);
  assert.deepEqual(calls.map(c => c.name), [identity, get, identity, get, identity, get]);
  assert.ok(times[1] - times[0] >= 950 && times[2] - times[1] >= 1900);
  assert.deepEqual(output.map(line => JSON.parse(line).successCount), [1, 4]);
});

test("changed actor stops before another task query, including after a transient read failure", async t => {
  const { state, invoke, output, calls, errors } = await harness(t);
  let first = true;
  state.identify = () => calls.length === 1 ? actor : { ...actor, userId: "u2" };
  state.read = () => {
    assert.equal(first, true);
    first = false;
    return { http: 503 };
  };
  assert.equal(await invoke(watch), 1);
  assert.deepEqual(calls.map(c => c.name), [identity, get, identity]);
  assert.deepEqual(errors.map(line => JSON.parse(line).code), ["QUERY_BACKOFF", "IDENTITY_CHANGED"]);
  assert.equal(output.length, 0);
});

test("revocation, wrong owner, task mismatch, unexpected channel and malformed fields never leak", async t => {
  const { state, invoke, output, calls } = await harness(t);
  for (const patch of [{ http: 403 }, { id: "other" }, { createUser: "other" }, { projectId: "other" },
    { taskOrigin: "WEB" }, { executorChannel: "RUNNER" }, { status: "RAW_SECRET" }, { verdict: "RAW_SECRET" },
    { successCount: -1 }]) {
    const before = calls.length;
    state.read = () => ({ ...task, ...patch });
    assert.equal(await invoke(watch), 1);
    assert.equal(calls.length - before, 2);
  }
  assert.equal(output.length, 0);
});

test("invalid inputs do not send credentials and waiting is bounded even during a stalled HTTP response", async t => {
  const { state, invoke, output, errors, calls } = await harness(t);
  for (const args of [[...watch, "--timeout-ms", "0"], [...watch, "--timeout-ms", "900001"],
    [...status, "--confirm"], ["task", "watch", "../other"]]) assert.equal(await invoke(args), 2);
  assert.equal(calls.length, 0);
  state.read = () => null;
  const start = performance.now();
  assert.equal(await invoke([...watch, "--timeout-ms", "300"]), 124);
  assert.ok(performance.now() - start < 2500);
  assert.equal(JSON.parse(errors.at(-1)).code, "QUERY_TIMEOUT");
  assert.equal(output.length, 0);
});

test("SIGINT cancels in-flight query and removes the listener without changing the task", async t => {
  const { state, invoke, output, calls, errors, originalHandlers } = await harness(t);
  state.read = () => {
    const interrupt = process.listeners("SIGINT").find(fn => !originalHandlers.includes(fn));
    interrupt();
    return null;
  };
  assert.equal(await invoke(watch), 130);
  assert.equal(JSON.parse(errors[0]).code, "QUERY_INTERRUPTED");
  assert.equal(output.length, 0);
  assert.deepEqual(calls.map(c => c.name), [identity, get]);
});
