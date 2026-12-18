import test from "node:test";
import assert from "node:assert/strict";
import { findPreparationTool, rememberPreparationTool, readAdvice } from "../dist/tools/preparationRecipe.js";
import { prepareDataTool } from "../dist/tools/prepareData.js";

const key = "mall.order.refund";
const recipe = { route:"UI", conditions:"已付款", operation:"打开订单列表", verification:"核对订单状态",
  cleanup:"关闭测试订单", setupSeconds:10, secondsPerRecord:5, maxQuantity:20,
  enabled:true, validUntil:Date.now()+600000, readbackConfirmed:true };
const args = { projectId:"p",environmentId:"qa",recipeKey:key,confirm:true,recipe };
const reply = data=>({content:[{type:"text",text:JSON.stringify(data)}]});
const read = result=>JSON.parse(result.content[0].text);
const candidate = {recipe,id:"ref",version:1,estimatedSeconds:20};
const advice = {basis:"OPERATOR_ESTIMATE",executionAuthorized:false,suggestedRoute:"UI",candidates:[candidate]};

test("only confirmed redacted methods are shared, never live records or arbitrary values",async()=>{
  const calls=[];
  const client={callNativeTool:async(name,body)=>{calls.push({name,body});return reply({id:"ref",version:1});}};
  for(const fields of [{confirm:false},{recordIds:["secret"]},{expectedVersion:2},{recipe:{...recipe,readbackConfirmed:false}},
    ...["https://example.invalid","SELECT * from orders","12345678901","token","密码"].map(operation=>({recipe:{...recipe,operation}})),
    {recipe:{...recipe,route:"BATCH_API"}},{recipe:{...recipe,validUntil:1}}]){
    const result=await rememberPreparationTool.handler(client,{...args,...fields});
    assert.equal(result.isError,true);
    assert.doesNotMatch(JSON.stringify(result),/secret|example.invalid|SELECT/);
  }
  assert.equal(calls.length,0);
  const saved=await rememberPreparationTool.handler(client,args);
  assert.equal(read(saved).executionAuthorized,false);
  assert.equal(calls[0].name,"metersphere.shared_configuration.save");
  assert.equal(calls[0].body.systemKey,"MSP-PREP/"+key);
  assert.equal(calls[0].body.expectedVersion,0);
});

test("a stale or unrelated slot cannot be overwritten, failures disclose no private message",async()=>{
  let writes=0;
  const client={callNativeTool:async name=>{
    if(name.endsWith(".list"))return reply([{id:"ref",systemKey:"MSP-PREP/"+key,environmentKey:"qa",
      name:"UI",kind:"PLAIN",currentVersion:2}]);
    writes++;
    return {...reply({code:"CONFIGURATION_KEY_UNAVAILABLE",message:"private-secret"}),isError:true};
  }};
  for(const fields of [{expectedVersion:1},{environmentId:"other"},{recipeKey:"mall.order.other"}]){
    assert.equal(read(await rememberPreparationTool.handler(client,{...args,id:"ref",expectedVersion:2,...fields})).stage,"CHECK_VERSION");
  }
  assert.equal(writes,0);
  const failed=read(await rememberPreparationTool.handler(client,{...args,id:"ref",expectedVersion:2}));
  assert.equal(failed.reason,"CONFIGURATION_KEY_UNAVAILABLE");
  assert.doesNotMatch(JSON.stringify(failed),/private-secret/);
  assert.equal(writes,1);
});

test("recommendations must match estimates, limits and available tools",()=>{
  assert.equal(readAdvice(advice,["UI"],2).suggestedRoute,"UI");
  assert.throws(()=>readAdvice(advice,["DATABASE"],2));
  assert.throws(()=>readAdvice(advice,["UI"],1));
  assert.throws(()=>readAdvice({...advice,executionAuthorized:true},["UI"],2));
  for(const fields of [{maxQuantity:1},{enabled:false},{validUntil:1}]){
    assert.throws(()=>readAdvice({...advice,candidates:[{...candidate,recipe:{...recipe,...fields}}]},["UI"],2));
  }
});

test("plan requests exact capability and scope and cannot silently accept missing reuse advice",async()=>{
  const params={caseId:"c",projectId:"p",environmentId:"qa",action:"plan",required:3,
    reservedRefs:["one","one"],recipeKey:key,availableRoutes:["UI"]};
  const guide={environmentId:"qa",required:3,missing:2,next:"PREPARE_SHORTFALL",dataVerified:false,reuse:advice};
  const client={callNativeTool:async(name,body)=>{
    assert.deepEqual(body.dataCheck,{environmentId:"qa",required:3,reserved:1,recipeKey:key,availableRoutes:["UI"]});
    return reply({case:{projectId:"p",caseId:"c",steps:[{desc:"a",expected:"b"}]},
      supported:true,contentHash:"a".repeat(64),dataPreparation:guide});
  }};
  const result=read(await prepareDataTool.handler(client,params));
  assert.equal(result.reuse.suggestedRoute,"UI");
  assert.equal(result.createAllowed,false);
  delete guide.reuse;
  assert.equal((await prepareDataTool.handler(client,params)).isError,true);
});
test("discovery returns only matching metadata, grouping methods and excluding other environments",async()=>{
  const row={environmentKey:"qa",kind:"PLAIN",systemKey:"MSP-PREP/"+key,name:"UI",value:"private-secret"};
  const rows=[row,{...row,name:"DATABASE"},{...row,name:"BATCH_API",environmentKey:"dev"},
    {...row,systemKey:"MSP-PREP/mall.order.other"},{...row,name:"BATCH_API",kind:"SECRET"},
    {...row,systemKey:"MSP-PREP/mall.order.token"},{...row,systemKey:"other"}];
  const client={callNativeTool:async(name,body)=>{
    assert.equal(name,"metersphere.shared_configuration.list");
    assert.deepEqual(body,{sourceProjectId:"p"});
    return reply(rows);
  }};
  const query={projectId:"p",environmentId:"qa",keyword:"REFUND"};
  const found=read(await findPreparationTool.handler(client,query));
  assert.deepEqual(found.items,[{recipeKey:key,recordedRoutes:["DATABASE","UI"]}]);
  assert.equal(found.executionAuthorized,false);
  assert.doesNotMatch(JSON.stringify(found),/private-secret/);
  for(let i=0;i<22;i++)rows.push({...row,systemKey:"MSP-PREP/mall.order.refund"+i});
  assert.equal(read(await findPreparationTool.handler(client,query)).hasMore,true);
  assert.equal(read(await findPreparationTool.handler(client,{...query,page:2})).items.length,3);
});
