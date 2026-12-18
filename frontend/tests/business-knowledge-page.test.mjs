import * as vue from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { webcrypto } from 'node:crypto';
import { readFileSync } from 'node:fs';
import test, { mock } from 'node:test';
import vm from 'node:vm';
import { compileScript, parse } from 'vue/compiler-sfc';

const source = readFileSync(new URL('../src/views/test-asset/business-assets.vue', import.meta.url), 'utf8');
const js = ts.transpileModule(compileScript(parse(source).descriptor, { id: 'knowledge' }).content, {
  compilerOptions: { module: ts.ModuleKind.CommonJS },
}).outputText;
function mount(legacy, imported) {
  const route = vue.reactive({ query: {} });
  const app = vue.reactive({ currentOrgId: 'org', currentProjectId: 'project' });
  const detail = {
    id: 'asset',
    currentVersionId: 'v2',
    versions: [
      { id: 'v1', versionNo: 1, snapshot: { knowledge: { classification: {}, branches: [] } } },
      { id: 'v2', versionNo: 2, snapshot: { knowledge: { classification: {}, branches: [] } } },
    ],
  };
  if (legacy)
    detail.versions[1].snapshot = {
      schemaVersion: '1.0',
      title: 'Legacy title',
      scope: { systemKey: 'system', moduleKey: 'module', flowKey: 'flow', pageKeys: ['page'] },
      document: { format: 'markdown', content: 'Original body <script>unsafe</script>' },
      branches: [
        { branchKey: 'b', title: 'Refund branch', understandingStatus: 'OBSERVED', evidenceRefs: ['evidence-1'] },
      ],
    };
  const navigation = [];
  const blocked = vue.ref([]);
  const requests = [];
  let delayed;
  const api = {
    getBusinessAsset: async (...args) => {
      requests.push(args);
      return delayed || structuredClone(detail);
    },
    listBusinessAssets: async () => [],
  };
  const exports = {};
  const require = (name) => {
    if (name === 'vue') return vue;
    if (name === 'vue-router')
      return {
        useRoute: () => route,
        useRouter: () => ({
          push: (to) => navigation.push(to),
          resolve: (path) => ({ matched: [{ path: '/test-assets' }, { path }] }),
        }),
      };
    if (name === '@/hooks/usePermission')
      return { default: () => ({ accessRouter: (record) => !blocked.value.includes(record.path) }) };
    if (name.includes('modules/app')) return { default: () => app };
    if (name.includes('business-assets')) return api;
    if (name.includes('assetImportTemplates')) return { readBusinessImport: () => ({ ok: true, value: imported }) };
    if (name.includes('permission')) return { hasAnyPermission: () => true };
    if (name.includes('businessAssetTree')) return { businessAssetTree: () => [], matchesBusinessCategory: () => true };
    if (name.includes('businessAssetError')) return { default: () => 'error' };
    if (name === '@arco-design/web-vue') return { Message: { success: mock.fn() } };
    return {};
  };
  vm.runInNewContext(js, { require, exports, crypto: webcrypto, structuredClone });
  let state;
  const renderer = vue.createRenderer({
    patchProp: mock.fn(),
    insert: mock.fn(),
    remove: mock.fn(),
    createElement: () => ({}),
    createText: () => ({}),
    createComment: () => ({}),
    setText: mock.fn(),
    setElementText: mock.fn(),
    parentNode: mock.fn(),
    nextSibling: mock.fn(),
  });
  const component = {
    setup() {
      state = exports.default.setup({}, { expose: mock.fn() });
      return () => vue.h('div');
    },
  };
  const mounted = renderer.createApp(component);
  mounted.mount({});
  return {
    state,
    route,
    app,
    mounted,
    requests,
    navigation,
    blocked,
    delay: (p) => {
      delayed = p;
    },
  };
}
test('knowledge lookup follows parent, directory and data permissions without exposing terms in the URL', () => {
  const { state: s, mounted, navigation, blocked } = mount();
  s.lookup.value = '订单查询';
  assert.equal(s.destinations.value.length, 2);
  blocked.value = ['/test-assets/cases'];
  assert.equal(s.destinations.value.length, 1);
  s.findAssets('/test-assets/cases/system');
  assert.equal(navigation.length, 0);
  s.findAssets('/test-assets/datasets');
  assert.equal(navigation[0].state.knowledgeSearch, '订单查询');
  assert.equal(navigation[0].state.knowledgeOrg, 'org');
  assert.ok(!JSON.stringify(navigation[0].query).includes('订单查询'));
  blocked.value = ['/test-assets'];
  assert.equal(s.destinations.value.length, 0);
  s.findAssets('/test-assets/datasets');
  assert.equal(navigation.length, 1);
  mounted.unmount();
});
test('mounted page creates and edits structured knowledge, follows exact cited version', async () => {
  const { state: s, mounted } = mount();
  s.createKnowledge();
  assert.equal(s.knowledgeVisible.value, true);
  assert.equal(s.knowledgeBase.value, 0);
  await s.editKnowledge({ id: 'asset' });
  assert.equal(s.knowledgeVersion.value.id, 'v2');
  await s.openReferencedVersion({ assetId: 'asset', versionId: 'v1' });
  assert.equal(s.current.value.id, 'v1');
  assert.equal(s.detailVisible.value, true);
  await s.openReferencedVersion({ assetId: 'asset', versionId: 'missing' });
  assert.equal(s.detail.value, undefined);
  assert.equal(s.detailError.value, 'error');
  mounted.unmount();
});
test('mounted route edits requested immutable version using current base', async () => {
  const { state: s, route, mounted } = mount();
  route.query = { assetId: 'asset', versionId: 'v1' };
  await s.editSelectedVersion();
  assert.equal(s.knowledgeVersion.value.id, 'v1');
  assert.equal(s.knowledgeBase.value, 2);
  assert.equal(s.knowledgeVisible.value, true);
  mounted.unmount();
});
test('asset excludes execution management', () => {
  [
    'key="reuse"',
    'key="basis"',
    '<KnowledgeMigration',
    'reuseRecordCount',
    'recentVerification',
    'supportRecordIds',
  ].forEach((text) => assert.ok(!source.includes(text)));
  assert.match(source, /key="understanding"/);
  assert.match(source, /key="history"/);
});

