import { createRouter, createWebHashHistory } from 'vue-router';

import 'nprogress/nprogress.css';
import createRouteGuard from './guard';
import appRoutes from './routes';
import {
  INDEX_ROUTE,
  INVITE_ROUTE,
  NO_PROJECT,
  NO_RESOURCE,
  NOT_FOUND_RESOURCE,
  NOT_FOUND_ROUTE,
  REDIRECT_MAIN,
} from './routes/base';
import NProgress from 'nprogress'; // progress bar

NProgress.configure({ showSpinner: false }); // NProgress Configuration

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    {
      path: '/',
      redirect: 'login',
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/login/index.vue'),
      meta: {
        requiresAuth: false,
      },
    },
    {
      path: '/login/admin',
      name: 'loginAdmin',
      component: () => import('@/views/login/index.vue'),
      meta: {
        requiresAuth: false,
      },
    },
    {
      path: '/sso/miduo/callback',
      name: 'ssoMiduoCallback',
      component: () => import('@/views/login/sso/MiduoCallback.vue'),
      meta: {
        requiresAuth: false,
      },
    },
    ...appRoutes,
    {
      path: '/project-switch',
      name: 'projectSwitchPending',
      component: () => import('@/views/base/project-switch.vue'),
      meta: { hideInMenu: true, requiresAuth: true },
    },
    {
      path: '/feature-disabled',
      name: 'featureDisabled',
      component: () => import('@/views/base/feature-disabled.vue'),
      meta: { hideInMenu: true, roles: ['*'] },
    },
    REDIRECT_MAIN,
    NOT_FOUND_ROUTE,
    NOT_FOUND_RESOURCE,
    INVITE_ROUTE,
    {
      path: '/project-context-issue',
      name: 'projectContextIssue',
      component: () => import('@/views/base/projectContextIssue.vue'),
      meta: { hideInMenu: true },
    },
    NO_PROJECT,
    NO_RESOURCE,
    INDEX_ROUTE,
  ],
  scrollBehavior() {
    return { top: 0 };
  },
});

createRouteGuard(router);

export default router;
