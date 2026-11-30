import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {parse,compileScript,compileTemplate} from 'vue/compiler-sfc';
import test from 'node:test';
import ts from 'typescript';
import {JSDOM} from 'jsdom';
import {createRequire} from 'node:module';
const dom=new JSDOM('<html><body></body></html>');
for(const key of ['window','document','navigator','Element','HTMLElement','SVGElement','Node']) Object.defineProperty(globalThis,key,{value:dom.window[key],configurable:true});
const require=createRequire(import.meta.url);
const {mount,flushPromises}=require('@vue/test-utils');
const source=readFileSync(new URL('../src/views/test-asset/BusinessReuseRecords.vue',import.meta.url),'utf8');
test('reuse record SFC script and template compile',()=>{
 const {descriptor,errors}=parse(source); assert.deepEqual(errors,[]);
 const script=compileScript(descriptor,{id:'reuse'}); assert.ok(script.content);
 const template=compileTemplate({id:'reuse',source:descriptor.template.content,filename:'BusinessReuseRecords.vue'});
 assert.deepEqual(template.errors,[]);
});
test('facts remain text and records bind to organization and request revision',()=>{
 assert.ok(!source.includes('v-html'));
 for(const boundary of ['app.currentOrgId','expectedRevision','revisionReason','crypto.randomUUID()','URL.revokeObjectURL','handleForbiddenLocally','LEGACY_UNATTRIBUTED']) assert.ok(source.includes(boundary),boundary);
});
test('standalone execution page compiles and exposes URL record navigation',()=>{
 const page=readFileSync(new URL('../src/views/execution/reuse-records.vue',import.meta.url),'utf8');
 const {descriptor,errors}=parse(page);assert.deepEqual(errors,[]);assert.ok(compileScript(descriptor,{id:'reuse-page'}).content);
 assert.deepEqual(compileTemplate({id:'reuse-page',source:descriptor.template.content,filename:'reuse-records.vue'}).errors,[]);
 assert.ok(page.includes('route.query.recordId'));assert.ok(page.includes('initial-record-id'));
});
test('new record creates editable external draft without connecting a fake session',async()=>{
 const calls=[]; const compiled=compileScript(parse(source).descriptor,{id:'reuse-runtime',inlineTemplate:true}).content;
 const js=ts.transpileModule(compiled,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022,esModuleInterop:true}}).outputText;
 const exports={}; new Function('exports','require',js)(exports,name=>name==='@/api/http'?{__esModule:true,default:{get:async req=>{calls.push(req);return {records:[],total:0};},post:async req=>{calls.push(req);throw new Error('injected');}}}:name==='@/store/modules/app'?{__esModule:true,default:()=>({currentOrgId:'org'})}:name==='@/utils/businessAssetError'?{__esModule:true,default:(_,fallback)=>fallback}:require(name));
 const wrapper=mount(exports.default,{props:{assetId:'asset',sourceProjectId:'project',versionId:'version',branchKeys:['save']},global:{stubs:{'a-button':{template:'<button @click="$emit(\'click\')"><slot /></button>'},'a-drawer':{props:['visible'],template:'<aside v-if="visible"><slot /></aside>'},'a-spin':{template:'<div><slot /></div>'},'a-form':{template:'<form><slot /></form>'},'a-form-item':{template:'<label><slot /></label>'}}}});
 await flushPromises(); const create=wrapper.findAll('button').find(b=>b.text().includes('新增记录')); assert.ok(create); await create.trigger('click'); await flushPromises();
 assert.ok(wrapper.text().includes('EXTERNAL_SESSION')); assert.ok(wrapper.text().includes('选择已有真实会话'));
 assert.equal(calls.some(c=>c.url.includes('connect')),false);
 const save=wrapper.findAll('button').find(b=>b.text()==='保存修订');assert.ok(save);
 await save.trigger('click');await flushPromises();
 const first=calls.find(c=>c.data);assert.ok(first);assert.equal(first.data.expectedRevision,0);
 assert.ok(wrapper.text().includes('输入和请求编号已保留'));
 await save.trigger('click');await flushPromises();
 assert.equal(calls.filter(c=>c.data).length,2);
 assert.equal(calls.filter(c=>c.data)[1].data.requestId,first.data.requestId);
 assert.ok(wrapper.text().includes('选择已有真实会话'));
 wrapper.unmount();
});

