import {test} from "node:test";
import assert from "node:assert/strict";
import {fileURLToPath} from "node:url";
import {Client} from "@modelcontextprotocol/sdk/client/index.js";
import {StdioClientTransport} from "@modelcontextprotocol/sdk/client/stdio.js";

async function inventory(args) {
  const transport=new StdioClientTransport({
    command:process.execPath,args:[fileURLToPath(new URL("../dist/index.js",import.meta.url)),...args],
    env:{MS_AGENT_TOKEN:"local-test",MS_PROJECT_ID:"fixture",MS_BASE_URL:"http://127.0.0.1:1"},stderr:"pipe",
  });
  const client=new Client({name:"plan-discovery",version:"1.0.0"});
  try {
    await client.connect(transport);
    return (await client.listTools()).tools;
  } finally {await client.close();}
}
test("plan profile publishes execution and recovery tools and preserves default discovery",async()=>{
  const all=await inventory([]), plan=await inventory(["--plan-tools"]);
  const names=plan.map(t=>t.name);
  for(const name of ["prepare","knowledge","experience","data","result","progress","resume"]){
    assert.ok(names.includes("metersphere.test."+name));
  }
  for(const name of ["functional.execution.evidence.upload","functional.execution.get","executor.run","operation.get","case_asset.manage"]){
    assert.ok(names.includes("metersphere."+name));
  }
  assert.ok(names.length<=20 && names.length<all.length);
  assert.ok(!names.includes("create_bug"));
  assert.ok(all.some(t=>t.name==="create_bug"));
  assert.deepEqual(plan,all.filter(t=>names.includes(t.name)));
  console.log("discovery names/bytes",all.length,Buffer.byteLength(JSON.stringify(all)),plan.length,Buffer.byteLength(JSON.stringify(plan)));
});
