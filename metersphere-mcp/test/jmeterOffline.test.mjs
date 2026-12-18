import test from "node:test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { join, resolve } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { runCli } from "../dist/cli.js";

async function invoke(...args) {
  const lines = [];
  const collect = line => lines.push(line);
  const code = await runCli(["jmeter", ...args], () => assert.fail(), collect, collect);
  assert.equal(lines.length, 1);
  assert.doesNotMatch(lines[0], /raw-secret|offline-test-|java\.exe|\.jmx|Error:/i);
  return { code, state: code === 2 ? undefined : JSON.parse(lines[0]) };
}

async function workspace(t) {
  const root = await mkdtemp(resolve("node_modules", "offline-test-"));
  const old = process.env.MS_JMETER_WORK_ROOT;
  process.env.MS_JMETER_WORK_ROOT = root;
  t.after(async () => {
    if (old === undefined) delete process.env.MS_JMETER_WORK_ROOT;
    else process.env.MS_JMETER_WORK_ROOT = old;
    await rm(root, { recursive: true, force: true });
  });
  return root;
}

test("only confirmed offline UUID and bounded time accepted, no arbitrary target, plan or load", async () => {
  const id = randomUUID();
  for (const args of [[id], ["raw-secret", "--confirm"], [id, "--confirm", "--threads", "2"],
    [id, "--confirm", "--timeout-ms", "0"], [id, "--confirm", "--timeout-ms", "30001"],
    [id, "--confirm", "--jmx", "raw-secret"], [id, "--confirm", "--target", "raw-secret"]]) {
    assert.equal((await invoke("offline", ...args)).code, 2);
  }
});

test("no receipt or invalid data never exposes contents or returns a successful result", async t => {
  await workspace(t);
  const id = randomUUID();
  assert.equal((await invoke("result", id)).code, 1);
  assert.equal((await invoke("status", id)).code, 1);
  assert.equal((await invoke("stop", "../raw-secret")).code, 2);
});

if (process.env.MS_JMETER_HOME && process.env.JAVA_HOME) {
  test("real local JMeter stops on timeout and refuses replay, simultaneous runs and incomplete results", async t => {
    await workspace(t);
    const id = randomUUID();
    const expired = await invoke("offline", id, "--confirm", "--timeout-ms", "50");
    assert.equal(expired.code, 3);
    assert.equal(expired.state.reason, "TIMEOUT");
    assert.equal(expired.state.status, "STOPPED");
    assert.equal(expired.state.exitConfirmed, true);
    assert.equal((await invoke("result", id)).state.code, "RESULT_UNAVAILABLE");
    assert.equal((await invoke("evidence", id)).state.code, "RESULT_UNAVAILABLE");
    assert.equal((await invoke("offline", id, "--confirm")).state.code, "RUN_ID_LOCKED");
    const next = randomUUID();
    const running = invoke("offline", next, "--confirm");
    try {
      for (let i = 0; i < 100; i++) {
        if ((await invoke("status", next)).state.status === "RUNNING") break;
        await delay(25);
      }
      assert.equal((await invoke("offline", randomUUID(), "--confirm")).state.code, "WORKSPACE_LOCKED");
      const stopped = await invoke("stop", next);
      assert.equal(stopped.state.status, "STOPPED", stopped.state.code);
      assert.equal(stopped.state.reason, "USER_STOP");
      assert.equal(stopped.state.exitConfirmed, true);
      assert.equal((await invoke("status", next)).state.status, "STOPPED");
    } finally {
      await running;
    }
  });

  test("fixed local SleepTest produces ten JTL samples and detects changes on result readback", async t => {
    const root = await workspace(t);
    const id = randomUUID();
    const done = await invoke("offline", id, "--confirm");
    assert.equal(done.state.status, "COMPLETED");
    assert.equal(done.code, 0);
    const { state } = await invoke("result", id);
    assert.equal(state.report.count, 10);
    assert.equal(state.report.failed, 0);
    assert.equal(state.businessVerdict, "UNASSESSED");
    assert.equal(state.exitConfirmed, true);
    const path = join(root, state.jtl);
    const csv = await readFile(path, "utf8");
    assert.match(csv, /^timeStamp,elapsed,.*success/);
    const output = [];
    assert.equal(await runCli(["jmeter","evidence",id],undefined,line=>output.push(line),assert.fail),0);
    const [header, ...samples] = output[0].split("\n");
    assert.equal(header,"timeStamp,elapsed,success");
    assert.equal(samples.length,10);
    for (const sample of samples) assert.match(sample,/^\d{13},\d{1,5},true$/);
    assert.equal((await invoke("evidence", id,"--confirm")).code,2);
    await writeFile(path, csv.replace("Local sleep", "raw-secret"));
    assert.equal((await invoke("result", id)).state.code, "RESULT_CHANGED");
    assert.equal((await invoke("evidence", id)).state.code, "RESULT_CHANGED");
  });
}
