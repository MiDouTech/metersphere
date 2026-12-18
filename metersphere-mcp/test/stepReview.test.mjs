import test from "node:test";
import assert from "node:assert/strict";
import { executionPackageTools } from "../dist/tools/executionPackages.js";

const tool=executionPackageTools.find(t=>t.name.endsWith(".contract_v2"));
const contentHash="1".repeat(64), policyHash="2".repeat(64);
const stepCheck={originalStepNum:1,stepRef:"3".repeat(64),contentHash,policyHash,
  path:"EQUIVALENT",conditionsChecked:true};
const args={caseId:"c",projectId:"p",stepCheck};
const contract={contentHash,policyHash,supported:true,case:{caseId:"c",projectId:"p",
  steps:[{desc:"打开菜单",expected:"显示状态"}]}};
const call=(data,input=args)=>tool.handler({callNativeTool:async (name,body)=>{
  assert.deepEqual(body.stepCheck,stepCheck);
  return {content:[{type:"text",text:JSON.stringify(data)}]};
}},input);

test("a step check requires a matching server review, never falls back to optimistic guidance",async()=>{
  for(const review of [undefined,{next:"VERIFY_CURRENT_OUTCOME",outcomeVerified:true},
    {next:"PASS",outcomeVerified:false}]) {
    const failed=await call({...contract,stepReview:review});
    assert.equal(failed.isError,true);
    assert.equal(JSON.parse(failed.content[0].text).code,"PREPARATION_UNAVAILABLE");
  }
  for (const next of ["RESELECT_ORIGINAL_STEP","RESTORE_ORIGINAL_PATH","REFRESH_CHANGED_CONTRACT","REVIEW_EQUIVALENCE"]){
    const response=await call({...contract,stepReview:{next,outcomeVerified:false}});
    assert.equal(JSON.parse(response.content[1].text).localExecutionHint.next,next);
  }
});
test("an acceptable path cannot suppress a preparation gap",async()=>{
  const response=await call({...contract,stepReview:{next:"VERIFY_CURRENT_OUTCOME",outcomeVerified:false},
    preparation:{planId:"plan",requirements:[{caseId:"c",status:"UNDECLARED"}],dataVerified:false,hasMore:false}},
    {...args,planId:"plan"});
  assert.equal(JSON.parse(response.content[1].text).localExecutionHint.next,"CHECK_PREREQUISITE_WITHOUT_ASSUMING_DATA");
});
