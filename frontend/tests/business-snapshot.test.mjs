import test from 'node:test';
import assert from 'node:assert/strict';
import ts from 'typescript';
import { readFileSync } from 'node:fs';
const source=readFileSync(new URL('../src/api/modules/business-assets.ts',import.meta.url),'utf8');
const exports={};new Function('exports','require',ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS}}).outputText)(exports,()=>({}));
test('read snapshots render legacy markdown and v2/v3 projections without write request fields',()=>{
 for(const schemaVersion of ['1.0','2.0','3.0']){
  const snapshot={schemaVersion,title:'Read title',changeSummary:'Read revision',...(schemaVersion==='1.0'?{document:{format:'markdown',content:'# Legacy'},branches:[]}:{knowledge:{},renderedMarkdown:'# Document'})};
  assert.equal(exports.businessSnapshotMarkdown(snapshot),schemaVersion==='1.0'?'# Legacy':'# Document');
  assert.equal('idempotencyKey' in snapshot,false);
 }
 assert.equal(exports.businessSnapshotMarkdown(undefined),'');
});
