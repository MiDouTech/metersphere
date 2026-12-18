import test from "node:test";
import assert from "node:assert/strict";
import { testKnowledgeTools, readTestKnowledge } from "../dist/tools/testKnowledge.js";
const reply=value=>({content:[{type:"text",text:JSON.stringify(value)}]});
const read=result=>JSON.parse(result.content[0].text);
const [knowledge,experience,data]=testKnowledgeTools;
const body={title:"退款",businessScope:"订单",businessGoal:"退款到账",process:"订单详情",preconditions:["已支付"],
  businessRules:["原路退回","【异常经验】重复提交需先回查"],relatedProcesses:[],
  operations:[{operationKey:"refund",title:"退款",steps:[{stepKey:"a",title:"提交",content:"申请退款",expectedCheckpoint:"待审核"}]}]};
const projectId="p";
test("knowledge searches visible versioned schema3 only and splits six categories without execution fields",async()=>{
  const item={projection:"KNOWLEDGE",id:"A",title:"退款",schemaVersion:"3.0",currentVersionId:"V"};
  const client={callNativeTool:async(name,args)=>{
    assert.equal(args.sourceProjectId,"p");
    if(name.endsWith(".search"))return reply([item,{...item,id:"B",migrationRequired:true},{...item,id:"C",schemaVersion:"2.0"}]);
    assert.equal(name,"metersphere.business_asset.knowledge_get");
    assert.equal(args.includeExecutionFacts,false);
    return reply({...item,assetId:"A",versionId:"V",knowledge:{...body,actualInputs:"private"},scope:{pageKeys:["list"]}});
  }};
  const result=await readTestKnowledge(client,{projectId,keyword:"退款"});
  assert.equal(result.items.length,1);
  assert.equal(result.excluded,2);
  const {assetId,versionId}=result.items[0];
  const doc=read(await knowledge.handler(client,{projectId,assetId,versionId}));
  assert.deepEqual(doc.businessRules,["原路退回"]);
  assert.equal(doc.exceptions.length,1);
  assert.deepEqual(doc.navigation.pageKeys,["list"]);
  assert.equal(doc.operations[0].steps[0].content,"申请退款");
  assert.equal(doc.checks[0].expectedCheckpoint,"待审核");
  assert.equal(doc.preconditions[0],"已支付");
  assert.equal(doc.executionAuthorized,false);
  assert.doesNotMatch(JSON.stringify(doc),/private/);
  for(const bad of [{assetId:"wrong"},{assetId,versionId:"wrong"},{versionId},{projectId:"wrong"}])
    assert.equal((await knowledge.handler(client,{projectId,...bad})).isError,true);
  assert.equal(data.name,"metersphere.test.data");
});

test("experience validates metadata pagination, stable source, confirmation and unknown receipt",async()=>{
  const calls=[];
  const client={callNativeTool:async(name,args)=>{
    calls.push({name,args});
    if (name.endsWith(".list"))return reply({records:[],hasMore:true,nextCursor:"next"});
    if (name.endsWith("request_status"))return reply({status:"NOT_FOUND"});
    if (args.requestId==="lost")throw Error("private-secret");
    return reply({recordId:"R",revision:1,status:"PASS",actualInputs:"private-secret"});
  }};
  const run=args=>experience.handler(client,{projectId,...args});
  const list=read(await run({action:"list",assetId:"A"}));
  assert.equal(list.nextCursor,"next");
  assert.equal(list.hasMore,true);
  const payload={sourceType:"TASK",sourceId:"T",status:"PASS",expectedRevision:0,
    knowledgeRefs:[{assetId:"A",versionId:"V",branchKey:"refund"}]};
  const save={action:"save",confirm:true,requestId:"req",data:payload};
  for(const extra of [{confirm:false},{requestId:undefined},{data:{...payload,steps:[{}]}},
    {data:{...payload,sourceProjectId:"other"}},{data:{...payload,expectedRevision:1}}])
    assert.equal((await run({...save,...extra})).isError,true);
  assert.equal(calls.length,1);
  const done=read(await run(save));
  assert.equal(done.recordId,"R");
  assert.equal(calls[1].name,"metersphere.reuse_record.save");
  assert.equal(calls[1].args.data.sourceId,"T");
  assert.doesNotMatch(JSON.stringify(done),/private/);
  const lost=read(await run({...save,requestId:"lost"}));
  assert.equal(lost.next,"RECONCILE_ONLY");
  assert.doesNotMatch(JSON.stringify(lost),/private/);
  assert.equal(read(await run({action:"check_record",requestId:"lost"})).status,"UNKNOWN");
  assert.equal(calls.filter(x=>x.name.endsWith(".save")).length,2);
});

test("draft validation precedes writes and draft check never publishes or leaks content",async()=>{
  let valid=false;
  const methods=[];
  const client={callNativeTool:async(name,args)=>{
    methods.push(name);
    if(name.endsWith(".validate"))return reply({valid});
    if(name.endsWith(".request_status"))assert.equal(args.operation,"DRAFT");
    return reply({state:"DRAFT",draftId:"D",revision:1,validation:{renderedMarkdown:"private"}});
  }};
  const save={projectId,action:"draft",requestId:"req",confirm:true,data:{schemaVersion:"3.0",expectedRevision:0,knowledge:body}};
  assert.equal((await experience.handler(client,save)).isError,true);
  assert.equal(methods.length,1);
  valid=true;
  assert.equal(read(await experience.handler(client,save)).draftId,"D");
  const receipt=read(await experience.handler(client,{projectId,action:"check_draft",requestId:"req"}));
  assert.equal(receipt.state,"DRAFT");
  assert.doesNotMatch(JSON.stringify(receipt),/private/);
  assert.deepEqual(methods.map(x=>x.split(".").pop()),["validate","validate","draft_save","request_status"]);
});
test("permission errors retain only stable diagnostics and a safe trace",async()=>{
  const client={callNativeTool:async()=>({...reply({code:"AGENT_RESOURCE_NOT_ACCESSIBLE",traceId:"tx-1",message:"private-secret"}),isError:true})};
  for (const response of [await knowledge.handler(client,{projectId,keyword:"退款"}),
      await experience.handler(client,{projectId,action:"list"})]) {
    assert.equal(response.isError,true);
    assert.equal(read(response).traceId,"tx-1");
    assert.equal(read(response).reason,"AGENT_RESOURCE_NOT_ACCESSIBLE");
    assert.doesNotMatch(JSON.stringify(response),/private-secret/);
  }
});

test("data defaults to read-only planning and missing reservations are never zero",async()=>{
  const client={callNativeTool:async(name,args)=>{
    assert.equal(name,"metersphere.functional.execution.contract_v2");
    assert.equal(args.dataCheck.reserved,undefined);
    return reply({case:{projectId,caseId:"c",steps:[{desc:"a",expected:"b"}]},supported:true,contentHash:"a".repeat(64),
      dataPreparation:{environmentId:"qa",required:2,next:"CHECK_LIVE_STOCK",dataVerified:false}});
  }};
  const plan=read(await data.handler(client,{projectId,caseId:"c",environmentId:"qa",required:2}));
  assert.equal(plan.next,"CHECK_LIVE_STOCK");
  assert.equal(plan.createAllowed,false);
});
