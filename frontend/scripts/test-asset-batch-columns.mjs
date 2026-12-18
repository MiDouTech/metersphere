/* global globalThis */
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
  Object.defineProperty(globalThis, key, { value: dom.window[key], configurable: true });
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
    if (name in mocks) return mocks[name];
    throw new Error(['Unexpected dependency', name].join(' '));
  });
  return exports;
}
const base = '../src/views/test-asset/components/';
const arco = require('@arco-design/web-vue');

globalThis.ResizeObserver = class {
  observe() {
    return undefined;
  }

  unobserve() {
    return undefined;
  }

  disconnect() {
    return undefined;
  }
};
window.matchMedia = () => ({
  matches: false,
  addListener() {
    return undefined;
  },
  removeListener() {
    return undefined;
  },
});
test('batch result real Arco columns resize and retain paginated content', async () => {
  const header = load(`${base}AssetColumnHeader.vue`).default;
  const table = load(
    `${base}AssetTable.ts`,
    { '@arco-design/web-vue': arco, './AssetColumnHeader.vue': { __esModule: true, default: header } },
    false
  ).default;
  const items = Array.from({ length: 12 }, (_, i) => ({
    caseId: `case-${i + 1}`,
    state: 'SUCCESS',
    message: `result-${i + 1}`,
  }));
  const batch = load(`${base}CaseAssetBatchActions.vue`, {
    '@arco-design/web-vue': arco,
    './AssetTable': { __esModule: true, default: table },
    '@/utils/permission': { hasAnyPermission: () => true },
    '@/api/modules/case-management/featureCase': {
      latestAssetBatch: async () => ({ id: 'task', state: 'SUCCESS', items }),
    },
  }).default;
  const wrapper = mount(batch, {
    props: { catalogId: 'cat', ids: [], categories: [] },
    global: {
      plugins: [arco.default],
      directives: { 'operable-permission': () => undefined },
      stubs: { 'a-modal': { template: '<section><slot/></section>' } },
    },
  });
  await flushPromises();
  assert.equal(wrapper.findAllComponents(header).length, 3);
  assert.equal(wrapper.findAll('[role=separator]').length, 3);
  const handle = wrapper.find('[role=separator]');
  const before = Number(handle.attributes('aria-valuenow'));
  await handle.trigger('keydown', { key: 'ArrowRight' });
  assert.equal(Number(wrapper.find('[role=separator]').attributes('aria-valuenow')), before + 10);
  assert.match(wrapper.text(), /result-1/);
  assert.doesNotMatch(wrapper.text(), /result-12/);
  await vue.nextTick();
  // Drive real pagination control through its component event.
  wrapper.findComponent(arco.Pagination).vm.$emit('change', 2);
  await vue.nextTick();
  assert.match(wrapper.text(), /result-12/);
  wrapper.unmount();
});

test('real Arco preserves fixed operation column and full-width title wrapper', async () => {
  const header = load(`${base}AssetColumnHeader.vue`).default;
  const table = load(
    `${base}AssetTable.ts`,
    { '@arco-design/web-vue': arco, './AssetColumnHeader.vue': { __esModule: true, default: header } },
    false
  ).default;
  const wrapper = mount(table, {
    props: { tableKey: 'layout-regression' },
    attrs: { data: [{ id: 'one', title: 'Business' }], rowKey: 'id' },
    slots: {
      columns: () => [
        vue.h(arco.TableColumn, { title: '业务理解', dataIndex: 'title', width: 240 }),
        vue.h(arco.TableColumn, { title: '操作', width: 160, fixed: 'right' }, { cell: () => vue.h('button', '查看') }),
      ],
    },
    global: { plugins: [arco.default] },
  });
  await flushPromises();
  const titles = wrapper.findAll('.arco-table-th > .arco-table-cell .asset-column-heading');
  assert.equal(titles.length, 2);
  const operation = wrapper.findAll('.arco-table-th').find((th) => th.text().includes('操作'));
  assert.ok(operation.classes().includes('arco-table-col-fixed-right'));
  assert.ok(wrapper.findAll('.arco-table-td').some((td) => td.classes().includes('arco-table-col-fixed-right')));
  const css = parse(readFileSync(new URL(`${base}AssetColumnHeader.vue`, import.meta.url), 'utf8')).descriptor.styles[0]
    .content;
  assert.match(
    css,
    /\.arco-table-th > \.arco-table-cell[^}]*display: flex;[^}]*width: 100%;[^}]*box-sizing: border-box;/s
  );
  assert.match(css, /\.arco-table-th-title[^}]*width: 100%;[^}]*min-width: 0;[^}]*flex: 1;/s);
  assert.match(css, /inset-block-start: 50%;/);
  assert.match(css, /transform: translateY\(-50%\);/);
  wrapper.unmount();
});
test('all existing operation columns fixed right and business title opens same detail', () => {
  const paths = [
    'business-assets.vue',
    'datasets.vue',
    'shared-configuration.vue',
    'cases.vue',
    'catalog.vue',
    'versions.vue',
    'components/AssetSourceGovernance.vue',
    'components/BusinessVersions.vue',
    'components/SharedConfigurationVersions.vue',
    'components/SystemCaseAssets.vue',
  ];
  paths.forEach((path) => {
    const source = readFileSync(new URL(`../src/views/test-asset/${path}`, import.meta.url), 'utf8');
    Array.from(source.matchAll(/<a-table-column\b[^>]*\btitle="操作"[^>]*>/g)).forEach((tag) => {
      assert.match(tag[0], /fixed="right"/, path);
    });
  });
  const business = readFileSync(new URL('../src/views/test-asset/business-assets.vue', import.meta.url), 'utf8');
  assert.match(
    business,
    /<a-button\b(?=[^>]*\btype="text")(?=[^>]*@click="open\(record\)")[^>]*>\s*<span class="business-title-text">{{ record\.title }}<\/span><\/a-button\s*>/
  );
  assert.match(business, /<a-link @click="open\(record\)">查看<\/a-link>/);
});
