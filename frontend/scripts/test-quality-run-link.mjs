import * as vue from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

function mount(get, query, overview = false) {
  const path = overview ? 'quality/Overview' : 'execution/runs';
  const file = readFileSync(new URL(`../src/views/${path}.vue`, import.meta.url), 'utf8');
  const source = file.split('<script setup lang="ts">')[1].split('</script>')[0];
  const exports = {};
  const app = vue.reactive({ currentProjectId: 'p', currentOrgId: 'o' });
  const route = vue.reactive({ path: overview ? '/quality/overview' : '/execution/runs', query });
  const modules = {
    'vue': { ...vue, onBeforeUnmount: vue.onScopeDispose },
    'vue-router': {
      useRoute: () => route,
      useRouter: () => ({
        replace: ({ query: nextQuery }) => {
          route.query = nextQuery;
        },
      }),
    },
    '@/api/http': { default: { get } },
    '@/utils/businessAssetError': { default: (_, fallback) => fallback },
    '@/hooks/usePermission': { default: () => ({ accessRouter: () => true }) },
    '@/store/modules/app': { default: () => app },
    '@/utils/permission': { hasAnyPermission: () => false },
  };
  const bindings = overview ? 'reviewHint,needsReview,runLink' : 'rows,visible,detail,error,clearLink,detailError';
  const body = ts.transpileModule(`${source}\nexport {${bindings}};`, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  }).outputText;
  const scope = vue.effectScope();
  scope.run(() => vm.runInNewContext(body, { exports, require: (key) => modules[key] }));
  return { ...exports, route, app, stop: () => scope.stop() };
}
const flush = () =>
  new Promise((resolve) => {
    setImmediate(resolve);
  });
const target = { pId: 'p', orgId: 'o', runSource: 'TASK', runAttempt: 'first' };
const row = { sourceType: 'TASK', id: 'first', title: 'First', outcome: 'FAILED' };
test('wrong scope, unsafe ID or repeated parameter cannot request details', async () => {
  await Promise.all(
    [
      { orgId: 'other' },
      { pId: 'other' },
      { runSource: 'BAD' },
      { runAttempt: '../bad' },
      { runAttempt: ['first', 'second'] },
    ].map(async (override) => {
      let reads = 0;
      const view = mount(
        async () => {
          reads++;
        },
        { ...target, ...override }
      );
      await flush();
      assert.equal(reads, 0);
      assert.match(view.error.value, /不匹配/);
      view.stop();
    })
  );
});
test('an unexpected list result cannot open the wrong attempt', async () => {
  await Promise.all(
    [[], [row, row], [{ ...row, id: 'second' }], [{ ...row, sourceType: 'SUBMISSION' }]].map(async (items) => {
      let reads = 0;
      const view = mount(async () => {
        reads++;
        return { items };
      }, target);
      await flush();
      assert.equal(reads, 1);
      assert.equal(view.visible.value, false);
      assert.match(view.error.value, /找不到/);
      view.stop();
    })
  );
});
test('a late response after project change cannot read archives or reopen the drawer', async () => {
  const urls = [];
  let finish;
  const view = mount(async ({ url, params }) => {
    urls.push(url);
    if (url === '/execution-runs') {
      assert.equal(params.sourceId, 'first');
      return { items: [row] };
    }
    return new Promise((resolve) => {
      finish = resolve;
    });
  }, target);
  await flush();
  assert.equal(view.visible.value, true);
  view.app.currentProjectId = 'other';
  await vue.nextTick();
  finish({ archive: { id: 'old' } });
  await flush();
  assert.deepEqual(urls, ['/execution-runs', '/execution-runs/source/TASK/first']);
  assert.equal(view.visible.value, false);
  assert.equal(view.detail.value, undefined);
  view.stop();
});
test('steps from different attempts are retained, clearing the link restores general queries', async () => {
  const view = mount(
    async ({ url, params }) =>
      url === '/execution-runs'
        ? { items: params.sourceId ? [row] : [] }
        : {
            steps: [
              { step_id: 's', attempt: 1, status: 'FAILED', error_code: 'NO_FILE' },
              { step_id: 's', attempt: 2, status: 'SUCCESS' },
            ],
          },
    target
  );
  await flush();
  assert.equal(view.detail.value.results.results.length, 2);
  assert.equal(view.detail.value.results.results[0].reason, 'NO_FILE');
  view.clearLink();
  await flush();
  assert.equal(view.visible.value, false);
  assert.equal(view.rows.value.length, 0);
  view.stop();
});
test('success with no results or mixed execution is flagged and disconnection is separate', () => {
  const view = mount(async () => ({ items: [] }), {}, true);
  const run = { ...row, outcome: 'SUCCESS', resultSummary: { total: 0, passed: 0 } };
  assert.equal(view.needsReview(run), true);
  assert.equal(view.needsReview({ ...run, resultSummary: { total: 2, passed: 1 } }), true);
  assert.equal(view.needsReview({ ...run, resultSummary: { total: 2, passed: 2 } }), false);
  assert.match(view.reviewHint({ ...run, connection: 'DISCONNECTED' }), /核实心跳/);
  assert.deepEqual({ ...view.runLink(run).query }, target);
  view.stop();
});
