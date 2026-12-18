import * as Vue from 'vue';
import { computed, reactive, ref } from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { compileFunction } from 'node:vm';
import { compileScript, compileTemplate, parse } from 'vue/compiler-sfc';
import { renderToString } from 'vue/server-renderer';

const gateSource = ts.transpileModule(
  readFileSync(new URL('../src/utils/latestRequest.ts', import.meta.url), 'utf8').replace(
    'export default function',
    'function'
  ),
  { compilerOptions: { target: ts.ScriptTarget.ES2022 } }
).outputText;
const createLatestRequest = compileFunction(`${gateSource};return createLatestRequest;`, [])();

const appErrors = {};
compileFunction(
  ts.transpileModule(readFileSync(new URL('../src/utils/appError.ts', import.meta.url), 'utf8'), {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
  }).outputText,
  ['exports']
)(appErrors);
const { ensureAppError, formatAppErrorMessage } = appErrors;

const tick = () =>
  new Promise((resolve) => {
    setImmediate(resolve);
  });
function deferred() {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { promise, resolve };
}
function source(name) {
  return readFileSync(new URL(`../src/components/business/hifox-handoff/${name}.vue`, import.meta.url), 'utf8');
}
function harness(name, overrides = {}) {
  const props = reactive({ projectId: 'a', side: 'plan', objectId: 'plan' });
  const app = reactive({ currentProjectId: 'a' });
  const watchers = [];
  const unmounts = [];
  const calls = [];
  const defaults = {
    getSummary: async () => ({
      enabled: true,
      canManage: true,
      eligibility: { eligible: true, functionalCount: 2 },
      timeState: '历史待补推',
    }),
    getConfiguration: async () => ({
      revision: 1,
      authMode: 'NONE',
      configured: true,
      tokenConfigured: false,
      enabled: false,
      external_grant: true,
    }),
    getRecords: async () => ({ items: [], total: 0 }),
    previewAction: async () => ({ previewId: 'p', expiresAt: Date.now() + 600000, payload: { scope: 'FUNCTIONAL' } }),
    confirmAction: async () => ({}),
    saveConfiguration: async () => ({}),
    disableConfiguration: async () => ({}),
    grantConfiguration: async () => ({}),
  };
  const apiNames = Object.keys(defaults);
  let script = source(name)
    .match(/<script setup lang="ts">([\s\S]*?)<\/script>/)[1]
    .replace(/^\s*import[\s\S]*?;/gm, '');
  script = ts.transpileModule(script, { compilerOptions: { target: ts.ScriptTarget.ES2022 } }).outputText;
  const exposed = {
    card: 'load,prepare,confirm,view,preview,acknowledged,visible,busy,error,canSend',
    configuration: 'load,save,enable,confirmEnable,draft,view,preview,acknowledged,visible,busy,error',
    records: 'load,search,rows,keyword,state,sourceChanged,createdRange,page,total,error,selected',
  }[name];
  const fn = compileFunction(`const states = {NONE:'尚无投递记录',READY:'待推送'};${script};return {${exposed}}`, [
    'createLatestRequest',
    'ref',
    'computed',
    'watch',
    'onBeforeUnmount',
    'defineProps',
    'useAppStore',
    'Message',
    'ensureAppError',
    'formatAppErrorMessage',
    ...apiNames,
  ]);
  const api = fn(
    createLatestRequest,
    ref,
    computed,
    (_getter, callback, options) => {
      watchers.push(callback);
      if (options?.immediate) callback();
    },
    (cb) => unmounts.push(cb),
    () => props,
    () => app,
    { success: () => undefined, error: () => undefined },
    ensureAppError,
    formatAppErrorMessage,
    ...apiNames.map((key) => async (...args) => {
      calls.push({ name: key, args });
      return (overrides[key] || defaults[key])(...args);
    })
  );
  return {
    api,
    calls,
    props,
    app,
    switchProject() {
      props.projectId = 'b';
      app.currentProjectId = 'b';
      watchers[0]();
    },
    unmount() {
      unmounts.forEach((callback) => callback());
    },
  };
}
['card', 'configuration', 'records', 'details', 'listCell', 'inspection'].forEach((name) => {
  test(`SFC ${name} script and template compile`, () => {
    const { descriptor, errors } = parse(source(name));
    assert.deepEqual(errors, []);
    compileScript(descriptor, { id: name });
    assert.deepEqual(
      compileTemplate({
        source: descriptor.template.content,
        filename: `${name}.vue`,
        id: name,
        compilerOptions: { expressionPlugins: ['typescript'] },
      }).errors,
      []
    );
  });
});
test('plan preview requires explicit risk acknowledgement and releases busy after success', async () => {
  const h = harness('card');
  await tick();
  await h.api.prepare();
  assert.equal(h.api.visible.value, true);
  assert.equal(await h.api.confirm(), false);
  assert.equal(h.calls.filter((c) => c.name === 'confirmAction').length, 0);
  h.api.acknowledged.value = true;
  await h.api.confirm();
  assert.equal(h.calls.filter((c) => c.name === 'confirmAction').length, 1);
  assert.equal(h.api.busy.value, false);
});
test('review card cannot invoke plan mutation', async () => {
  const h = harness('card');
  await tick();
  h.props.side = 'review';
  await h.api.prepare();
  assert.equal(h.calls.filter((c) => c.name === 'previewAction').length, 0);
});
test('missing time and exhausted budget disable send', async () => {
  const h = harness('card', {
    getSummary: async () => ({
      enabled: true,
      canManage: true,
      eligibility: { eligible: true },
      timeState: '原通过时间待核实',
    }),
  });
  await tick();
  await h.api.prepare();
  assert.equal(h.calls.filter((c) => c.name === 'previewAction').length, 0);
  h.api.view.value.timeState = '历史待补推';
  h.api.view.value.delivery = { business_key: 'key', state: 'FAILED', attempts_used: 4 };
  await h.api.prepare();
  assert.equal(h.calls.filter((c) => c.name === 'previewAction').length, 0);
});
test('stale project summary is ignored', async () => {
  const d = deferred();
  const h = harness('card', {
    getSummary: (project) => (project === 'a' ? d.promise : Promise.resolve({ marker: 'b' })),
  });
  h.switchProject();
  await tick();
  d.resolve({ marker: 'a' });
  await tick();
  assert.equal(h.api.view.value.marker, 'b');
});
test('stale preview cannot reopen another project', async () => {
  const d = deferred();
  const h = harness('card', { previewAction: () => d.promise });
  await tick();
  const running = h.api.prepare();
  h.switchProject();
  d.resolve({ previewId: 'old', expiresAt: Date.now() + 10000, payload: {} });
  await running;
  assert.equal(h.api.visible.value, false);
});
test('expired preview cannot confirm', async () => {
  const h = harness('card');
  await tick();
  await h.api.prepare();
  h.api.preview.value.expiresAt = 1;
  h.api.acknowledged.value = true;
  assert.equal(await h.api.confirm(), false);
  assert.equal(h.calls.filter((c) => c.name === 'confirmAction').length, 0);
});
test('lost confirmation response reuses same preview', async () => {
  let n = 0;
  const h = harness('card', {
    confirmAction: async () => {
      if (++n === 1) throw Error('lost');
    },
  });
  await tick();
  await h.api.prepare();
  h.api.acknowledged.value = true;
  assert.equal(await h.api.confirm(), false);
  await h.api.confirm();
  const calls = h.calls.filter((c) => c.name === 'confirmAction');
  assert.deepEqual(calls[0].args, calls[1].args);
});
test('unmount invalidates pending preview', async () => {
  const d = deferred();
  const h = harness('card', { previewAction: () => d.promise });
  await tick();
  const running = h.api.prepare();
  h.unmount();
  d.resolve({ previewId: 'late', payload: {} });
  await running;
  assert.equal(h.api.visible.value, false);
});
test('configuration failure preserves secret inputs; success clears them', async () => {
  let fail = true;
  const h = harness('configuration', {
    saveConfiguration: async () => {
      if (fail) throw Error('failed');
    },
  });
  await tick();
  h.api.draft.value.url = 'https://receiver.example.test/?private=sample';
  h.api.draft.value.token = 'sample-token';
  await h.api.save();
  assert.equal(h.api.draft.value.token, 'sample-token');
  fail = false;
  await h.api.save();
  assert.equal(h.api.draft.value.token, '');
  assert.equal(h.api.draft.value.url, '');
  assert.equal(h.api.busy.value, false);
});
test('configuration never populates saved URL or token', async () => {
  const h = harness('configuration');
  await tick();
  assert.equal(h.api.draft.value.url, '');
  assert.equal(h.api.draft.value.token, '');
  assert.equal(h.calls.filter((c) => c.name === 'confirmAction').length, 0);
});
test('platform configuration ignores outer project changes for every read and save', async () => {
  const h = harness('configuration');
  await tick();
  h.props.projectId = 'untrusted-project';
  h.app.currentProjectId = 'B';
  h.api.draft.value.url = 'https://receiver.example.test/platform';
  await h.api.save();
  assert.ok(h.calls.some((call) => call.name === 'saveConfiguration'));
  h.calls
    .filter((call) => ['getConfiguration', 'saveConfiguration'].includes(call.name))
    .forEach((call) => {
      assert.equal(call.args[0], '__MSP_PLATFORM_NOTIFICATIONS__');
    });
});
test('a failed initial configuration read cannot save an empty draft', async () => {
  const h = harness('configuration', {
    getConfiguration: async () => {
      throw Error('unavailable');
    },
  });
  await tick();
  await h.api.save();
  assert.equal(h.api.error.value, true);
  assert.equal(h.calls.filter((call) => call.name === 'saveConfiguration').length, 0);
});
test('duplicate platform saves share one in-progress operation', async () => {
  const d = deferred();
  const h = harness('configuration', { saveConfiguration: () => d.promise });
  await tick();
  const first = h.api.save();
  const second = h.api.save();
  await tick();
  assert.equal(h.calls.filter((call) => call.name === 'saveConfiguration').length, 1);
  d.resolve({});
  await Promise.all([first, second]);
  assert.equal(h.api.busy.value, false);
});
test('only CM preview contains no invented historical count', async () => {
  const h = harness('configuration', {
    previewAction: async () => ({ previewId: 'p', expiresAt: Date.now() + 10000, payload: { scope: 'FUNCTIONAL' } }),
  });
  await tick();
  await h.api.enable();
  assert.equal(h.api.preview.value.payload.visibleCount, undefined);
  assert.equal(h.api.acknowledged.value, false);
  assert.equal(await h.api.confirmEnable(), false);
});
test('records ignore old project responses', async () => {
  const d = deferred();
  const h = harness('records', {
    getRecords: (project) =>
      project === 'a' ? d.promise : Promise.resolve({ items: [{ business_key: 'b' }], total: 1 }),
  });
  h.switchProject();
  await tick();
  d.resolve({ items: [{ business_key: 'private-a' }], total: 100 });
  await tick();
  assert.equal(h.api.rows.value[0].business_key, 'b');
  assert.equal(h.api.total.value, 1);
});
test('record load failure preserves filters and is not empty success', async () => {
  const h = harness('records', {
    getRecords: async () => {
      throw Error('failed');
    },
  });
  await tick();
  h.api.keyword.value = 'plan';
  h.api.state.value = 'FAILED';
  await h.api.load();
  assert.equal(h.api.error.value, true);
  assert.equal(h.api.keyword.value, 'plan');
  assert.equal(h.api.state.value, 'FAILED');
});

