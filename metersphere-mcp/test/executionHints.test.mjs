import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { executionPackageTools } from "../dist/tools/executionPackages.js";
import { executionFlowTools } from "../dist/tools/executionFlow.js";

const contract = executionPackageTools.find(t => t.name.endsWith(".contract_v2"));
const append = executionFlowTools.find(t => t.name.endsWith(".activity_append"));
const response = result => ({ content: [{ type: "text", text: JSON.stringify(result) }], structuredContent: { result } });
const hint = reply => reply.content[1] && JSON.parse(reply.content[1].text).localExecutionHint;
const source = { contentHash: "a".repeat(64), supported: true, case: {
  prerequisite: "private fixture", steps: [{ desc: "select", expected: " yes " }, { id: "k", desc: "verify", expected: "no" }]
} };

test("contract handler preserves original result and computes original positions and exact expectation hashes", async () => {
  const reply = response(source);
  const args = { projectId: "p", caseId: "c" };
  const actual = await contract.handler({ callNativeTool: async (name, data) => {
    assert.equal(name, contract.name);
    assert.equal(data, args);
    return reply;
  } }, args);
  assert.equal(actual.content[0], reply.content[0]);
  assert.equal(actual.structuredContent, reply.structuredContent);
  const advice = hint(actual);
  assert.equal(advice.preparation, "VERIFY_CASE_PREREQUISITE");
  assert.equal(advice.next, "VERIFY_DATA_BEFORE_ACTION");
  assert.deepEqual(advice.steps.map(s => s.stepKey), ["position:1", "k"]);
  assert.equal(advice.steps[0].expectedHash, createHash("sha256").update(" yes ").digest("hex"));
  assert.ok(!actual.content[1].text.includes("private fixture"));
});

test("absent expected or duplicate identity requires clarification, failures remain untouched", async () => {
  const broken = response({...source, case: {...source.case, contentError: "READ_ERROR"}});
  assert.deepEqual(hint(await contract.handler({ callNativeTool:async () => broken },{})),{next:"RESOLVE_CASE_READ_ERROR"});
  for (const steps of [[{desc:"x"}], [source.case.steps[1], source.case.steps[1]]]) {
    const advice = hint(await contract.handler({callNativeTool: async () => response({...source, case: {steps}})}, {}));
    assert.equal(advice.next, "CLARIFY_CASE");
    assert.equal(advice.preparation, "NO_DECLARED_PREREQUISITE");
  }
  for (const reply of [{...response(source), isError: true}, {content:[{type:"text",text:"invalid"}]}]) {
    assert.equal(await contract.handler({callNativeTool: async () => reply}, {}), reply);
  }
});

const read = sequence => ({sequence, itemKey:"c",stepKey:"s",kind:"OBSERVE",progressKind:"NONE",
  purpose:"check",operationFingerprint:"op",informationFingerprint:"info"});
