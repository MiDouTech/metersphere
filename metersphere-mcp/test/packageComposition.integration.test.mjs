import test from 'node:test';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {mkdtemp,writeFile,readFile,rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {pathToFileURL} from 'node:url';
import {execFileSync} from 'node:child_process';
import {createServer} from 'node:http';
import {downloadFixedPackage} from '../dist/fixedPackageDownload.js';
const outputStore={};
import {runComposition} from '../dist/packageComposition.js';

test('two fixed downloaded zip entries execute with output binding and durable confirmed-node recovery',async()=>{
 const directory=await mkdtemp(join(tmpdir(),'msp-flow-package-'));let reads=0;
 const server=createServer((req,res)=>{reads++;res.setHeader('Content-Type','application/json');res.end(JSON.stringify({id:'order-7',amount:42}));});
 await new Promise(r=>server.listen(0,'127.0.0.1',r));
 try{
  const address=`http://127.0.0.1:${server.address().port}`;
  const sources={v1:`export default async function(context,input,signal){const r=await fetch(input.address,{signal});const output=await r.json();return {output,assertionResults:{exists:output.id==='order-7'}};}`,v2:`export default async function(context,input){return {output:{matched:input.id==='order-7'&&input.amount===42},assertionResults:{total:input.amount===42}};}`};
  const packages={},bundles={};
  for(const [versionId,source] of Object.entries(sources)){
   const sourcePath=join(directory,versionId+'.mjs'),zip=join(directory,versionId+'.zip');await writeFile(sourcePath,source);
   execFileSync('python',['-c',"import sys,zipfile; z=zipfile.ZipFile(sys.argv[2],'w'); z.write(sys.argv[1],'main.mjs'); z.close()",sourcePath,zip]);
   const bytes=await readFile(zip),bundleHash=createHash('sha256').update(bytes).digest('hex');bundles[versionId]=bytes;
   packages[versionId]={versionId,bundleHash,status:'PUBLISHED',compositionContract:{version:'1.0',inputSchema:{type:'object'},outputSchema:{type:'object'},effects:'READ_ONLY',resume:'REEXECUTE_READ_ONLY',checkpointKeys:['confirmed'],coveredAssertionKeys:[versionId==='v1'?'exists':'total']}};
  }
  // Test-only transport serves the actual fixed zip bytes; no deployed MSP claim.
  const client={callNativeTool:async(name,args)=>name.endsWith('.get')?packages[args.versionId]:{base64:bundles[args.versionId].toString('base64'),sha256:packages[args.versionId].bundleHash,size:bundles[args.versionId].length,nextOffset:bundles[args.versionId].length,eof:true}};
  const snapshots=[];let interrupt=true;
  const context={sourceKey:'fixture-project:fixture-session',compositionKey:'a',persistOutput:async(_key,output)=>{outputStore[_key]=structuredClone(output);return 'output:'+_key;},readOutput:async ref=>outputStore[ref.substring(7)],composition:{nodes:[{nodeKey:'read',versionId:'v1',bundleHash:packages.v1.bundleHash,dependsOn:[],inputBindings:{address:{literal:address}},assertionKeys:['exists']},{nodeKey:'check',versionId:'v2',bundleHash:packages.v2.bundleHash,dependsOn:['read'],inputBindings:{id:{from:'read',pointer:'/id'},amount:{from:'read',pointer:'/amount'}},assertionKeys:['total']}],requiredAssertionKeys:['exists','total']},packages,states:{},outputs:{},checkpoint:async s=>{snapshots.push(structuredClone(s));},loadFixed:async(versionId,expectedHash)=>{
   if(versionId==='v2'&&interrupt){interrupt=false;throw Error('interrupted before loading second node');}
   const fixed=await downloadFixedPackage(client,{projectId:'fixture-project',versionId,expectedHash});const zip=join(directory,versionId+'-download.zip'),entry=join(directory,versionId);await writeFile(zip,fixed.bytes);
   execFileSync('python',['-c',"import sys,zipfile; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])",zip,entry]);
   return (await import(pathToFileURL(join(entry,'main.mjs')).href)).default;
  }};
  const first=await runComposition(context,new AbortController().signal);assert.equal(first.states.read.status,'CONFIRMED');assert.equal(first.complete,false);assert.equal(reads,1);
  const restored=await runComposition({...context,states:first.states,outputs:first.outputs},new AbortController().signal);assert.equal(restored.complete,true);assert.deepEqual(restored.outputs.check,{matched:true});assert.equal(reads,1);assert.ok(snapshots.length>=4);
 }finally{await new Promise(r=>server.close(r));await rm(directory,{recursive:true,force:true});}
});
