import { defineStore } from 'pinia';

// 验证分享的文档是否校验过
const useDocShareCheckStore = defineStore('shareCheckStore', {
  state: (): { accessTokens: Record<string, string> } => ({
    accessTokens: {},
  }),
  actions: {
    // 仅服务器签发的访问凭证可以标记分享已验证
    isDocVerified(docShareId: string) {
      return Boolean(this.accessTokens[docShareId]);
    },
    getAccessToken(docShareId: string) {
      return this.accessTokens[docShareId] || '';
    },
    markDocAsVerified(docShareId: string, accessToken: string) {
      if (accessToken) this.accessTokens[docShareId] = accessToken;
    },
    removeDocAsVerified(docShareId: string) {
      delete this.accessTokens[docShareId];
    },
  },
});

export default useDocShareCheckStore;
