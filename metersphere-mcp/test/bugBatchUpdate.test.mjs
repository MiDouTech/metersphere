import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import ts from 'typescript';
const source = await readFile(new URL('../src/tools/bugWrite.ts', import.meta.url), 'utf8');
const js = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 } }).outputText;
// Source is loaded without building the application; only type-only client import is erased.
const { writeFile, unlink } = await import('node:fs/promises');
const temp = new URL('../.bug-batch-test.mjs', import.meta.url);
await writeFile(temp, js);
let tools;
try { tools = await import(temp.href); } finally { await unlink(temp); }
test('single and batch forward to the native MCP protocol', async () => {
  const calls=[]; const client={defaultProjectId:'p',callNativeTool:async(name,args)=>{calls.push({name,args});return {content:[]};}};
  await tools.updateBugTool.handler(client,{bugId:'a',requestId:'single',expectedResolveTime:null});
  await tools.batchUpdateBugsTool.handler(client,{requestId:'batch',updates:[{bugId:'a',expectedResolveTime:0},{bugId:'b'}]});
  assert.equal(calls[0].name,'metersphere.bug.update');assert.equal(calls[0].args.expectedResolveTime,null);
  assert.equal(calls[1].name,'metersphere.bug.batch_update');assert.equal(calls[1].args.requestId,'batch');assert.equal(calls[1].args.updates[0].projectId,'p');
  assert.equal(Object.hasOwn(calls[1].args.updates[1],'expectedResolveTime'),false);
});
test('date schema rejects invalid values and accepts clear and epoch',()=>{
  const schema=tools.updateBugInputSchema.expectedResolveTime;
  for(const bad of [-1,1.5,'1796659200000',253402272000000])assert.equal(schema.safeParse(bad).success,false);
  for(const good of [null,undefined,0,1796659200000])assert.equal(schema.safeParse(good).success,true);
});
test('batch requires a stable request key and bounded items',()=>{
  assert.equal(tools.batchUpdateBugsTool.inputSchema.requestId.safeParse('').success,false);
  assert.equal(tools.batchUpdateBugsTool.inputSchema.updates.safeParse([]).success,false);
  assert.equal(tools.batchUpdateBugsTool.inputSchema.updates.safeParse([{bugId:'a',expectedResolveTime:null}]).success,true);
});