test('proven unsent legacy uses only explicit migration preview', async () => {
  const h = harness('card', {
    getSummary: async () => ({
      enabled: true,
      canManage: true,
      eligibility: { eligible: true },
      timeState: '历史待补推',
      legacy: true,
      legacyCanMigrate: true,
    }),
  });
  await tick();
  await h.api.prepare();
  assert.equal(h.calls.find((c) => c.name === 'previewAction').args[2], 'MIGRATE_UNSENT');
  assert.equal(h.calls.filter((c) => c.name === 'confirmAction').length, 0);
});

test('combined source and creation-time filters survive pagination and failed retry', async () => {
  let fail = false;
  const h = harness('records', {
    getRecords: async (_p, page, _k, _s, changed, from, to) => {
      if (fail) throw Error('read-failed');
      return {
        items: [{ business_key: changed ? 'changed' : 'unchanged' }],
        total: from === 2000 && to === 3000 ? 21 : 1,
      };
    },
  });
  await tick();
  h.api.keyword.value = 'plan';
  h.api.state.value = 'SUCCESS';
  h.api.sourceChanged.value = true;
  h.api.createdRange.value = [2000, 3000];
  h.api.page.value = 8;
  h.api.search();
  await tick();
  assert.equal(h.api.page.value, 1);
  assert.equal(h.api.total.value, 21);
  h.api.page.value = 2;
  await h.api.load();
  assert.deepEqual(h.calls.filter((c) => c.name === 'getRecords').at(-1).args, [
    'a',
    2,
    'plan',
    'SUCCESS',
    true,
    2000,
    3000,
  ]);
  fail = true;
  await h.api.load();
  assert.equal(h.api.error.value, true);
  assert.deepEqual(h.api.createdRange.value, [2000, 3000]);
  assert.equal(h.api.sourceChanged.value, true);
  fail = false;
  await h.api.load();
  assert.equal(h.api.error.value, false);
  assert.equal(h.api.page.value, 2);
});
test('project switch clears every filter and ignores old filtered response', async () => {
  const d = deferred();
  let pending = false;
  const h = harness('records', {
    getRecords: (project) => (pending && project === 'a' ? d.promise : Promise.resolve({ items: [], total: 0 })),
  });
  await tick();
  h.api.sourceChanged.value = false;
  h.api.createdRange.value = [100, 200];
  h.api.state.value = 'SUCCESS';
  h.api.keyword.value = 'private-a';
  pending = true;
  const read = h.api.load();
  h.switchProject();
  await tick();
  d.resolve({ items: [{ business_key: 'old-private' }], total: 9 });
  await read;
  assert.equal(h.api.sourceChanged.value, undefined);
  assert.equal(h.api.createdRange.value, undefined);
  assert.equal(h.api.keyword.value, '');
  assert.equal(h.api.state.value, undefined);
  assert.deepEqual(h.api.rows.value, []);
});

