import test from 'node:test';
import assert from 'node:assert/strict';
import { z } from 'zod';
import { testResultTools } from '../dist/tools/testResults.js';

const projectId='project', hash='a'.repeat(64), policyHash='b'.repeat(64);
const source={projectId,sourceType:'EXTERNAL_SESSION',sourceId:'session'};
const ownerKey='k'.repeat(40);
const result=(i,status='PASS')=>({
  caseId:'case'+i,requestId:'request'+i,sessionId:'session',contentHash:hash,policyHash,
  intent:{goal:'测试当前限制',actualPath:['入口']},evidenceIds:['file'+i],
  assertionResults:[{assertionId:'a',originalStepNums:[1],stepRefs:[hash],status,actual:'私有业务观察',
    reason:'已记录',evidenceIds:['file'+i]}],
});
const reply=(body,isError=false)=>({isError,content:[{type:'text',text:JSON.stringify(body)}]});
const read=(r,index=0)=>JSON.parse(r.content[index].text);
const receipt=(input,patch={})=>reply({caseId:input.caseId,policyHash,evidenceIds:input.evidenceIds,
  submissionId:'submission-'+input.requestId,gateStatus:'ACCEPTED',publishStatus:'PUBLISHED',
  result:'SUCCESS',validationMode:'INTENT_COVERAGE_V2',attachments:[{name:'私有文件名'}],...patch});
function harness(native){
  const calls=[];
  const client={callNativeTool:async(name,args)=>{calls.push({name,args});return native(name,args)}};
  return {calls,invoke:(name,args)=>{
    const tool=testResultTools.find(t=>t.name==='metersphere.test.'+name);
    return tool.handler(client,z.object(tool.inputSchema).parse(args));
  }};
}

test('mixed rows retain exact submissions, original references, verdicts and safe diagnostics',async()=>{
  const {invoke,calls}=harness((name,args)=>args.caseId==='case3'?
    reply({code:-32000,data:{code:'QUALITY_CASE_EVIDENCE_INVALID',traceId:'abc',details:'隐私'},message:'私有业务观察'},true):
    receipt(args,{result:args.caseId==='case4'?'BLOCKED':'SUCCESS'}));
  const results=[result(1),null,result(3),result(4,'BLOCKED')];
  const output=await invoke('result',{projectId,results});
  assert.equal(output.isError,true);
  assert.deepEqual(calls,[results[0],results[2],results[3]].map(row=>({
    name:'metersphere.functional.execution.submit_v2',args:{projectId,...row}})));
  const data=read(output);
  assert.deepEqual(data.rows.map(r=>r.status),['PUBLISHED','INVALID','REJECTED','PUBLISHED']);
  assert.equal(data.rows[2].traceId,'abc');
  assert.equal(data.rows[2].next,'CHECK_CASE_EVIDENCE');
  assert.equal(data.rows[3].result,'BLOCKED');
  assert.equal(data.published,2);
  assert.deepEqual(data.reviewRows,[2,3]);
  assert.doesNotMatch(JSON.stringify(output),/隐私|私有/);
});

test('same case or request conflicts and malformed fields prevent writes without blocking independent rows',async()=>{
  const {invoke,calls}=harness((_,args)=>receipt(args));
  const missing=result(6);delete missing.assertionResults[0].evidenceIds;
  const blocked=result(7,'BLOCKED');delete blocked.assertionResults[0].reason;
  const resultRows=[result(1),{...result(2),caseId:'case1'},result(3),{...result(4),requestId:'request3'},
    {...result(5),projectId:'elsewhere'},missing,blocked,{...result(8),policyHash:'invalid'},result(9)];
  const out=read(await invoke('result',{projectId,results:resultRows}));
  assert.equal(calls.length,1);assert.equal(calls[0].args.caseId,'case9');
  assert.deepEqual(out.reviewRows,[1,2,3,4,5,6,7,8]);
  assert.throws(()=>invoke('result',{projectId,results:Array(21).fill(result(1))}));
});

test('lost responses retry only the affected row under the same idempotency identity',async()=>{
  const persisted=new Map();
  const {invoke,calls}=harness((_,args)=>{
    if(persisted.has(args.requestId))return persisted.get(args.requestId);
    const r=receipt(args);persisted.set(args.requestId,r);
    if(args.caseId==='case1')throw Error('private transport detail');
    return r;
  });
  const results=[result(1),result(2)];
  const first=read(await invoke('result',{projectId,results}));
  assert.deepEqual(first.retrySameRequestRows,[1]);assert.equal(calls.length,2);
  const replay=await invoke('result',{projectId,results:first.retrySameRequestRows.map(i=>results[i-1])});
  assert.ok(!replay.isError);assert.equal(read(replay).published,1);
  assert.deepEqual(calls[2],calls[0]);assert.equal(persisted.size,2);
});

test('unrelated, malformed and incomplete receipts never count as published',async()=>{
  for(const response of [{content:[]},{content:[{type:'text',text:'invalid'}]},receipt(result(2)),
    receipt(result(1),{policyHash:hash}),receipt(result(1),{evidenceIds:['different']}),
    receipt(result(1),{publishStatus:'NOT_PUBLISHED'}),reply({code:'MCP_TRANSPORT_ERROR'},true)]){
    const out=read(await harness(()=>response).invoke('result',{projectId,results:[result(1)]}));
    assert.equal(out.published,0);assert.equal(out.rows[0].status,'UNKNOWN');
  }
});

