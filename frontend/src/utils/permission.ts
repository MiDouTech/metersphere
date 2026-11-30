import { RouteLocationNormalized, RouteRecordNormalized, RouteRecordRaw } from 'vue-router';

import { INDEX_ROUTE } from '@/router/routes/base';
import appRoutes from '@/router/routes/index';
import { useAppStore, useUserStore } from '@/store';
import { SystemScopeType, UiPermissionSet, UserRole, UserRoleRelation } from '@/store/modules/user/types';

import { CaseManagementRouteEnum } from '@/enums/routeEnum';

export function hasPermission(permission: string, typeList: string[]) {
  const userStore = useUserStore();
  if (userStore.isAdmin) {
    return true;
  }
  // Platform policy grants must never inherit project/organization administrator bypasses.
  if (permission.startsWith('SYSTEM_QUALITY:')) {
    return userStore.currentRole.systemPermissions.includes(permission);
  }
  const appStore = useAppStore();
  const hasScopedAdmin = (roleId: string, roleType: SystemScopeType, sourceId: string) => {
    if (!sourceId) return false;
    const role = userStore.userRolePermissions?.find(
      (item) => item.userRole.id === roleId && item.userRole.type === roleType && item.userRole.enabled !== false
    );
    return Boolean(
      role &&
        userStore.userRoleRelations?.some((relation) => relation.roleId === roleId && relation.sourceId === sourceId)
    );
  };
  if (typeList.includes('PROJECT') && hasScopedAdmin('project_admin', 'PROJECT', appStore.currentProjectId)) {
    return true;
  }
  if (
    typeList.some((type) => type === 'ORGANIZATION' || type === 'PROJECT') &&
    hasScopedAdmin('org_admin', 'ORGANIZATION', appStore.currentOrgId)
  ) {
    return true;
  }
  const { projectPermissions, orgPermissions, systemPermissions } = userStore.currentRole;

  if (projectPermissions.length === 0 && orgPermissions.length === 0 && systemPermissions.length === 0) {
    return false;
  }

  if (typeList.includes('PROJECT') && projectPermissions.includes(permission)) {
    return true;
  }
  if (typeList.includes('ORGANIZATION') && orgPermissions.includes(permission)) {
    return true;
  }
  if (typeList.includes('SYSTEM') && systemPermissions.includes(permission)) {
    return true;
  }
  return false;
}

/**
 * 判断是否有任一权限
 * @param permissions 权限列表
 */
export function hasAnyPermission(permissions: string[], typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']) {
  if (!permissions || permissions.length === 0) {
    return true;
  }
  return permissions.some((permission) => hasPermission(permission, typeList));
}

/**
 * 判断是否有所有权限
 * @param permissions 权限列表
 */
export function hasAllPermission(permissions: string[], typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']) {
  if (!permissions || permissions.length === 0) {
    return true;
  }
  return permissions.every((permission) => hasPermission(permission, typeList));
}

function getUiPermissionSets(typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']): UiPermissionSet[] | undefined {
  const userStore = useUserStore();
  if (!userStore.uiPermissions) {
    return undefined;
  }
  const result: UiPermissionSet[] = [];
  if (typeList.includes('PROJECT')) {
    result.push(userStore.uiPermissions.project);
  }
  if (typeList.includes('ORGANIZATION')) {
    result.push(userStore.uiPermissions.organization);
  }
  if (typeList.includes('SYSTEM')) {
    result.push(userStore.uiPermissions.system);
  }
  return result;
}

export function hasUiVisible(resourceCode?: string, typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']) {
  if (!resourceCode) {
    return true;
  }
  const userStore = useUserStore();
  if (userStore.isAdmin) {
    return true;
  }
  const sets = getUiPermissionSets(typeList);
  if (!sets) {
    return true;
  }
  return sets.some((set) => set?.visible?.includes(resourceCode));
}

export function hasUiOperable(resourceCode?: string, typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']) {
  if (!resourceCode) {
    return true;
  }
  const userStore = useUserStore();
  if (userStore.isAdmin) {
    return true;
  }
  const sets = getUiPermissionSets(typeList);
  if (!sets) {
    return true;
  }
  return sets.some((set) => set?.operable?.includes(resourceCode));
}

export function hasPageVisible(resourceCode?: string, typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']) {
  return hasUiVisible(resourceCode, typeList);
}

