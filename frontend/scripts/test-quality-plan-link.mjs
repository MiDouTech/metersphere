import * as vue from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const source = readFileSync(new URL('../src/views/quality/PlanSummary.vue', import.meta.url), 'utf8');
const script = ts.transpileModule(
  `${
    source.split('<script setup lang="ts">')[1].split('</script>')[0]
  }\nexport { selected, plans, page, busy, counts, history, historyError, index, error, select };`,
  { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }
).outputText;

const query = { pId: 'p', orgId: 'org', qualityPlanId: 'two', qualityPlanPage: '3' };
const listing = [
  { id: 'one', name: '同名计划' },
  { id: 'two', name: '同名计划' },
];
const summary = [{ kind: 'FUNCTIONAL', result: 'SUCCESS', amount: 5 }];
const settle = () =>
  new Promise((resolve) => {
    setImmediate(resolve);
  });
function pending() {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { resolve, promise };
}

function open(t, overrides = {}, http = () => undefined) {
  const app = vue.reactive({ currentProjectId: 'p', currentOrgId: 'org' });
  const proxy = vue.reactive({ $route: { path: '/quality/overview', query: { ...query, ...overrides } } });
  const calls = [];
  const get = async ({ url, params }) => {
    const action = url.split('/').at(-1);
    calls.push([action, params.projectId, params.page ?? params.planId]);
    return http(action, params) ?? { plans: listing, summary, snapshots: [{ counts: [], capturedAt: 1 }] }[action];
  };
  const modules = {
    'vue': { ...vue, onBeforeUnmount: vue.onScopeDispose, getCurrentInstance: () => ({ proxy }) },
    '@/api/http': { default: { get } },
    '@/store/modules/app': { default: () => app },
    '@/utils/permission': { hasAnyPermission: () => true },
    '@/utils/businessAssetError': { default: (_, fallback) => fallback },
  };
  const scope = vue.effectScope();
  t.after(() => scope.stop());
  const output = {};
  scope.run(() => vm.runInNewContext(script, { exports: output, require: (key) => modules[key] }));
  return { ...output, calls, app, proxy, scope };
}

test('exact ID in requested page opens live counts even when history exists', async (t) => {
  const v = open(t);
  await settle();
  assert.deepEqual(v.calls, [
    ['plans', 'p', 3],
    ['summary', 'p', 'two'],
    ['snapshots', 'p', 'two'],
  ]);
  assert.equal(v.page.value, 3);
  assert.equal(v.selected.value, 'two');
  assert.equal(v.index.value, -1);
  assert.equal(v.counts.value[0].amount, 5);
  assert.equal(v.history.value.length, 1);
});

test('absent and duplicate IDs never select a substitute, manual choice still works', async (t) => {
  await Promise.all(
    [[], [listing[0]], [listing[1], listing[1]]].map(async (list) => {
      const v = open(t, {}, (kind) => (kind === 'plans' ? list : undefined));
      await settle();
      assert.equal(v.selected.value, '');
      assert.match(v.error.value, /重新选择/);
      assert.equal(v.calls.length, 1);
      if (list.length === 1) {
        await v.select('one');
        assert.equal(v.selected.value, 'one');
        assert.equal(v.error.value, '');
      }
    })
  );
});

test('reject context mismatch, duplicate query keys, and noncanonical pages', async (t) => {
  await Promise.all(
    [
      { pId: 'foreign' },
      { orgId: 'foreign' },
      { qualityPlanId: ['two'] },
      { qualityPlanId: null },
      { qualityPlanPage: ['3'] },
      { qualityPlanPage: '3x' },
      { qualityPlanPage: '0' },
      { qualityPlanPage: '100001' },
      { qualityPlanPage: undefined },
      { qualityPlanId: 'bad/id' },
    ].map(async (override) => {
      const v = open(t, override);
      await settle();
      assert.deepEqual(v.calls, [['plans', 'p', 1]]);
      assert.equal(v.selected.value, '');
      assert.match(v.error.value, /重新选择/);
    })
  );
});

test('same route change invalidates old page, clearing query restores plain overview', async (t) => {
  const first = pending();
  const v = open(t, {}, (kind, p) => (kind === 'plans' && p.page === 3 ? first.promise : undefined));
  v.proxy.$route = { path: '/quality/overview', query: { ...query, qualityPlanPage: '2', qualityPlanId: 'one' } };
  await settle();
  first.resolve(listing);
  await settle();
  assert.equal(v.page.value, 2);
  assert.equal(v.selected.value, 'one');
  assert.equal(v.calls.filter((c) => c[0] === 'summary').length, 1);
  v.proxy.$route.query = {};
  await settle();
  assert.equal(v.selected.value, '');
  assert.equal(v.counts.value.length, 0);
  assert.equal(v.page.value, 1);
  assert.equal(v.error.value, '');
});

test('project switch drops late summaries and organization switch drops late snapshots', async (t) => {
  await Promise.all(
    ['summary', 'snapshots'].map(async (stage) => {
      const late = pending();
      const v = open(t, {}, (kind) => (kind === stage ? late.promise : undefined));
      await settle();
      if (stage === 'summary') v.app.currentProjectId = 'new';
      else v.app.currentOrgId = 'new';
      await settle();
      late.resolve(summary);
      await settle();
      assert.equal(v.selected.value, '');
      assert.equal(v.counts.value.length, 0);
      assert.equal(v.history.value.length, 0);
      assert.equal(v.busy.value, false);
    })
  );
});

test('route departure invalidates in-flight lookup, re-entry reloads target', async (t) => {
  const wait = pending();
  let initial = true;
  const v = open(t, {}, (kind) => (kind === 'plans' && initial ? wait.promise : undefined));
  v.proxy.$route.path = '/quality/evidence';
  await settle();
  wait.resolve(listing);
  await settle();
  assert.equal(v.calls.length, 1);
  initial = false;
  v.proxy.$route.path = '/quality/overview';
  await settle();
  assert.equal(v.selected.value, 'two');
});

test('snapshot failure leaves real-time result visible', async (t) => {
  const v = open(t, {}, (kind) => {
    if (kind === 'snapshots') throw Error('offline');
  });
  await settle();
  assert.equal(v.counts.value[0].amount, 5);
  assert.equal(v.error.value, '');
  assert.match(v.historyError.value, /实时统计/);
});
