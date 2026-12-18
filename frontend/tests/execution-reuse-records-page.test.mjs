import * as vue from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { compileFunction } from 'node:vm';
import { compileScript, parse } from 'vue/compiler-sfc';

const source = readFileSync(new URL('../src/views/execution/reuse-records.vue', import.meta.url), 'utf8');
function mount() {
  const route = { query: {} };
  const app = vue.reactive({ currentProjectId: 'project', currentOrgId: 'org' });
  let state;
  const requests = [];
  const exports = {};
  const js = ts.transpileModule(compileScript(parse(source).descriptor, { id: 'parent' }).content, {
    compilerOptions: { module: ts.ModuleKind.CommonJS },
  }).outputText;
  compileFunction(js, ['exports', 'require'])(exports, (name) => {
    if (name === 'vue') return vue;
    if (name === 'vue-router')
      return { useRoute: () => route, useRouter: () => ({ replace: async () => undefined, push: () => undefined }) };
    if (name === '@/api/http')
      return {
        default: {
          get: (req) =>
            req.url === '/business-assets'
              ? Promise.resolve([])
              : new Promise((resolve, reject) => {
                  requests.push({ resolve, reject, req });
                }),
        },
      };
    if (name.includes('modules/app')) return { default: () => app };
    if (name.includes('businessAssetError')) return { default: () => 'error' };
    return {};
  });
  const renderer = vue.createRenderer({
    patchProp: () => undefined,
    insert: () => undefined,
    remove: () => undefined,
    createElement: () => ({}),
    createText: () => ({}),
    createComment: () => ({}),
    setText: () => undefined,
    setElementText: () => undefined,
    parentNode: () => undefined,
    nextSibling: () => undefined,
  });
  const mounted = renderer.createApp({
    setup() {
      state = exports.default.setup({}, { expose: () => undefined });
      return () => vue.h('div');
    },
  });
  mounted.mount({});
  return { state, requests, mounted };
}
test('mounted parent selects v3 operations and v2 branches', async () => {
  const { state: s, requests: r, mounted } = mount();
  await vue.nextTick();
  await [{ operations: [{ operationKey: 'operation' }] }, { branches: [{ branchKey: 'operation' }] }].reduce(
    async (previous, knowledge) => {
      await previous;
      s.selected.value = 'asset';
      const pending = s.selectAsset();
      r.at(-1).resolve({ versionId: 'v', knowledge });
      await pending;
      assert.deepEqual([...s.branchKeys.value], ['operation']);
      assert.equal(s.versionId.value, 'v');
    },
    Promise.resolve()
  );
  mounted.unmount();
});
test('late asset response and error cannot replace newer selection', async () => {
  const { state: s, requests: r, mounted } = mount();
  await vue.nextTick();
  s.selected.value = 'old';
  const old = s.selectAsset();
  s.selected.value = 'new';
  const newer = s.selectAsset();
  r[1].resolve({ versionId: 'new', knowledge: { operations: [{ operationKey: 'new' }] } });
  await newer;
  r[0].resolve({ versionId: 'old', knowledge: { branches: [{ branchKey: 'old' }] } });
  await old;
  assert.equal(s.versionId.value, 'new');
  assert.deepEqual([...s.branchKeys.value], ['new']);
  mounted.unmount();
});
