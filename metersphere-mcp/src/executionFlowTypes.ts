export type ItemState = 'PENDING' | 'READY' | 'RUNNING' | 'SUSPENDED' | 'COMPLETED' | 'EXCLUDED';
export type Verdict = 'PASS' | 'FAIL' | 'BLOCKED' | 'NOT_APPLICABLE';
export interface FlowStep { stepKey: string; required: boolean; expectedHash?: string; state?: ItemState; verdict?: Verdict; resultRef?: string; observationRef?: string; applicabilityReason?: string }
export interface Suspension { missingCondition: string; requiredSupport: string; recoverySteps: string; conditionRefs?: string[]; unknownOperationRefs?: string[]; evidenceRefs?: string[] }
export interface FlowItem { itemKey: string; caseId?: string; caseHash?: string; state: ItemState; dependencies: {itemKey: string; conditionKey: string}[]; steps: FlowStep[]; unknownOperationRefs?:string[]; suspension?: Suspension; exclusionRef?: string }
export interface FlowPlan { items: FlowItem[]; revision?: number }
export type ConditionIndex = Record<string, boolean>;
export interface CompletionReview { completed: number; ready: number; running: number; pending: number; suspended: number; excluded: number; unknownOperations: string[]; remainingKeys: string[]; canFinish: boolean }
export interface HostCapabilities { protocol: 'execution-flow.v1'; activityCoverage: 'ACTION_SUMMARY' | 'BOUNDARY_ONLY'; boundaryAdvice: boolean; durableResume: boolean; packageComposition: boolean }
export interface ActivitySummary { clientEventId: string; sequence: number; itemKey: string; stepKey?: string; kind: 'READ_CONTEXT'|'OBSERVE'|'NAVIGATE'|'ACT'|'ASSERT'|'WAIT'; operationFingerprint: string; informationFingerprint?: string; resultRefs: string[]; progressKind: 'NONE'|'NEW_INFORMATION'|'BUSINESS_STATE'|'ASSERTION'|'DEPENDENCY'; purpose: string; waitUntil?: number; waitReason?: string; observedAt: number }
