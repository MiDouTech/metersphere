import { shallowRef } from 'vue';

import { getProjectContext } from '@/api/modules/system';
import { isLogin } from '@/api/modules/user';
import { useAppStore, useUserStore } from '@/store';
import type { UserState } from '@/store/modules/user/types';
import { setToken } from '@/utils/auth';
import { rememberProjectLink } from '@/utils/projectReturn';

import { TestPlanRouteEnum } from '@/enums/routeEnum';

import { WHITE_LIST } from '../constants';
import type { RouteLocationNormalized, Router } from 'vue-router';

let version = 0;
let pending: { key: string; request: ReturnType<typeof getProjectContext> } | undefined;
let identity: ReturnType<typeof isLogin> | undefined;
let verifiedUser = '';
export const contextState = shallowRef<{
  status: 'idle' | 'loading' | 'ready' | 'error';
  version: number;
  userId?: string;
  projectId?: string;
  orgId?: string;
}>({ status: 'idle', version: 0 });
export const contextIssue = shallowRef({ status: '', trace: '', path: '' });

export function isProjectLink(to: RouteLocationNormalized) {
  return (
    to.query.pId !== undefined &&
    to.query.pId !== 'no_such_project' &&
    to.meta.requiresAuth !== false &&
    !WHITE_LIST.some((item) => item.name === to.name) &&
    !to.path.startsWith('/share') &&
    to.name !== TestPlanRouteEnum.TEST_PLAN_TEST_REPORT_DETAIL
  );
}

export function startNavigation() {
  version += 1;
  if (contextState.value.status === 'loading') contextState.value = { status: 'idle', version };
}

export function issue(status: string, path: string, trace = '') {
  contextState.value = { status: 'error', version };
  contextIssue.value = { status, path, trace: /^[a-f0-9-]{36}$/i.test(trace) ? trace : '' };
  return { name: 'projectContextIssue', replace: true };
}

export async function loadContext(projectId: string, orgId?: string, switched?: UserState) {
  const user = useUserStore();
  const app = useAppStore();
  const current = version;
  const expectedUser = switched?.id || user.id;
  const previousUser = user.id;
  contextState.value = { status: 'loading', version, projectId, orgId, userId: user.id };
  const key = JSON.stringify([expectedUser, orgId, projectId]);
  if (pending?.key !== key) {
    const request = getProjectContext(projectId, orgId).finally(() => {
      if (pending?.request === request) pending = undefined;
    });
    pending = { key, request };
  }
  const data = await pending.request.catch((error) => {
    if (current === version) contextState.value = { status: 'error', version };
    throw error;
  });
  if (current !== version) return { status: 'SUPERSEDED' };
  if (data.status !== 'READY') {
    contextState.value = { status: 'error', version };
    return data;
  }
  if (
    !data.id ||
    data.id !== expectedUser ||
    user.id !== previousUser ||
    !data.orgId ||
    (orgId && data.orgId !== orgId) ||
    data.projectId !== projectId ||
    !Array.isArray(data.moduleIds) ||
    !Array.isArray(data.userRoles) ||
    !Array.isArray(data.userRoleRelations) ||
    !Array.isArray(data.userRolePermissions) ||
    !data.uiPermissions?.project ||
    !data.uiPermissions.organization ||
    !data.uiPermissions.system
  ) {
    contextState.value = { status: 'error', version };
    return { status: 'PERMISSION_CONTEXT_MISMATCH', traceId: data.traceId };
  }
  const { userRoleRelations, userRolePermissions, userRoles, uiPermissions } = data;
  user.$patch((state) => {
    Object.assign(state, switched, { userRoleRelations, userRolePermissions, userRoles, uiPermissions });
  });
  app.$patch({ currentProjectId: projectId, currentOrgId: data.orgId, currentMenuConfig: data.moduleIds });
  contextState.value = { status: 'ready', version, projectId, orgId: data.orgId, userId: user.id };
  return data;
}

export default function setupContext(router: Router) {
  router.beforeEach(async (to) => {
    if (!isProjectLink(to)) {
      if (to.name === 'login' || to.name === 'loginAdmin') verifiedUser = '';
      return true;
    }
    const { pId, orgId } = to.query;
    const valid = (id: unknown): id is string => typeof id === 'string' && /^[\w-]{1,64}$/.test(id);
    if (!valid(pId) || (orgId !== undefined && !valid(orgId))) return issue('INVALID_PROJECT_CONTEXT', to.fullPath);
    const current = version;
    const user = useUserStore();
    try {
      let initial: UserState | undefined;
      if (!verifiedUser || verifiedUser !== user.id) {
        identity ??= isLogin().finally(() => {
          identity = undefined;
        });
        const profile = await identity;
        if (current !== version) return false;
        if (!profile?.id) {
          rememberProjectLink(to);
          return { name: 'login' };
        }
        setToken(profile.sessionId, profile.csrfToken);
        initial = profile;
      }
      const result = await loadContext(pId, orgId, initial);
      if (current !== version) return false;
      if (result.status !== 'READY') return issue(result.status, to.fullPath, result.traceId);
      verifiedUser = user.id || '';
      return true;
    } catch (error) {
      if (current !== version) return false;
      if ((error as { status?: number })?.status === 401) {
        rememberProjectLink(to);
        return { name: 'login' };
      }
      return issue('PERMISSION_LOAD_FAILED', to.fullPath, (error as { requestId?: string })?.requestId);
    }
  });
}
