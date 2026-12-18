import test from "node:test";
import assert from "node:assert/strict";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { resolve, join } from "node:path";
import { runCli } from "../dist/cli.js";

async function fixture(t) {
  const root = await mkdtemp(resolve("node_modules", "jmx-test-"));
  t.after(() => rm(root, { recursive: true, force: true }));
  const file = join(root, "sensitive-file.jmx");
  await writeFile(join(root, "present.csv"), "private-value");
  return async xml => {
    await writeFile(file, xml);
    const lines = [];
    const collect = s => lines.push(s);
    const exit = await runCli(["jmeter", "inspect", file], () => assert.fail(), collect, collect);
    assert.equal(lines.length, 1);
    assert.doesNotMatch(lines[0], /sensitive-file|private-value|\.csv|\.jmx|example\.org|https?:\/\//);
    return { exit, result: JSON.parse(lines[0]) };
  };
}

const plan = body => '<jmeterTestPlan><hashTree><TestPlan/><hashTree>' + body +
  '</hashTree></hashTree></jmeterTestPlan>';
const group = '<ThreadGroup><stringProp name="ThreadGroup.num_threads">${__P(n,1)}</stringProp>' +
  '<stringProp name="ThreadGroup.ramp_time">${__P(ramp)}</stringProp>' +
  '<elementProp name="ThreadGroup.main_controller"><stringProp name="LoopController.loops">' +
  '${__P(loops,2)}</stringProp></elementProp></ThreadGroup>';

test("static load coverage, fixed target, scripts, credential and dependencies are redacted", async t => {
  const inspect = await fixture(t);
  const dep = name => '<CSVDataSet><stringProp name="filename">' + name + '</stringProp></CSVDataSet>';
  const { exit, result } = await inspect(plan(group +
    '<ThreadGroup><intProp name="ThreadGroup.num_threads">2</intProp></ThreadGroup>' +
    '<HTTPSamplerProxy><stringProp name="HTTPSampler.domain">example.org</stringProp></HTTPSamplerProxy>' +
    '<JSR223Assertion><stringProp name="script"><![CDATA[private-value]]></stringProp></JSR223Assertion>' +
    '<elementProp><stringProp name="Header.name">Authorization</stringProp>' +
    '<stringProp name="Header.value">private-value</stringProp></elementProp>' +
    dep("present.csv") + dep("missing.csv") + dep("../other.csv") + dep("\\\\example.org\\share.csv")));
  assert.equal(exit, 3);
  assert.equal(result.threadGroups, 2);
  assert.equal(result.coverage.threads.property, 1);
  assert.equal(result.coverage.threads.literal, 1);
  assert.equal(result.scriptComponents, 1);
  assert.equal(result.embeddedScripts, 1);
  assert.equal(result.sensitiveLiterals, 1);
  assert.deepEqual(result.dependencies, { present: 1, missing: 1, unverified: 2 });
  assert.ok(result.blockers.includes("FIXED_TARGET"));
  assert.ok(result.blockers.includes("FIXED_LOAD"));
});

test("XML DTDs and malformed input fail without echoing content", async t => {
  const inspect = await fixture(t);
  for (const xml of ['<!DOCTYPE x SYSTEM "https://example.org/private-value">' + plan(group),
    "<jmeterTestPlan><private-value>", "<foo/>"]) {
    const { exit, result } = await inspect(xml);
    assert.equal(exit, 1);
    assert.equal(result.code, "JMX_INSPECTION_FAILED");
  }
});

test("static inspection never grants execution and never resolves variables", async t => {
  const inspect = await fixture(t);
  const safe = await inspect(plan(group + '<HTTPSamplerProxy><stringProp name="HTTPSampler.domain">' +
    '${__P(host)}</stringProp></HTTPSamplerProxy>'));
  assert.equal(safe.exit, 0);
  assert.equal(safe.result.mode, "STATIC_ONLY");
  const dynamic = await inspect(plan(group + '<HTTPSamplerProxy><stringProp name="HTTPSampler.domain">' +
    '${host}</stringProp></HTTPSamplerProxy>'));
  assert.equal(dynamic.exit, 3);
  assert.equal(dynamic.result.coverage.target.variable, 1);
});
