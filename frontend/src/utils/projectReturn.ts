import type { RouteLocationNormalized, Router } from 'vue-router';

const key = 'msp.project.return';
const confidential = /^(?:_?token|_?csrf|sessionId|code|state|password|access_token)$/i;

export function rememberProjectLink(to: RouteLocationNormalized) {
  sessionStorage.removeItem(key);
  if (!to.query.pId || Object.keys(to.query).some((name) => confidential.test(name))) return;
  sessionStorage.setItem(key, JSON.stringify({ path: to.fullPath, expires: Date.now() + 15 * 60_000 }));
}

export function takeProjectLink(router: Router) {
  const value = sessionStorage.getItem(key);
  sessionStorage.removeItem(key);
  if (!value) return undefined;
  try {
    const { path, expires } = JSON.parse(value);
    if (typeof path !== 'string' || !/^\/(?![/\\])/.test(path) || !(expires > Date.now())) return undefined;
    const route = router.resolve(path);
    if (
      !route.query.pId ||
      !route.name ||
      !route.meta.roles ||
      route.meta.requiresAuth === false ||
      Object.keys(route.query).some((name) => confidential.test(name))
    )
      return undefined;
    return route.fullPath;
  } catch {
    return undefined;
  }
}
