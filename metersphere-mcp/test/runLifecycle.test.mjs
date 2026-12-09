import test from 'node:test';
import assert from 'node:assert/strict';
import { z } from 'zod';
import { businessAssetTools } from '../dist/tools/businessAssets.js';
import { caseLibraryTools } from '../dist/tools/caseLibrary.js';

test('closure actions are available through the same native tool',()=>{
  const schema=z.object(businessAssetTools.find(t=>t.name==='metersphere.executor.run').inputSchema);
  for(const action of ['HEARTBEAT','CHECKPOINT','RECOVER','KNOWLEDGE_JOBS','KNOWLEDGE_CLAIM','KNOWLEDGE_HEARTBEAT','KNOWLEDGE_RETRY'])
    assert.equal(schema.safeParse({action,projectId:'p',sessionId:'s',requestId:'r'}).success,true,action);
});

test('heartbeat helper stops after the operation and exposes heartbeat failures',async()=>{
  const {withRunHeartbeat}=await import('../dist/runSession.js');
  const calls=[];
  const client={callNativeTool:async(name,args)=>{calls.push(args);return {};}};
  assert.equal(await withRunHeartbeat(client,{projectId:'p',sessionId:'s'},async()=>42,{intervalMs:5}),42);
  const count=calls.length;
  await new Promise(resolve=>setTimeout(resolve,20));assert.equal(calls.length,count);
  await assert.rejects(withRunHeartbeat({callNativeTool:async()=>{throw new Error('unavailable');}},{projectId:'p',sessionId:'s'},async()=>42),/unavailable/);
  let operated=false;
  await assert.rejects(withRunHeartbeat({callNativeTool:async()=>({isError:true,content:[{type:'text',text:'private response'}]})},{projectId:'p',sessionId:'s'},async()=>{operated=true;}),/HEARTBEAT_FAILED/);
  assert.equal(operated,false);
});

test('assignment lifecycle forwards stable identity and facts without requiring a knowledge asset', async () => {
  const tool = businessAssetTools.find(t => t.name === 'metersphere.executor.run');
  assert.ok(tool);
  const schema = z.object(tool.inputSchema).strict();
  const calls = [];
  const client = { callNativeTool: async (name, args) => { calls.push({ name, args }); return { sessionId: 'real-session' }; } };
  for (const payload of [
    { action: 'START', projectId: 'p', executorId: 'test-agent', requestId: 'assignment:one', title: '云店测试' },
    { action: 'START', projectId: 'p', executorId: 'test-agent', requestId: 'assignment:two', title: '云店重测', previousSessionId: 'previous-real-session' },
    { action: 'UPDATE', projectId: 'p', sessionId: 'real-session', requestId: 'scope:one', data: { expectedRevision: 1, phase: 'EXECUTING', scope: ['login'] } },
    { action: 'FINISH', projectId: 'p', sessionId: 'real-session', requestId: 'finish:one', data: { expectedRevision: 2, outcome: 'SUCCESS', retention: '保留', results: [{ key: 'login', result: 'PASS', actual: '授权成功' }] } },
    { action: 'GET', projectId: 'p', sessionId: 'real-session' },
  ]) { await tool.handler(client, schema.parse(payload)); assert.deepEqual(calls.at(-1).args, payload); }
  assert.equal(schema.safeParse({ action: 'AUTO_GUESS_FINISH', projectId: 'p' }).success, false);
  const record = businessAssetTools.find(t => t.name === 'metersphere.reuse_record.list');
  assert.equal(z.object(record.inputSchema).safeParse({ sourceProjectId: 'p' }).success, true);
});

test('external archives and optional submission session use native contracts', () => {
  const archive = caseLibraryTools.find(t => t.name === 'metersphere.functional.archive.prepare');
  assert.equal(z.object(archive.inputSchema).safeParse({ projectId: 'p', sourceType: 'EXTERNAL_SESSION', sourceId: 'real-session' }).success, true);
  const submit = caseLibraryTools.find(t => t.name === 'metersphere.functional.execution.submit');
  const input = { projectId: 'p', caseId: 'c', sessionId: 'real-session', requestId: 'submit:one', steps: [{ stepNum: 1, actual: '真实结果', result: 'SUCCESS' }] };
  assert.equal(z.object(submit.inputSchema).parse(input).sessionId, 'real-session');
  assert.equal(z.object(submit.inputSchema).safeParse({ ...input, sessionId: undefined }).success, true);
});