test('multi-reference step templates resolve each authorized immutable branch without actual results',async()=>{
 const vue=require('vue');let state;const calls=[];const compiled=compileScript(parse(source).descriptor,{id:'multi'}).content;const js=ts.transpileModule(compiled,{compilerOptions:{module:ts.ModuleKind.CommonJS,esModuleInterop:true}}).outputText;const exports={};new Function('exports','require',js)(exports,name=>name==='vue'?vue:name==='@/api/http'?{__esModule:true,default:{get:async req=>{calls.push(req);return {versionId:req.params.versionId,knowledge:{branches:[{branchKey:'branch',steps:[{stepKey:'save',expectedCheckpoint:'expected '+req.params.versionId}]}]},records:[]};}}}:name==='@/store/modules/app'?{__esModule:true,default:()=>({currentOrgId:'org'})}:name==='@/utils/businessAssetError'?{__esModule:true,default:()=> 'error'}:require(name));const w=mount({setup(){state=exports.default.setup({assetId:'asset',sourceProjectId:'project',versionId:'v1'},{expose(){},emit(){}});return ()=>vue.h('div');}});state.createRecord();const refs=[{assetId:'a',versionId:'v1',branchKey:'branch'},{assetId:'b',versionId:'v2',branchKey:'branch'}];state.newRefs.knowledgeRefs=JSON.stringify(refs);await state.loadKnowledge();assert.deepEqual(JSON.parse(JSON.stringify(state.detail.value.supplement.frozenStepKeys)),refs.map(r=>JSON.stringify([r.assetId,r.versionId,r.branchKey,'save'])));const steps=JSON.parse(state.inputs.steps);assert.equal(steps.length,2);assert.equal(steps[1].expectedSnapshot,'expected v2');assert.equal(steps[0].result,undefined);assert.equal(steps[0].actual,undefined);state.newRefs.knowledgeRefs='[]';assert.equal(state.inputs.steps,'[]');assert.equal(state.detail.value.supplement.frozenStepKeys.length,0);w.unmount();});

test('mounted cursor navigation crosses empty authorized batches and returns using cursor stack',async()=>{const vue=require('vue');let state;const calls=[];const code=ts.transpileModule(compileScript(parse(source).descriptor,{id:'pages'}).content,{compilerOptions:{module:ts.ModuleKind.CommonJS,esModuleInterop:true}}).outputText;const exports={};new Function('exports','require',code)(exports,name=>name==='vue'?vue:name==='@/api/http'?{__esModule:true,default:{get:async req=>{calls.push(req.params.cursor);return req.params.cursor==='cursor-2'?{records:[{recordId:'historical'}],hasMore:false,nextCursor:'',total:1}:{records:[],hasMore:true,nextCursor:'cursor-2',total:0};}}}:name==='@/store/modules/app'?{__esModule:true,default:()=>({currentOrgId:'org'})}:name==='@/utils/businessAssetError'?{__esModule:true,default:()=> 'error'}:require(name));const w=mount({setup(){state=exports.default.setup({assetId:'asset',sourceProjectId:'project'},{expose(){},emit(){}});return ()=>vue.h('div');}});await flushPromises();assert.equal(state.hasMore.value,true);assert.equal(state.records.value.length,0);state.changePage(2);await flushPromises();assert.equal(calls.at(-1),'cursor-2');assert.equal(state.records.value[0].recordId,'historical');assert.equal(state.hasMore.value,false);state.changePage(1);await flushPromises();assert.equal(calls.at(-1),undefined);assert.equal(state.page.value,1);assert.ok(source.includes('非全量总数'));w.unmount();});
