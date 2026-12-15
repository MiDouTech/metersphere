import { test } from "node:test";
import assert from "node:assert/strict";
import { z } from "zod";
import { caseLibraryTools } from "../dist/tools/caseLibrary.js";

const schema = name => z.object(caseLibraryTools.find(t=>t.name==="metersphere."+name).inputSchema).strict();
test("status adjustments accept all platform outcomes only with confirmation",()=>{
  const update=schema("functional.case.status.update");
  const input={projectId:"p",caseId:"c",requestId:"req",reason:"maintenance",confirm:true,expectedStatusVersion:"a".repeat(64)};
  for(const status of ["PENDING","BLOCKED","SKIP","SUCCESS","ERROR"]) {
    assert.ok(update.safeParse({...input,status}).success);
    assert.ok(!update.safeParse({...input,status,confirm:false}).success);
  }
  assert.ok(!update.safeParse({...input,status:"OTHER"}).success);
});
test("direct execution and asset catalog schema",()=>{
  for (const result of ["BLOCKED","SKIP"]) {
    schema("functional.execution.submit").parse({projectId:"p",caseId:"c",requestId:"r",steps:[{stepNum:1,actual:"maintenance",result}]});
  }
  const catalog=schema("asset.catalog.search");
  assert.ok(!catalog.safeParse({sourceProjectId:"p"}).success);
  catalog.parse({sourceProjectId:"p",assetTypes:["CASE"],limit:5});
});

test("plan and review writes require explicit confirmation",()=>{
  for(const name of ["test_plan.start","test_plan.finish","test_plan.report.generate","test_plan.assignee.batch","case_review.submit"]) {
    const args={projectId:"p",requestId:"r",...(name==="case_review.submit"?{reviewId:"v",caseId:"c",comment:"review",status:"PASS"}:{testPlanId:"t"}),
      ...(name==="test_plan.assignee.batch"?{testPlanCaseIds:["r"],userId:"u"}:{})};
    assert.ok(!schema(name).safeParse(args).success);
    schema(name).parse({...args,confirm:true});
  }
});
test("inspection tools have unique registrations and bounded pages",()=>{
  assert.equal(new Set(caseLibraryTools.map(tool=>tool.name)).size,caseLibraryTools.length);
  for (const name of ["project.members.list","project.version.list","asset.health.check","asset.duplicate.search","asset.dependency.graph"]) {
    const args=name.startsWith("asset.")?{projectId:"p",assetType:"CASE",assetId:"c"}:{projectId:"p"};
    schema(name).parse(args);
    assert.ok(!schema(name).safeParse({...args,page:0}).success);
  }
});
