import {test} from "node:test";
import assert from "node:assert/strict";
import {testContextTool as tool} from "../dist/tools/testContext.js";
const input={projectId:"p",planId:"t"};
const page={...input,cases:[{caseId:"c",relationId:"r"}],details:[],hasMore:true};
const reply=value=>({content:[{type:"text",text:JSON.stringify(value)}]});
const parse=res=>JSON.parse(res.content[0].text);
test("malformed context stops before enrichment and hides raw text",async()=>{
 for(const response of [{content:[{type:"text",text:"private diagnostic"}]},reply({...page,details:[null]}),reply({...page,cases:[null]}),{content:[]}]){
  let calls=0;
  const res=await tool.handler({callNativeTool:async()=>{calls++;return response;}},{...input,platform:"web"});
  assert.equal(calls,1);
  assert.equal(res.isError,true);
  assert.deepEqual(parse(res),{code:"INVALID_CONTEXT_RESPONSE"});
 }
});
test("bounded summary forwards no Node enrichment flags",async()=>{
 const actions=[];
 const result=await tool.handler({callNativeTool:async(name,args)=>{
   actions.push(name);
   if(name===tool.name){assert.deepEqual(args,{...input,detailCount:0});return reply(page);}
   if(name==="metersphere.business_asset.search")return reply([]);
   assert.equal(args.action,"reuse_search");
   assert.deepEqual(args.data,{platform:"web",module:"orders"});
   return reply({list:[{catalogId:"cat",id:"1",internal:"unused"}]});
 }},{...input,platform:"web",assetModule:"orders",knowledgeKeyword:"pay",detailCount:0});
 const value=parse(result);
 assert.equal(value.history.list[0].internal,undefined);
 assert.equal(value.knowledge.next,"NO_CURRENT_MATCH");
 assert.equal(value.hasMore,true);
 assert.equal(actions.length,3);
});
test("authorization failure stops enrichment",async()=>{
 let calls=0;
 const denial={...reply({code:"DENIED"}),isError:true};
 const res=await tool.handler({callNativeTool:async()=>{calls++;return denial;}},{...input,module:"orders",platform:"p"});
 assert.equal(res,denial);assert.equal(calls,1);
});
test("no invalid focus, overflow or arbitrary payload forwarded",async()=>{
 for(const fields of [{focus:["r"],detailCount:1},{known:["bad"]},{detailCount:6},{assetModule:"orphan"},{page:0},{confirm:true}])
  assert.equal((await tool.handler({}, {...input,...fields})).isError,true);
});
test("no cross-plan response, optional failure preserves authorized page without raw errors",async()=>{
 const wrong=await tool.handler({callNativeTool:async()=>reply({...page,planId:"not-t"})},input);
 assert.equal(wrong.isError,true);
 const failed=await tool.handler({callNativeTool:async name=>{
  if(name===tool.name)return reply(page);
  throw Error("private diagnostic");
 }},{...input,platform:"app",knowledgeKeyword:"keyword"});
 const value=parse(failed);
 assert.deepEqual(value.cases,page.cases);
 assert.equal(value.history.state,"UNAVAILABLE");assert.equal(value.knowledge.state,"UNAVAILABLE");
 assert.ok(!JSON.stringify(value).includes("private diagnostic"));
});
test("delta remains one call with no implicit extra reads",async()=>{
 const known=["a".repeat(64)];
 let calls=0;
 const value=parse(await tool.handler({callNativeTool:async(name,args)=>{
  calls++;assert.deepEqual(args.known,known);
  return reply({...page,details:[{relationId:"r",revision:known[0],unchanged:true,preparation:{dataVerified:false}}]});
 }},{...input,known,focus:["r"]}));
 assert.equal(calls,1);assert.equal(value.measurement.returnedDefinitions,0);
 assert.equal(value.details[0].preparation.dataVerified,false);
});
