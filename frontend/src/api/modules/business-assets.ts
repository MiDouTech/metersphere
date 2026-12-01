import MSR from '@/api/http/index';

import type { KnowledgeDocument, LegacyKnowledge } from './business-knowledge';
import type { RequestOptions } from '#/axios';

export interface BusinessBranch {
  branchKey: string;
  title: string;
  understandingStatus: 'OBSERVED' | 'INFERRED' | 'UNCONFIRMED';
  evidenceRefs: string[];
}
export interface BusinessSubmission {
  source?: { taskId: string; executorId: string };
  projectId: string;
  schemaVersion: '1.0';
  operation: 'CREATE' | 'UPDATE';
  assetId?: string;
  baseVersion: number;
  idempotencyKey: string;
  scope: { systemKey: string; moduleKey: string; pageKeys: string[]; flowKey: string };
  title: string;
  document: { format: 'markdown'; content: string };
  branches: BusinessBranch[];
  changeSummary: string;
}
export interface BusinessRow {
  restricted: boolean;
  pageKeys: string[];
  id: string;
  title: string;
  systemKey: string;
  moduleKey: string;
  flowKey: string;
  branchCount: number;
  versionNo: number;
  revision: number;
  status: string;
  archived: boolean;
  currentVersionId: string | null;
}
export interface BusinessSnapshotBase {
  title: string;
  changeSummary: string;
  scope?: BusinessSubmission['scope'];
  renderedMarkdown?: string;
  relatedProcessLinks?: { assetId: string; versionId?: string; title?: string; available: boolean }[];
}
export type BusinessSnapshot =
  | (BusinessSnapshotBase & {
      schemaVersion: '1.0';
      document: BusinessSubmission['document'];
      branches: BusinessBranch[];
      knowledge?: never;
    })
  | (BusinessSnapshotBase & { schemaVersion: '2.0'; knowledge: LegacyKnowledge })
  | (BusinessSnapshotBase & { schemaVersion: '3.0'; knowledge: KnowledgeDocument });
export function businessSnapshotMarkdown(snapshot?: BusinessSnapshot): string {
  return snapshot?.schemaVersion === '1.0' ? snapshot.document.content : snapshot?.renderedMarkdown || '';
}
export interface BusinessVersion {
  id: string;
  versionNo: number;
  baseVersion: number;
  status: string;
  createdAt: number;
  snapshot: BusinessSnapshot;
}
export interface BusinessDetail {
  restricted: boolean;
  relations: { sourceId: string; targetId: string; relationType: string }[];
  id: string;
  revision: number;
  currentVersionId: string | null;
  versions: BusinessVersion[];
  audit: { eventType: string; actorId: string; versionId: string; reason: string; createTime: number }[];
}
export const listBusinessAssets = (
  projectId: string,
  keyword = '',
  archived = false,
  options: Partial<RequestOptions> = {}
) =>
  // Active and archived directories are independent requests to the same path.
  // Callers guard stale responses; URL-only cancellation must not cancel either directory.
  MSR.get<BusinessRow[]>(
    { url: '/business-assets', params: { projectId, keyword, archived } },
    { ignoreCancelToken: true, ...options }
  );
export const getBusinessAsset = (projectId: string, id: string, options: Partial<RequestOptions> = {}) =>
  MSR.get<BusinessDetail>({ url: `/business-assets/${encodeURIComponent(id)}`, params: { projectId } }, options);
export const getBusinessAssetEvidence = (assetId: string, versionId: string, evidenceId: string) =>
  MSR.get<{ contentType: string; content: string }>(
    {
      url: `/business-assets/${encodeURIComponent(assetId)}/versions/${encodeURIComponent(
        versionId
      )}/evidence/${encodeURIComponent(evidenceId)}`,
    },
    { handleForbiddenLocally: true }
  );
export const submitBusinessAsset = (data: BusinessSubmission) =>
  MSR.post<{ assetId: string; versionId: string; status: string; currentVersion: number }>({
    url: '/business-assets',
    data,
  });
export const selectBusinessVersion = (
  id: string,
  projectId: string,
  versionId: string,
  revision: number,
  reason: string
) =>
  MSR.post<void>({
    url: `/business-assets/${encodeURIComponent(id)}/current-version`,
    data: { projectId, versionId, revision, reason },
  });
export const archiveBusinessAsset = (
  id: string,
  projectId: string,
  archived: boolean,
  revision: number,
  reason: string
) =>
  MSR.post<void>({
    url: `/business-assets/${encodeURIComponent(id)}/archive`,
    data: { projectId, archived, revision, reason },
  });
