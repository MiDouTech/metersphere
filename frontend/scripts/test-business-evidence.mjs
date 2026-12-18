import ts from 'typescript';

import { JSDOM } from 'jsdom';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';
import { compileFunction } from 'node:vm';
import { compileScript, parse } from 'vue/compiler-sfc';

const dom = new JSDOM('<html><body></body></html>', { url: 'http://localhost' });
['window', 'document', 'navigator', 'Element', 'HTMLElement', 'SVGElement', 'Node'].forEach((key) => {
  Object.defineProperty(global, key, { value: dom.window[key], configurable: true });
});
const require = createRequire(import.meta.url);
const vue = require('vue');
const { mount, flushPromises } = require('@vue/test-utils');

const app = vue.reactive({ currentOrgId: 'org-a', currentProjectId: 'unrelated-project' });
const requests = [];
const released = [];
let serial = 0;
URL.createObjectURL = () => `blob:test-${++serial}`;
URL.revokeObjectURL = (url) => released.push(url);
const pending = (...args) =>
  new Promise((resolve, reject) => {
    requests.push({ args, resolve, reject });
  });
function load(file, sfc, mocks) {
  const text = readFileSync(new URL(file, import.meta.url), 'utf8');
  const code = sfc
    ? compileScript(parse(text).descriptor, { id: 'evidence-test', inlineTemplate: true }).content
    : text;
  const js = ts.transpileModule(code, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  }).outputText;
  const exports = {};
  compileFunction(js, ['exports', 'require'])(exports, (name) => {
    if (name === 'vue') return vue;
    assert.ok(Object.hasOwn(mocks, name), name);
    return mocks[name];
  });
  return exports;
}
const api = load('../src/api/modules/business-assets.ts', false, {
  '@/api/http/index': { __esModule: true, default: { get: (...args) => args } },
});
test('asset-bound evidence request encodes IDs and keeps 403 inline', () => {
  const [request, options] = api.getBusinessAssetEvidence('asset/a', 'version/v', 'evidence/e');
  assert.equal(request.url, '/business-assets/asset%2Fa/versions/version%2Fv/evidence/evidence%2Fe');
  assert.equal(options.handleForbiddenLocally, true);
  assert.equal(request.params, undefined);
});
function component() {
  return load('../src/views/test-asset/components/BusinessEvidencePreview.vue', true, {
    '@/api/modules/business-assets': { getBusinessAssetEvidence: pending },
    '@/store/modules/app': { __esModule: true, default: () => app },
    '@/utils/businessAssetError': { __esModule: true, default: () => '证据不可访问 trace-test' },
  }).default;
}
function mountPreview() {
  return mount(component(), {
    props: { visible: true, assetId: 'asset', versionId: 'v', evidenceId: 'e' },
    global: {
      stubs: {
        'a-modal': { props: ['visible'], template: '<section v-if="visible"><slot/></section>' },
        'a-spin': { template: '<span>loading</span>' },
        'a-alert': { template: '<aside role="alert"><slot/></aside>' },
        'a-button': { template: '<button @click="$emit(\'click\')"><slot/></button>' },
      },
    },
  });
}
test('failure stays in preview and retries to render image; changing selector does not change request', async () => {
  const w = mountPreview();
  assert.deepEqual(requests.at(-1).args, ['asset', 'v', 'e']);
  requests.at(-1).reject(new Error('403'));
  await flushPromises();
  assert.match(w.text(), /trace-test/);
  assert.equal(w.find('img').exists(), false);
  await w.find('button').trigger('click');
  requests.at(-1).resolve({ contentType: 'image/png', content: 'AQID' });
  await flushPromises();
  assert.match(w.find('img').attributes('src'), /^blob:/);
  const count = requests.length;
  app.currentProjectId = 'another-selector';
  await vue.nextTick();
  assert.equal(requests.length, count);
  w.unmount();
  assert.ok(released.length > 0);
});
test('obsolete selection, close and organization changes discard pending images', async () => {
  const w = mountPreview();
  const old = requests.at(-1);
  await w.setProps({ evidenceId: 'new' });
  const fresh = requests.at(-1);
  old.resolve({ contentType: 'image/png', content: 'AQID' });
  await flushPromises();
  assert.equal(w.find('img').exists(), false);
  fresh.resolve({ contentType: 'image/png', content: 'AQID' });
  await flushPromises();
  assert.ok(w.find('img').exists());
  await w.setProps({ evidenceId: 'third' });
  const closed = requests.at(-1);
  await w.setProps({ visible: false });
  closed.resolve({ contentType: 'image/png', content: 'AQID' });
  await flushPromises();
  assert.equal(w.find('img').exists(), false);
  await w.setProps({ visible: true });
  const otherOrg = requests.at(-1);
  app.currentOrgId = 'org-b';
  await vue.nextTick();
  otherOrg.resolve({ contentType: 'image/png', content: 'AQID' });
  await flushPromises();
  assert.equal(w.find('img').exists(), false);
  assert.deepEqual(w.emitted('update:visible').at(-1), [false]);
  w.unmount();
  app.currentOrgId = 'org-a';
});
