import test from 'node:test';
import assert from 'node:assert/strict';
import { executionFlowTools } from '../dist/tools/executionFlow.js';
const append = executionFlowTools.find(t => t.name.endsWith('.activity_append'));
const entryHash = 'a'.repeat(64), targetHash = 'b'.repeat(64);
const event = (sequence, patch = {}) => ({
  clientEventId:'evt'+sequence, sequence, observedAt:1000+sequence, itemKey:'x', stepKey:'s'+sequence,
  kind:sequence===1?'NAVIGATE':'OBSERVE', progressKind:'NEW_INFORMATION', operationFingerprint:'op',
  informationFingerprint:'layout', purpose:'check', resultRefs:['ref'+sequence],
  pageCheck:{entryHash,targetHash,observedHash:targetHash}, ...patch,
});
const client = () => ({callNativeTool: async (_, {events}) => {
  for (const row of events) assert.ok(!('pageCheck' in row));
  return {content:[{type:'text',text:JSON.stringify({acceptedSequences:events.map(e=>e.sequence),
    throughSequence:events.at(-1).sequence,duplicateSequences:[]})}]};
}});
async function send(c, events, sessionId='s') {
  const reply = await append.handler(c, {projectId:'p',sessionId,requestId:'test'+events[0].sequence,events});
  return reply.content[1] && JSON.parse(reply.content[1].text).localExecutionHint;
}
test('same entry across steps points to navigation only and strips host metadata',async()=>{
  const c=client();
  await send(c,[event(1)]);
  const hint=await send(c,[event(2)]);
  assert.deepEqual(hint,{next:'REVIEW_PRIOR_NAVIGATION_ONLY',sequence:2,navigationSequence:1,
    basis:'HOST_REPORTED_STRUCTURE',revalidateLiveBusinessValues:true});
  assert.equal((await send(client(),[event(1),event(2)])).navigationSequence,1);
});
test('deviation invalidates route and takes precedence over previous navigation',async()=>{
  const c=client();
  const hint=await send(c,[event(1),event(2,{pageCheck:{entryHash,targetHash,observedHash:'c'.repeat(64)}})]);
  assert.equal(hint.next,'PAUSE_AND_RECHECK_PAGE_TARGET');
  assert.equal(await send(c,[event(3)]),undefined);
});
test('scope, freshness, evidence, gaps, actions and shape changes prevent stale reuse',async()=>{
  for (const patch of [{itemKey:'y'},{stepKey:'s1'},{observedAt:31002},{observedAt:1000},
    {resultRefs:[]},{resultRefs:['ref1']},{sequence:4},{kind:'ACT'},{pageCheck:undefined},
    {pageCheck:{entryHash,targetHash,observedHash:targetHash,url:'private'}},
    {pageCheck:{entryHash:'c'.repeat(64),targetHash,observedHash:targetHash}}]) {
    assert.equal(await send(client(),[event(1),event(2,patch)]),undefined);
  }
  const c=client();
  await send(c,[event(1)]);
  assert.equal(await send(c,[event(2)],'other'),undefined);
  assert.equal(await send(c,[event(2,{kind:'WAIT'}),event(3)]),undefined);
  assert.equal(await send(client(),[event(1,{progressKind:'NONE'}),event(2)]),undefined);
});
test('a prior evidence reference cannot support another cross-step recommendation',async()=>{
  const c=client();
  await send(c,[event(1),event(2)]);
  assert.equal(await send(c,[event(3,{resultRefs:['ref2']})]),undefined);
});
test('matching reads with no recorded navigation still trigger focused no-progress review',async()=>{
  const repeat=n=>event(n,{kind:'OBSERVE',stepKey:'same',progressKind:'NONE'});
  const hint=await send(client(),[repeat(1),repeat(2),repeat(3)]);
  assert.equal(hint.next,'RECHECK_STEP_AND_INSPECT_CHANGED_REGION_ONLY');
  assert.equal(hint.firstSequence,1);
  assert.equal(await send(client(),[repeat(1),{...repeat(2),pageCheck:{entryHash:'c'.repeat(64),targetHash,observedHash:targetHash}}]),undefined);
});
test('an earlier target mismatch in a batch stays visible even if the final event is unrelated',async()=>{
  const hint=await send(client(),[event(1,{pageCheck:{entryHash,targetHash,observedHash:'c'.repeat(64)}}),event(2,{kind:'WAIT'})]);
  assert.equal(hint.sequence,1);
  assert.equal(hint.next,'PAUSE_AND_RECHECK_PAGE_TARGET');
});
