import * as vue from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { webcrypto } from 'node:crypto';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

function loadComponent(name, bindings, http, grant = true, props = {}, emit = () => undefined) {
  const source = readFileSync(new URL(`../src/views/quality/${name}.vue`, import.meta.url), 'utf8');
  const body = source.split('<script setup lang="ts">')[1].split('</script>')[0];
  const app = vue.reactive({ currentProjectId: 'p', currentOrgId: 'org' });
  const modules = {
    'vue': { ...vue, onBeforeUnmount: vue.onScopeDispose },
    '@/api/http': { default: http },
    '@/store/modules/app': { default: () => app },
    '@/utils/businessAssetError': { default: (_, fallback) => fallback },
    '@/utils/permission': { hasAnyPermission: () => grant },
  };
  const scope = vue.effectScope();
  const script = ts.transpileModule(`${body}\nexport { ${bindings} };`, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  }).outputText;
  const output = {};
  scope.run(() =>
    vm.runInNewContext(script, {
      exports: output,
      require: (key) => modules[key],
      crypto: webcrypto,
      TextDecoder,
      defineProps: () => props,
      defineEmits: () => emit,
    })
  );
  return { ...output, app, stop: () => scope.stop() };
}

test('plan rates use all 43 effective rows, exclude separate API totals and handle an empty group', async () => {
  const rows = [
    ['SUCCESS', 37],
    ['ERROR', 2],
    ['BLOCKED', 2],
    [null, 2],
  ].map(([result, amount]) => ({ result, amount, kind: 'FUNCTIONAL' }));
  rows.push({ result: 'SUCCESS', amount: 12, kind: 'API_CASE' });
  const view = loadComponent(
    'PlanSummary',
    'summary,select,risk,save,canCapture',
    {
      get: async ({ url }) => (url.endsWith('/summary') ? rows : []),
    },
    false
  );
  await view.select('plan');
  const [cases, api, scenarios] = view.summary.value;
  assert.equal(cases.total, 43);
  assert.equal(cases.rate, '86.0%');
  assert.equal(cases.decidedRate, '90.7%');
  assert.equal(cases.pending, 2);
  assert.equal(api.total, 12);
  assert.equal(scenarios.rate, '不适用');
  assert.equal(view.risk.value.level, 'error');
  assert.equal(view.canCapture.value, false);
  view.stop();
});

test('changing project invalidates in-flight reports', async () => {
  let arrive;
  const view = loadComponent('PlanSummary', 'summary,select,selected', {
    get: ({ url }) =>
      url.endsWith('/summary')
        ? new Promise((resolve) => {
            arrive = resolve;
          })
        : Promise.resolve([]),
  });
  const old = view.select('old');
  view.app.currentProjectId = 'other';
  await vue.nextTick();
  arrive([{ kind: 'FUNCTIONAL', result: 'SUCCESS', amount: 1 }]);
  await old;
  assert.equal(view.selected.value, '');
  assert.equal(view.summary.value[0].total, 0);
  view.stop();
});

test('capture retries reuse the request key, then open the saved receipt', async () => {
  const keys = [];
  const record = { capturedAt: 10, counts: [{ kind: 'FUNCTIONAL', result: 'ERROR', amount: 1 }] };
  const view = loadComponent('PlanSummary', 'summary,select,save,error', {
    get: async ({ url }) => (url.endsWith('/snapshots') && keys.length > 1 ? [record] : []),
    post: async ({ data }) => {
      keys.push(data.requestId);
      if (keys.length === 1) throw Error('connection');
      return record;
    },
  });
  await view.select('plan');
  await view.save();
  assert.ok(view.error.value);
  await view.save();
  assert.equal(keys.length, 2);
  assert.equal(keys[0], keys[1]);
  assert.equal(view.summary.value[0].fail, 1);
  view.stop();
});

test('Apifox raw report and another project never reach upload', async () => {
  const view = loadComponent('Evidence', 'read,kind', {});
  view.kind.value = 'APIFOX';
  const file = (obj) => new Blob([JSON.stringify(obj)]);
  await assert.rejects(view.read(file({ projectId: 'p', responseDetails: [] })));
  await assert.rejects(view.read(file({ projectId: 'wrong' })));
  const text = await view.read(file({ projectId: 'p', steps: [{ httpStatus: 200, businessCode: 'MISMATCH' }] }));
  assert.equal(JSON.parse(text).steps[0].businessCode, 'MISMATCH');
  view.stop();
});

