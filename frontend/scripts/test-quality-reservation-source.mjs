import * as vue from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { webcrypto } from 'node:crypto';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';
import { compileScript, parse } from 'vue/compiler-sfc';

const next = () =>
  new Promise((resolve) => {
    setImmediate(resolve);
  });
const base = {
  caseId: 'case',
  caseName: '支付',
  revision: 1700000000000,
  declaredRevision: 1700000000000,
  assetId: 'dataset',
  versionId: 'v1',
  currentVersionId: 'v1',
  status: 'REUSABLE',
  quantity: 2,
};
const asset = { id: 'dataset', admissionStatus: 'REUSABLE', currentVersionId: 'v1', name: '支付订单' };
const record = {
  recordKey: 'key',
  recordIndex: 0,
  used: false,
  content: {
    sourceObjectId: 'id',
    cleanupStatus: 'RETAINED',
    values: { systemId: 'store', environmentId: 'test', merchantId: 'shop', objectType: 'order' },
  },
};
const plans = [
  { id: 'a', name: '计划 A' },
  { id: 'b', name: '计划 B' },
];
const keys = ['planId', 'caseId', 'caseRevision'];
function compile(component, bindings) {
  const src = readFileSync(new URL(`../src/views/quality/${component}.vue`, import.meta.url), 'utf8');
  const { descriptor, errors } = parse(src);
  assert.deepEqual(errors, []);
  compileScript(descriptor, { id: component, inlineTemplate: true });
  return ts.transpileModule(`${descriptor.scriptSetup.content}\nexport { ${bindings} };`, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  }).outputText;
}
const parent = compile(
  'Reservation',
  'source,planMode,ready,error,busy,assetId,recordKey,minutes,loadRecords,loadAssets,chooseAsset,beginPlan,returnToManual,reserve,purpose,transition,state,items,records'
);
const picker = compile('PlanRequirements', 'selected,requirements,loadPlans,rows,error');
async function open(t, override = {}) {
  const scope = vue.effectScope();
  t.after(() => scope.stop());
  const app = vue.reactive({ currentProjectId: 'p', currentOrgId: 'org' });
  const deny = vue.ref('');
  const posts = [];
  const req = vue.ref([{ ...base }]);
  const props = vue.reactive({ projectId: 'p', disabled: false, writable: true });
  const api = {
    get: async ({ url, params }) => {
      if (url.endsWith('/plans')) return plans;
      if (url.endsWith('/requirements')) return override.recheck?.(params) ?? { items: req.value, hasMore: false };
      return override.items || [];
    },
    post: async ({ data }) => {
      posts.push(data);
      return override.send?.(data) ?? { id: 'r', state: 'HELD', ...data };
    },
  };
  const modules = {
    'vue': { ...vue, onUnmounted: vue.onScopeDispose },
    '@/api/http/index': { default: api },
    '@/api/modules/test-data-assets': {
      listDataAssets: async () => ({ items: [{ ...asset }], total: 1 }),
      getDataAsset: async () => override.asset?.() ?? { ...asset },
      getDataRecords: async () => ({ versionId: 'v1', items: [structuredClone(record)], total: 1 }),
    },
    '@/store/modules/app': { default: () => app },
    '@/utils/businessAssetError': { default: (_, fallback) => fallback },
    '@/utils/permission': { hasAnyPermission: (permissions) => !permissions.includes(deny.value) },
  };
  const p = {};
  const c = {};
  const emit = (name, choice) => (name === 'reset' ? p.beginPlan() : p.chooseAsset(choice));
  function mount(script, output) {
    scope.run(() =>
      vm.runInNewContext(script, {
        exports: output,
        require: (key) => modules[key],
        crypto: webcrypto,
        defineProps: () => props,
        defineEmits: () => emit,
        window: { setInterval: () => 1, clearInterval: () => undefined },
      })
    );
  }
  mount(parent, p);
  mount(picker, c);
  await next();
  async function choose(id = 'a') {
    c.selected.value = id;
    c.requirements(1, { ...base });
    await next();
  }
  return { p, c, app, posts, req, choose, deny, props };
}

test('one manual record per confirmed plan request, no auto-booking or double click', async (t) => {
  const { p, choose, posts } = await open(t);
  await choose();
  assert.equal(p.source.value.quantity, 2);
  assert.equal(p.source.value.planName, '计划 A');
  assert.equal(p.source.value.caseName, '支付');
  p.reserve();
  assert.equal(posts.length, 0);
  p.recordKey.value = 'key';
  assert.equal(p.ready.value, true);
  p.reserve();
  p.reserve();
  await next();
  assert.equal(posts.length, 1);
  assert.deepEqual(
    keys.map((k) => posts[0][k]),
    ['a', 'case', base.revision]
  );
  assert.equal(posts[0].recordKey, 'key');
  assert.equal(posts[0].confirmed, true);
  assert.ok(!('quantity' in posts[0]));
  assert.equal(p.recordKey.value, '');
  assert.equal(p.ready.value, false);
});

