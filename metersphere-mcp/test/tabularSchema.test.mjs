import { test } from 'node:test';
import assert from 'node:assert/strict';
import { z } from 'zod';
import { dataAssetTools } from '../dist/tools/dataAssets.js';
test('tabular upload interpretation survives native forwarding without extra token grants', async () => {
 const tool=dataAssetTools[0];
 for (const action of ['upload','replace_upload']) {
  const args={sourceProjectId:'project',action,id:'asset',headerMode:'FIRST_ROW',requestId:'stable',expectedRevision:1};
  const parsed=z.object(tool.inputSchema).parse(args);
  await tool.handler({callNativeTool:async(name,body)=>{assert.equal(name,tool.name);assert.deepEqual(body,args);return {}; }},parsed);
 }
 assert.throws(()=>z.object(tool.inputSchema).parse({sourceProjectId:'p',action:'upload',headerMode:'AUTO'}));
});
