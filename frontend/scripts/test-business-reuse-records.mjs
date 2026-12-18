import ts from 'typescript';

import { JSDOM } from 'jsdom';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';
import { compileFunction } from 'node:vm';
import { compileScript, compileTemplate, parse } from 'vue/compiler-sfc';

const dom = new JSDOM('<html><body></body></html>');
['window', 'document', 'navigator', 'Element', 'HTMLElement', 'SVGElement', 'Node'].forEach((key) => {
  Object.defineProperty(global, key, { value: dom.window[key], configurable: true });
});
const require = createRequire(import.meta.url);
const vue = require('vue');
const { mount, flushPromises } = require('@vue/test-utils');

const source = readFileSync(
  new URL('../src/views/execution/components/BusinessReuseRecords.vue', import.meta.url),
  'utf8'
);
test('reuse record SFC script and template compile', () => {
  const { descriptor, errors } = parse(source);
  assert.deepEqual(errors, []);
  const script = compileScript(descriptor, { id: 'reuse' });
  assert.ok(script.content);
  const template = compileTemplate({
    id: 'reuse',
    source: descriptor.template.content,
    filename: 'BusinessReuseRecords.vue',
  });
  assert.deepEqual(template.errors, []);
});
test('facts remain text and records bind to organization and request revision', () => {
  assert.ok(!source.includes('v-html'));
  [
    'app.currentOrgId',
    'expectedRevision',
    'revisionReason',
    'crypto.randomUUID()',
    'URL.revokeObjectURL',
    'handleForbiddenLocally',
    'LEGACY_UNATTRIBUTED',
  ].forEach((boundary) => {
    assert.ok(source.includes(boundary), boundary);
  });
});
test('standalone execution page compiles and exposes URL record navigation', () => {
  const page = readFileSync(new URL('../src/views/execution/reuse-records.vue', import.meta.url), 'utf8');
  const { descriptor, errors } = parse(page);
  assert.deepEqual(errors, []);
  assert.ok(compileScript(descriptor, { id: 'reuse-page' }).content);
  assert.deepEqual(
    compileTemplate({ id: 'reuse-page', source: descriptor.template.content, filename: 'reuse-records.vue' }).errors,
    []
  );
  assert.ok(page.includes('route.query.recordId'));
  assert.ok(page.includes('initial-record-id'));
});
test('new record creates editable external draft without connecting a fake session', async () => {
  const calls = [];
  const compiled = compileScript(parse(source).descriptor, { id: 'reuse-runtime', inlineTemplate: true }).content;
  const js = ts.transpileModule(compiled, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  }).outputText;
  const exports = {};
  compileFunction(js, ['exports', 'require'])(exports, (name) => {
    if (name === '@/api/http')
      return {
        __esModule: true,
        default: {
          get: async (req) => {
            calls.push(req);
            return { records: [], total: 0 };
          },
          post: async (req) => {
            calls.push(req);
            throw new Error('injected');
          },
        },
      };
    if (name === '@/store/modules/app') return { __esModule: true, default: () => ({ currentOrgId: 'org' }) };
    if (name === '@/utils/businessAssetError') return { __esModule: true, default: (_, fallback) => fallback };
    assert.equal(name, 'vue');
    return vue;
  });
  const wrapper = mount(exports.default, {
    props: { assetId: 'asset', sourceProjectId: 'project', versionId: 'version', branchKeys: ['save'] },
    global: {
      stubs: {
        'a-button': { template: '<button @click="$emit(\'click\')"><slot /></button>' },
        'a-drawer': { props: ['visible'], template: '<aside v-if="visible"><slot /></aside>' },
        'a-spin': { template: '<div><slot /></div>' },
        'a-form': { template: '<form><slot /></form>' },
        'a-form-item': { template: '<label><slot /></label>' },
      },
    },
  });
  await flushPromises();
  const create = wrapper.findAll('button').find((b) => b.text().includes('新增记录'));
  assert.ok(create);
  await create.trigger('click');
  await flushPromises();
  assert.ok(wrapper.text().includes('EXTERNAL_SESSION'));
  assert.ok(wrapper.text().includes('选择已有真实会话'));
  assert.equal(
    calls.some((c) => c.url.includes('connect')),
    false
  );
  const save = wrapper.findAll('button').find((b) => b.text() === '保存修订');
  assert.ok(save);
  await save.trigger('click');
  await flushPromises();
  const first = calls.find((c) => c.data);
  assert.ok(first);
  assert.equal(first.data.expectedRevision, 0);
  assert.ok(wrapper.text().includes('输入和请求编号已保留'));
  await save.trigger('click');
  await flushPromises();
  assert.equal(calls.filter((c) => c.data).length, 2);
  assert.equal(calls.filter((c) => c.data)[1].data.requestId, first.data.requestId);
  assert.ok(wrapper.text().includes('选择已有真实会话'));
  wrapper.unmount();
});

