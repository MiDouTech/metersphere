import MSR from '@/api/http/index';

export interface FlowMetrics {
  available: boolean;
  telemetryCoverage: 'ACTION_SUMMARY' | 'BOUNDARY_ONLY' | 'NOT_CONNECTED';
  originalTotal?: number;
  declaredReadyNumerator?: number;
  declaredReadyDenominator?: number;
  failedItems?: number;
  stepVerdictCounts?: Record<string, number>;
  currentItems?: { itemKey: string; state: string; currentStep: string }[];
  lastProgressAt?: number | null;
  completionNumerator?: number;
  completionDenominator?: number;
  completed?: number;
  pending?: number;
  ready?: number;
  running?: number;
  suspended?: number;
  excluded?: number;
  remainingKeys?: string[];
  unknownOperations?: string[];
  accuracy: string;
  unnecessaryInterventions: string;
}
export interface FlowAdvice {
  id: string;
  revision: number;
  status: string;
  reason: string;
  nextAction: string;
  ruleId: string;
  response?: { outcome: string; reasonCategory: string; reason: string };
}
export interface FlowPolicy {
  revision: number;
  mode: 'OFF' | 'OBSERVE' | 'ADVISE';
  policyVersion: string;
  minimumIntervalMs: number;
  hourlyLimit: number;
}
const root = '/ai/execution-flow';
export const getFlowMetrics = (projectId: string, sessionId: string) =>
  MSR.get<FlowMetrics>({ url: `${root}/${encodeURIComponent(sessionId)}/metrics`, params: { projectId } });
export const getFlowAdvice = (projectId: string, sessionId: string, cursor = 0) =>
  MSR.get<{ items: FlowAdvice[]; nextCursor: number; hasMore: boolean }>({
    url: `${root}/${encodeURIComponent(sessionId)}/advice`,
    params: { projectId, cursor, size: 100 },
  });
export const getFlowPolicy = (projectId: string) =>
  MSR.get<FlowPolicy>({ url: `${root}/policy`, params: { projectId } });
export const saveFlowPolicy = (projectId: string, policy: FlowPolicy, requestId: string) =>
  MSR.put<FlowPolicy>({
    url: `${root}/policy`,
    data: { projectId, mode: policy.mode, expectedRevision: policy.revision, requestId },
  });
