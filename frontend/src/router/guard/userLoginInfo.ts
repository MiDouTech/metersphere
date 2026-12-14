import { sleep } from '@/utils';
import { clearToken, hasToken, isLoginExpires } from '@/utils/auth';
import { rememberProjectLink } from '@/utils/projectReturn';

import NProgress from 'nprogress'; // progress bar
import type { LocationQueryRaw, Router } from 'vue-router';

export default function setupUserLoginInfoGuard(router: Router) {
  router.beforeEach(async (to, from, next) => {
    NProgress.start();
    if (isLoginExpires()) {
      clearToken();
    }
    const isLoginRoute = to.name === 'login' || to.name === 'loginAdmin';
    if (!isLoginRoute && hasToken(to.name as string)) {
      next();
    } else {
      if (isLoginRoute || to.meta.requiresAuth === false) {
        next();
        return;
      }
      // 未登录的且访问非白名单内的地址都直接跳转至登录页（默认走米多 SSO），访问的页面地址缓存到 query 上
      rememberProjectLink(to);
      next({
        name: 'login',
        query: {
          redirect: to.name,
          ...to.query,
        } as LocationQueryRaw,
      });
      await sleep(0);
      NProgress.done();
    }
  });
}
