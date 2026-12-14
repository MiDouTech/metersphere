export interface KnowledgeReadEntry {
  assetId: string; versionId: string; operationKeys: string[]; contentHash: string;
  purpose: string; readAt: number; authorizationContext: string; bodyAvailable: boolean;
}
export function shouldReadKnowledge(ledger: KnowledgeReadEntry[], request: Omit<KnowledgeReadEntry,'readAt'|'bodyAvailable'> & {checkCurrent?: boolean}): 'CACHE'|'FETCH_FIXED_VERSION'|'CHECK_CURRENT_METADATA' {
  if(request.checkCurrent)return 'CHECK_CURRENT_METADATA';
  const hit=ledger.some(e=>e.assetId===request.assetId && e.versionId===request.versionId &&
    e.authorizationContext===request.authorizationContext && e.purpose===request.purpose && e.contentHash===request.contentHash &&
    e.bodyAvailable && request.operationKeys.every(key=>e.operationKeys.includes(key)));
  return hit?'CACHE':'FETCH_FIXED_VERSION';
}
