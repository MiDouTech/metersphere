import ts from 'typescript';
import { JSDOM } from 'jsdom';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';
import { compileScript, parse } from 'vue/compiler-sfc';
const dom = new JSDOM('<html><body></body></html>', { url: 'http://localhost' });
for (const key of ['window','document','navigator','Element','HTMLElement','SVGElement','Node','localStorage']) Object.defineProperty(globalThis,key,{value:dom.window[key],configurable:true});
const require=createRequire(import.meta.url);
const vue=require('vue');
const {mount,flushPromises}=require('@vue/test-utils');
const app=vue.reactive({currentOrgId:'org-a'}), user=vue.reactive({id:'user-a'});
function load(path, mocks={}, sfc=true) {
 const source=readFileSync(new URL(path,import.meta.url),'utf8');
 const code=sfc?compileScript(parse(source).descriptor,{id:"governance-tests",inlineTemplate:true}).content:source;
 const js=ts.transpileModule(code,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022,esModuleInterop:true}}).outputText;
 const exports={};
 new Function('exports','require',js)(exports,(name)=>name==='vue'?vue:name.includes('store/modules/app')?{__esModule:true,default:()=>app}:name.includes('store/modules/user')?{__esModule:true,default:()=>user}:name.includes('businessAssetError')?{__esModule:true,default:()=> 'safe failure'}:mocks[name] || require(name));
 return exports;
}
const base='../src/views/test-asset/components/';
const arco=require('@arco-design/web-vue');
globalThis.ResizeObserver=class { observe(){} unobserve(){} disconnect(){} };
window.matchMedia=()=>({matches:false,addListener(){},removeListener(){}});
test('batch result real Arco columns resize and retain paginated content',async()=>{
 const header=load(base+'AssetColumnHeader.vue').default;
 const table=load(base+'AssetTable.ts',{'@arco-design/web-vue':arco,'./AssetColumnHeader.vue':{__esModule:true,default:header}},false).default;
 const items=Array.from({length:12},(_,i)=>({caseId:`case-${i+1}`,state:'SUCCESS',message:`result-${i+1}`}));
 const batch=load(base+'CaseAssetBatchActions.vue',{'@arco-design/web-vue':arco,'./AssetTable':{__esModule:true,default:table},'@/utils/permission':{hasAnyPermission:()=>true},'@/api/modules/case-management/featureCase':{latestAssetBatch:async()=>({id:'task',state:'SUCCESS',items})}}).default;
 const wrapper=mount(batch,{props:{catalogId:'cat',ids:[],categories:[]},global:{plugins:[arco.default],directives:{'operable-permission':()=>{}},stubs:{'a-modal':{template:'<section><slot/></section>'}}}});
 await flushPromises();
 assert.equal(wrapper.findAllComponents(header).length,3);
 assert.equal(wrapper.findAll('[role=separator]').length,3);
 const handle=wrapper.find('[role=separator]');
 const before=Number(handle.attributes('aria-valuenow'));
 await handle.trigger('keydown',{key:'ArrowRight'});
 assert.equal(Number(wrapper.find('[role=separator]').attributes('aria-valuenow')),before+10);
 assert.match(wrapper.text(),/result-1/);
 assert.doesNotMatch(wrapper.text(),/result-12/);
 await vue.nextTick();
 // Drive real pagination control through its component event.
 wrapper.findComponent(arco.Pagination).vm.$emit('change',2);
 await vue.nextTick();
 assert.match(wrapper.text(),/result-12/);
 wrapper.unmount();
});