function renderedComponent(name, setupBindings, props = ['value']) {
  const compiled = compileTemplate({
    source: parse(source(name)).descriptor.template.content,
    filename: `${name}.vue`,
    id: name,
    compilerOptions: { expressionPlugins: ['typescript'] },
  });
  assert.deepEqual(compiled.errors, []);
  const code = compiled.code
    .replace(
      /import\s*\{([^}]+)\}\s*from ["']vue["']/g,
      (_all, names) => `const {${names.replace(/\bas\b/g, ':')}} = Vue;`
    )
    .replace('export function render', 'function render');
  const js = ts.transpileModule(code, { compilerOptions: { target: ts.ScriptTarget.ES2022 } }).outputText;
  const render = compileFunction(`${js};return render;`, ['Vue'])(Vue);
  return Vue.defineComponent({ props, setup: () => setupBindings, render });
}
const checkedInspection = {
  timeEvidence: {
    reference: 'snapshot-reference',
    revision: 'time-proof-revision',
    occurredAt: '2026-11-06T02:10:00Z',
  },
  sourceVersion: {
    revision: 'source-version',
    memberVersion: '7',
    ruleRevision: 'rule-version',
    snapshotHash: 'snapshot-hash',
  },
  functionalCount: 2,
  frozenEventId: 'frozen-event-id',
  pauseReasons: ['DISABLED', 'PG_REVOKED'],
};
const inspectionComponent = () =>
  renderedComponent('inspection', { reasons: { DISABLED: '推送已关闭', PG_REVOKED: '出站授权已撤销或等待显式恢复' } });