test('details use current project and late project responses cannot repopulate', async () => {
  const m = mount();
  await m.state.open({ id: 'asset' });
  assert.equal(m.requests.at(-1)[0], 'project');
  let resolve;
  m.delay(
    new Promise((r) => {
      resolve = r;
    })
  );
  const pending = m.state.open({ id: 'asset' });
  m.app.currentProjectId = 'next';
  await vue.nextTick();
  resolve({ id: 'old', versions: [], relations: [{ sourceId: 'old' }] });
  await pending;
  assert.equal(m.state.detail.value, undefined);
  assert.equal(m.state.detailVisible.value, false);
  m.mounted.unmount();
});

test('mounted legacy detail retains document branches and evidence and opens isolated editor', async () => {
  const { state: s, mounted } = mount(true);
  await s.open({ id: 'asset' });
  assert.equal(s.legacySnapshot.value.title, 'Legacy title');
  assert.match(s.legacySnapshot.value.document.content, /Original body/);
  assert.equal(s.legacySnapshot.value.branches[0].title, 'Refund branch');
  s.openEvidence(s.legacySnapshot.value.branches[0].evidenceRefs[0]);
  assert.equal(s.selectedEvidence.value, 'evidence-1');
  assert.equal(s.evidenceVisible.value, true);
  await s.editKnowledge({ id: 'asset' });
  assert.equal(s.knowledgeVisible.value, true);
  assert.equal(s.knowledgeVersion.value.snapshot.title, 'Legacy title');
  assert.equal(s.knowledgeBase.value, 2);
  assert.equal(s.knowledgeVersion.value.snapshot.branches[0].evidenceRefs[0], 'evidence-1');
  assert.match(source, /@click="openEvidence\(id\)"/);
  assert.match(source, /legacySnapshot.document.content/);
  assert.doesNotMatch(source, /v-html/);
  mounted.unmount();
});

test('v3 detail uses semantic headings and permission-filtered relation projection', async () => {
  const { state: s, mounted } = mount();
  await s.open({ id: 'asset' });
  s.current.value.snapshot.knowledge = {
    title: 'Maintained title',
    process: 'Process',
    businessScope: 'Scope',
    businessGoal: 'Goal',
    preconditions: [],
    operations: [
      {
        operationKey: 'op',
        title: 'Operation',
        steps: [{ stepKey: 'step', title: 'Step', content: '<script>text</script>' }],
      },
    ],
    relatedProcesses: [],
    businessRules: [],
  };
  assert.equal(s.documentKnowledge.value.title, 'Maintained title');
  assert.match(source, /<h1>{{ documentKnowledge.title }}/);
  assert.match(source, /<h2>业务规则/);
  assert.match(source, /<h3>{{ operation.title }}/);
  assert.match(source, /<h4>step/);
  assert.match(source, /relatedProcessLinks/);
  assert.match(source, /v-if="relation.available"/);
  assert.doesNotMatch(source, /v-html/);
  mounted.unmount();
});

test('mounted uploads route v1 legacy drafts and v2/v3 knowledge independently', async () => {
  await Promise.all(
    ['1.0', '2.0', '3.0'].map(async (schemaVersion) => {
      const value =
        schemaVersion === '1.0'
          ? {
              schemaVersion,
              title: 'Old',
              scope: { pageKeys: ['page'] },
              document: { content: 'original' },
              branches: [],
              baseVersion: 0,
            }
          : {
              schemaVersion,
              knowledge:
                schemaVersion === '3.0' ? { title: 'Document', operations: [] } : { classification: {}, branches: [] },
              baseVersion: 0,
            };
      const { state: s, mounted } = mount(false, value);
      await s.upload({
        target: { files: [{ name: 'document.json', size: 30, text: async () => '{}' }], value: 'document.json' },
      });
      assert.equal(s.error.value, '');
      if (schemaVersion === '1.0') {
        assert.equal(s.form.value.document.content, 'original');
        assert.equal(s.pages.value, 'page');
      } else {
        assert.equal(s.knowledgeVisible.value, true);
        assert.equal(s.importedKnowledge.value.schemaVersion, schemaVersion);
      }
      mounted.unmount();
    })
  );
});