function registration(post, lookup) {
  const props = vue.reactive({
    input: { projectId: 'p', kind: 'COMPARE', reference: 'id\n001\n1', actual: 'id\n1', column: 'id' },
    different: true,
  });
  const events = [];
  const view = loadComponent(
    'EvidenceRegistration',
    'open,selectPlan,selectCase,selected,setRule,confirmed,commit,findPending,receipt,pending,locked,error,predicted,query,find,found',
    {
      get: async ({ url, params }) => {
        if (url.endsWith('/receipt')) return lookup(params);
        if (url.endsWith('/plans')) return [{ id: 'plan', name: 'Plan' }];
        return [{ id: 'link', caseId: 'case', revision: 'r1', result: 'PENDING', name: 'Case' }];
      },
      post,
    },
    true,
    props,
    (...args) => events.push(args)
  );
  return {
    ...view,
    events,
    props,
    async choose() {
      await view.open();
      await view.selectPlan('plan');
      view.selectCase('link');
      view.setRule('DIFFERENT');
    },
  };
}
const ack = (requestId) => ({ requestId, planId: 'plan', caseId: 'case', result: 'SUCCESS', expectation: 'DIFFERENT' });

test('formal mode requires a deliberate confirmation and never accepts browser verdicts', async () => {
  const posts = [];
  const view = registration(async ({ data }) => {
    posts.push(data);
    return ack(data.requestId);
  });
  await view.choose();
  await view.commit();
  assert.equal(posts.length, 0);
  assert.equal(view.predicted.value, 'SUCCESS');
  view.confirmed.value = true;
  view.setRule('EQUAL');
  assert.equal(view.confirmed.value, false);
  assert.equal(view.predicted.value, 'ERROR');
  view.setRule('DIFFERENT');
  view.confirmed.value = true;
  await Promise.all([view.commit(), view.commit()]);
  await view.commit();
  assert.equal(posts.length, 1);
  assert.equal(posts[0].mode, 'FORMAL');
  assert.equal(posts[0].revision, 'r1');
  assert.equal('result' in posts[0], false);
  assert.equal(view.receipt.value.result, 'SUCCESS');
  view.stop();
});

test('lost response is checked by request ID without resubmitting', async () => {
  let calls = 0;
  const view = registration(
    async () => {
      calls++;
      throw Error('private');
    },
    ({ requestId }) => ack(requestId)
  );
  await view.choose();
  view.confirmed.value = true;
  await view.commit();
  assert.equal(view.locked.value, true);
  assert.doesNotMatch(view.error.value, /private/);
  const key = view.pending.value;
  await view.findPending();
  assert.equal(calls, 1);
  assert.equal(view.receipt.value.requestId, key);
  assert.equal(view.pending.value, '');
  view.stop();
});

test('same-key retry rejects an unrelated receipt and invalidates when input changes', async () => {
  const keys = [];
  const view = registration(async ({ data }) => {
    keys.push(data.requestId);
    return { ...ack(data.requestId), caseId: 'other' };
  });
  await view.choose();
  view.confirmed.value = true;
  await view.commit();
  await view.commit();
  assert.equal(keys.length, 2);
  assert.equal(keys[0], keys[1]);
  assert.equal(view.receipt.value, undefined);
  view.props.input = undefined;
  assert.equal(view.pending.value, '');
  assert.equal(view.query.value, keys[0]);
  await view.commit();
  assert.equal(keys.length, 2);
  view.stop();
});

test('stale revision unlocks selection without automatically committing again', async () => {
  const view = registration(async () => {
    throw Object.assign(Error(), { status: 409 });
  });
  await view.choose();
  view.confirmed.value = true;
  await view.commit();
  assert.equal(view.pending.value, '');
  assert.equal(view.confirmed.value, false);
  assert.equal(view.locked.value, false);
  view.stop();
});

test('personal history pages are read-only and a late response cannot cross projects', async () => {
  const calls = [];
  let finish;
  const view = loadComponent('EvidenceRegistration', 'toggleHistory,loadHistory,records,historyPage,historyOpen,busy', {
    get: async ({ url, params }) => {
      calls.push([url, params.projectId, params.page]);
      if (params.page === 2)
        return new Promise((resolve) => {
          finish = resolve;
        });
      return [{ requestId: 'old' }];
    },
  });
  assert.deepEqual(calls, []);
  await view.toggleHistory();
  assert.equal(view.records.value[0].requestId, 'old');
  const result = view.loadHistory(2);
  view.app.currentProjectId = 'different';
  finish([{ requestId: 'private' }]);
  await result;
  assert.equal(view.records.value.length, 0);
  assert.equal(view.historyOpen.value, false);
  assert.equal(view.busy.value, false);
  assert.deepEqual(calls, [
    ['/ai/quality/evidence/receipts', 'p', 1],
    ['/ai/quality/evidence/receipts', 'p', 2],
  ]);
  view.stop();
});

test('a failed history request hides technical details and supports retry', async () => {
  let calls = 0;
  const view = loadComponent('EvidenceRegistration', 'toggleHistory,loadHistory,records,historyError,busy', {
    get: async () => {
      if (++calls === 1) throw Error('private writeback error');
      return [];
    },
  });
  await view.toggleHistory();
  assert.ok(view.historyError.value);
  assert.doesNotMatch(view.historyError.value, /private/);
  await view.loadHistory(1);
  assert.equal(view.historyError.value, '');
  assert.equal(view.busy.value, false);
  assert.equal(view.records.value.length, 0);
  view.stop();
});
