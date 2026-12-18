import test from 'node:test';
import assert from 'node:assert/strict';
import {z} from 'zod';
import {caseAssetTools} from '../dist/tools/caseAssets.js';
const tool=caseAssetTools[0];
test('case asset SDK forwards original data to native authorization protocol',async()=>{
 const args={sourceProjectId:'p',action:'case_update',requestId:'stable',confirm:true,data:{catalogId:'catalog',id:'case',name:'Chinese 测试',expectedUpdateTime:123,sourceEditMode:'WRITE_BACK',sourceCaseId:'source',expectedSourceUpdateTime:45}};
 const client={callNativeTool:async(name,value)=>{assert.equal(name,'metersphere.case_asset.manage');assert.deepEqual(value,args);return {result:{id:'case'}};}};
 assert.deepEqual(await tool.handler(client,args),{result:{id:'case'}});
});
test('read and bounded binary actions retain native contract',()=>{
 const schema=z.object(tool.inputSchema).strict();
 assert.equal(schema.parse({sourceProjectId:'p',action:'systems'}).requestId,undefined);
 assert.ok(schema.safeParse({sourceProjectId:'p',action:'attachment_download',catalogId:'c',id:'i',fileId:'f',offset:0,chunkSize:65536}).success);
 assert.equal(schema.safeParse({sourceProjectId:'p',action:'export_download',id:'e',chunkSize:65537}).success,false);
 assert.equal(schema.safeParse({sourceProjectId:'p',action:'systems',scope:'admin'}).success,false);
});
test('native business rejection propagates without a fabricated success',async()=>{
 const denied=new Error('permission-denied');const client={callNativeTool:async()=>{throw denied;}};
 await assert.rejects(tool.handler(client,{sourceProjectId:'p',action:'system_delete',id:'s',requestId:'r',confirm:true}),error=>error===denied);
});

test('catalog templates use native type and preserve explicit size failure',async()=>{
 const schema=z.object(tool.inputSchema).strict();
 assert.ok(schema.safeParse({sourceProjectId:'p',action:'template',catalogId:'c',type:'Excel'}).success);
 assert.ok(schema.safeParse({sourceProjectId:'p',action:'template',catalogId:'c',type:'Xmind'}).success);
 assert.equal(schema.safeParse({sourceProjectId:'p',action:'template',catalogId:'c',type:'json'}).success,false);
 const failure={isError:true,content:[{type:'text',text:JSON.stringify({code:'CASE_ASSET_TEMPLATE_LIMIT',message:'模板超过工具返回预算，请在页面下载'})}]};
 assert.deepEqual(await tool.handler({callNativeTool:async()=>failure},{sourceProjectId:'p',action:'template',catalogId:'c',type:'Excel'}),failure);
});

test('reuse_search forwards exact hierarchy and pagination without write confirmation',async()=>{
 const args={sourceProjectId:'p',action:'reuse_search',page:2,pageSize:10,data:{platform:'Shop',modulePath:['Orders','Returns'],keyword:'Refund'}};
 const client={callNativeTool:async(name,value)=>{assert.equal(name,tool.name);return value;}};
 assert.deepEqual(await tool.handler(client,z.object(tool.inputSchema).strict().parse(args)),args);
 assert.match(tool.description,/reuse_search/);
});
