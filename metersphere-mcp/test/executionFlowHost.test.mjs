import test from 'node:test';
import assert from 'node:assert/strict';
import { createExecutionFlowHost } from '../dist/executionFlowHost.js';
test('activity does not poll advice; only natural boundaries consume one suggestion',async()=>{
 const calls=[];const client={callNativeTool:async(name,args)=>{calls.push({name,args});if(name.endsWith('activity_append'))return {acceptedSequences:args.events.map(e=>e.sequence),duplicateSequences:[]};return {result:{advice:[{id:'one',revision:1}],canFinish:true}};}};
 const host=createExecutionFlowHost(client,{projectId:'p',sessionId:'s'},{activityCoverage:'ACTION_SUMMARY'},{persistPending:async()=>{},timeoutMs:20});
 await host.recordActivity({itemKey:'a',kind:'OBSERVE',operationFingerprint:'hash',resultRefs:[],progressKind:'NONE',purpose:'check'});
 assert.equal(calls.length,0);
 const result=await host.boundary({boundaryId:'case-a',kind:'CASE_END',itemKey:'a',progressRevision:1});
 assert.equal(result.advice.length,1);assert.equal(calls.filter(c=>c.name.endsWith('.boundary')).length,1);
 assert.equal(calls.filter(c=>c.name.includes('executor.commands')).length,0);
});
test('advice failure does not abort business and pending telemetry is persisted',async()=>{
 const pending=[];const host=createExecutionFlowHost({callNativeTool:async()=>{throw Error('offline');}},{projectId:'p',sessionId:'s'},{activityCoverage:'BOUNDARY_ONLY'},{persistPending:async r=>pending.push(r),timeoutMs:10});
 const signal=new AbortController();const r=await host.boundary({boundaryId:'b',kind:'BLOCKED',progressRevision:1});
 assert.deepEqual(r.advice,[]);assert.equal(r.available,false);assert.equal(signal.signal.aborted,false);assert.ok(pending.length);
});
test('telemetry storage failure is reported but never becomes a business abort',async()=>{
 const warnings=[];const host=createExecutionFlowHost({callNativeTool:async()=>{throw Error('offline');}},{projectId:'p',sessionId:'s'},{activityCoverage:'BOUNDARY_ONLY'},{persistPending:async()=>{throw Error('disk unavailable');},onDiagnostic:code=>warnings.push(code),timeoutMs:10});
 const r=await host.boundary({boundaryId:'missing-storage',kind:'CASE_END',progressRevision:1});assert.equal(r.available,false);assert.ok(warnings.includes('FLOW_PENDING_PERSIST_FAILED'));
});

test('diagnostic callback cannot turn optional advice failure into business failure',async()=>{
 const host=createExecutionFlowHost({callNativeTool:async()=>{throw Error('offline');}},{projectId:'p',sessionId:'s'},{activityCoverage:'BOUNDARY_ONLY'},{persistPending:async()=>{throw Error('disk');},onDiagnostic:()=>{throw Error('logger');}});
 try{assert.equal((await host.boundary({boundaryId:'b',kind:'BLOCKED',progressRevision:1})).available,false);}finally{await host.close();}
});
test('periodic flush and close preserve stable increasing sequences',async()=>{
 const calls=[];const host=createExecutionFlowHost({callNativeTool:async(n,a)=>{calls.push(a);return {}; }},{projectId:'p',sessionId:'s'},{activityCoverage:'ACTION_SUMMARY'},{persistPending:async()=>{},initialSequence:40,flushIntervalMs:5});
 const event={itemKey:'a',kind:'OBSERVE',operationFingerprint:'h',resultRefs:[],progressKind:'NONE',purpose:'check'};
 await host.recordActivity(event);await new Promise(r=>setTimeout(r,20));assert.equal(calls.length,1);assert.equal(calls[0].events[0].sequence,41);await host.recordActivity(event);await host.close();assert.equal(calls[1].events[0].sequence,42);assert.equal(host.nextSequence,43);
});

test('unavailable durable telemetry store cannot hold the business boundary forever',async()=>{
 const host=createExecutionFlowHost({callNativeTool:async()=>{throw Error('offline');}},{projectId:'p',sessionId:'s'},{activityCoverage:'BOUNDARY_ONLY'},{persistPending:()=>new Promise(()=>{}),timeoutMs:5});
 try{const result=await Promise.race([host.boundary({boundaryId:'b',kind:'BLOCKED',progressRevision:1}),new Promise((_,reject)=>setTimeout(()=>reject(Error('boundary was held by optional persistence')),80))]);assert.equal(result.available,false);}finally{await host.close();}
});

test('activity threshold schedules background delivery without awaiting optional network',async()=>{
 const host=createExecutionFlowHost({callNativeTool:()=>new Promise(()=>{})},{projectId:'p',sessionId:'s'},{activityCoverage:'ACTION_SUMMARY'},{persistPending:async()=>{},timeoutMs:10});
 const event={itemKey:'a',kind:'OBSERVE',operationFingerprint:'h',resultRefs:[],progressKind:'NONE',purpose:'check'};
 for(let i=0;i<49;i++)await host.recordActivity(event);let returned=false;const recording=host.recordActivity(event).then(()=>{returned=true;});await Promise.resolve();await Promise.resolve();assert.equal(returned,true);await recording;await host.close();
});
test('boundary skips optional advice when last activity delivery is unconfirmed',async()=>{
 const calls=[];const host=createExecutionFlowHost({callNativeTool:async(name)=>{calls.push(name);if(name.endsWith('activity_append'))throw Error('offline');return {advice:[{id:'stale'}]};}},{projectId:'p',sessionId:'s'},{activityCoverage:'ACTION_SUMMARY'},{persistPending:async()=>{},timeoutMs:10});
 await host.recordActivity({itemKey:'a',kind:'OBSERVE',operationFingerprint:'h',resultRefs:[],progressKind:'NEW_INFORMATION',purpose:'check'});const flushing=host.flush();const boundary=await host.boundary({boundaryId:'case',kind:'CASE_END',progressRevision:1});await flushing;assert.equal(boundary.available,false);assert.ok(!calls.some(n=>n.endsWith('.boundary')));await host.close();
});

test('a safely confirmed pending activity batch can restore advice delivery',async()=>{
 const pending=[];let offline=true;const host=createExecutionFlowHost({callNativeTool:async name=>{if(name.endsWith('activity_append')&&offline)throw Error('offline');return {advice:[]};}},{projectId:'p',sessionId:'s'},{activityCoverage:'ACTION_SUMMARY'},{persistPending:async r=>pending.push(r),timeoutMs:5});
 await host.recordActivity({itemKey:'a',kind:'OBSERVE',operationFingerprint:'h',resultRefs:[],progressKind:'NONE',purpose:'check'});assert.equal((await host.boundary({boundaryId:'one',kind:'CASE_END',progressRevision:1})).available,false);offline=false;
 assert.equal(typeof host.confirmActivityThrough,'function');host.confirmActivityThrough(1,pending[0].args.requestId,[1]);assert.equal((await host.boundary({boundaryId:'two',kind:'CASE_END',progressRevision:1})).available,true);await host.close();
});
