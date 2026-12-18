import test from "node:test";
import assert from "node:assert/strict";
import { z } from "zod";
import { caseLibraryTools } from "../dist/tools/caseLibrary.js";

test("organization lookup preserves ambiguity and explicit ID selection", async () => {
  const name="metersphere.organization.members.lookup";
  const tool=caseLibraryTools.find(t=>t.name===name);
  const schema=z.object(tool.inputSchema);
  const args={organizationId:"org",sourceProjectId:"p",name:"李明"};
  for (const invalid of ["", " 李明", "ab\ncd"]) assert.equal(schema.safeParse({...args,name:invalid}).success,false);
  const choices={status:"AMBIGUOUS",candidateUserIds:["a","b"]};
  const client={callNativeTool(key,input){
    assert.equal(key,name);
    assert.equal(input.name,args.name);
    assert.equal(input.sourceProjectId,"p");
    return input.selectedUserId ? {status:"SELECTED",userId:input.selectedUserId} : choices;
  }};
  assert.deepEqual(await tool.handler(client,schema.parse(args)),choices);
  assert.deepEqual(await tool.handler(client,schema.parse({...args,selectedUserId:"b"})),{status:"SELECTED",userId:"b"});
});
