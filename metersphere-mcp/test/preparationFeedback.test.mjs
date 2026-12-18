import test from "node:test";
import assert from "node:assert/strict";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { createHash } from "node:crypto";
import { prepareDataTool } from "../dist/tools/prepareData.js";

async function fixture(t) {
  const dir=await mkdtemp(join(tmpdir(),"msp-feedback-"));
  const old=process.env;
  process.env={...old,MS_DATA_PREP_ROOT:dir};
  t.after(async()=>{process.env=old;await rm(dir,{recursive:true,force:true});});
  const args={projectId:"project",caseId:"case",environmentId:"qa",required:2,reservedRefs:[],
    recipeKey:"mall.order.refund",availableRoutes:["UI","DATABASE"]};
  const actor={userId:"operator"};
  const methods=["UI","DATABASE"].map((route,i)=>({
    id:"ref"+i,version:1,recipe:{route,conditions:"已付款",operation:"检查订单",verification:"核对状态",
      cleanup:"清理测试订单",enabled:true,validUntil:Date.now()+60000,readbackConfirmed:true,maxQuantity:4,
      setupSeconds:10+i,secondsPerRecord:5},
  }));
  const client={serviceUrl:"https://private.example",callNativeTool:async(name,params)=>{
    const {projectId,caseId,dataCheck}=params;
    const reply=x=>({content:[{type:"text",text:JSON.stringify(x)}]});
    if(name.endsWith("permissions.get")) return reply({projectId,...actor});
    assert.ok(name.endsWith("contract_v2"));
    assert.ok(!("feedback" in params));
    const {environmentId,required,reserved,availableRoutes}=dataCheck;
    const missing=required-reserved;
    const candidates=methods.filter(x=>availableRoutes.includes(x.recipe.route))
      .map(m=>({...m,estimatedSeconds:m.recipe.setupSeconds+missing*5}));
    return reply({case:{caseId,projectId,steps:[{desc:"a",expected:"b"}]},supported:true,
      contentHash:"a".repeat(64),policyHash:"b".repeat(64),dataPreparation:{environmentId,required,missing,
        dataVerified:false,next:"PREPARE_SHORTFALL",reuse:{basis:"OPERATOR_ESTIMATE",executionAuthorized:false,
          candidates,suggestedRoute:candidates[0].recipe.route}}});
  }};
  const call=async fields=>{
    const result=await prepareDataTool.handler(client,{...args,action:"plan",...fields});
    return JSON.parse(result.content[0].text);
  };
  const feedback=(n,fields={},extra={})=>call({action:"feedback",confirm:true,feedback:{
    route:"UI",id:"ref0",version:1,elapsedMs:2000,outcome:"FAILED",
    evidenceHash:createHash("sha256").update("evidence"+n).digest("hex"),...fields},...extra});
  return {call,feedback,actor,methods,client,file:join(dir,".msp-preparation-v1","samples.json")};
}

test("trusted contract gates manual feedback, separates evidence, and ranks within exact scope",async t=>{
  const {call,feedback,actor,methods,client,file}=await fixture(t);
  assert.equal((await feedback(1,{}, {confirm:false})).stage,"INPUT");
  assert.equal((await feedback(1,{route:"BATCH_API"})).stage,"INPUT");
  assert.equal((await feedback(1,{evidenceHash:"secret"})).stage,"INPUT");
  assert.equal((await feedback(1,{elapsedMs:0})).stage,"INPUT");
  assert.equal((await feedback(1,{version:2})).stage,"FEEDBACK");
  assert.equal((await feedback(1,{}, {availableRoutes:["DATABASE"]})).stage,"FEEDBACK");
  const results=await Promise.all([feedback(1),feedback(1)]);
  assert.deepEqual(results.map(x=>x.status).sort(),["DUPLICATE","RECORDED"]);
  assert.equal((await feedback(1,{outcome:"CONFIRMED"})).status,"CONFLICT");
  assert.equal((await call()).reuse.suggestedRoute,"UI");
  assert.equal((await feedback(2)).status,"RECORDED");
  const plan=await call();
  assert.equal(plan.reuse.suggestedRoute,"DATABASE");
  assert.equal(plan.reuse.basis,"LOCAL_FEEDBACK");
  assert.equal(plan.reuse.candidates[1].experience.failures,2);
  assert.equal(plan.createAllowed,false);
  assert.equal(plan.reuse.executionAuthorized,false);
  assert.doesNotMatch(await readFile(file,"utf8"),/operator|private|order|project|ref0|evidence/);
  for(const fields of [{projectId:"other"},{environmentId:"other"},{recipeKey:"mall.order.pay"},{required:3}])
    assert.equal((await call(fields)).reuse.basis,"OPERATOR_ESTIMATE");
  actor.userId="other";
  assert.equal((await call()).reuse.basis,"OPERATOR_ESTIMATE");
  assert.equal((await feedback(1)).status,"RECORDED");
  actor.userId="operator";
  methods[0].version++;
  assert.equal((await call()).reuse.basis,"OPERATOR_ESTIMATE");
  methods[0].version--;
  client.serviceUrl="https://another.example";
  assert.equal((await call()).reuse.basis,"OPERATOR_ESTIMATE");
});

test("observed fast database readback can win while invalid local history falls back safely",async t=>{
  const {feedback,call,file}=await fixture(t);
  for(const i of [1,2]) assert.equal((await feedback(i,{route:"DATABASE",id:"ref1",outcome:"CONFIRMED"})).status,"RECORDED");
  const plan=await call();
  assert.equal(plan.reuse.suggestedRoute,"DATABASE");
  assert.equal(plan.reuse.candidates[0].experience.medianMs,2000);
  const samples=JSON.parse(await readFile(file,"utf8"));
  await writeFile(file,JSON.stringify(samples.map(x=>({...x,at:1}))));
  assert.equal((await call()).reuse.basis,"OPERATOR_ESTIMATE");
  await writeFile(file,"private-secret");
  assert.equal((await call()).reuse.basis,"OPERATOR_ESTIMATE");
  assert.equal((await feedback(3)).status,"UNAVAILABLE");
});