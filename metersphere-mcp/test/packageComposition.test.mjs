import test from 'node:test';
import assert from 'node:assert/strict';
const outputStore={};
import { validateComposition, resolveBindings, runComposition, createCompositionProgressWriter, toCompositionProgress } from '../dist/packageComposition.js';
const schema={type:'object',properties:{id:{type:'string'}},required:['id'],additionalProperties:false};
const pkg={versionId:'v',bundleHash:'a'.repeat(64),compositionContract:{version:'1.0',inputSchema:schema,outputSchema:schema,effects:'READ_ONLY',resume:'REEXECUTE_READ_ONLY',checkpointKeys:['done'],coveredAssertionKeys:['a']}};
const node={nodeKey:'first',versionId:'v',bundleHash:pkg.bundleHash,dependsOn:[],inputBindings:{id:{literal:'real'}},assertionKeys:['a']};
test('cycles, uncontracted packages, remote schemas and uncovered assertions are refused',()=>{
 assert.deepEqual(validateComposition({nodes:[node],requiredAssertionKeys:['a']},{v:pkg}),[]);
 assert.ok(validateComposition({nodes:[{...node,dependsOn:['first']}],requiredAssertionKeys:['a']},{v:pkg}).length);
 assert.ok(validateComposition({nodes:[node],requiredAssertionKeys:['missing']},{v:pkg}).length);
 assert.ok(validateComposition({nodes:[node],requiredAssertionKeys:['a']},{v:{...pkg,compositionContract:undefined}}).length);
 assert.ok(validateComposition({nodes:[node],requiredAssertionKeys:['a']},{v:{...pkg,compositionContract:{...pkg.compositionContract,inputSchema:{$ref:'https://private'}}}}).length);
});
test('host schema subset rejects malformed required fields and nonnumeric bounds',()=>{
 for(const inputSchema of [{type:'object',properties:{},required:['missing']},{type:'string',minLength:'wrong'},{type:'array',minItems:-1},{type:'string',minLength:5,maxLength:1}])assert.ok(validateComposition({nodes:[node],requiredAssertionKeys:['a']},{v:{...pkg,compositionContract:{...pkg.compositionContract,inputSchema}}}).length);
});
test('bindings accept only explicit JSON pointer outputs, not executable expressions',()=>{
 assert.deepEqual(resolveBindings({...node,inputBindings:{id:{from:'first',pointer:'/data/id'}}},{first:{data:{id:'actual'}}}),{id:'actual'});
 assert.throws(()=>resolveBindings({...node,inputBindings:{id:{from:'first',pointer:'/missing'}}},{first:{}}));
});
test('unknown write operation is checkpointed and never replayed',async()=>{
 let calls=0;const checkpoints=[];
 const write={...pkg,compositionContract:{...pkg.compositionContract,effects:'BUSINESS_WRITE',resume:'RECONCILE_REQUIRED'}};
 const context={sourceKey:'fixture-project:fixture-session',compositionKey:'a',persistOutput:async(_key,output)=>{outputStore[_key]=structuredClone(output);return 'output:'+_key;},readOutput:async ref=>outputStore[ref.substring(7)],composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:write},outputs:{},states:{},checkpoint:async s=>checkpoints.push(structuredClone(s)),loadFixed:async()=>async()=>{calls++;throw Error('response lost');}};
 const first=await runComposition(context,new AbortController().signal);
 assert.equal(first.states.first.status,'UNKNOWN');assert.equal(calls,1);
 await runComposition({...context,states:first.states},new AbortController().signal);
 assert.equal(calls,1);assert.equal(checkpoints[0].nodes.first.status,'PREPARED');
});

test('confirmed checkpoints cannot be reused after bindings or scenario assertions change',async()=>{
 let calls=0;const context={sourceKey:'fixture-project:fixture-session',compositionKey:'a',persistOutput:async(_key,output)=>{outputStore[_key]=structuredClone(output);return 'output:'+_key;},readOutput:async ref=>outputStore[ref.substring(7)],composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:pkg},states:{},outputs:{},checkpoint:async()=>{},loadFixed:async()=>async(_ctx,input)=>{calls++;return {output:input,assertionResults:{a:true}};}};
 const done=await runComposition(context,new AbortController().signal);assert.equal(done.complete,true);
 const changed={...context,states:done.states,outputs:done.outputs,composition:{...context.composition,nodes:[{...node,inputBindings:{id:{literal:'different-business-object'}}}]}};
 await assert.rejects(runComposition(changed,new AbortController().signal));assert.equal(calls,1);
});

