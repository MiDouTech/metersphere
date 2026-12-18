import test from "node:test";
import assert from "node:assert/strict";
import { mkdtemp, writeFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { compareBenchmark } from "../dist/benchmark.js";
import { runCli } from "../dist/cli.js";

const fixture = (id="pair", kind="REGRESSION") => {
  const run = (reading) => ({
    scope: {requirements:"a".repeat(64),environment:"b".repeat(64),cases:"c".repeat(64),knownDefects:"d".repeat(64),verification:"e".repeat(64)},
    minutes:{reading,design:0,preparation:0,intervention:0,review:0,diagnosis:0,reporting:0,maintenance:0},
    wallMinutes:reading+20, executorMinutes:12,modelCost:8,dataCost:2,takeovers:0,
    total:43, skipped:0, blocked:0, undecided:0, rules:5,covered:5,known:2,detected:2,falsePositives:0,escaped:0,evidenced:43
  });
  return {id,kind,baseline:run(100),candidate:run(1)};
};
const report = (...pairs) => compareBenchmark({currency:"CNY",pairs}).groups;
test("paired execution metrics keep incomplete and regressing samples visible",()=>{
  const paired=fixture();
  const data={pageReads:5,repeatedReads:3,dataNeeds:2,dataPrepared:1,checkedActions:4,deviations:1};
  paired.baseline.execution=data;
  assert.equal(report(paired)[0].factor,null);
  paired.candidate.execution={...data,repeatedReads:1,dataPrepared:2,deviations:0};
  const [value]=report(paired);
  assert.equal(value.baseline.execution.repeatedReadRate,0.6);
  assert.equal(value.candidate.execution.preparationRate,1);
  assert.equal(value.candidate.execution.deviationRate,0);
  paired.candidate.execution.deviations=2;
  assert.equal(report(paired)[0].observed100x,null);
  paired.candidate.execution.checkedActions=5;
  assert.ok(report(paired)[0].blocked[0].reasons.includes("EXECUTION_SCOPE_MISMATCH"));
  paired.candidate.execution.repeatedReads=6;
  assert.throws(()=>report(paired));
});

test("benchmark separates onboarding and devices, charges maintenance and reports tail latency",()=>{
  const a=fixture("a"), b=fixture("b");
  b.candidate.minutes.maintenance=2;
  const [r,o,d]=report(a,b,fixture("c","ONBOARDING"),fixture("d","DEVICE"));
  assert.equal(r.samples,2);
  assert.equal(r.factor,50);
  assert.equal(r.observed100x,false);
  assert.equal(r.candidate.laborMinutes.median,2);
  assert.equal(r.candidate.laborMinutes.p95,3);
  assert.equal(r.candidate.executorMinutes,24);
  assert.equal(o.observed100x,true);
  assert.equal(d.samples,1);
});
test("benchmark keeps blocked, skipped, reduced quality and incomparable pairs in the group",()=>{
  for (const mod of [{blocked:1},{skipped:1},{undecided:1},{covered:2},{detected:1},{falsePositives:1},
    {escaped:1},{escaped:null},{evidenced:41},{total:44}]){
    const pair=fixture("b");
    Object.assign(pair.candidate,mod);
    const [r]=report(fixture(),pair);
    assert.equal(r.samples,2);
    assert.equal(r.factor,null);
    assert.equal(r.observed100x,null);
    assert.equal(r.blocked[0].row,2);
  }
  const p=fixture();
  p.candidate.scope.verification="0".repeat(64);
  assert.deepEqual(report(p)[0].blocked[0].reasons,["SCOPE_MISMATCH"]);
});
test("benchmark rejects duplicate samples, hidden handoffs and invalid minutes",()=>{
  assert.throws(()=>report(fixture(),fixture()));
  const p=fixture();
  p.candidate.minutes.reading=0;
  assert.equal(report(p)[0].factor,null);
  p.candidate.takeovers=1;
  assert.throws(()=>report(p));
  p.candidate.minutes.intervention=0.1;
  assert.equal(report(p)[0].factor,1000);
  p.candidate.minutes.design=1e-40;
  assert.throws(()=>report(p));
});
test("CLI compares local data without credentials and redacts invalid paths and values",async t=>{
  const dir=await mkdtemp(join(tmpdir(),"msp-compare-"));
  t.after(()=>rm(dir,{recursive:true,force:true}));
  const file=join(dir,"private.json");
  const lines=[];
  const run=()=>runCli(["benchmark","compare",file],undefined,s=>lines.push(s),s=>lines.push(s));
  assert.equal(await run(),1);
  await writeFile(file,JSON.stringify({currency:"CNY",pairs:[fixture("private")]}));
  assert.equal(await run(),0);
  assert.equal(JSON.parse(lines[1]).groups[0].factor,100);
  await writeFile(file,"private");
  assert.equal(await run(),1);
  assert.doesNotMatch(lines.join(""),/private/);
});
