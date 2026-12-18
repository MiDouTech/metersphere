import test from "node:test";
import assert from "node:assert/strict";
import { z } from "zod";
import { caseLibraryTools } from "../dist/tools/caseLibrary.js";

test("association preview, explicit batch confirmation and receipt share the native protocol",async()=>{
  const find=action=>caseLibraryTools.find(t=>t.name==="metersphere.case_association."+action);
  const input={projectId:"p",targetType:"REVIEW",targetId:"review",caseIds:["a","b"],reviewers:["member"]};
  const preview=z.object(find("preview").inputSchema);
  assert.deepEqual(preview.parse(input),input);
  assert.equal(preview.safeParse({...input,caseIds:["a","a"]}).success,false);
  const batch=z.object(find("batch").inputSchema);
  const submission={...input,revision:"a".repeat(64),requestId:"batch-1",confirm:true};
  assert.equal(batch.safeParse({...submission,confirm:false}).success,false);
  const client={callNativeTool:(name,args)=>({name,args})};
  assert.deepEqual(await find("batch").handler(client,batch.parse(submission)),{name:"metersphere.case_association.batch",args:submission});
  const receipt=find("receipt");
  const query={projectId:"p",requestId:"batch-1"};
  assert.deepEqual(await receipt.handler(client,z.object(receipt.inputSchema).parse(query)),{name:"metersphere.case_association.receipt",args:query});
});
