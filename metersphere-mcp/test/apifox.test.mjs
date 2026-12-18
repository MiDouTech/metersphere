import test from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { resolve } from "node:path";
import { runApifox, parseApifoxReport } from "../dist/engines/apifox.js";

const url = "http://127.0.0.1:8080/check";
const step = { name: "one", metaInfo: { type: "http" }, request: { method: "GET", url } };
const snapshot = (s = step) => Buffer.from(JSON.stringify({
  apifoxCli: "1.1", info: { name: "offline" }, item: [{ name: "scenario", item: [s] }],
}));
const approval = bytes => ({
  projectId: "p", environmentId: "e", scenarioId: "s", allowedUrls: [url],
  cliEntry: resolve("dist/msp.js"), privateWorkRoot: resolve("node_modules"),
  snapshotSha256: createHash("sha256").update(bytes).digest("hex"),
  timeoutMs: 30000, expiresAt: Date.now() + 60000,
});

test("reject scripts, templates, external targets, stale approvals and unreviewed CLI before launch", async () => {
  for (const item of [
    { ...step, event: [{ script: "raw-secret" }] },
    { ...step, request: { method: "POST", url } },
    { ...step, request: { method: "GET", url: url + "?key=raw-secret" } },
    { ...step, request: { method: "GET", url: "https://example.org/" } },
  ]) {
    const bytes = snapshot(item);
    await assert.rejects(runApifox(bytes, approval(bytes)), { message: "APIFOX_POLICY_REJECTED" });
  }
  const bytes = snapshot();
  for (const patch of [{ snapshotSha256: "" }, { expiresAt: 0 }, { timeoutMs: 0 }, { projectId: "" }]) {
    await assert.rejects(runApifox(bytes, { ...approval(bytes), ...patch }), { message: "APIFOX_POLICY_REJECTED" });
  }
  await assert.rejects(runApifox(bytes, approval(bytes)), { message: "APIFOX_CLI_UNAVAILABLE" });
});

test("verbose reporter separates HTTP, assertion failure, business code and missing evidence", () => {
  const by = value => Buffer.from(JSON.stringify(value));
  const result = {
    stats: { steps: { total: 1, failed: 1 }, assertions: { total: 2, failed: 1 },
      requests: { total: 1, failed: 0, pending: 0 } },
    executions: [{ response: { id: "response", code: 200 } }],
    failures: [{ error: "raw-secret" }], error: null,
  };
  const raw = { result, responseDetails: [{ id: "response", body: '{"code":400,"private":"raw-secret"}' }] };
  const summary = parseApifoxReport(by(raw), 0);
  assert.deepEqual(summary.steps, [{ httpStatus: 200, businessCode: "MISMATCH" }]);
  assert.equal(summary.stats.assertions.failed, 1);
  assert.equal(summary.failureCount, 1);
  assert.equal(summary.engineError, false);
  assert.doesNotMatch(JSON.stringify(summary), /raw-secret/);
  assert.equal(parseApifoxReport(by(raw), 400).steps[0].businessCode, "MATCH");
  assert.throws(() => parseApifoxReport(by({ ...raw, result:{ ...result,
    executions:[...result.executions,...result.executions] } }),400), { message:"APIFOX_REPORT_INVALID" });
  raw.responseDetails = [];
  assert.equal(parseApifoxReport(by(raw), 0).steps[0].businessCode, "UNKNOWN");
  result.executions = [];
  assert.equal(parseApifoxReport(by(raw)).incomplete, true);
  result.stats.assertions.failed = 3;
  for (const bytes of [by(raw), Buffer.from("raw-secret"), by({ result: {} })]) {
    assert.throws(() => parseApifoxReport(bytes), { message: "APIFOX_REPORT_INVALID" });
  }
});

