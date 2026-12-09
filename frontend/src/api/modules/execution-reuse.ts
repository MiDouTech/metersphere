import MSR from '@/api/http/index';

const root = '/ai/execution-packages';
export interface ExecutionPackage {
  id: string;
  name: string;
  currentVersionId: string | null;
  revision: number;
  status: string;
  updateTime: number;
}
export interface PackageVersion {
  versionId: string;
  packageId: string;
  manifest: Record<string, unknown>;
  bundleHash: string | null;
  status: string;
}
export const listPackages = (projectId: string, offset = 0) =>
  MSR.get<ExecutionPackage[]>({ url: root, params: { projectId, offset } });
export const listPackageVersions = (projectId: string, packageId: string, offset = 0) =>
  MSR.get<{ versionId: string; status: string; bundleHash: string | null }[]>({
    url: `${root}/${packageId}/versions`,
    params: { projectId, offset },
  });
export const publishPackage = (data: Record<string, unknown>) => MSR.post({ url: `${root}/publish`, data });
export const updatePackageStatus = (data: Record<string, unknown>) => MSR.post({ url: `${root}/status`, data });
export const rollbackPackage = (data: Record<string, unknown>) => MSR.post({ url: `${root}/rollback`, data });
export const savePackageCandidate = (data: Record<string, unknown>) =>
  MSR.post<{ packageId: string; versionId: string }>({ url: `${root}/candidates`, data });
export const getPackageVersion = (projectId: string, versionId: string) =>
  MSR.get<PackageVersion>({ url: `${root}/versions/${versionId}`, params: { projectId } });
export const preparePackageUpload = (data: Record<string, unknown>) =>
  MSR.post<{ uploadId: string; chunkSize: number; expireTime: number }>({ url: `${root}/uploads`, data });
export const appendPackageChunk = (data: Record<string, unknown>) =>
  MSR.post<{ nextOffset: number }>({ url: `${root}/uploads/chunks`, data });
export const completePackageUpload = (data: Record<string, unknown>) =>
  MSR.post<{ versionId: string; sha256: string }>({ url: `${root}/uploads/complete`, data });
export const readPackageChunk = (projectId: string, versionId: string, offset: number) =>
  MSR.get<{ base64: string; nextOffset: number; eof: boolean; sha256: string; size: number }>({
    url: `${root}/versions/${versionId}/content`,
    params: { projectId, offset },
  });
