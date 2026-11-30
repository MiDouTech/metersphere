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
export interface Knowledge {
  classification: Record<string, string>;
  branches: KnowledgeBranch[];
}
export interface KnowledgeWrite {
  supportRecordIds?: string[];
  schemaVersion: '2.0';
  sourceProjectId: string;
  assetId?: string;
  baseVersion: number;
  knowledge: Knowledge;
  title: string;
  changeSummary: string;
  requestId: string;
  draftId?: string;
  expectedRevision?: number;
  stableRuleJustifications?: { path: string; reason: string }[];
}
export interface KnowledgeDraft {
  supportRecordIds?: string[];
  draftId: string;
  revision: number;
  knowledge: Knowledge;
  title: string;
  changeSummary: string;
  baseVersion: number;
  validation: KnowledgeValidation;
}
const options = { handleForbiddenLocally: true, ignoreCancelToken: true };
export const validateKnowledge = (knowledge: Knowledge) =>
  MSR.post<KnowledgeValidation>({ url: '/business-assets/knowledge/validate', data: { knowledge } }, options);
export const saveKnowledgeDraft = (data: KnowledgeWrite) =>
  MSR.post<KnowledgeDraft>({ url: '/business-assets/knowledge/drafts', data }, options);
export const publishKnowledge = (data: KnowledgeWrite) =>
  MSR.post<KnowledgeDraft>({ url: '/business-assets/knowledge/publish', data }, options);
export const listKnowledgeDrafts = (sourceProjectId: string, assetId?: string) =>
  MSR.get<KnowledgeDraft[]>(
    { url: '/business-assets/knowledge/drafts', params: { sourceProjectId, assetId } },
    options
  );
export const getKnowledgeDraft = (sourceProjectId: string, id: string) =>
  MSR.get<KnowledgeDraft>(
    { url: `/business-assets/knowledge/drafts/${encodeURIComponent(id)}`, params: { sourceProjectId } },
    options
  );

export const listKnowledgeSupports = (sourceProjectId: string, assetId: string) =>
  MSR.get<{ records: { recordId: string; status: string }[] }>(
    { url: '/reuse-records', params: { sourceProjectId, assetId, page: 1, size: 100 } },
    options
  );
