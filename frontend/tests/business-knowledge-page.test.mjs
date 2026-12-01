import * as vue from 'vue';
import ts from 'typescript';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';
import {parse,compileScript} from 'vue/compiler-sfc';
const source=readFileSync(new URL('../src/views/test-asset/business-assets.vue',import.meta.url),'utf8');
const js=ts.transpileModule(compileScript(parse(source).descriptor,{id:'knowledge'}).content,{compilerOptions:{module:ts.ModuleKind.CommonJS}}).outputText;
function mount(legacy=false){
 const route=vue.reactive({query:{}});const app=vue.reactive({currentOrgId:'org',currentProjectId:'project'});
 const detail={id:'asset',currentVersionId:'v2',versions:[{id:'v1',versionNo:1,snapshot:{knowledge:{classification:{},branches:[]}}},{id:'v2',versionNo:2,snapshot:{knowledge:{classification:{},branches:[]}}}]};
 if(legacy) detail.versions[1].snapshot={schemaVersion:'1.0',title:'Legacy title',scope:{systemKey:'system',moduleKey:'module',flowKey:'flow',pageKeys:['page']},document:{format:'markdown',content:'Original body <script>unsafe</script>'},branches:[{branchKey:'b',title:'Refund branch',understandingStatus:'OBSERVED',evidenceRefs:['evidence-1']}]};
 const requests=[];let delayed;const api={getBusinessAsset:async(...args)=>{requests.push(args);return delayed ? delayed : structuredClone(detail);},listBusinessAssets:async()=>[]};
 const exports={};const require=name=>{
 if(name==='vue')return vue;
 if(name==='vue-router')return {useRoute:()=>route,useRouter:()=>({push(){}})};
 if(name.includes('modules/app'))return {default:()=>app};
 if(name.includes('business-assets'))return api;
 if(name.includes('permission'))return {hasAnyPermission:()=>true};
 if(name.includes('businessAssetTree'))return {businessAssetTree:()=>[],matchesBusinessCategory:()=>true};
 if(name.includes('businessAssetError'))return {default:()=> 'error'};
 if(name==='@arco-design/web-vue')return {Message:{success(){}}};
 return {};
 };
 vm.runInNewContext(js,{require,exports,crypto:globalThis.crypto,structuredClone});
 let state;const renderer=vue.createRenderer({patchProp(){},insert(){},remove(){},createElement:()=>({}),createText:()=>({}),createComment:()=>({}),setText(){},setElementText(){},parentNode(){},nextSibling(){}});
 const component={setup(){state=exports.default.setup({}, {expose(){}});return ()=>vue.h('div');}};
 const mounted=renderer.createApp(component);mounted.mount({});return {state,route,app,mounted,requests,delay:p=>delayed=p};
}
test('mounted page creates and edits structured knowledge, follows exact cited version',async()=>{
 const {state:s,mounted}=mount();s.createKnowledge();assert.equal(s.knowledgeVisible.value,true);assert.equal(s.knowledgeBase.value,0);
 await s.editKnowledge({id:'asset'});assert.equal(s.knowledgeVersion.value.id,'v2');
 await s.openReferencedVersion({assetId:'asset',versionId:'v1'});assert.equal(s.current.value.id,'v1');assert.equal(s.detailVisible.value,true);
 await s.openReferencedVersion({assetId:'asset',versionId:'missing'});assert.equal(s.detail.value,undefined);assert.equal(s.detailError.value,'error');mounted.unmount();
});
test('mounted route edits requested immutable version using current base',async()=>{const {state:s,route,mounted}=mount();route.query={assetId:'asset',versionId:'v1'};await s.editSelectedVersion();assert.equal(s.knowledgeVersion.value.id,'v1');assert.equal(s.knowledgeBase.value,2);assert.equal(s.knowledgeVisible.value,true);mounted.unmount();});
test('template wiring keeps knowledge default, migration and records separate, names share detail action',()=>{assert.match(source,/key="understanding"/);assert.match(source,/key="reuse"/);assert.match(source,/@version="openReferencedVersion"/);assert.match(source,/<KnowledgeMigration/);assert.equal((source.match(/@click="open\(record\)"/g)||[]).length,2);assert.match(source,/历史格式已保存为隔离草稿/);assert.doesNotMatch(source,/current\?\.snapshot\.document\.content/);});

test('mounted basis navigation forwards precise record ID; migration completion refreshes detail', async()=>{const {state:s,mounted}=mount();s.openBasisRecord('record-123');assert.equal(s.basisRecordId.value,'record-123');assert.equal(s.detailTab.value,'reuse');await s.open({id:'asset'});await s.migrationCompleted();assert.equal(s.detail.value.id,'asset');assert.match(source,/:initial-record-id="basisRecordId"/);assert.match(source,/@completed="migrationCompleted"/);assert.match(source,/data-index="reuseRecordCount"/);assert.match(source,/recentVerification\?\.latestStatus/);mounted.unmount();});

test('details use current project and late project responses cannot repopulate',async()=>{const m=mount();await m.state.open({id:'asset'});assert.equal(m.requests.at(-1)[0],'project');let resolve;m.delay(new Promise(r=>resolve=r));const pending=m.state.open({id:'asset'});m.app.currentProjectId='next';await vue.nextTick();resolve({id:'old',versions:[],relations:[{sourceId:'old'}]});await pending;assert.equal(m.state.detail.value,undefined);assert.equal(m.state.detailVisible.value,false);m.mounted.unmount();});

test('mounted legacy detail retains document branches and evidence and opens isolated editor', async()=>{
 const {state:s,mounted}=mount(true);
 await s.open({id:'asset'});
 assert.equal(s.legacySnapshot.value.title,'Legacy title');
 assert.match(s.legacySnapshot.value.document.content,/Original body/);
 assert.equal(s.legacySnapshot.value.branches[0].title,'Refund branch');
 s.openEvidence(s.legacySnapshot.value.branches[0].evidenceRefs[0]);
 assert.equal(s.selectedEvidence.value,'evidence-1');assert.equal(s.evidenceVisible.value,true);
 await s.editKnowledge({id:'asset'});
 assert.equal(s.editorVisible.value,true);assert.equal(s.knowledgeVisible.value,false);
 assert.equal(s.form.value.title,'Legacy title');assert.equal(s.form.value.baseVersion,2);
 assert.equal(s.form.value.branches[0].evidenceRefs[0],'evidence-1');
 assert.match(source,/@click="openEvidence\(id\)"/);
 assert.match(source,/legacySnapshot.document.content/);assert.doesNotMatch(source,/v-html/);
 mounted.unmount();
});