test('progress validates save ownership and routes CAS, history, release and read exactly once',async()=>{
  const conflict=reply({code:'VERSION_CONFLICT'},true);
  const {invoke,calls}=harness(()=>conflict);
  const save={action:'SAVE',...source,state:{actions:[]},requestId:'save',expectedRevision:2};
  for (const input of [save,{...save,ownerKey,leaseId:'other'},{...save,sourceType:'TASK',ownerKey},
    {action:'GET',...source,ownerKey},{action:'RELEASE',...source,sourceType:'TASK',ownerKey}])
    assert.equal((await invoke('progress',input)).isError,true);
  assert.equal(calls.length,0);
  for(const entry of [{...save,ownerKey},{...save,sourceType:'TASK',leaseId:'l',leaseToken:'secret'},
    {...source,action:'EVENTS',afterRevision:2},{...source,action:'GET'},{...source,action:'RELEASE',ownerKey}]){
    const {action,...args}=entry;
    assert.equal(await invoke('progress',entry),conflict);
    assert.deepEqual(calls.at(-1),{name:'metersphere.execution_progress.'+action.toLowerCase(),args});
  }
  assert.equal(calls.length,5);
});

test('resume claims once, reads without owner credentials and prioritizes pending side effects',async()=>{
  const saved=reply({revision:5,state:{actions:[{sideEffect:true,operationKey:'op',status:'UNKNOWN'}]},requiresReconciliation:['op']});
  const {invoke,calls}=harness(name=>name.endsWith('claim')?reply({sourceId:'session',expireTime:Date.now()+300000}):saved);
  const out=await invoke('resume',{...source,ownerKey});
  assert.deepEqual(read(out),read(saved));
  assert.equal(read(out,1).localExecutionHint.next,'RECONCILE_SIDE_EFFECTS_FIRST');
  assert.equal(read(out,1).localExecutionHint.automaticReplay,false);
  assert.ok(!JSON.stringify(out).includes(ownerKey));
  assert.deepEqual(calls,[{name:'metersphere.execution_progress.claim',args:{...source,ownerKey}},
    {name:'metersphere.execution_progress.get',args:source}]);
});

test('resume fails closed on expired or denied ownership and unverified progress',async()=>{
  for(const response of [reply({sourceId:'session',expireTime:1}),reply({sourceId:'other',expireTime:Date.now()+100000}),
    reply({code:'PERMISSION_DENIED'},true)]){
    const {invoke,calls}=harness(()=>response);
    assert.equal((await invoke('resume',{...source,ownerKey})).isError,true);
    assert.equal(calls.length,1);
  }
  const {invoke,calls}=harness(()=>reply({revision:2,state:{}}));
  assert.equal((await invoke('resume',{...source,sourceType:'TASK',ownerKey})).isError,true);
  assert.equal(calls.length,0);
  assert.equal((await invoke('resume',source)).isError,true);
  assert.equal(calls.length,1);
});

test('read-only resume distinguishes an empty checkpoint from a saved task',async()=>{
  for(const revision of [0,2]){
    const {invoke,calls}=harness(()=>reply({revision,state:{},requiresReconciliation:[]}));
    const out=await invoke('resume',{...source,sourceType:'TASK'});
    assert.equal(read(out,1).localExecutionHint.next,revision?'RECHECK_ENVIRONMENT_AND_CURRENT_STEP':'NO_SAVED_PROGRESS');
    assert.equal(calls.length,1);
  }
});

test('denial and request-key conflict are not retried and never leak raw diagnostics',async()=>{
  const {invoke,calls}=harness((_,input)=>reply({data:{code:input.caseId==='case1'?'PERMISSION_DENIED':'IDEMPOTENCY_CONFLICT',
    traceId:'invalid trace value',details:{private:'private input'}}},true));
  const out=read(await invoke('result',{projectId,results:[result(1),result(2)]}));
  assert.equal(calls.length,2);assert.equal(out.published,0);
  assert.deepEqual(out.retrySameRequestRows,[]);
  assert.deepEqual(out.rows.map(r=>r.next),['CHECK_PERMISSION','CHECK_ORIGINAL_REQUEST']);
  assert.doesNotMatch(JSON.stringify(out),/private input|invalid trace value/);
});

test('mixed step references, extra fields, duplicate assertions or missing evidence cannot silently alter a request',async()=>{
  const {invoke,calls}=harness(()=>assert.fail('invalid submissions sent to native tool'));
  const rows=[result(1),result(2),result(3),result(4)];
  rows[0].assertionResults.push({...rows[0].assertionResults[0],assertionId:'b',stepRefs:undefined});
  rows[1].assertionResults[0].projectId='another';
  rows[2].assertionResults.push({...rows[2].assertionResults[0]});
  rows[3].evidenceIds=[];
  const out=read(await invoke('result',{projectId,results:rows}));
  assert.equal(calls.length,0);
  assert.deepEqual(out.reviewRows,[1,2,3,4]);
  assert.ok(out.rows.every(r=>r.field?.length));
});
