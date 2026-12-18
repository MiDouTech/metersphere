// Requirement: a knowledge reader without source permissions must not be directed to run history.
// Executes the real route policy; component loading and identity are fixtures, not a deployed login test.
import ts from 'typescript';

import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const source = fs.readFileSync(new URL('../src/router/routes/modules/execution.ts', import.meta.url), 'utf8');
const compiled = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
}).outputText;
function policy(permissions) {
  const exports = {};
  const allowed = (values) => values.some((value) => permissions.includes(value));
  vm.runInNewContext(
    compiled,
    {
      exports,
      require(name) {
        if (name === '@/utils/permission') return { hasAnyPermission: allowed };
        if (name === '@/enums/routeEnum')
          return { CaseManagementRouteEnum: new Proxy({}, { get: (_, key) => String(key) }) };
        if (name === '../base') return { DEFAULT_LAYOUT: {} };
        throw Error(`Unexpected dependency: ${name}`);
      },
    },
    { filename: fileURLToPath(new URL('../src/router/routes/modules/execution.ts', import.meta.url)) }
  );
  return { route: exports.default, allowed };
}
test('knowledge-only readers enter their facts page and do not receive an unauthorized run-history menu', () => {
  const { route, allowed } = policy(['BUSINESS_ASSET:READ']);
  assert.equal(route.redirect(), '/execution/reuse-records');
  assert.equal(allowed(route.children.find((child) => child.path === 'runs').meta.roles), false);
});
['AI_EXECUTION:READ', 'FUNCTIONAL_CASE:READ'].forEach((permission) => {
  test(`${permission} permits run history without requiring a knowledge asset permission`, () => {
    const { route, allowed } = policy([permission]);
    assert.equal(route.redirect(), '/execution/runs');
    assert.equal(allowed(route.children.find((child) => child.path === 'runs').meta.roles), true);
  });
});
test('an executor-platform credential reader receives no run-history access', () => {
  const { route, allowed } = policy(['AI_CREDENTIAL:READ_METADATA']);
  assert.equal(route.redirect(), '/execution/platforms');
  assert.equal(allowed(route.children.find((child) => child.path === 'runs').meta.roles), false);
});
