import test from "node:test";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { randomUUID } from "node:crypto";
import { prepareDataTool } from "../dist/tools/prepareData.js";

const base={projectId:"p",caseId:"c",environmentId:"lab"};
const hash="a".repeat(64);
const definition={supported:true,contentHash:hash,policyHash:hash,
  case:{caseId:"c",projectId:"p",steps:[{desc:"test",expected:"ok"}]}};
const reply=value=>({content:[{type:"text",text:JSON.stringify(value)}]});
const read=result=>JSON.parse(result.content[0].text);
const client={serviceUrl:"https://msp.invalid",callNativeTool:async (name,args)=>{
  if(!name.endsWith("contract_v2"))return reply({projectId:"p",userId:"u"});
  if(!args.dataCheck)return reply(definition);
  assert.ok(!("reservedRefs" in args));
  const {required,reserved,environmentId}=args.dataCheck;
  const missing=reserved===undefined?undefined:Math.max(0,required-reserved);
  const next=!required?"READ_PREREQUISITE":reserved===undefined?"CHECK_LIVE_STOCK":missing?"PREPARE_SHORTFALL":"VERIFY_RESERVED_DATA";
  return reply({...definition,dataPreparation:{environmentId,next,required,missing,dataVerified:false}});
}};

test("AI path treats missing inventory as unknown and deduplicates reservations",async()=>{
  const plan=async fields=>read(await prepareDataTool.handler(client,{...base,action:"plan",...fields}));
  assert.equal((await plan({})).next,"READ_PREREQUISITE");
  assert.equal((await plan({required:3})).next,"CHECK_LIVE_STOCK");
  const x=await plan({required:3,reservedRefs:["a","a","b"]});
  assert.equal(x.missing,1);
  assert.deepEqual(x.routes,["AI_UI_DB","BATCH_API"]);
  assert.equal(x.dataVerified,false);
  assert.equal((await plan({required:1,reservedRefs:["one"]})).next,"VERIFY_RESERVED_DATA");
  assert.equal((await plan({required:0})).code,"DATA_PREPARATION_INPUT");
  assert.equal((await plan({sql:"private-secret"})).code,"DATA_PREPARATION_INPUT");
});

async function lab(t) {
  const dir=await mkdtemp(join(tmpdir(),"msp-local-"));
  const previous=process.env;
  process.env={...previous,MS_DATA_PREP_ROOT:dir};
  delete process.env.MS_DATA_PREP_BUSINESS_TOKEN;
  const args={...base,scenarioId:"order"};
  const inventory={...args,requestId:randomUUID(),state:"NOT_STARTED",reservedRefs:["one"],createdRefs:[]};
  const state={inventory,posts:[],headers:[],mode:"ok"};
  const server=createServer(async(req,res)=>{
    state.headers.push(req.headers);
    if (req.method==="POST") {
      let raw="";for await(const part of req)raw+=part;
      state.posts.push(JSON.parse(raw));
      if(state.mode==="drop"){req.socket.destroy();return;}
      if(state.mode==="redirect"){res.writeHead(307,{location:"/other"});return res.end();}
      inventory.createdRefs=state.mode==="partial"?["two"]:["two","three"];
      inventory.state=state.mode==="partial"?"PARTIAL":"COMPLETE";
      return res.end("private-secret");
    }
    if(req.url!=="/stock?requestId="+inventory.requestId){res.writeHead(404);return res.end();}
    res.end(JSON.stringify(inventory));
  });
  await new Promise(resolve=>server.listen(0,"127.0.0.1",resolve));
  t.after(async()=>{process.env=previous;server.closeAllConnections();server.close();await rm(dir,{recursive:true,force:true});});
  const root="http://127.0.0.1:"+server.address().port;
  const approve=changes=>writeFile(join(dir,"scenario-order.json"),JSON.stringify({...args,userId:"u",mspUrl:client.serviceUrl,
    contentHash:hash,policyHash:hash,requestId:inventory.requestId,required:3,expiresAt:Date.now()+30000,testOnly:true,
    createUrl:root+"/create",inventoryUrl:root+"/stock",...changes}));
  await approve({});
  const call=async(action,fields={})=>{
    const result=await prepareDataTool.handler(state.client ?? client,{...args,action,...fields});
    assert.doesNotMatch(JSON.stringify(result),/private-secret|127\.0\.0\.1/);
    return read(result);
  };
  const preview=async()=>await call("preview_batch");
  const create=previewHash=>call("create_batch",{confirm:true,previewHash});
  return {state,approve,call,preview,create};
}

