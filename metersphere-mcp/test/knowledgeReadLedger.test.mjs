import test from 'node:test';
import assert from 'node:assert/strict';
import { shouldReadKnowledge } from '../dist/knowledgeReadLedger.js';
test('fixed knowledge is reused only in the same authorized context with body hash',()=>{
 const entry={assetId:'a',versionId:'v',operationKeys:['query'],contentHash:'hash',purpose:'search',readAt:1,authorizationContext:'user-project',bodyAvailable:true};
 const request={...entry,operationKeys:['query']};
 assert.equal(shouldReadKnowledge([entry],request),'CACHE');
 assert.equal(shouldReadKnowledge([entry],{...request,authorizationContext:'other-user'}),'FETCH_FIXED_VERSION');
 assert.equal(shouldReadKnowledge([{...entry,bodyAvailable:false}],request),'FETCH_FIXED_VERSION');
 assert.equal(shouldReadKnowledge([entry],{...request,checkCurrent:true}),'CHECK_CURRENT_METADATA');
});