test('inspection renders real evidence, source versions, functional count, frozen event and every pause', async () => {
  const html = await renderToString(Vue.createSSRApp(inspectionComponent(), { value: checkedInspection }));
  [
    'snapshot-reference',
    'time-proof-revision',
    '2026-11-06T02:10:00Z',
    'source-version',
    'rule-version',
    'snapshot-hash',
    'frozen-event-id',
    '功能用例：2条',
    '推送已关闭',
    '出站授权已撤销',
  ].forEach((value) => {
    assert.ok(html.includes(value), value);
  });
  const empty = await renderToString(
    Vue.createSSRApp(inspectionComponent(), { value: { ...checkedInspection, frozenEventId: null, pauseReasons: [] } })
  );
  assert.ok(empty.includes('尚未首次冻结'));
  assert.ok(empty.includes('暂无暂停或停止原因'));
});
test('details renders audit operators and explicit empty audit state', async () => {
  const Table = Vue.defineComponent({
    props: ['data'],
    setup(props, { slots }) {
      Vue.provide(
        'audit-test-rows',
        Vue.computed(() => props.data || [])
      );
      return () => Vue.h('div', props.data?.length ? slots.columns?.() : slots.empty?.());
    },
  });
  const Column = Vue.defineComponent({
    props: ['title', 'dataIndex'],
    setup(props, { slots }) {
      const rows = Vue.inject('audit-test-rows');
      return () =>
        Vue.h('div', [
          props.title,
          ...rows.value.map((record) =>
            Vue.h('span', slots.cell ? slots.cell({ record }) : String(record[props.dataIndex] ?? ''))
          ),
        ]);
    },
  });
  const detail = renderedComponent('details', { states: { PAUSED: '已暂停' }, risk: '重复风险' });
  async function render(audits) {
    const app = Vue.createSSRApp(detail, {
      value: {
        state: 'PAUSED',
        attempts_used: 1,
        event_id: 'e',
        url_revision: 1,
        next_at: 0,
        inspection: checkedInspection,
        attempts: [],
        audits,
      },
    });
    app.component('ATable', Table);
    app.component('ATableColumn', Column);
    app.component('Inspection', inspectionComponent());
    return renderToString(app);
  }
  const html = await render([
    { id: '1', actor: 'operator-1', action: 'PAUSE_DISABLED', revision: 2, time: 1000, scope: 'DELIVERY' },
    { id: '2', actor: 'operator-2', action: 'RESUME', revision: 3, time: 2000, scope: 'DELIVERY' },
  ]);
  assert.ok(html.includes('operator-1'));
  assert.ok(html.includes('operator-2'));
  assert.ok(html.includes('PAUSE_DISABLED'));
  assert.ok(html.includes('RESUME'));
  assert.ok((await render([])).includes('暂无操作审计记录'));
});