test('pre-dispatch write failure is recoverable and no full output enters checkpoint',async()=>{
 const write={...pkg,compositionContract:{...pkg.compositionContract,effects:'BUSINESS_WRITE',resume:'RECONCILE_REQUIRED'}};
 const context={sourceKey:'fixture-project:fixture-session',compositionKey:'a',persistOutput:async(_key,output)=>{outputStore[_key]=structuredClone(output);return 'output:'+_key;},readOutput:async ref=>outputStore[ref.substring(7)],composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:write},outputs:{},states:{},checkpoint:async()=>{},loadFixed:async()=>{throw Error('download unavailable');}};
 const before=await runComposition(context,new AbortController().signal);assert.equal(before.states.first.status,'FAILED');assert.equal(before.states.first.sideEffect,false);
});

test('package receives stable operation context while progress stores references and reconciliation actions only',async()=>{
 const checkpoints=[];let received;const context={sourceKey:'p:s',compositionKey:'a',composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:pkg},outputs:{},states:{},checkpoint:async p=>checkpoints.push(p),persistOutput:async()=> 'receipt:one',readOutput:async()=>({id:'private-business-value'}),loadFixed:async()=>async(ctx,input)=>{received=ctx;return {output:{id:'private-business-value'},assertionResults:{a:true}};}};
 const done=await runComposition(context,new AbortController().signal);assert.equal(done.complete,true);assert.ok(received.operationKey);assert.equal(received.sourceKey,'p:s');assert.equal(JSON.stringify(checkpoints).includes('private-business-value'),false);assert.equal(checkpoints.at(-1).nodes.first.outputRef,'receipt:one');assert.equal(checkpoints.at(-1).actions[0].operationKey,received.operationKey);
});

test('composition progress writer forwards source ownership CAS and pending side effects',async()=>{
 const calls=[];const writer=createCompositionProgressWriter({callNativeTool:async(name,args)=>{if(name.endsWith('.get'))return {revision:0,state:{}};calls.push({name,args});return {revision:args.expectedRevision+1};}},{projectId:'p',sourceType:'EXTERNAL_SESSION',sourceId:'s',ownerKey:'own-opaque-reference'},0);
 const progress={schemaVersion:'execution-composition.v1',compositionKey:'a',compositionHash:'h',nodes:{},actions:[{operationKey:'payment-1',sideEffect:true,status:'UNKNOWN'}]};await writer(progress);await writer(progress);
 assert.equal(calls[0].name,'metersphere.execution_progress.save');assert.equal(calls[0].args.state.actions[0].sideEffect,true);assert.equal(calls[1].args.expectedRevision,1);assert.equal(calls[0].args.sourceId,'s');assert.equal(JSON.stringify(calls[0].args.state).includes('own-opaque-reference'),false);
});

test('shared progress envelope preserves pending operations for native backend reconciliation',async()=>{
 const {readFile}=await import('node:fs/promises');const fixture=JSON.parse(await readFile(new URL('./fixtures/composition-progress.json',import.meta.url),'utf8'));
 assert.deepEqual(toCompositionProgress(fixture.nodes,fixture.compositionHash,fixture.compositionKey),fixture);
});
test('a known business response with failed assertions is a completed failed check, not an unknown write',async()=>{
 const write={...pkg,compositionContract:{...pkg.compositionContract,effects:'BUSINESS_WRITE',resume:'RECONCILE_REQUIRED'}};
 const context={sourceKey:'p:s',compositionKey:'a',composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:write},states:{},outputs:{},checkpoint:async()=>{},readOutput:async()=>({id:'real'}),persistOutput:async()=> 'receipt:failed-check',loadFixed:async()=>async(_ctx,input)=>({output:input,assertionResults:{a:false}})};
 const done=await runComposition(context,new AbortController().signal);assert.equal(done.complete,true);assert.equal(done.passed,false);assert.equal(done.states.first.status,'CONFIRMED');
});

test('new composition cannot erase an existing source unknown operation before dispatch',async()=>{
 let saves=0;const writer=createCompositionProgressWriter({callNativeTool:async name=>name.endsWith('.get')?{revision:1,state:{executionComposition:{schemaVersion:'execution-composition.v1',compositionKey:'a',compositionHash:'old',nodes:{one:{operationKey:'payment-1'}}},actions:[{operationKey:'payment-1',sideEffect:true,status:'UNKNOWN'}]}}:(saves++,{revision:2})},{projectId:'p',sourceType:'EXTERNAL_SESSION',sourceId:'s'},1);
 await assert.rejects(writer({schemaVersion:'execution-composition.v1',compositionKey:'a',compositionHash:'new',nodes:{},actions:[]}));assert.equal(saves,0);
});