export function hasRouteVisible(routeName?: string | symbol | null, typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']) {
  if (!routeName) return true;
  const userStore = useUserStore();
  if (userStore.isAdmin) return true;
  const sets = getUiPermissionSets(typeList);
  if (!sets) return true;
  const normalizedName = String(routeName);
  const managed = sets.some((set) => set?.managedRoutes?.includes(normalizedName));
  if (!managed) return true;
  return sets.some((set) => set?.visibleRoutes?.includes(normalizedName));
}

function hasNavigationRoles(route: RouteLocationNormalized | RouteRecordRaw | RouteRecordNormalized) {
  return route.meta?.roles?.includes('*') || hasAnyPermission(route.meta?.roles || []);
}

function hasRouteResourceVisible(route: RouteLocationNormalized | RouteRecordRaw | RouteRecordNormalized) {
  // Wildcard routes are navigation containers; their content APIs retain authorization.
  if (route.meta?.roles?.includes('*')) return true;
  return hasPageVisible(route.meta?.resourceCode as string | undefined) && hasRouteVisible(route.name);
}

function hasManagedButtonPermission(
  permission: string,
  typeList: string[],
  field: 'visibleButtonPermissions' | 'operableButtonPermissions'
) {
  const sets = getUiPermissionSets(typeList);
  if (!sets) return true;
  const managed = sets.some((set) => set?.managedButtonPermissions?.includes(permission));
  if (!managed) return true;
  return sets.some((set) => set?.[field]?.includes(permission));
}

export function hasAnyButtonPermission(permissions: string[], typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']) {
  if (!permissions || permissions.length === 0) return true;
  return permissions.some(
    (permission) =>
      hasPermission(permission, typeList) &&
      hasManagedButtonPermission(permission, typeList, 'visibleButtonPermissions')
  );
}

export function hasAllButtonPermission(permissions: string[], typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']) {
  if (!permissions || permissions.length === 0) return true;
  return permissions.every(
    (permission) =>
      hasPermission(permission, typeList) &&
      hasManagedButtonPermission(permission, typeList, 'visibleButtonPermissions')
  );
}

export function hasTabVisible(resourceCode?: string, typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']) {
  return hasUiVisible(resourceCode, typeList);
}

export function hasResourceVisible(
  resourceCode?: string,
  fallbackPermissions?: string[],
  typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']
) {
  const userStore = useUserStore();
  if (userStore.isAdmin) {
    return true;
  }
  if (userStore.uiPermissions) {
    return hasUiVisible(resourceCode, typeList);
  }
  return hasAnyPermission(fallbackPermissions || [], typeList);
}

export function hasResourceOperable(
  resourceCode?: string,
  fallbackPermissions?: string[],
  typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']
) {
  const userStore = useUserStore();
  if (userStore.isAdmin) {
    return true;
  }
  if (userStore.uiPermissions) {
    return hasUiOperable(resourceCode, typeList) && hasAnyPermission(fallbackPermissions || [], typeList);
  }
  return hasAnyPermission(fallbackPermissions || [], typeList);
}

export function hasButtonVisible(
  resourceCode?: string,
  permissions?: string[],
  typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']
) {
  const userStore = useUserStore();
  if (userStore.isAdmin) {
    return true;
  }
  if (userStore.uiPermissions) {
    return hasUiVisible(resourceCode, typeList);
  }
  return hasAnyPermission(permissions || [], typeList);
}

export function hasButtonOperable(
  resourceCode?: string,
  permissions?: string[],
  typeList = ['PROJECT', 'ORGANIZATION', 'SYSTEM']
) {
  const userStore = useUserStore();
  if (userStore.isAdmin) {
    return true;
  }
  if (userStore.uiPermissions) {
    return hasUiOperable(resourceCode, typeList) && hasAnyPermission(permissions || [], typeList);
  }
  return hasAnyPermission(permissions || [], typeList);
}

export function composePermissions(userRoleRelations: UserRoleRelation[], type: SystemScopeType, id: string) {
  // 系统级别的权限
  if (type === 'SYSTEM') {
    return userRoleRelations
      .filter((ur) => ur.userRole && ur.userRole.type === 'SYSTEM')
      .flatMap((role) => role.userRolePermissions)
      .map((g) => g.permissionId);
  }
  // 项目和组织级别的权限
  let func: (role: UserRole) => boolean;
  switch (type) {
    case 'PROJECT':
      func = (role) => role && role.type === 'PROJECT';
      break;
    case 'ORGANIZATION':
      func = (role) => role && role.type === 'ORGANIZATION';
      break;
    default:
      func = (role) => role && role.type === 'SYSTEM';
      break;
  }

  return userRoleRelations
    .filter((ur) => func(ur.userRole))
    .filter((ur) => ur.sourceId === id)
    .flatMap((role) => role.userRolePermissions)
    .map((g) => g.permissionId);
}

