import {readFileSync} from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import {businessAssetTools} from '../dist/tools/businessAssets.js';
import {z} from 'zod';
test('all sixteen schema2 native proxies preserve data and identity',async()=>{
 const tools=businessAssetTools.filter(t=>/knowledge_get|business_asset\.(validate|draft|migration|request_status)|reuse_record\./.test(t.name));
 assert.equal(tools.length,16);
 for(const tool of tools){const args={sourceProjectId:'project',assetId:'asset',id:'id',evidenceId:'evidence',requestId:'request',operation:'DRAFT',confirm:true,data:{expectedRevision:2}};const parsed=z.object(tool.inputSchema).parse(args);let called;await tool.handler({callNativeTool:async(name,data)=>{called={name,data};}},parsed);assert.equal(called.name,tool.name);assert.deepEqual(called.data.data,{expectedRevision:2});assert.throws(()=>z.object(tool.inputSchema).parse({...args,sourceProjectId:undefined}));}
});

test('minimal schema2 upload preserves real source without legacy publication fields',async()=>{
 const tool=businessAssetTools.find(t=>t.name==='metersphere.business_asset.upload');
 const data=z.object(tool.inputSchema).parse({sourceProjectId:'project',schemaVersion:'2.0',operation:'CREATE',baseVersion:0,requestId:'request',knowledge:{classification:{},branches:[]},source:{taskId:'task',executorId:'executor'}});
 let received;await tool.handler({callNativeTool:async(name,args)=>{received=args;}},data);assert.equal(received.requestId,'request');assert.equal(received.source.taskId,'task');assert.equal(received.document,undefined);
});

test('record list cursor survives proxy validation and forwarding',async()=>{
 const tool=businessAssetTools.find(t=>t.name==='metersphere.reuse_record.list');const data=z.object(tool.inputSchema).parse({sourceProjectId:'project',assetId:'asset',size:20,cursor:'opaque-cursor'});let received;await tool.handler({callNativeTool:async(_,args)=>{received=args;}},data);assert.equal(received.cursor,'opaque-cursor');assert.throws(()=>z.object(tool.inputSchema).parse({...data,cursor:'x'.repeat(513)}));
});

test('v3 document upload forwards chapters without support coupling; legacy schemas remain accepted', async()=>{
 const tool=businessAssetTools.find(t=>t.name==='metersphere.business_asset.upload');
 for(const schemaVersion of ['1.0','2.0','3.0']) {
  const knowledge={title:'Refund',process:'Review',businessScope:'Refunds',businessGoal:'Apply rules',preconditions:[],operations:[{operationKey:'op_review',title:'Review',steps:[{stepKey:'step_review',title:'Check',content:'Check amount'}]}],relatedProcesses:[],businessRules:[]};
  const args=z.object(tool.inputSchema).parse({source:{taskId: 'task',executorId:'executor'},schemaVersion,sourceProjectId:'project',baseVersion:0,knowledge});
  let received; await tool.handler({callNativeTool:async(_,value)=>{received=value;}},args);
  assert.equal(received.schemaVersion,schemaVersion); assert.deepEqual(received.knowledge,knowledge);
  assert.equal('supportRecordIds' in received,false);
 }
});
test('knowledge_get accepts false but rejects execution fact expansion',()=>{
 const tool=businessAssetTools.find(t=>t.name==='metersphere.business_asset.knowledge_get');
 assert.ok(tool); const schema=z.object(tool.inputSchema);
 assert.doesNotThrow(()=>schema.parse({sourceProjectId:'project',assetId:'asset',includeExecutionFacts:false}));
 assert.throws(()=>schema.parse({sourceProjectId:'project',assetId:'asset',includeExecutionFacts:true}));
});

test('legacy isolated uploads allow omitted source while provided source must be complete',async()=>{
 const tool=businessAssetTools.find(t=>t.name==='metersphere.business_asset.upload');const schema=z.object(tool.inputSchema);
 for(const schemaVersion of ['1.0','2.0']){const parsed=schema.parse({schemaVersion,baseVersion:0,sourceProjectId:'p'});let received;await tool.handler({callNativeTool:async(_,v)=>{received=v;}},parsed);assert.equal(received.source,undefined);}
 assert.doesNotThrow(()=>schema.parse({schemaVersion:'3.0',baseVersion:0,source:{taskId:'session',executorId:'executor'}}));
 assert.throws(()=>schema.parse({schemaVersion:'3.0',baseVersion:0,source:{taskId:'session'}}));
});

test('actual generated bundle v3 example parses with real connected identity substitutions',()=>{
 const java=readFileSync(new URL('../../backend/services/agent-integration/src/main/java/io/metersphere/agent/service/AgentMcpBundleService.java',import.meta.url),'utf8');
 const line=java.split('\n').find(line=>line.includes('- Example upload: '));assert.ok(line);
 const example=JSON.parse(line.slice(line.indexOf('{')).replaceAll('REAL_SESSION_ID_FROM_CONNECT','connected-session').replaceAll('REAL_EXECUTOR_ID_FROM_CONNECT','connected-executor'));
 const tool=businessAssetTools.find(t=>t.name==='metersphere.business_asset.upload');const parsed=z.object(tool.inputSchema).parse(example);
 assert.equal(parsed.schemaVersion,'3.0');assert.deepEqual(parsed.source,{taskId:'connected-session',executorId:'connected-executor'});
});