test('progress serialization discards undeclared raw output fields even on restored state',()=>{
 const state={status:'CONFIRMED',operationKey:'one',versionId:'v',bundleHash:'b',compositionHash:'h',sideEffect:false,output:{businessPrivateValue:'never-persist'}};
 assert.equal(JSON.stringify(toCompositionProgress({one:state},'h','a')).includes('never-persist'),false);
});

test('recovery validates parent output before a reverse ordered business child can dispatch',async()=>{
 let childInput;const parent={...node,nodeKey:'parent'},child={...node,nodeKey:'child',versionId:'write',dependsOn:['parent'],inputBindings:{id:{from:'parent',pointer:'/id'}}};
 const write={...pkg,versionId:'write',compositionContract:{...pkg.compositionContract,effects:'BUSINESS_WRITE',resume:'RECONCILE_REQUIRED'}};
 const data={};const context={sourceKey:'p:s',compositionKey:'a',composition:{nodes:[child,parent],requiredAssertionKeys:['a']},packages:{v:pkg,write},outputs:{},states:{},checkpoint:async()=>{},persistOutput:async(key,out)=>{data[key]=out;return key;},readOutput:async ref=>data[ref],loadFixed:async v=>async(_ctx,input)=>{if(v==='write')childInput=input;return {output:input,assertionResults:{a:true}};}};
 const initial=await runComposition(context,new AbortController().signal);const states={parent:initial.states.parent};await runComposition({...context,states,outputs:{parent:{id:'stale'}}},new AbortController().signal);assert.equal(childInput.id,'real');
});
test('manual read-only restoration does not automatically invoke the entry again',async()=>{
 let loads=0;const manual={...pkg,compositionContract:{...pkg.compositionContract,resume:'MANUAL'}};const context={sourceKey:'p:s',compositionKey:'a',composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:manual},states:{},outputs:{},checkpoint:async()=>{},persistOutput:async()=> 'ref',readOutput:async()=>({id:'real'}),loadFixed:async()=>async()=>{loads++;throw Error('read failure');}};
 const first=await runComposition(context,new AbortController().signal);await runComposition({...context,states:first.states},new AbortController().signal);assert.equal(loads,1);
});
test('missing required output storage is detected before dispatching business writes',async()=>{
 let calls=0;const context={sourceKey:'p:s',compositionKey:'a',composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:{...pkg,compositionContract:{...pkg.compositionContract,effects:'BUSINESS_WRITE',resume:'RECONCILE_REQUIRED'}}},states:{},outputs:{},checkpoint:async()=>{},loadFixed:async()=>async()=>{calls++;return {output:{id:'real'},assertionResults:{a:true}};}};
 await assert.rejects(runComposition(context,new AbortController().signal));assert.equal(calls,0);
});
test('composition writer preserves knowledge ledger stage and foreign confirmed actions',async()=>{
 let saved;const writer=createCompositionProgressWriter({callNativeTool:async(name,args)=>{if(name.endsWith('.get'))return {revision:3,state:{knowledgeLedger:['known-version'],stage:'later-half',actions:[{operationKey:'foreign',sideEffect:true,status:'CONFIRMED'}]}};saved=args.state;return {revision:4};}},{projectId:'p',sourceType:'EXTERNAL_SESSION',sourceId:'s'},3);
 await writer({schemaVersion:'execution-composition.v1',compositionKey:'a',compositionHash:'h',nodes:{},actions:[]});assert.deepEqual(saved.knowledgeLedger,['known-version']);assert.equal(saved.stage,'later-half');assert.equal(saved.actions[0].operationKey,'foreign');
});

