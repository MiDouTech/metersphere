import { shallowRef } from 'vue';
import { createMemoryHistory, createRouter } from 'vue-router';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const target = '/case-management/featureCase?orgId=100001&pId=1782208619484708864';
const visible = ['FUNCTIONAL_CASE_CASE_TAB'];
const reply = (projectId, orgId) => ({
  status: 'READY',
  id: 'u',
  projectId,
  orgId,
  moduleIds: ['caseManagement'],
  userRoles: [],
  userRoleRelations: [],
  userRolePermissions: [],
  uiPermissions: { project: { visible }, system: {}, organization: {} },
});
function tab(fetch = reply, signedIn = true) {
  const storage = new Map();
  const app = {
    currentProjectId: 'A',
    currentMenuConfig: ['apiTest'],
    $patch(data) {
      Object.assign(this, data);
    },
  };
  const user = {
    id: 'u',
    uiPermissions: { project: { visible: [] } },
    currentRole: { projectPermissions: ['FUNCTIONAL_CASE:READ'], orgPermissions: [], systemPermissions: [] },
    setInfo(data) {
      Object.assign(this, data);
    },
    $patch(fn) {
      fn(this);
    },
  };
  const deps = {
    'vue': { shallowRef },
    '@/store': { useAppStore: () => app, useUserStore: () => user },
    '@/store/modules/app': { default: () => app },
    '@/api/modules/user': { isLogin: async () => ({ id: 'u' }) },
    '@/api/modules/system': { getProjectContext: async (...args) => fetch(...args) },
    '@/utils/auth': { setToken: () => undefined },
    '@/enums/routeEnum': { TestPlanRouteEnum: {} },
    '../constants': {
      WHITE_LIST: [],
      featureRouteMap: { caseManagement: 'caseManagement' },
      NO_RESOURCE_ROUTE_NAME: 'no-resource',
    },
    '@/utils': { sleep: () => Promise.resolve() },
    'nprogress': { default: { start: () => undefined, done: () => undefined } },
  };
  function load(path) {
    const src = readFileSync(new URL(`../src/${path}.ts`, import.meta.url), 'utf8');
    const code = ts.transpileModule(src, {
      compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
    }).outputText;
    const exports = {};
    vm.runInNewContext(code, {
      exports,
      require: (name) => deps[name] || {},
      sessionStorage: {
        setItem: (k, v) => storage.set(k, v),
        getItem: (k) => storage.get(k),
        removeItem: (k) => storage.delete(k),
      },
    });
    return exports;
  }
  Object.assign(deps['@/utils/auth'], { isLoginExpires: () => false, hasToken: () => signedIn });
  const restore = load('utils/projectReturn');
  deps['@/utils/projectReturn'] = restore;
  deps['@/utils/permission'] = load('utils/permission');
  deps['@/hooks/usePermission'] = load('hooks/usePermission');
  const context = load('router/guard/projectContext');
  deps['./projectContext'] = context;
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      {
        path: '/case-management/featureCase',
        name: 'caseManagementCase',
        component: {},
        meta: { roles: ['FUNCTIONAL_CASE:READ'], resourceCode: visible[0] },
      },
      { path: '/login', name: 'login', component: {}, meta: { requiresAuth: false } },
      ...['no-resource', 'projectContextIssue'].map((name) => ({ path: `/${name}`, name, component: {} })),
    ],
  });
  router.beforeEach(() => context.startNavigation());
  load('router/guard/userLoginInfo').default(router);
  context.default(router);
  load('router/guard/permission').default(router);
  return { app, user, router, context, restore };
}
test('100 visits override old UI and module permissions, preserving detail query', async () => {
  const { router, user, app } = tab();
  for (let i = 0; i < 100; i += 1) {
    user.uiPermissions = { project: { visible: [] } };
    app.currentMenuConfig = ['apiTest'];
    const url = `${target}&id=${i}`;
    // Each visit must finish before reintroducing stale state.
    // eslint-disable-next-line no-await-in-loop
    await router.push(url);
    assert.equal(router.currentRoute.value.fullPath, url);
    assert.equal(app.currentProjectId, '1782208619484708864');
  }
});
test('actual page denial stays denied, disabled modules have their own message', async () => {
  const a = tab((...args) => ({
    ...reply(...args),
    uiPermissions: { project: { visible: [] }, system: {}, organization: {} },
  }));
  await a.router.push(target);
  assert.equal(a.router.currentRoute.value.name, 'no-resource');
  const b = tab((...args) => ({ ...reply(...args), moduleIds: [] }));
  await b.router.push(target);
  assert.equal(b.context.contextIssue.value.status, 'MODULE_DISABLED');
});
test('query failure preserves prior project and retry succeeds', async () => {
  let fail = true;
  const { router, context, app } = tab((...args) => {
    if (fail) throw Error('private');
    return reply(...args);
  });
  await router.push(target);
  assert.equal(app.currentProjectId, 'A');
  assert.equal(context.contextIssue.value.status, 'PERMISSION_LOAD_FAILED');
  fail = false;
  await router.replace(context.contextIssue.value.path);
  assert.equal(router.currentRoute.value.fullPath, target);
});
test('same project requests coalesce and late response cannot overwrite newer target', async () => {
  let release;
  let requests = 0;
  const { context, app } = tab((p, o) => {
    requests += 1;
    return p === 'B'
      ? new Promise((resolve) => {
          release = () => resolve(reply(p, o));
        })
      : reply(p, o);
  });
  const first = context.loadContext('B', 'org');
  const second = context.loadContext('B', 'org');
  assert.equal(requests, 1);
  context.startNavigation();
  await context.loadContext('C', 'other');
  release();
  await Promise.all([first, second]);
  assert.equal(app.currentProjectId, 'C');
  assert.equal(app.currentOrgId, 'other');
});
test('login returns once to original tab only, retaining query and hash', () => {
  const a = tab();
  const b = tab();
  const url = `${target}&id=42#step`;
  a.restore.rememberProjectLink(a.router.resolve(url));
  assert.equal(b.restore.takeProjectLink(b.router), undefined);
  assert.equal(a.restore.takeProjectLink(a.router), url);
  assert.equal(a.restore.takeProjectLink(a.router), undefined);
});
test('cold start without login goes to login before context and preserves the full link', async () => {
  let calls = 0;
  const { router, restore } = tab(() => {
    calls += 1;
  }, false);
  await router.push(`${target}&filter=recent#details`);
  assert.equal(router.currentRoute.value.name, 'login');
  assert.equal(calls, 0);
  assert.equal(restore.takeProjectLink(router), `${target}&filter=recent#details`);
});
['PROJECT_ACCESS_DENIED', 'PERMISSION_CONTEXT_MISMATCH'].forEach((status) => {
  test(`${status} does not replace existing project`, async () => {
    const { router, app, context } = tab(() =>
      status === 'PROJECT_ACCESS_DENIED' ? { status } : reply('wrong', '100001')
    );
    await router.push(target);
    assert.equal(context.contextIssue.value.status, status);
    assert.equal(app.currentProjectId, 'A');
  });
});
test('duplicate project query is rejected without a request', async () => {
  let calls = 0;
  const { router, context } = tab(() => {
    calls += 1;
  });
  await router.push(`${target}&pId=duplicate`);
  assert.equal(context.contextIssue.value.status, 'INVALID_PROJECT_CONTEXT');
  assert.equal(calls, 0);
});
test('revocation and separate tab state', async () => {
  let allowed = true;
  const a = tab((...args) => (allowed ? reply(...args) : { status: 'PROJECT_ACCESS_DENIED' }));
  const b = tab();
  await Promise.all([a.router.push(target), b.router.push('/case-management/featureCase?orgId=other&pId=B')]);
  assert.equal(a.app.currentOrgId, '100001');
  assert.equal(b.app.currentOrgId, 'other');
  allowed = false;
  await a.router.push(`${target}&id=2`);
  assert.equal(a.context.contextIssue.value.status, 'PROJECT_ACCESS_DENIED');
  assert.equal(b.app.currentProjectId, 'B');
});
