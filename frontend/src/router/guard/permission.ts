import { getTestReportProject } from '@/api/modules/case-management/testReport';
import usePermission from '@/hooks/usePermission';
import useAppStore from '@/store/modules/app';
import useAIStore from '@/store/modules/setting/ai';

import { ShareEnum, TestPlanRouteEnum } from '@/enums/routeEnum';

import { featureRouteMap, NO_RESOURCE_ROUTE_NAME, WHITE_LIST } from '../constants';
import { isProjectLink, issue } from './projectContext';
import NProgress from 'nprogress'; // progress bar
import type { Router } from 'vue-router';

export default function setupPermissionGuard(router: Router) {
  router.beforeEach(async (to, from, next) => {
    if (to.meta.requiresLlm) {
      const aiStore = useAIStore();
      await aiStore.getAISourceNameList();
      if (!aiStore.llmUiEnabled) {
        next({ name: 'featureDisabled', replace: true });
        NProgress.done();
        return;
      }
    }
    const appStore = useAppStore();
    if (to.name === TestPlanRouteEnum.TEST_PLAN_TEST_REPORT_DETAIL && to.query.id) {
      try {
        const { projectId, hasProjectPermission } = await getTestReportProject(to.query.id as string);
        if (!hasProjectPermission) {
          next({
            name: ShareEnum.SHARE_FUNCTIONAL_TEST_REPORT,
            query: { id: to.query.id },
            replace: true,
          });
          return;
        }
        if (projectId) {
          appStore.setCurrentProjectId(projectId);
          if (to.query.pId !== projectId) {
            next({
              name: to.name as string,
              params: to.params,
              query: {
                ...to.query,
                pId: projectId,
              },
              hash: to.hash,
              replace: true,
            });
            return;
          }
        }
      } catch (error) {
        // eslint-disable-next-line no-console
        console.log(error);
      }
    }
    const Permission = usePermission();
    const permissionsAllow = Permission.accessRouter(to);
    // 项目上下文已加载时，空列表表示所有模块均关闭。
    const moduleId = Object.keys(featureRouteMap).find((key) => (to.name as string)?.includes(key));
    if (
      (isProjectLink(to) || appStore.currentMenuConfig.length > 0) &&
      moduleId &&
      featureRouteMap[moduleId] &&
      !appStore.currentMenuConfig.includes(featureRouteMap[moduleId])
    ) {
      next(issue('MODULE_DISABLED', to.fullPath));
      NProgress.done();
      return;
    }
    const exist = WHITE_LIST.find((el) => el.name === to.name);
    if (exist || permissionsAllow) {
      next();
    } else {
      next({
        name: NO_RESOURCE_ROUTE_NAME,
      });
    }
    NProgress.done();
  });
}
