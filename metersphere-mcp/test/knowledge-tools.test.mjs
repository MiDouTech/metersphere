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