import { runCli } from "../dist/cli.js";
import { createServer } from "node:http";
import { mkdtemp, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";

test("offline CLI requires explicit confirmation before reading any files", async () => {
  const reject = () => assert.fail("unexpected launch");
  assert.equal(await runCli(["apifox", "run", "1".repeat(64)], reject, reject, () => {}), 2);
  assert.equal(await runCli(["apifox", "run", "bad", "--confirm"], reject, reject, () => {}), 2);
});

test("a failed executor is recorded, remains locked and can be checked without an executable", async t => {
  const root = await mkdtemp(resolve("node_modules", "apifox-failure-"));
  const previous = process.env;
  t.after(async () => { process.env = previous; await rm(root, { recursive: true, force: true }); });
  const bytes = snapshot();
  const { cliEntry, privateWorkRoot, ...fields } = approval(bytes);
  const raw = Buffer.from(JSON.stringify({ ...fields, expectedBusinessCode:0, expiresAt:Date.now()+60000 }));
  const hash = createHash("sha256").update(raw).digest("hex");
  await writeFile(join(root, "snapshot.json"), bytes);
  await writeFile(join(root, "approval.json"), raw);
  process.env = { ...previous, MS_APIFOX_CLI_ENTRY:cliEntry, MS_PROJECT_ID:"p", MS_APIFOX_WORK_ROOT:root };
  const errors = [];
  const invoke = (...args) => runCli(["apifox",...args], undefined, () => assert.fail(), line => errors.push(line.startsWith("{") ? JSON.parse(line) : {}));
  assert.equal(await invoke("run", hash, "--confirm"),1);
  assert.equal(errors.at(-1).code,"APIFOX_CLI_UNAVAILABLE");
  assert.equal(await invoke("run", hash, "--confirm"),1);
  assert.equal(errors.at(-1).code,"APIFOX_APPROVAL_LOCKED");
  delete process.env.MS_APIFOX_CLI_ENTRY;
  const states = [];
  assert.equal(await runCli(["apifox","status",hash],undefined,s=>states.push(JSON.parse(s)),assert.fail),1);
  assert.equal(states[0].status,"UNCONFIRMED");
  assert.equal(states[0].code,"APIFOX_CLI_UNAVAILABLE");
  assert.equal(await invoke("result",hash),1);
  assert.equal(errors.at(-1).code,"APIFOX_CLI_UNAVAILABLE");
  const receipt = join(root,hash+".receipt.json");
  assert.doesNotMatch(await readFile(receipt,"utf8"),/127\.0\.0\.1|check|allowedUrls|expectedBusinessCode/);
  await rm(receipt);
  assert.equal(await invoke("result",hash),1);
  assert.equal(errors.at(-1).code,"APIFOX_RECEIPT_UNCONFIRMED");
  assert.equal(await invoke("status","../private"),2);
  assert.equal(await invoke("result",hash,"--confirm"),2);
});

if (process.env.MS_APIFOX_CLI_ENTRY) {
  test("pinned CLI uses loopback only, classifies errors, cleans up and prevents replay", async t => {
    const root = await mkdtemp(resolve("node_modules", "apifox-test-"));
    let requests = 0;
    const server = createServer((req, res) => {
      requests++;
      res.end('{"code":401,"private":"raw-secret"}');
    });
    const previous = process.env;
    t.after(async () => {
      process.env = previous;
      server.close();
      server.closeAllConnections();
      await rm(root, { recursive: true, force: true });
    });
    await new Promise(ok => server.listen(0, "127.0.0.1", ok));
    const target = "http://127.0.0.1:" + server.address().port + "/check";
    const bytes = snapshot({ ...step, request: { method: "GET", url: target } });
    const { cliEntry, privateWorkRoot, ...fields } = approval(bytes);
    const manifest = Buffer.from(JSON.stringify({ ...fields, allowedUrls: [target],
      timeoutMs: 90000, expiresAt: Date.now() + 120000, expectedBusinessCode: 0 }));
    const hash = createHash("sha256").update(manifest).digest("hex");
    process.env = { ...previous, MS_PROJECT_ID: "p", MS_APIFOX_WORK_ROOT: root };
    await writeFile(join(root, "snapshot.json"), bytes);
    await writeFile(join(root, "approval.json"), manifest);
    const invoke = (h = hash) => runCli(["apifox", "run", h, "--confirm"], undefined,
      line => output.push(JSON.parse(line)), line => errors.push(JSON.parse(line)));
    const output = [], errors = [];
    assert.equal(await invoke("0".repeat(64)), 1);
    assert.equal(requests, 0);
    assert.equal(await invoke(), 3);
    assert.equal(output[0].steps[0].httpStatus, 200);
    assert.equal(output[0].steps[0].businessCode, "MISMATCH");
    assert.equal(output[0].stats.assertions.total, 0);
    assert.equal(await invoke(), 1);
    assert.equal(errors.at(-1).code, "APIFOX_APPROVAL_LOCKED");
    assert.equal(requests, 1);
    assert.doesNotMatch(JSON.stringify({ output, errors }), /raw-secret|127\.0\.0\.1/);
    const receipt = join(root,hash+".receipt.json");
    assert.deepEqual((await readdir(root)).sort(), [hash + ".started",hash+".receipt.json","approval.json","snapshot.json"].sort());
    delete process.env.MS_APIFOX_CLI_ENTRY;
    await rm(join(root,"approval.json"));
    await rm(join(root,"snapshot.json"));
    const lookup = (action) => runCli(["apifox",action,hash],undefined,
      line => output.push(JSON.parse(line)),line => errors.push(JSON.parse(line)));
    assert.equal(await lookup("status"),3);
    assert.equal(output.at(-1).status,"COMPLETED");
    assert.equal(output.at(-1).checkExitCode,3);
    assert.equal(await lookup("result"),3);
    assert.deepEqual(output.at(-1),output[0]);
    process.env.MS_PROJECT_ID = "other";
    assert.equal(await lookup("result"),1);
    assert.equal(errors.at(-1).code,"APIFOX_INTENT_UNAVAILABLE");
    process.env.MS_PROJECT_ID = "p";
    const original = await readFile(receipt,"utf8");
    assert.doesNotMatch(original,/raw-secret|127\.0\.0\.1|allowedUrls|expectedBusinessCode/);
    await writeFile(receipt,original.replace("MISMATCH","MATCH"));
    assert.equal(await lookup("result"),1);
    assert.equal(errors.at(-1).code,"APIFOX_RECEIPT_INVALID");
    const changed = JSON.parse(original);
    changed.body.result.summary.steps[0].body = "raw-secret";
    changed.sha256 = createHash("sha256").update(JSON.stringify(changed.body)).digest("hex");
    await writeFile(receipt,JSON.stringify(changed));
    assert.equal(await lookup("result"),1);
    assert.equal(output.length,3);
    assert.doesNotMatch(JSON.stringify({output,errors}),/raw-secret|127\.0\.0\.1/);
    assert.equal(requests,1);
  });
}
