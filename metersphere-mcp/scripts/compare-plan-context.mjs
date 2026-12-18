// Development-only paired read benchmark. No business values or tokens are emitted.
import assert from "node:assert/strict";
import {performance} from "node:perf_hooks";
import {MeterSphereClient,loadConfig} from "../dist/client.js";
import {testContextTool} from "../dist/tools/testContext.js";

async function run(){
  const config=loadConfig();
  const origin=new URL(config.baseUrl);
  if(!["127.0.0.1","[::1]"].includes(origin.hostname)||origin.username||origin.password||!config.testPlanId)
    throw Error();
  const client=new MeterSphereClient(config);
  const args={projectId:config.projectId,planId:config.testPlanId,pageSize:5};
  const page=()=>client.getTestPlanCases({projectId:args.projectId,testPlanId:args.planId,includeSteps:false,pageSize:5});
  const seed=await page();
  const count=Math.min(3,seed.cases.length);
  assert.ok(count);
  const before=async()=>{
    const rows=await page();
    const results=[rows];
    for(const item of rows.cases.slice(0,count)){
      const response=await client.callNativeTool("metersphere.functional.execution.contract_v2",
        {projectId:args.projectId,planId:args.planId,caseId:item.caseId});
      assert.ok(!response.isError);
      results.push(JSON.parse(response.content[0].text));
    }
    return results;
  };
  const after=async extra=>{
    const result=await testContextTool.handler(client,{...args,...extra});
    assert.ok(!result.isError);
    return JSON.parse(result.content[0].text);
  };
  const rows=[];
  async function measure(label,fn){
    const start=performance.now();
    const value=await fn();
    const ms=performance.now()-start;
    rows.push({label,ms:Math.round(ms),bytes:Buffer.byteLength(JSON.stringify(value))});
    return value;
  }
  for(let i=0;i<8;i++){
    const first=i%2===0?await measure("separate",before):null;
    const next=await measure("aggregate",()=>after({detailCount:count}));
    const old=first??await measure("separate",before);
    assert.deepEqual(next.cases.map(c=>c.relationId),old[0].cases.map(c=>c.testPlanCaseId));
    assert.equal(next.details.length,count);
    next.details.forEach((d,j)=>{
      for(const key of ["case","contentHash","policyHash"])assert.deepEqual(d.definition[key],old[j+1][key]);
      assert.deepEqual(d.preparation,old[j+1].preparation);
    });
    if(i===0){
      const delta=await measure("refresh",()=>after({focus:next.details.map(d=>d.relationId),known:next.details.map(d=>d.revision)}));
      assert.equal(delta.details.length,count);
      assert.ok(delta.details.every(d=>d.unchanged&&!d.definition&&d.preparation));
    }
  }
  console.log(JSON.stringify({scope:"local plan reads only",count,rows}));
}
run().catch(()=>{console.error("Plan comparison stopped. Check isolated configuration, case scope and service logs.");process.exitCode=1;});