test("approved batch creates only the shortfall and reconciles concurrent and repeated calls",async t=>{
  const {state,call,preview,create}=await lab(t);
  const x=await preview();assert.equal(x.quantity,2);
  assert.equal((await call("create_batch",{previewHash:x.previewHash})).stage,"INPUT");
  assert.equal((await create(hash)).stage,"CONFIRMATION");
  await Promise.all([create(x.previewHash),create(x.previewHash)]);
  const check=await call("check_batch");
  assert.equal(check.next,"VERIFY_BUSINESS_STATE");
  assert.equal(check.dataVerified,false);
  assert.equal(check.observed,3);
  state.inventory.reservedRefs=["another"];
  assert.equal((await call("check_batch")).next,"RECONCILE_ONLY");
  await create(x.previewHash);
  assert.equal(state.posts.length,1);
  assert.equal(state.posts[0].quantity,2);
  assert.ok(state.headers.every(h=>!h.authorization));
  assert.ok(state.headers.some(h=>h["idempotency-key"]===x.requestId));
});

for(const mode of ["drop","partial","redirect"])test("no automatic resubmission after "+mode,async t=>{
  const {state,preview,create,call}=await lab(t);state.mode=mode;
  const x=await preview();
  assert.equal((await create(x.previewHash)).next,"RECONCILE_ONLY");
  assert.equal((await create(x.previewHash)).next,"RECONCILE_ONLY");
  assert.equal((await call("check_batch")).next,"RECONCILE_ONLY");
  assert.equal(state.posts.length,1);
});

test("invalid approval, stock, plan and cross-user binding never dispatch",async t=>{
  const {state,approve,preview,create,call}=await lab(t);
  const x=await preview();
  state.inventory.reservedRefs=["changed"];
  assert.equal((await create(x.previewHash)).stage,"CONFIRMATION");
  state.inventory.reservedRefs=["one","one"];
  assert.equal((await preview()).stage,"INVENTORY");
  assert.equal((await call("preview_batch",{planId:"wrong"})).stage,"CONTRACT");
  for(const fields of [{userId:"other"},{expiresAt:0},{contentHash:"b".repeat(64)},{testOnly:false},{environmentId:"other"}]){
    await approve(fields);assert.equal((await preview()).stage,"APPROVAL");
  }
  assert.equal(state.posts.length,0);
});
test("a shared version change after preview blocks creation and discloses no endpoint",async t=>{
  const {state,approve,preview,create,call}=await lab(t);
  const recipeBinding={recipeKey:"mall.order.refund",id:"cfg",version:1};
  await approve({recipeBinding});
  const recipe={route:"BATCH_API",scenarioId:"order",conditions:"可用",operation:"调用已批准场景",
    verification:"核对订单状态",cleanup:"清理订单",readbackConfirmed:true,enabled:true,
    validUntil:Date.now()+60000,maxQuantity:10,setupSeconds:3,secondsPerRecord:1};
  const entry={recipe,id:"cfg",version:1,estimatedSeconds:5};
  const reuse={candidates:[entry],suggestedRoute:"BATCH_API",basis:"OPERATOR_ESTIMATE",executionAuthorized:false};
  state.client={...client,callNativeTool:async(name,args)=>{
    if (!args.dataCheck)return client.callNativeTool(name,args);
    assert.equal(args.dataCheck.recipeKey,recipeBinding.recipeKey);
    assert.deepEqual(args.dataCheck.availableRoutes,["BATCH_API"]);
    return reply({...definition,dataPreparation:{next:"PREPARE_SHORTFALL",environmentId:"lab",missing:2,reuse}});
  }};
  const p=await preview();
  assert.equal(p.quantity,2);
  entry.version=2;
  assert.equal((await create(p.previewHash)).stage,"RECIPE");
  assert.equal(state.posts.length,0);
  await approve({recipeBinding:{...recipeBinding,version:2}});
  const updated=await preview();
  assert.notEqual(updated.previewHash,p.previewHash);
  const result=await create(updated.previewHash);
  assert.equal(result.observed,3);
  assert.equal(result.feedbackStatus,"RECORDED");
  assert.equal((await call("check_batch")).feedbackStatus,"DUPLICATE");
  assert.equal(state.posts.length,1);
});

