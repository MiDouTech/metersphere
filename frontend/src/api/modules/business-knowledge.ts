import MSR from '@/api/http';

export interface KnowledgeIssue {
  path: string;
  code: string;
  message: string;
  suggestion?: string;
}
export interface KnowledgeValidation {
  valid: boolean;
  errors: KnowledgeIssue[];
  warnings: KnowledgeIssue[];
  renderedMarkdown?: string;
}
export interface KnowledgeBranch {
  branchKey: string;
  purpose: string;
  businessExplanation: string;
  preconditions: string[];
  parameters: {
    key: string;
    type: string;
    required: boolean;
    sourcePolicy: string;
    constraints: Record<string, unknown>;
  }[];
  steps: { stepKey: string; actionTemplate: string; inputBindings: string[]; expectedCheckpoint: string }[];
  expectedOutcome: string;
  rules: string[];
  applicability: string;
}
export interface LegacyKnowledge {
  classification: Record<string, string>;
  branches: KnowledgeBranch[];
}
export interface KnowledgeDocument {
  title: string;
  process: string;
  businessScope: string;
  businessGoal: string;
  preconditions: string[];
  operations: {
    operationKey: string;
    title: string;
    description?: string;
    steps: { stepKey: string; title: string; content: string; expectedCheckpoint?: string }[];
  }[];
  relatedProcesses: { assetId: string; versionId?: string; description?: string }[];
  businessRules: string[];
}
export type Knowledge = KnowledgeDocument | LegacyKnowledge;
export interface KnowledgeWrite {
  schemaVersion: '3.0';
  scope?: Record<string, unknown>;
  sourceProjectId: string;
  assetId?: string;
  baseVersion: number;
  knowledge: KnowledgeDocument;
  title: string;
  changeSummary: string;
  requestId: string;
  draftId?: string;
  expectedRevision?: number;
  stableRuleJustifications?: { path: string; reason: string }[];
}
export interface KnowledgeDraft {
  assetId?: string;
  scope?: Record<string, unknown>;
  draftId: string;
  revision: number;
  knowledge?: Knowledge;
  title?: string;
  changeSummary?: string;
  baseVersion?: number;
  validation?: KnowledgeValidation;
  state: string;
}
export interface KnowledgeDraftSaved {
  draftId: string;
  revision: number;
  state: string;
  validation: KnowledgeValidation;
  warning?: string;
}
export interface KnowledgeDraftSummary {
  draftId: string;
  revision: number;
  state: string;
  title: string;
}
export interface KnowledgePublished {
  assetId: string;
  versionId: string;
  status: string;
  currentVersion: number;
  schemaVersion: '3.0';
  projection: 'KNOWLEDGE';
  knowledgeHash: string;
}
const options = { handleForbiddenLocally: true, ignoreCancelToken: true };
export const validateKnowledge = (knowledge: Knowledge) =>
  MSR.post<KnowledgeValidation>(
    {
      url: '/business-assets/knowledge/validate',
      data: { knowledge, schemaVersion: 'operations' in knowledge ? '3.0' : '2.0' },
    },
    options
  );
export const saveKnowledgeDraft = (data: KnowledgeWrite) =>
  MSR.post<KnowledgeDraftSaved>({ url: '/business-assets/knowledge/drafts', data }, options);
export const publishKnowledge = (data: KnowledgeWrite) =>
  MSR.post<KnowledgePublished>({ url: '/business-assets/knowledge/publish', data }, options);
export const listKnowledgeDrafts = (sourceProjectId: string, assetId?: string) =>
  MSR.get<KnowledgeDraftSummary[]>(
    { url: '/business-assets/knowledge/drafts', params: { sourceProjectId, assetId } },
    options
  );
export const getKnowledgeDraft = (sourceProjectId: string, id: string) =>
  MSR.get<KnowledgeDraft>(
    { url: `/business-assets/knowledge/drafts/${encodeURIComponent(id)}`, params: { sourceProjectId } },
    options
  );