const client = () => ({callNativeTool:async (name, args) => {
  assert.equal(name, append.name);
  return response({acceptedSequences:args.events.map(e=>e.sequence),throughSequence:args.events.at(-1).sequence});
}});
const record = async (c, events, sessionId="s") => hint(await append.handler(c, {projectId:"p",sessionId,events}));
test("consecutive unchanged observations across submissions or inside one batch produce a bounded hint", async () => {
  const c = client();
  assert.equal(await record(c,[read(1)]),undefined);
  assert.deepEqual(await record(c,[read(2)]),{next:"CHECK_EXISTING_OBSERVATION_BEFORE_REREAD",sequence:2,unchangedReads:2,firstSequence:1,previousSequence:1,eventIndexInBatch:0,inspect:"CURRENT_STEP_TARGET",revalidateLiveBusinessValues:true});
  assert.equal((await record(client(),[read(1),read(2)])).sequence,2);
});
test("progress, gaps, changed scope or missing fingerprint invalidate reuse", async () => {
  for(const change of [{sequence:3},{stepKey:"other"},{kind:"ACT"},{progressKind:"NEW_INFORMATION"},
      {informationFingerprint:undefined},{operationFingerprint:"new"},{informationFingerprint:"new"}]) {
    assert.equal(await record(client(),[read(1),{...read(2),...change}]),undefined);
  }
  const c = client();
  await record(c,[read(1)]);
  assert.equal(await record(c,[read(2)],"other"),undefined);
  assert.equal(await record(client(),[read(3)],"other"),undefined);
});
test("ignored events, replayed sequences and non-latest receipts do not trigger hints", async () => {
  for (const receipt of [{acceptedSequences:[],duplicateSequences:[1,2],throughSequence:2},
    {acceptedSequences:[1,2],throughSequence:3},{acceptedSequences:[1,2],throughSequence:2,observationSkipped:true}])
    assert.equal(await record({callNativeTool:async()=>response(receipt)},[read(1),read(2)]),undefined);
});
test("third unchanged read escalates to targeted inspection, new information resets", async () => {
  const c=client();
  await record(c,[read(1),read(2)]);
  assert.deepEqual(await record(c,[read(3)]),{
    next:"RECHECK_STEP_AND_INSPECT_CHANGED_REGION_ONLY",sequence:3,unchangedReads:3,firstSequence:1,previousSequence:2,eventIndexInBatch:0,inspect:"CURRENT_STEP_TARGET",revalidateLiveBusinessValues:true});
  assert.equal(await record(c,[{...read(4),informationFingerprint:"updated"}]),undefined);
});

test("interleaved project/session streams remain isolated; late replies cannot replace the current step", async () => {
  const c = client();
  await record(c, [read(1)]);
  await record(c, [read(1)], "other");
  await append.handler(c, {projectId:"p2",sessionId:"s",events:[read(1)]});
  assert.equal((await record(c, [read(2)])).previousSequence, 1);
  assert.equal((await record(c, [read(2)],"other")).firstSequence, 1);
  assert.equal(await record(c, [read(1),read(2)]), undefined);
  assert.equal((await record(c, [read(3)])).unchangedReads, 3);
  assert.equal(await record(c, [{...read(4),itemKey:"different"}]), undefined);
});
test("delayed flush, missing step, malformed receipt and duplicate batches never imply live data",async()=>{
  for (const difference of [30001,-1]) {
    assert.equal(await record(client(),[{...read(1),observedAt:1000},{...read(2),observedAt:1000+difference}]),undefined);
  }
  for(const change of [{stepKey:undefined},{observedAt:"invalid"},{sequence:0}]) {
    assert.equal(await record(client(),[{...read(1),...change},{...read(2),...change}]),undefined);
  }
  for(const duplicateSequences of [[1],[]]){
    const c={callNativeTool:async()=>response({acceptedSequences:duplicateSequences.length?[1,2]:[2,1],duplicateSequences,throughSequence:2})};
    assert.equal(await record(c,[read(1),read(2)]),undefined);
  }
});
test("targeted review points to the current batch without serializing private observation content",async()=>{
  const events=[1,2].map(sequence=>({...read(sequence),clientEventId:"evt-"+sequence,observedAt:1000+sequence,
    stepKey:"private-step",purpose:"private-purpose",resultRefs:["private-ref"],informationFingerprint:"private-info"}));
  const advice=await record(client(),events);
  assert.equal(advice.eventIndexInBatch,1);
  assert.equal(advice.revalidateLiveBusinessValues,true);
  assert.ok(!JSON.stringify(advice).includes("private"));
});
test("stream cap and transport errors discard only affected observation chains",async()=>{
  const c=client();
  for(let i=0;i<65;i++)await record(c,[read(1)],"stream"+i);
  assert.equal(await record(c,[read(2)],"stream0"),undefined);
  const send=c.callNativeTool;
  c.callNativeTool=async()=>{throw new Error("network")};
  await assert.rejects(record(c,[read(2)],"stream63"),/network/);
  c.callNativeTool=send;
  assert.equal(await record(c,[read(2)],"stream63"),undefined);
  assert.equal((await record(c,[read(2)],"stream64")).sequence,2);
});