test('confirmation modal renders the shared inspection before acknowledgement', async () => {
  const wrapper = Vue.defineComponent({
    setup(_p, { slots }) {
      return () => Vue.h('div', slots.default?.());
    },
  });
  const component = renderedComponent(
    'card',
    {
      view: { eligibility: { eligible: true, functionalCount: 2 }, timeState: '历史待补推' },
      loading: false,
      error: false,
      busy: false,
      visible: true,
      canSend: false,
      preview: {
        message: '重复风险',
        payload: {
          inspection: checkedInspection,
          occurredAt: '2026-11-06T02:10:00Z',
          interval: '历史待补推',
          attemptsUsed: 1,
          remaining: 3,
          configuration: { urlRevision: 2, authMode: 'BEARER' },
        },
      },
      risk: '重复风险',
      acknowledged: false,
      load: () => undefined,
      confirm: () => undefined,
    },
    ['side', 'objectId']
  );
  const app = Vue.createSSRApp(component, { side: 'plan', objectId: 'p' });
  ['a-spin', 'a-modal', 'a-button', 'a-checkbox', 'a-alert', 'Details'].forEach((name) => {
    app.component(name, wrapper);
  });
  app.component('Inspection', inspectionComponent());
  const html = await renderToString(app);
  [
    'snapshot-reference',
    'time-proof-revision',
    'source-version',
    'frozen-event-id',
    '功能用例：2条',
    '已理解重复处理风险',
  ].forEach((field) => {
    assert.ok(html.includes(field), field);
  });
});
test('real API wrapper forwards independent false source flag and both time bounds', () => {
  const raw = readFileSync(new URL('../src/api/modules/hifox-handoff/index.ts', import.meta.url), 'utf8').replace(
    /^import[^;]+;/gm,
    ''
  );
  const compiled = ts.transpileModule(raw, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
  }).outputText;
  let request;
  const api = compileFunction(`${compiled};return exports;`, ['MSR', 'exports'])(
    {
      get(value) {
        request = value;
        return Promise.resolve({});
      },
    },
    {}
  );
  api.getRecords('a', 2, 'plan', 'SUCCESS', false, 100, 200);
  assert.deepEqual(request.params, {
    projectId: 'a',
    page: 2,
    size: 20,
    keyword: 'plan',
    state: 'SUCCESS',
    sourceChanged: false,
    from: 100,
    to: 200,
  });
});