test('same asset, different plan requires a fresh choice; only explicit cancel restores manual mode', async (t) => {
  const { p, c, choose, posts } = await open(t);
  await choose();
  p.recordKey.value = 'key';
  c.selected.value = 'b';
  c.requirements(1);
  assert.equal(p.source.value, undefined);
  assert.equal(p.recordKey.value, '');
  p.loadAssets(1);
  await next();
  assert.equal(p.assetId.value, '');
  await choose('b');
  assert.equal(p.source.value.planId, 'b');
  p.recordKey.value = 'key';
  p.returnToManual();
  await next();
  p.reserve();
  assert.equal(posts.length, 0);
  p.assetId.value = asset.id;
  p.loadRecords(1);
  await next();
  p.recordKey.value = 'key';
  p.reserve();
  await next();
  assert.equal(posts.length, 1);
  keys.forEach((key) => assert.ok(!(key in posts[0])));
});

test('stale, duplicate, expired or incomplete requirements cannot fall back to ordinary reservations', async (t) => {
  const { p, c, req, choose, posts } = await open(t);
  const changes = [
    { quantity: 1 },
    { declaredRevision: 0 },
    { status: 'EXPIRED' },
    { currentVersionId: 'v2' },
    { revision: 2 },
    null,
  ];
  await changes.reduce(async (previous, change) => {
    await previous;
    req.value = change ? [{ ...base, ...change }] : [base, base];
    await choose();
    assert.match(c.error.value, /变化/);
    assert.equal(p.planMode.value, true);
    assert.equal(p.source.value, undefined);
    p.recordKey.value = 'key';
    p.reserve();
  }, Promise.resolve());
  assert.equal(posts.length, 0);
});

test('stale project responses and revoked case permission invalidate intent', async (t) => {
  let finish;
  const { p, app, choose, deny, posts } = await open(t, {
    asset: () =>
      new Promise((resolve) => {
        finish = resolve;
      }),
  });
  await choose();
  app.currentProjectId = 'new';
  await next();
  finish(asset);
  await next();
  assert.equal(p.assetId.value, '');
  assert.equal(p.source.value, undefined);
  assert.equal(p.planMode.value, true);
  app.currentProjectId = 'p';
  await next();
  await choose();
  finish(asset);
  await next();
  p.recordKey.value = 'key';
  assert.equal(p.ready.value, true);
  deny.value = 'FUNCTIONAL_CASE:READ';
  p.reserve();
  await next();
  assert.equal(posts.length, 0);
  assert.equal(p.ready.value, false);
  assert.equal(p.source.value, undefined);
});

test('late lookup cannot supersede a newer plan or restore intent after cancellation', async (t) => {
  let finish;
  const { p, c, choose } = await open(t, {
    recheck: (params) =>
      params.planId === 'a'
        ? new Promise((resolve) => {
            finish = resolve;
          })
        : undefined,
  });
  await choose('a');
  await choose('b');
  finish({ items: [base], hasMore: false });
  await next();
  assert.equal(p.source.value.planId, 'b');
  await choose('a');
  p.returnToManual();
  finish({ items: [base], hasMore: false });
  await next();
  assert.equal(p.planMode.value, false);
  assert.equal(p.source.value, undefined);
  c.loadPlans(2);
});

test('expired data and lost receipt preserve the plan intent and retry key', async (t) => {
  const { p, choose, posts } = await open(t, {
    send: () => {
      throw Error('private payload');
    },
  });
  await choose();
  p.recordKey.value = 'key';
  p.records.value[0].content.validUntil = '2000-01-01T00:00:00Z';
  p.reserve();
  assert.equal(posts.length, 0);
  delete p.records.value[0].content.validUntil;
  p.reserve();
  await next();
  assert.ok(p.error.value);
  assert.ok(!p.error.value.includes('private'));
  assert.equal(p.source.value.planId, 'a');
  p.reserve();
  await next();
  assert.equal(posts.length, 2);
  assert.equal(posts[0].requestId, posts[1].requestId);
  assert.equal(posts[1].planId, 'a');
});

test('a receipt missing its plan never appears as a successful ordinary reservation', async (t) => {
  const { p, posts, choose } = await open(t, { send: () => ({ id: 'r', state: 'HELD' }) });
  await choose();
  p.recordKey.value = 'key';
  p.reserve();
  await next();
  assert.match(p.error.value, /不一致/);
  assert.equal(p.recordKey.value, '');
  assert.equal(p.source.value.planId, 'a');
  assert.equal(posts.length, 1);
});

test('history distinguishes legacy manual, plan and expired rows; transitions only send reservation identity', async (t) => {
  const item = { id: 'r', state: 'HELD', expiresAt: 1, revision: 1, planId: 'a', caseId: 'case', caseRevision: 10 };
  const { p, posts } = await open(t, { items: [item] });
  assert.equal(p.purpose({}), '普通手工预约');
  assert.equal(p.purpose({ planId: null, caseId: null, caseRevision: null }), '普通手工预约');
  assert.equal(p.purpose(p.items.value[0]), '计划 a · 用例 case · 修订 10');
  assert.equal(p.state(item), 'EXPIRED');
  p.transition(item, 'VERIFY_USED');
  await next();
  keys.forEach((key) => assert.ok(!(key in posts[0])));
  assert.equal(posts[0].reservationId, 'r');
});