// 判断当前一级菜单是否有权限
export function topLevelMenuHasPermission(route: RouteLocationNormalized | RouteRecordRaw) {
  const userStore = useUserStore();
  const appStore = useAppStore();
  const { currentMenuConfig } = appStore;

  if (userStore.lastProjectId === 'no_such_project' || userStore.lastProjectId === '') {
    // 项目不存在, 不显示任何项目级别菜单, 展示无资源页面
    return false;
  }

  if (currentMenuConfig.length && !currentMenuConfig.includes(route.name as string)) {
    // 没有配置的菜单不显示
    return false;
  }
  if (userStore.isAdmin) {
    // 如果是系统管理员, 包含项目, 组织, 系统层级所有菜单权限
    return true;
  }
  if (!hasRouteResourceVisible(route)) {
    return false;
  }
  return hasAnyPermission(route.meta?.roles || []);
}

// 有权限的第一个路由名，如果没有找到则返回IndexRoute
export function getFirstRouteNameByPermission(routerList: RouteRecordNormalized[]) {
  const currentRoute = routerList
    .filter((item) => !item.meta.hideInMenu && hasRouteResourceVisible(item) && hasNavigationRoles(item))
    .sort((a, b) => {
      // 如果 a 和 b 都有 order，按照 order 的值进行升序排序
      if (a.meta.order !== undefined && b.meta.order !== undefined) {
        return a.meta.order - b.meta.order;
      }
      // 如果 a 有 order 但是 b 没有 order，a 排前面
      if (a.meta.order !== undefined && b.meta.order === undefined) {
        return -1;
      }
      // 如果 a 没有 order 但是 b 有 order，b 排前面
      if (a.meta.order === undefined && b.meta.order !== undefined) {
        return 1;
      }
      // 如果 a 和 b 都没有 order，它们的位置不变
      return 0;
    })[0];
  return currentRoute?.name || INDEX_ROUTE.name;
}

// 判断当前路由名有没有权限
export function routerNameHasPermission(routerName: string, routerList: RouteRecordNormalized[]) {
  const currentRoute = routerList.find((item) => item.name === routerName);
  return currentRoute ? hasRouteResourceVisible(currentRoute) && hasNavigationRoles(currentRoute) : false;
}

/** Prefer functional cases when entering a project, without bypassing module or route permissions. */
export function getProjectEntryRouteName(routerList: RouteRecordNormalized[]) {
  const appStore = useAppStore();
  const parent = routerList.find((item) => item.name === CaseManagementRouteEnum.CASE_MANAGEMENT);
  const moduleEnabled = appStore.currentMenuConfig.includes(CaseManagementRouteEnum.CASE_MANAGEMENT);
  if (
    moduleEnabled &&
    parent &&
    hasRouteResourceVisible(parent) &&
    routerNameHasPermission(CaseManagementRouteEnum.CASE_MANAGEMENT_CASE, routerList)
  ) {
    return CaseManagementRouteEnum.CASE_MANAGEMENT_CASE;
  }
  return getFirstRouteNameByPermission(routerList);
}

export function findRouteByName(name: string) {
  const queue: RouteRecordNormalized[] = [...appRoutes];
  while (queue.length > 0) {
    const currentRoute = queue.shift();
    if (!currentRoute) {
      return;
    }
    if (currentRoute.name === name) {
      return currentRoute;
    }
    if (currentRoute.children) {
      queue.push(...(currentRoute.children as RouteRecordNormalized[]));
    }
  }
  return null;
}

// 找到当前路由下 第一个由权限的子路由
export function getFirstRouterNameByCurrentRoute(parentName: string) {
  const currentRoute = findRouteByName(parentName);
  if (currentRoute) {
    const hasAuthChildrenRouter = currentRoute.children.find(
      (item) => !item.meta?.hideInMenu && hasRouteResourceVisible(item) && hasNavigationRoles(item)
    );
    return hasAuthChildrenRouter ? hasAuthChildrenRouter.name : parentName;
  }
  return parentName;
}