test("pending writes learn only from terminal reconciled failure with matching stock",async t=>{
  const {state,approve,preview,create,call}=await lab(t);
  const recipeBinding={recipeKey:"mall.order.refund",id:"cfg",version:1};
  await approve({recipeBinding});
  const recipe={route:"BATCH_API",scenarioId:"order",conditions:"available",operation:"call approved scenario",
    verification:"verify state",cleanup:"cleanup",readbackConfirmed:true,enabled:true,
    validUntil:Date.now()+60000,maxQuantity:10,setupSeconds:3,secondsPerRecord:1};
  const reuse={candidates:[{recipe,id:"cfg",version:1,estimatedSeconds:5}],
    suggestedRoute:"BATCH_API",basis:"OPERATOR_ESTIMATE",executionAuthorized:false};
  state.client={...client,callNativeTool:async(name,args)=>{
    if (!args.dataCheck)return client.callNativeTool(name,args);
    return reply({...definition,dataPreparation:{next:"PREPARE_SHORTFALL",environmentId:"lab",required:3,
      dataVerified:false,missing:2,reuse}});
  }};
  state.mode="drop";
  const p=await preview();
  assert.equal((await create(p.previewHash)).next,"RECONCILE_ONLY");
  assert.equal((await call("check_batch")).feedbackStatus,undefined);
  state.inventory.state="FAILED";
  state.inventory.reservedRefs=["different"];
  assert.equal((await call("check_batch")).feedbackStatus,undefined);
  state.inventory.reservedRefs=["one"];
  assert.equal((await call("check_batch")).feedbackStatus,"RECORDED");
  assert.equal((await call("check_batch")).feedbackStatus,"DUPLICATE");
  const plan=read(await prepareDataTool.handler(state.client,{...base,action:"plan",required:3,reservedRefs:["one"],
    recipeKey:recipeBinding.recipeKey,availableRoutes:["BATCH_API"]}));
  assert.equal(plan.reuse.candidates[0].experience.failures,1);
  assert.equal(state.posts.length,1);
});

test("multiple requirements retain plan, select exact binding and never combine inventory or approvals",async t=>{
  const {state,approve,call}=await lab(t);
  const planId="plan";
  const row={caseId:"c",assetId:"A",versionId:"V",currentVersionId:"V",revision:14,declaredRevision:14,quantity:3,status:"REUSABLE"};
  const other={...row,assetId:"B",quantity:4};
  const preparation={planId,requirements:[row,other],hasMore:false,dataVerified:false};
  state.client={...client,callNativeTool:async(name,args)=>{
    if (!name.endsWith("contract_v2"))return client.callNativeTool(name,args);
    assert.equal(args.planId,planId);
    return reply({...definition,preparation,dataPreparation:{next:args.dataCheck?"REVIEW_EACH_REQUIREMENT":"CHECK_LIVE_STOCK",
      environmentId:args.dataCheck?.environmentId,dataVerified:false}});
  }};
  const plan=async fields=>read(await prepareDataTool.handler(state.client,{...base,action:"plan",planId,...fields}));
  const list=await plan();
  assert.equal(list.next,"REVIEW_EACH_REQUIREMENT");
  assert.equal(list.requirements.length,2);
  const requirement=list.requirements[0].requirement;
  const second=list.requirements[1].requirement;
  assert.equal((await plan({requirement})).next,"CHECK_LIVE_STOCK");
  assert.equal((await plan({requirement,reservedRefs:["one","one"]})).missing,2);
  assert.equal((await plan({requirement:second,reservedRefs:["one"]})).missing,3);
  assert.equal((await plan({requirement:{...requirement,revision:1}})).next,"RECHECK_DATA_BINDING");
  assert.equal((await call("preview_batch",{planId,requirement})).stage,"APPROVAL");
  await approve({planId,requirement});
  assert.equal((await call("preview_batch",{planId,requirement:second})).stage,"APPROVAL");
  const preview=await call("preview_batch",{planId,requirement});
  assert.equal(preview.quantity,2);
  const fields={planId,requirement,confirm:true,previewHash:preview.previewHash};
  other.currentVersionId="new";
  assert.equal((await call("create_batch",fields)).createAllowed,false);
  other.currentVersionId="V";
  preparation.hasMore=true;
  assert.equal((await call("create_batch",fields)).createAllowed,false);
  preparation.hasMore=false;
  assert.equal(state.posts.length,0);
  assert.equal((await call("create_batch",fields)).next,"VERIFY_BUSINESS_STATE");
  assert.equal((await call("check_batch",{planId,requirement})).observed,3);
  row.versionId="new";
  assert.equal((await call("check_batch",{planId,requirement})).next,"RECONCILE_ONLY");
  assert.equal(state.posts.length,1);
});