test('multi-reference step templates resolve each authorized immutable branch without actual results', async () => {
  let state;
  const calls = [];
  const compiled = compileScript(parse(source).descriptor, { id: 'multi' }).content;
  const js = ts.transpileModule(compiled, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, esModuleInterop: true },
  }).outputText;
  const exports = {};
  compileFunction(js, ['exports', 'require'])(exports, (name) => {
    if (name === '@/api/http')
      return {
        __esModule: true,
        default: {
          get: async (req) => {
            calls.push(req);
            return {
              versionId: req.params.versionId,
              knowledge:
                req.params.versionId === 'v2'
                  ? {
                      operations: [
                        {
                          operationKey: 'branch',
                          title: '操作',
                          steps: [{ stepKey: 'save', title: '保存', content: '提交' }],
                        },
                      ],
                    }
                  : {
                      branches: [
                        {
                          branchKey: 'branch',
                          steps: [{ stepKey: 'save', expectedCheckpoint: `expected ${req.params.versionId}` }],
                        },
                      ],
                    },
              records: [],
            };
          },
        },
      };
    if (name === '@/store/modules/app') return { __esModule: true, default: () => ({ currentOrgId: 'org' }) };
    if (name === '@/utils/businessAssetError') return { __esModule: true, default: () => 'error' };
    assert.equal(name, 'vue');
    return vue;
  });
  const w = mount({
    setup() {
      state = exports.default.setup(
        { assetId: 'asset', sourceProjectId: 'project', versionId: 'v1' },
        { expose: () => undefined, emit: () => undefined }
      );
      return () => vue.h('div');
    },
  });
  state.createRecord();
  const refs = [
    { assetId: 'a', versionId: 'v1', branchKey: 'branch' },
    { assetId: 'b', versionId: 'v2', branchKey: 'branch' },
  ];
  state.newRefs.knowledgeRefs = JSON.stringify(refs);
  await state.loadKnowledge();
  assert.deepEqual(
    JSON.parse(JSON.stringify(state.detail.value.supplement.frozenStepKeys)),
    refs.map((r) => JSON.stringify([r.assetId, r.versionId, r.branchKey, 'save']))
  );
  const steps = JSON.parse(state.inputs.steps);
  assert.equal(steps.length, 2);
  assert.equal(steps[1].expectedSnapshot, '');
  assert.equal(steps[0].result, undefined);
  assert.equal(steps[0].actual, undefined);
  state.newRefs.knowledgeRefs = '[]';
  assert.equal(state.inputs.steps, '[]');
  assert.equal(state.detail.value.supplement.frozenStepKeys.length, 0);
  w.unmount();
});

test('mounted cursor navigation crosses empty authorized batches and returns using cursor stack', async () => {
  let state;
  const calls = [];
  const code = ts.transpileModule(compileScript(parse(source).descriptor, { id: 'pages' }).content, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, esModuleInterop: true },
  }).outputText;
  const exports = {};
  compileFunction(code, ['exports', 'require'])(exports, (name) => {
    if (name === '@/api/http')
      return {
        __esModule: true,
        default: {
          get: async (req) => {
            calls.push(req.params.cursor);
            return req.params.cursor === 'cursor-2'
              ? { records: [{ recordId: 'historical' }], hasMore: false, nextCursor: '', total: 1 }
              : { records: [], hasMore: true, nextCursor: 'cursor-2', total: 0 };
          },
        },
      };
    if (name === '@/store/modules/app') return { __esModule: true, default: () => ({ currentOrgId: 'org' }) };
    if (name === '@/utils/businessAssetError') return { __esModule: true, default: () => 'error' };
    assert.equal(name, 'vue');
    return vue;
  });
  const w = mount({
    setup() {
      state = exports.default.setup(
        { assetId: 'asset', sourceProjectId: 'project' },
        { expose: () => undefined, emit: () => undefined }
      );
      return () => vue.h('div');
    },
  });
  await flushPromises();
  assert.equal(state.hasMore.value, true);
  assert.equal(state.records.value.length, 0);
  state.changePage(2);
  await flushPromises();
  assert.equal(calls.at(-1), 'cursor-2');
  assert.equal(state.records.value[0].recordId, 'historical');
  assert.equal(state.hasMore.value, false);
  state.changePage(1);
  await flushPromises();
  assert.equal(calls.at(-1), undefined);
  assert.equal(state.page.value, 1);
  assert.ok(source.includes('非全量总数'));
  w.unmount();
});

