import test from 'node:test';
import assert from 'node:assert/strict';
import {executionFlowTools} from '../dist/tools/executionFlow.js';
test('flow tools expose all plan, boundary, progress and observation actions without token scopes',async()=>{
 const names=executionFlowTools.map(t=>t.name);
 for(const action of ['plan_save','plan_get','transition','activity_append','boundary','advice_list','advice_respond','completion_review','metrics_get'])assert.ok(names.includes('metersphere.execution_flow.'+action));
 let call;const t=executionFlowTools.find(t=>t.name.endsWith('.boundary'));
 await t.handler({callNativeTool:async(name,args)=>{call={name,args};return {}; }},{projectId:'p',sessionId:'s',requestId:'boundary-1',boundaryId:'case-1',kind:'CASE_END',progressRevision:1});
 assert.equal(call.name,t.name);assert.equal(call.args.sessionId,'s');
});

test('shared native and Node schemas accept the same requests and forward all nine unchanged',async()=>{
 const {readFile}=await import('node:fs/promises');const {z}=await import('zod');const fixtures=JSON.parse(await readFile(new URL('./fixtures/execution-flow-requests.json',import.meta.url),'utf8'));
 for(const fixture of fixtures.valid){const tool=executionFlowTools.find(t=>t.name.endsWith('.'+fixture.action));const parsed=z.object(tool.inputSchema).strict().parse(fixture.arguments);let call;await tool.handler({callNativeTool:async(name,args)=>{call={name,args};return {available:true};}},parsed);assert.equal(call.name,tool.name);assert.deepEqual(call.args,fixture.arguments);}
 for(const fixture of fixtures.invalid){const tool=executionFlowTools.find(t=>t.name.endsWith('.'+fixture.action));assert.equal(z.object(tool.inputSchema).strict().safeParse(fixture.arguments).success,false,fixture.action);}
});
