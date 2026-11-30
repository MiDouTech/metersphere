import { test } from 'node:test';
import assert from 'node:assert/strict';
import { z } from 'zod';
import { businessAssetTools } from '../dist/tools/businessAssets.js';
import { dataAssetTools } from '../dist/tools/dataAssets.js';
test('browser management adapters preserve exact action identity confirmation and replay key',async()=>{
 for(const [name,actions] of [
 ['metersphere.business_asset.manage',['list','evidence','legacy_inventory','versions','legacy_import','merge','select_version','archive']],
 ['metersphere.test_asset.governance',['import_guidance','categories','global_catalog','global_versions','metadata','publish_version','deprecate_version','category_create','category_update','category_delete','category_reorder','assign','batch_assign','source_governance']],
 ['metersphere.data_asset.manage',['publish','limits','categories','preview_upload','legacy_auto_status','legacy_auto_run','system_items','restore_system_item']]]){
  const tool=[...businessAssetTools,...dataAssetTools].find(t=>t.name===name);assert.ok(tool);
  for(const action of actions){const args={sourceProjectId:'p',action,id:'asset',requestId:'stable',confirm:true};
   z.object(tool.inputSchema).parse(args);
   await tool.handler({callNativeTool:async(n,p)=>{assert.equal(n,name);assert.deepEqual(p,args);return {}; }},args);
  }
 }
});

test('new business and governance actions use the actual authenticated Streamable client',async t=>{
 const http=await import('node:http');const {MeterSphereClient}=await import('../dist/client.js');const calls=[];
 const server=http.createServer(async(req,res)=>{let raw='';for await(const chunk of req)raw+=chunk;calls.push({url:req.url,token:req.headers.authorization,body:JSON.parse(raw)});res.setHeader('Content-Type','application/json');res.end(JSON.stringify({jsonrpc:'2.0',id:calls.at(-1).body.id,result:{content:[{type:'text',text:'{}'}]}}));});
 await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));t.after(()=>new Promise(resolve=>server.close(resolve)));
 const client=new MeterSphereClient({baseUrl:`http://127.0.0.1:${server.address().port}`,agentToken:'synthetic-fixture',projectId:'unused-default'});
 for(const tool of businessAssetTools.filter(t=>['metersphere.business_asset.manage','metersphere.test_asset.governance'].includes(t.name))){
  const action=tool.name.endsWith('.governance')?'category_delete':'archive';
  const args={sourceProjectId:'explicit-project',action,id:'asset',confirm:true,requestId:'stable',revision:2};
  await tool.handler(client,args);const actual=calls.at(-1);
  assert.equal(actual.url,'/api/mcp');assert.equal(actual.token,'Bearer synthetic-fixture');assert.deepEqual(actual.body.params,{name:tool.name,arguments:args});
 }
 assert.equal(calls.length,2);
});
