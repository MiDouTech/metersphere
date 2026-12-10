import test from 'node:test';
import assert from 'node:assert/strict';
import { selectNextReadyItem, findAffectedSuspensions, reviewCompletion } from '../dist/executionPlanner.js';

test('preserves order, leaves blocked dependencies, and continues independent work', () => {
  const plan={items:[{itemKey:'a',state:'SUSPENDED',dependencies:[],suspension:{conditionRefs:['external']}},{itemKey:'b',state:'READY',dependencies:[{itemKey:'a',conditionKey:'done'}]},{itemKey:'c',state:'READY',dependencies:[]}]};
  assert.equal(selectNextReadyItem(plan,{}).itemKey,'c');
  assert.deepEqual(findAffectedSuspensions(plan,['external']).map(x=>x.itemKey),['a']);
});
test('fail with all required steps inspected counts complete; blocked does not',()=>{
 const r=reviewCompletion({items:[{itemKey:'a',state:'COMPLETED',steps:[{required:true,verdict:'FAIL',resultRef:'real'}]},{itemKey:'b',state:'SUSPENDED',steps:[{required:true,verdict:'BLOCKED'}],suspension:{missingCondition:'real external condition',requiredSupport:'fixture',recoverySteps:'readback then resume'}}]},1);
 assert.equal(r.completed,1);assert.equal(r.suspended,1);assert.equal(r.canFinish,true);
});
test('ready work prevents normal finishing; no silent deletion',()=>{
 assert.equal(reviewCompletion({items:[{itemKey:'hard',state:'READY',steps:[]}]},1).canFinish,false);
});
