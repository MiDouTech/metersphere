import { AxiosCanceler } from '@/api/http/axiosCancel';
import { MENU_LEVEL, type PathMapRoute } from '@/config/pathMap';
import usePathMap from '@/hooks/usePathMap';
import { useUserStore } from '@/store';
import useAppStore from '@/store/modules/app';
import { consumeProjectSwitchNavigation } from '@/utils/projectSwitchNavigation';
import { setRouteEmitter } from '@/utils/route-listener';

import setupPermissionGuard from './permission';
import setupContext, { isProjectLink, startNavigation } from './projectContext';
import setupUserLoginInfoGuard from './userLoginInfo';
import type { Router } from 'vue-router';

function setupPageGuard(router: Router) {
  const axiosCanceler = new AxiosCanceler();
  const { getRouteLevelByKey } = usePathMap();
  router.beforeEach((to, from, next) => {
    // Denied navigation must not cancel a switch/recovery request or rewrite its context.
    if (!consumeProjectSwitchNavigation(to)) {
      next(false);
      return;
    }
    startNavigation();
    // 监听路由变化
    setRouteEmitter(to);
    // 取消上个路由未完成的请求（不包含设置了ignoreCancelToken的请求）
    axiosCanceler.removeAllPending();
    const appStore = useAppStore();
    const urlOrgId = to.query.orgId;
    const urlProjectId = to.query.pId;
    // 首次进入且无明确目标时，使用最近一次选择。
    if (!appStore.currentProjectId && !urlProjectId && !urlOrgId) {
      const user = useUserStore();
      if (user.lastOrganizationId) appStore.setCurrentOrgId(user.lastOrganizationId);
      if (user.lastProjectId) appStore.setCurrentProjectId(user.lastProjectId);
    }
    if (to.name === 'login' || to.name === 'loginAdmin') {
      next();
      return;
    }
    if (!isProjectLink(to) && urlOrgId) {
      appStore.setCurrentOrgId(urlOrgId as string);
    }
    if (!isProjectLink(to) && urlProjectId) {
      appStore.setCurrentProjectId(urlProjectId as string);
    }
    switch (getRouteLevelByKey(to.name as PathMapRoute)) {
      case MENU_LEVEL[1]: // 组织级别的页面，需要给页面携带上组织 ID
        if (urlOrgId === undefined) {
          to.query = {
            ...to.query,
            orgId: appStore.currentOrgId,
          };
          next(to);
          return;
        }
        break;
      case MENU_LEVEL[2]: // 项目级别的页面，需要给页面携带上组织 ID和项目 ID
        if (urlOrgId === undefined && urlProjectId === undefined && appStore.currentProjectId) {
          to.query = {
            ...to.query,
            ...(appStore.currentOrgId ? { orgId: appStore.currentOrgId } : {}),
            pId: appStore.currentProjectId,
          };

          next(to);
          return;
        }
        break;
      case MENU_LEVEL[0]: // 系统级别的页面，无需携带组织ID和项目ID
      default:
        break;
    }
    next();
  });
}

export default function createRouteGuard(router: Router) {
  // 设置路由监听守卫
  setupPageGuard(router);
  // 设置用户登录校验守卫
  setupUserLoginInfoGuard(router);
  // 项目权限与模块配置就绪后再校验菜单。
  setupContext(router);
  setupPermissionGuard(router);
}
