import { DEFAULT_LAYOUT } from '../base';
import type { AppRouteRecordRaw } from '../types';

const roles = ['AI_EXECUTION:READ'];
const quality: AppRouteRecordRaw = {
  path: '/quality',
  name: 'QualityWorkspace',
  component: DEFAULT_LAYOUT,
  redirect: '/quality/overview',
  meta: { locale: '质量工程', icon: 'icon-a-icon_test-tracking_filled1', order: 5.5, hideChildrenInMenu: true, roles },
  children: [
    {
      path: 'overview',
      name: 'QualityOverview',
      component: () => import('@/views/quality/Overview.vue'),
      meta: { locale: '质量工作台', roles, isTopMenu: true },
    },
    {
      path: 'handoff',
      name: 'QualityHandoff',
      component: () => import('@/views/quality/Handoff.vue'),
      meta: { locale: '个人任务交接', roles, isTopMenu: true },
    },
    {
      path: 'whitebox',
      name: 'QualityWhitebox',
      component: () => import('@/views/quality/Whitebox.vue'),
      meta: { locale: '白盒测试', roles, hideInMenu: true },
    },
    {
      path: 'evidence',
      name: 'QualityEvidence',
      component: () => import('@/views/quality/Evidence.vue'),
      meta: { locale: '执行证据分析', roles, isTopMenu: true },
    },
    {
      path: 'mini',
      name: 'QualityMiniProgram',
      component: () => import('@/views/quality/MiniProgram.vue'),
      meta: { locale: '小程序协助', roles, hideInMenu: true },
    },
    {
      path: 'reservations',
      name: 'QualityReservations',
      component: () => import('@/views/quality/Reservation.vue'),
      meta: { locale: '业务实例占用', roles, hideInMenu: true },
    },
  ],
};
export default quality;
