import test from "node:test";
import assert from "node:assert/strict";
import { caseLibraryTools } from "../dist/tools/caseLibrary.js";
import { z } from "zod";

test("binary upload tools require base64 and expose no local path", async () => {
  const cases=[
    {name:"metersphere.functional.import.precheck",args:{projectId:"p",requestId:"import",fileName:"cases.xlsx",base64:"AQID"}},
    {name:"metersphere.functional.attachment.upload.complete",args:{uploadId:"u",fileName:"screen.png",contentType:"image/png",base64:"AQID"}},
    {name:"metersphere.functional.execution.evidence.upload",args:{projectId:"p",caseId:"c",fileName:"screen.png",contentType:"image/png",requestId:"upload",base64:"AQID"}},
  ];
  const requests=[];
  const client={callNativeTool:async(name,args)=>{requests.push({name,args});return {accepted:true};}};
  for(const entry of cases){
    const current=caseLibraryTools.find(tool=>tool.name===entry.name);
    assert.ok(current);
    assert.equal(Object.hasOwn(current.inputSchema,"filePath"),false);
    const schema=z.object(current.inputSchema);
    assert.equal(schema.safeParse(entry.args).success,true);
    assert.equal(schema.safeParse({...entry.args,base64:undefined,filePath:"/etc/passwd"}).success,false);
    assert.deepEqual(await current.handler(client,entry.args),{accepted:true});
  }
  assert.deepEqual(requests,cases.map(entry=>({name:entry.name,args:entry.args})));
});

test("direct submit supports case evidence without client hashes and preserves old requests",()=>{
  const tool=caseLibraryTools.find(x=>x.name.endsWith("execution.submit"));
  const schema=z.object(tool.inputSchema);
  const args={projectId:"p",caseId:"c",contentHash:"a".repeat(64),policyHash:"b".repeat(64),requestId:"submit",steps:[{stepNum:1,actual:"observed",result:"SUCCESS",evidenceIds:["e"]}]};
  assert.equal(schema.safeParse(args).success,true);
  assert.equal(schema.safeParse({...args,policyHash:undefined}).success,true);
  assert.equal(schema.safeParse({...args,steps:[{...args.steps[0],evidenceIds:[]}]}).success,true);
  assert.equal(schema.safeParse({...args,steps:[{...args.steps[0],result:"PASS"}]}).success,false);
  assert.equal(schema.safeParse({...args,steps:[args.steps[0],args.steps[0],{...args.steps[0],stepNum:101}]}).success,true);
  assert.equal(schema.safeParse({...args,steps:Array.from({length:101},()=>args.steps[0])}).success,true);
  assert.equal(schema.safeParse({...args,steps:Array.from({length:1001},()=>args.steps[0])}).success,false);
  assert.equal(schema.safeParse({...args,steps:[{...args.steps[0],stepNum:1001}]}).success,false);
});

 test("new case-scoped evidence schema does not require legacy bindings",()=>{
  const upload=caseLibraryTools.find(x=>x.name.endsWith("execution.evidence.upload"));
  assert.equal(z.object(upload.inputSchema).safeParse({projectId:"p",caseId:"c",requestId:"upload",fileName:"a.png",contentType:"image/png",base64:"AQID"}).success,true);
  const submit=caseLibraryTools.find(x=>x.name.endsWith("execution.submit"));
  assert.equal(z.object(submit.inputSchema).safeParse({projectId:"p",caseId:"c",requestId:"submit",evidenceIds:["e"],steps:[{stepNum:1,actual:"done",result:"SUCCESS"}]}).success,true);
  assert.ok(caseLibraryTools.some(x=>x.name.endsWith("import.followup.options")));
  const commit=caseLibraryTools.find(x=>x.name.endsWith("import.commit"));
  assert.equal(z.object(commit.inputSchema).safeParse({jobId:"j",followup:{policy:"APPEND_EXISTING",targetGroupId:"g",expectedGroupRevision:1}}).success,true);
 });
