import { test } from "node:test";
import assert from "node:assert/strict";
import { caseAssetTools } from "../dist/tools/caseAssets.js";
import { dataAssetTools } from "../dist/tools/dataAssets.js";

const reply = value => ({ content: [{ type: "text", text: JSON.stringify(value) }] });
const hint = result => JSON.parse(result.content[1].text).localExecutionHint;
const args = { action: "reuse_search", sourceProjectId: "p", data: {platform:"Shop"}, previewCount: 2 };
const list = ["1","2","3"].map(id => ({id,catalogId:"source"+id,name:"same",action:"case_delete"}));
test("bounded comparison uses whitelisted detail reads and does not forward local flags or private extra fields", async () => {
  const calls = [];
  const result = await caseAssetTools[0].handler({callNativeTool: async (name, input) => {
    assert.equal(name,caseAssetTools[0].name);
    calls.push(input);
    if(input.action==="reuse_search") return reply({list});
    return reply({id:input.id,caseEditType:"TEXT",textDescription:"Spend",prerequisite:input.id==="1"?"99":"100",
      expectedResult:input.id==="1"?"declined":"x".repeat(641),privateMetadata:"secret"});
  }},args);
  assert.deepEqual(calls,[{action:"reuse_search",sourceProjectId:"p",data:{platform:"Shop"}},
    ...["1","2"].map(id=>({action:"case_detail",sourceProjectId:"p",catalogId:"source"+id,id}))]);
  const {previews}=hint(result);
  assert.equal(previews[0].expectedResult,"declined");
  assert.equal(previews[1].truncated,true);
  assert.equal(previews[1].next,"RECHECK_SOURCE");
  assert.equal(previews[1].expectedResult.length,640);
  assert.ok(!result.content[1].text.includes("secret"));
});
test("invalid preview settings never mutate, errors stop the chain, mismatched details are excluded",async()=>{
  const failure={isError:true,...reply({code:"DENIED"})};
  const requests=[];
  const client={callNativeTool:async(_, input)=>{
    requests.push(input);
    return input.action==="reuse_search"?reply({list}):failure;
  }};
  for(const override of [{previewCount:4},{action:"case_update"}])
    assert.equal((await caseAssetTools[0].handler(client,{...args,...override})).isError,true);
  assert.equal(requests.length,0);
  assert.equal(await caseAssetTools[0].handler(client,args),failure);
  assert.equal(requests.length,2);
  const bad=await caseAssetTools[0].handler({callNativeTool:async(_,input)=>input.action==="reuse_search"
    ?reply({list}):reply({id:"wrong",caseEditType:"TEXT",prerequisite:"secret"})},args);
  assert.ok(hint(bad).previews.every(item=>item.next==="RECHECK_SOURCE" && !item.prerequisite));
});
test("plan groups only current bindings for manual stock checks and never claims data ready",async()=>{
  const current={revision:"4",declaredRevision:4,status:"REUSABLE",quantity:1,assetId:"a",versionId:"v",currentVersionId:"v"};
  const original=reply({items:[current,{...current,declaredRevision:3},{...current,currentVersionId:"v2"},
    {status:"UNDECLARED"},{status:"STALE_CASE"},{status:"STALE_VERSION"},{...current,quantity:0}],hasMore:true});
  const result=await dataAssetTools[0].handler({callNativeTool:async()=>original},{action:"plan_requirements"});
  assert.equal(result.content[0],original.content[0]);
  assert.deepEqual(hint(result),{pageRowsOneBased:{
    VERIFY_ENVIRONMENT_STOCK_AND_RESERVATION:[1],RECHECK_DATA_BINDING:[2,3,7],
    CHECK_PREREQUISITE_WITHOUT_ASSUMING_DATA:[4],REVIEW_UPDATED_CASE:[5],REVIEW_DATA_VERSION:[6]
  },hasMore:true,dataVerified:false});
});