test('operation dropdown shares references and source project invalidates pending templates', async () => {
  let state;
  const pending = [];
  const posted = [];
  const js = ts.transpileModule(compileScript(parse(source).descriptor, { id: 'switch' }).content, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, esModuleInterop: true },
  }).outputText;
  const exports = {};
  compileFunction(js, ['exports', 'require'])(exports, (name) => {
    if (name === '@/api/http')
      return {
        __esModule: true,
        default: {
          post: async (req) => {
            posted.push(req.data);
            throw new Error('captured');
          },
          get: (req) =>
            req.url.includes('/knowledge/')
              ? new Promise((resolve) => {
                  pending.push({ req, resolve });
                })
              : Promise.resolve({ records: [] }),
        },
      };
    if (name === '@/store/modules/app') return { __esModule: true, default: () => ({ currentOrgId: 'org' }) };
    if (name === '@/utils/businessAssetError') return { __esModule: true, default: () => 'error' };
    assert.equal(name, 'vue');
    return vue;
  });
  const w = mount({
    setup() {
      state = exports.default.setup(
        { assetId: 'asset', sourceProjectId: 'project', versionId: 'v', branchKeys: ['review', 'approve'] },
        { expose: () => undefined, emit: () => undefined }
      );
      return () => vue.h('div');
    },
  });
  state.createRecord();
  const review = state.loadKnowledge();
  state.newBranch.value = 'approve';
  assert.equal(JSON.parse(state.newRefs.knowledgeRefs)[0].branchKey, 'approve');
  const approve = state.loadKnowledge();
  pending[1].resolve({
    versionId: 'v',
    knowledge: { operations: [{ operationKey: 'approve', steps: [{ stepKey: 'approved' }] }] },
  });
  await approve;
  pending[0].resolve({
    versionId: 'v',
    knowledge: { branches: [{ branchKey: 'review', steps: [{ stepKey: 'reviewed' }] }] },
  });
  await review;
  assert.equal(JSON.parse(state.inputs.steps)[0].stepKey, 'approved');
  await state.save();
  assert.equal(posted[0].knowledgeRefs[0].branchKey, 'approve');
  assert.equal(posted[0].steps[0].stepKey, 'approved');
  assert.equal(posted[0].steps[0].actual, undefined);
  const oldProject = state.loadKnowledge();
  state.detail.value.sourceProjectId = 'other';
  assert.equal(state.inputs.steps, '[]');
  pending[2].resolve({
    versionId: 'v',
    knowledge: { operations: [{ operationKey: 'approve', steps: [{ stepKey: 'obsolete' }] }] },
  });
  await oldProject;
  assert.equal(state.inputs.steps, '[]');
  const multi = JSON.stringify([
    { assetId: 'a', versionId: 'v', branchKey: 'x' },
    { assetId: 'b', versionId: 'v', branchKey: 'y' },
  ]);
  state.newRefs.knowledgeRefs = multi;
  state.newBranch.value = 'review';
  assert.equal(state.newRefs.knowledgeRefs, multi);
  w.unmount();
});

test('evidence latest request wins and object URLs are released on replacement and close', async () => {
  let state;
  const pending = [];
  const revoked = [];
  let n = 0;
  const previous = { create: URL.createObjectURL, revoke: URL.revokeObjectURL };
  URL.createObjectURL = () => `blob:${++n}`;
  URL.revokeObjectURL = (value) => revoked.push(value);
  const js = ts.transpileModule(compileScript(parse(source).descriptor, { id: 'evidence' }).content, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, esModuleInterop: true },
  }).outputText;
  const exports = {};
  compileFunction(js, ['exports', 'require'])(exports, (name) => {
    if (name === '@/api/http')
      return {
        __esModule: true,
        default: {
          get: (req) =>
            req.url.includes('/evidence/')
              ? new Promise((resolve, reject) => {
                  pending.push({ resolve, reject });
                })
              : Promise.resolve({ records: [] }),
        },
      };
    if (name === '@/store/modules/app') return { __esModule: true, default: () => ({ currentOrgId: 'org' }) };
    if (name === '@/utils/businessAssetError') return { __esModule: true, default: () => 'error' };
    assert.equal(name, 'vue');
    return vue;
  });
  const w = mount({
    setup() {
      state = exports.default.setup(
        { assetId: 'asset', sourceProjectId: 'project' },
        { expose: () => undefined, emit: () => undefined }
      );
      return () => vue.h('div');
    },
  });
  await flushPromises();
  try {
    state.detail.value = { recordId: 'r' };
    const a = state.viewEvidence('a');
    const b = state.viewEvidence('b');
    pending[1].resolve({ content: 'Yg==', contentType: 'image/png' });
    await b;
    const chosen = state.imageUrl.value;
    pending[0].resolve({ content: 'YQ==', contentType: 'image/png' });
    await a;
    assert.equal(state.imageUrl.value, chosen);
    const c = state.viewEvidence('c');
    assert.ok(revoked.includes(chosen));
    state.close();
    pending[2].resolve({ content: 'Yw==', contentType: 'image/png' });
    await c;
    assert.equal(state.imageUrl.value, '');
    state.detail.value = { recordId: 'old' };
    const d = state.viewEvidence('d');
    state.detail.value = { recordId: 'new' };
    pending[3].reject(Error('late'));
    await d;
    assert.equal(state.detailError.value, '');
    state.detail.value = { recordId: 'old' };
    const e = state.viewEvidence('e');
    state.detail.value = { recordId: 'new' };
    pending[4].resolve({ content: 'YQ==', contentType: 'image/png' });
    await e;
    assert.equal(state.imageUrl.value, '');
  } finally {
    w.unmount();
    URL.createObjectURL = previous.create;
    URL.revokeObjectURL = previous.revoke;
  }
});