test('foreign unknown operations do not prevent independent composition checkpoints',async()=>{
 let saved;const writer=createCompositionProgressWriter({callNativeTool:async(name,args)=>name.endsWith('.get')?{revision:1,state:{actions:[{operationKey:'foreign',sideEffect:true,status:'UNKNOWN'}],knowledgeLedger:['retained']}}:(saved=args.state,{revision:2})},{projectId:'p',sourceType:'EXTERNAL_SESSION',sourceId:'s'},1);
 await writer({schemaVersion:'execution-composition.v1',compositionKey:'b',compositionHash:'b'.repeat(64),nodes:{},actions:[]});assert.equal(saved.actions.find(a=>a.operationKey==='foreign').status,'UNKNOWN');assert.deepEqual(saved.knowledgeLedger,['retained']);
});
test('unavailable confirmed output blocks its dependencies but independent nodes continue',async()=>{
 const independent={...node,nodeKey:'second'};const store={};let secondCalls=0;
 const context={sourceKey:'p:s',compositionKey:'a',composition:{nodes:[node,independent],requiredAssertionKeys:['a']},packages:{v:pkg},states:{},outputs:{},checkpoint:async()=>{},persistOutput:async(key,out)=>{store[key]=out;return key;},readOutput:async ref=>store[ref],loadFixed:async()=>async(ctx,input)=>{if(ctx.nodeKey==='second')secondCalls++;return {output:input,assertionResults:{a:true}};}};
 const done=await runComposition(context,new AbortController().signal);secondCalls=0;
 const restored=await runComposition({...context,states:{first:done.states.first},readOutput:async()=>{throw Error('temporary artifact outage');}},new AbortController().signal);
 assert.equal(secondCalls,1);assert.equal(restored.complete,false);assert.equal(restored.states.first.status,'CONFIRMED');assert.deepEqual(restored.unverifiedNodes,['first']);
});
test('native operation mapping is carried into package invocation',async()=>{
 let key;const context={sourceKey:'p:task',compositionKey:'case-a',operationKeys:{first:'native-step-1'},composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:pkg},states:{},outputs:{},checkpoint:async()=>{},persistOutput:async()=> 'ref',readOutput:async()=>({id:'real'}),loadFixed:async()=>async(ctx,input)=>{key=ctx.operationKey;return {output:input,assertionResults:{a:true}};}};
 await runComposition(context,new AbortController().signal);assert.equal(key,'native-step-1');
});

test('portable fingerprints do not depend on the host collation locale',async()=>{
 const store={};const context={sourceKey:'p:s',compositionKey:'a',composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:pkg},states:{},outputs:{},checkpoint:async()=>{},persistOutput:async(key,out)=>{store[key]=out;return key;},readOutput:async ref=>store[ref],loadFixed:async()=>async(_ctx,input)=>({output:input,assertionResults:{a:true}})};
 const first=await runComposition(context,new AbortController().signal);const prior=String.prototype.localeCompare;
 try{String.prototype.localeCompare=function(other){return -prior.call(this,other);};const restored=await runComposition({...context,states:first.states},new AbortController().signal);assert.equal(restored.complete,true);}finally{String.prototype.localeCompare=prior;}
});
test('pre-dispatch failure records a safe stage category and time',async()=>{
 const context={sourceKey:'p:s',compositionKey:'a',composition:{nodes:[node],requiredAssertionKeys:['a']},packages:{v:pkg},states:{},outputs:{},checkpoint:async()=>{},persistOutput:async()=> 'ref',readOutput:async()=>({id:'real'}),loadFixed:async()=>{throw Error('private URL or credential must not be recorded');}};
 const result=await runComposition(context,new AbortController().signal);assert.equal(result.states.first.failureStage,'LOAD');assert.equal(result.states.first.errorCategory,'PRE_DISPATCH_FAILED');assert.equal(typeof result.states.first.failedAt,'number');assert.equal(JSON.stringify(result.states).includes('credential'),false);
});

test('global identity and lease failures stop independent dispatch at every package stage',async()=>{
 for(const stage of ['LOAD','RUN','OUTPUT_STORE'])for(const code of ['LEASE_LOST','TOKEN_EXPIRED','TOKEN_REVOKED','AUTHENTICATION_REQUIRED','SOURCE_IDENTITY_CHANGED']){
  let independent=0;const checkpoints=[];const failure=Object.assign(Error('private failure'),{code});
  const context={sourceKey:'p:s',compositionKey:'a',composition:{nodes:[node,{...node,nodeKey:'second'}],requiredAssertionKeys:['a']},packages:{v:{...pkg,compositionContract:{...pkg.compositionContract,effects:'BUSINESS_WRITE',resume:'RECONCILE_REQUIRED'}}},states:{},outputs:{},checkpoint:async p=>checkpoints.push(p),readOutput:async()=>({id:'real'}),persistOutput:async key=>{if(key==='first'&&stage==='OUTPUT_STORE')throw failure;return 'ref';},loadFixed:async()=>{if(stage==='LOAD')throw failure;return async(ctx,input)=>{if(ctx.nodeKey==='second')independent++;if(ctx.nodeKey==='first'&&stage==='RUN')throw failure;return {output:input,assertionResults:{a:true}};};}};
  await assert.rejects(runComposition(context,new AbortController().signal),error=>error===failure);assert.equal(independent,0,stage+':'+code);
  assert.equal(checkpoints.at(-1).nodes.first.status,stage==='LOAD'?'FAILED':'UNKNOWN');assert.equal(checkpoints.at(-1).nodes.first.sideEffect,stage!=='LOAD');
 }
});
