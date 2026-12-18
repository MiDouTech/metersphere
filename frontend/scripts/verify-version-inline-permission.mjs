import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { compileFunction } from 'node:vm';

const require = createRequire(import.meta.url);
const ts = require('typescript');

function compile(source, mocks = {}) {
  const output = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  }).outputText;
  const exports = {};
  compileFunction(output, ['require', 'exports'])((name) => {
    if (name in mocks) return mocks[name];
    throw Error(`Unexpected runtime dependency ${name}`);
  }, exports);
  return exports;
}
const errors = compile(readFileSync(new URL('../src/utils/appError.ts', import.meta.url), 'utf8'));
const dispatched = [];
const source = `${
  readFileSync(new URL('../src/api/http/index.ts', import.meta.url), 'utf8').split('\nfunction createAxios(')[0]
}\nexport { transform };`;
const { transform } = compile(source, {
  '@/hooks/useI18n': { useI18n: () => ({ t: (key) => key }) },
  '@/utils/appError': errors,
  '@/locale/useLocale': {},
  '@/store/modules/app': {},
  '@/utils': {},
  '@/utils/auth': {},
  '@/utils/is': {},
  '@/enums/httpEnum': {},
  './helper': {},
  '@/utils/latestDetail': { isRequestCanceled: () => false },
  './checkStatus': { default: (...args) => dispatched.push(args) },
  '@/utils/httpMessage': { showHttpErrorMessage: () => undefined },
});
const failure = (status, local) => ({
  message: 'request failed',
  config: { requestOptions: { handleForbiddenLocally: local } },
  response: {
    status,
    data: {
      code: 100200,
      message: '资源不可访问',
      data: { code: 'RESOURCE_NOT_ACCESSIBLE', traceId: 'fixture-trace' },
    },
    config: { requestOptions: { handleForbiddenLocally: local } },
  },
});
await assert.rejects(
  () => transform.responseInterceptorsCatch(failure(403, true)),
  (error) => error.requestId === 'fixture-trace'
);
assert.equal(dispatched.length, 0, 'explicit inline resource errors must not navigate away');
await assert.rejects(() => transform.responseInterceptorsCatch(failure(403, false)));
assert.equal(dispatched.at(-1)[0], 403, 'default 403 still reaches global route handling');
await assert.rejects(() => transform.responseInterceptorsCatch(failure(401, true)));
assert.equal(dispatched.at(-1)[0], 401, 'inline resource mode must preserve session expiry handling');
process.stdout.write(
  'Actual HTTP error interceptor: local403 rejects with trace, default403 and401 retain global handling\n'
);
const permissions = compile(readFileSync(new URL('../src/utils/permission.ts', import.meta.url), 'utf8'), {
  '@/router/routes/base': { INDEX_ROUTE: { name: 'index' } },
  '@/router/routes/index': { default: [] },
  '@/store': {
    useUserStore: () => ({
      isAdmin: false,
      currentRole: { projectPermissions: [], orgPermissions: [], systemPermissions: [] },
      uiPermissions: {
        project: { managedRoutes: ['testAssetVersions'], visibleRoutes: [] },
        organization: {},
        system: {},
      },
    }),
    useAppStore: () => ({ currentProjectId: 'p', currentOrgId: 'o' }),
  },
  '@/enums/routeEnum': { CaseManagementRouteEnum: {} },
});
assert.equal(
  permissions.routerNameHasPermission('testAssetVersions', [{ name: 'testAssetVersions', meta: { roles: ['*'] } }]),
  true,
  'login redirect accepts the same wildcard navigation as router guard'
);
assert.equal(
  permissions.hasAnyPermission(['*']),
  false,
  'wildcard navigation must not become a wildcard business grant'
);
assert.equal(
  permissions.routerNameHasPermission('restricted', [{ name: 'restricted', meta: { roles: ['BUSINESS_ASSET:READ'] } }]),
  false
);
process.stdout.write(
  'Actual navigation utility: stale UI projection cannot block wildcard shell; business grants stay strict\n'
);
