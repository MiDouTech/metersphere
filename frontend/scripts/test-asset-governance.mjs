import ts from 'typescript';

import { JSDOM } from 'jsdom';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';
import { compileFunction } from 'node:vm';
import { compileScript, parse } from 'vue/compiler-sfc';

const dom = new JSDOM('<html><body></body></html>', { url: 'http://localhost' });
['window', 'document', 'navigator', 'Element', 'HTMLElement', 'SVGElement', 'Node', 'localStorage'].forEach((key) => {
  Object.defineProperty(global, key, { value: dom.window[key], configurable: true });
});
const require = createRequire(import.meta.url);
const vue = require('vue');
const { mount, flushPromises } = require('@vue/test-utils');

const app = vue.reactive({ currentOrgId: 'org-a' });
const user = vue.reactive({ id: 'user-a' });
function load(path, mocks = {}, sfc = true) {
  const source = readFileSync(new URL(path, import.meta.url), 'utf8');
  const code = sfc
    ? compileScript(parse(source).descriptor, { id: 'governance-tests', inlineTemplate: true }).content
    : source;
  const js = ts.transpileModule(code, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  }).outputText;
  const exports = {};
  compileFunction(js, ['exports', 'require'])(exports, (name) => {
    if (name === 'vue') return vue;
    if (name.includes('store/modules/app')) return { __esModule: true, default: () => app };
    if (name.includes('store/modules/user')) return { __esModule: true, default: () => user };
    if (name.includes('businessAssetError')) return { __esModule: true, default: () => 'safe failure' };
    assert.ok(Object.hasOwn(mocks, name), name);
    return mocks[name];
  });
  return exports;
}
const base = '../src/views/test-asset/components/';
test('real column header keyboard bounds and isolated persisted preferences', async () => {
  localStorage.clear();
  const component = load(`${base}AssetColumnHeader.vue`).default;
  const wrapper = mount(component, {
    props: { label: '编号', width: 100, initialWidth: 180, preferenceKey: 'table:code' },
  });
  const handle = wrapper.find('[role=separator]');
  await handle.trigger('keydown', { key: 'ArrowLeft', shiftKey: true });
  assert.equal(wrapper.emitted('resize').at(-1)[0], 80);
  await wrapper.setProps({ width: 1590 });
  await handle.trigger('keydown', { key: 'ArrowRight', shiftKey: true });
  assert.equal(wrapper.emitted('resize').at(-1)[0], 1600);
  app.currentOrgId = 'org-b';
  await vue.nextTick();
  assert.equal(wrapper.emitted('resize').at(-1)[0], 180);
  user.id = 'user-b';
  await vue.nextTick();
  assert.equal(wrapper.emitted('resize').at(-1)[0], 180);
  user.id = 'user-a';
  app.currentOrgId = 'org-a';
  await vue.nextTick();
  assert.equal(wrapper.emitted('resize').at(-1)[0], 1600);
  wrapper.unmount();
});
test('schema-only revision save, invalid fields and obsolete scope response', async () => {
  let finish;
  const calls = [];
  const api = {
    saveDataAsset: (body) => {
      calls.push(body);
      return new Promise((resolve) => {
        finish = resolve;
      });
    },
  };
  const component = load(`${base}DataSchemaEditor.vue`, { '@/api/modules/test-data-assets': api }).default;
  const wrapper = mount(component, {
    props: {
      assetId: 'a',
      revision: 7,
      editable: true,
      schema: { headerMode: 'NONE', columns: [{ key: 'c1', name: '编号' }] },
    },
    global: {
      stubs: {
        'a-button': { template: '<button @click="$emit(\'click\')"><slot/></button>' },
        'a-input': {
          props: ['modelValue'],
          template: '<input :value="modelValue" @input="$emit(\'update:modelValue\',$event.target.value)"/>',
        },
      },
    },
  });
  await wrapper.find('input').setValue(' ');
  await wrapper.find('button').trigger('click');
  assert.equal(calls.length, 0);
  await wrapper.find('input').setValue('编码');
  await wrapper.find('button').trigger('click');
  assert.deepEqual(Object.keys(calls[0]).sort(), ['expectedRevision', 'id', 'tabularSchema']);
  assert.equal(calls[0].expectedRevision, 7);
  await wrapper.setProps({ assetId: 'b', revision: 1 });
  finish();
  await flushPromises();
  assert.equal(wrapper.emitted('saved'), undefined);
  wrapper.unmount();
});
test('real import templates parse, preserve text zeros, reject data arrays and malformed protocols', () => {
  const mod = load('../src/utils/assetImportTemplates.ts', {}, false);
  const document = structuredClone(mod.businessSchema2Example);
  assert.equal(mod.readBusinessImport('v3.json', JSON.stringify(document)).ok, true);
  document.knowledge.operations[0].steps = null;
  assert.equal(mod.readBusinessImport('broken-v3.json', JSON.stringify(document)).ok, false);
  assert.equal(mod.readBusinessImport('example.md', mod.businessMarkdownExample).ok, true);
  assert.equal(mod.readBusinessImport('example.json', JSON.stringify(mod.businessJsonExample)).ok, true);
  assert.equal(mod.readBusinessImport('data.json', JSON.stringify(mod.dataJsonExample)).ok, false);
  assert.equal(mod.dataJsonExample[0]['智能营销码流水号'], '00300001');
  assert.equal(mod.readBusinessImport('empty.md', ' ').ok, false);
  assert.equal(mod.readBusinessImport('bad.json', '{').ok, false);
  assert.equal(mod.readBusinessImport('bad.csv', 'a,b').ok, false);
});

test('preview is read-only, switches mode and ignores obsolete requests', async () => {
  const pending = [];
  const api = {
    previewDataAsset: (file, mode) =>
      new Promise((resolve, reject) => {
        pending.push({ file, mode, resolve, reject });
      }),
    saveDataAsset: () => assert.fail('preview persisted data'),
  };
  const component = load(`${base}DataUploadPreview.vue`, {
    '@/api/modules/test-data-assets': api,
    './AssetTable': { __esModule: true, default: vue.defineComponent({ template: '<div/>' }) },
  }).default;
  const wrapper = mount(component, {
    props: { visible: false, saving: false, file: new dom.window.File(['a'], 'a.csv') },
    global: {
      stubs: {
        'a-modal': { template: '<section><slot/></section>' },
        'a-radio-group': {
          props: ['modelValue'],
          template: "<button @click=\"$emit('update:modelValue','FIRST_ROW')\">mode</button>",
        },
        'a-radio': true,
        'a-alert': { template: '<aside><slot/></aside>' },
        'a-spin': true,
      },
    },
  });
  await wrapper.setProps({ visible: true });
  assert.equal(pending.length, 1);
  assert.equal(pending[0].mode, 'NONE');
  await wrapper.find('button').trigger('click');
  assert.equal(pending.length, 2);
  assert.equal(pending[1].mode, 'FIRST_ROW');
  pending[1].reject(new Error('private failure'));
  await flushPromises();
  assert.match(wrapper.text(), /safe failure/);
  pending[0].resolve({ rowCount: 999, items: [], tabularSchema: { columns: [] } });
  await flushPromises();
  assert.doesNotMatch(wrapper.text(), /999/);
  assert.equal(wrapper.emitted('confirm'), undefined);
  wrapper.unmount();
});
