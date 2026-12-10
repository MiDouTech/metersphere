import test from 'node:test';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {downloadFixedPackage} from '../dist/fixedPackageDownload.js';
test('reassembles bounded chunks and verifies version/hash before returning bundle',async()=>{
 const bytes=Buffer.from('fixed published bundle bytes');const hash=createHash('sha256').update(bytes).digest('hex');const calls=[];
 const client={callNativeTool:async(name,args)=>{calls.push(args);if(name.endsWith('.get'))return {result:{versionId:'v',bundleHash:hash,status:'PUBLISHED',manifest:{entrypoint:'run.mjs'}}};const part=bytes.subarray(args.offset,args.offset+7);return {result:{base64:part.toString('base64'),nextOffset:args.offset+part.length,eof:args.offset+part.length===bytes.length,sha256:hash,size:bytes.length}};}};
 const result=await downloadFixedPackage(client,{projectId:'p',versionId:'v',expectedHash:hash});assert.deepEqual(result.bytes,bytes);assert.ok(calls.slice(1).every(c=>c.expectedHash===hash));
 await assert.rejects(()=>downloadFixedPackage(client,{projectId:'p',versionId:'v',expectedHash:'0'.repeat(64)}));
});
