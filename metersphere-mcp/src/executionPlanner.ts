import type {FlowPlan, FlowItem, ConditionIndex, CompletionReview} from './executionFlowTypes.js';

/** Stable scope order; a difficult item is never dropped or assigned a lower priority. */
export function selectNextReadyItem(plan: FlowPlan, conditions: ConditionIndex): FlowItem | undefined {
  return plan.items.find(item => item.state === 'READY' && (item.dependencies ?? []).every(dep =>
    plan.items.some(upstream => upstream.itemKey === dep.itemKey && upstream.state === 'COMPLETED') && conditions[dep.conditionKey] === true));
}
export function findAffectedSuspensions(plan: FlowPlan, changed: string[]): FlowItem[] {
  const keys = new Set(changed);
  return plan.items.filter(item => item.state === 'SUSPENDED' && item.suspension?.conditionRefs?.some(key => keys.has(key)));
}
export function reviewCompletion(plan: FlowPlan, _now: number): CompletionReview {
  const result: CompletionReview = {completed:0,ready:0,running:0,pending:0,suspended:0,excluded:0,unknownOperations:[],remainingKeys:[],canFinish:true};
  for(const item of plan.items) {
    if(item.state === 'COMPLETED' && item.steps.some(s=>s.required) && item.steps.every(s => !s.required || ((s.verdict === 'PASS' || s.verdict === 'FAIL' || (s.verdict === 'NOT_APPLICABLE' && !!s.applicabilityReason)) && !!(s.resultRef || s.observationRef)))) result.completed++;
    else if(item.state === 'EXCLUDED' && item.exclusionRef) result.excluded++;
    else if(item.state === 'SUSPENDED' && item.suspension?.missingCondition && item.suspension.requiredSupport && item.suspension.recoverySteps) result.suspended++;
    else {if(item.state==='READY')result.ready++;else if(item.state==='RUNNING')result.running++;else result.pending++;result.remainingKeys.push(item.itemKey);}
    result.unknownOperations.push(...(item.unknownOperationRefs ?? item.suspension?.unknownOperationRefs ?? []));
  }
  result.unknownOperations=[...new Set(result.unknownOperations)];
  result.canFinish=result.remainingKeys.length===0 && result.unknownOperations.length===0;
  return result;
}
