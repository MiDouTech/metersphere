import * as vue from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { compileFunction } from 'node:vm';
import { compileScript, parse } from 'vue/compiler-sfc';

const source = readFileSync(
  new URL('../src/views/test-asset/components/BusinessKnowledgeEditor.vue', import.meta.url),
  'utf8'
);
const code = ts.transpileModule(compileScript(parse(source).descriptor, { id: 'editor' }).content, {
  compilerOptions: { module: ts.ModuleKind.CommonJS },
}).outputText;
function mount(uuid = randomUUID) {
  const writes = [];
  const emitted = [];
  let invalid = false;
  let fail = false;
  const app = vue.reactive({ currentOrgId: 'org', currentProjectId: 'project' });
  let detail;
  const api = {
    getKnowledgeDraft: async () => detail,
    validateKnowledge: async () => ({
      valid: !invalid,
      errors: invalid ? [{ path: 'branches[0].purpose', message: 'required' }] : [],
      warnings: [],
    }),
    saveKnowledgeDraft: async (body) => {
      writes.push(JSON.parse(JSON.stringify(body)));
      if (fail) throw Error('network');
      return { draftId: 'draft', revision: 1, state: 'DRAFT', validation: { valid: true, errors: [], warnings: [] } };
    },
    publishKnowledge: async (body) => {
      writes.push(JSON.parse(JSON.stringify(body)));
      return {
        assetId: 'asset',
        versionId: 'version',
        status: 'CURRENT',
        currentVersion: 1,
        schemaVersion: '3.0',
        projection: 'KNOWLEDGE',
        knowledgeHash: 'hash',
      };
    },
  };
  const exports = {};
  compileFunction(code, ['exports', 'require', 'crypto'])(
    exports,
    (name) => {
      if (name === 'vue') return vue;
      if (name.includes('modules/app')) return { default: () => app };
      if (name.includes('business-knowledge')) return api;
      if (name.includes('business-assets')) return { listBusinessAssets: async () => [] };
      if (name.includes('businessAssetError')) return { default: () => 'safe retry' };
      return {};
    },
    { randomUUID: uuid }
  );
  let state;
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
      state = exports.default.setup(
        { visible: true, baseVersion: 0 },
        { expose: () => undefined, emit: (...args) => emitted.push(args) }
      );
      return () => vue.h('div');
    },
  });
  mounted.mount({});
  return {
    state,
    writes,
    emitted,
    mounted,
    detail: (value) => {
      detail = value;
    },
    invalid: (value) => {
      invalid = value;
    },
    fail: (value) => {
      fail = value;
    },
  };
}
test('invalid knowledge can remain a draft but never publishes; errors retain input', async () => {
  const h = mount();
  h.invalid(true);
  h.state.knowledge.value.businessGoal = 'draft input';
  await h.state.run('publish');
  assert.equal(h.writes.length, 0);
  assert.match(h.state.error.value, /校验/);
  await h.state.run('draft');
  assert.equal(h.writes.length, 1);
  assert.equal(h.writes[0].knowledge.businessGoal, 'draft input');
  assert.equal(h.state.draftId.value, 'draft');
  h.mounted.unmount();
});
test('uncertain save retry reuses request id; changed input gets a new id and successful publish closes', async () => {
  const h = mount();
  h.fail(true);
  await h.state.run('draft');
  const first = h.writes[0].requestId;
  assert.equal(h.state.error.value, 'safe retry');
  await h.state.run('draft');
  assert.equal(h.writes[1].requestId, first);
  h.state.knowledge.value.businessGoal = 'changed';
  h.fail(false);
  await h.state.run('draft');
  assert.notEqual(h.writes[2].requestId, first);
  await h.state.run('publish');
  assert.equal(h.writes.at(-1).expectedRevision, 1);
  assert.equal(h.state.revision.value, 1);
  assert.equal(h.state.draftId.value, 'draft');
  assert.ok(h.emitted.some(([name, value]) => name === 'update:visible' && value === false));
  h.mounted.unmount();
});

test('v3 chapter writes exclude execution coupling and manual legacy upgrade preserves original', async () => {
  const h = mount();
  const original = {
    title: 'old',
    scope: { systemKey: 'system' },
    knowledge: { classification: {}, branches: [{ expectedOutcome: 'must not infer' }] },
  };
  h.state.restore(original);
  assert.equal(h.state.knowledge.value.businessGoal, '');
  assert.deepEqual(JSON.parse(h.state.legacyOriginal.value), original);
  h.state.knowledge.value.title = 'Independent title';
  await h.state.run('draft');
  assert.equal(h.writes[0].schemaVersion, '3.0');
  assert.equal(h.writes[0].title, 'Independent title');
  assert.deepEqual(h.writes[0].scope, original.scope);
  assert.equal('supportRecordIds' in h.writes[0], false);
  assert.ok(h.writes[0].knowledge.operations[0].steps[0].stepKey);
  h.mounted.unmount();
});

test('digit-leading UUIDs produce valid stable operation and step identifiers in completed document', async () => {
  const h = mount(() => '01234567-89ab-4cde-8fab-0123456789ab');
  Object.assign(h.state.knowledge.value, {
    title: 'Refund',
    process: 'Review then approve',
    businessScope: 'Refund approval',
    businessGoal: 'Apply approved rules',
  });
  const op = h.state.knowledge.value.operations[0];
  op.title = 'Review';
  Object.assign(op.steps[0], { title: 'Check amount', content: 'Compare requested amount with order.' });
  [op.operationKey, op.steps[0].stepKey].forEach((key) => {
    assert.match(key, /^[A-Za-z][A-Za-z0-9_.:-]{0,63}$/);
    assert.ok(key.length <= 64);
  });
  await h.state.run('publish');
  assert.equal(h.writes.length, 1);
  assert.equal(h.writes[0].knowledge.businessGoal, 'Apply approved rules');
  h.mounted.unmount();
});

test('reactive v3 props restore all chapter fields without sharing reactive state', () => {
  const h = mount();
  const snapshot = vue.reactive({
    knowledge: {
      title: 'Saved title',
      process: 'Saved flow',
      businessScope: 'Saved scope',
      businessGoal: 'Saved goal',
      preconditions: ['Ready'],
      operations: [
        {
          operationKey: 'op_saved',
          title: 'Saved operation',
          steps: [{ stepKey: 'step_saved', title: 'Saved step', content: 'Saved content' }],
        },
      ],
      relatedProcesses: [],
      businessRules: ['Rule'],
    },
  });
  h.state.restore(snapshot);
  assert.equal(h.state.knowledge.value.title, 'Saved title');
  assert.equal(h.state.knowledge.value.operations[0].steps[0].content, 'Saved content');
  h.state.knowledge.value.title = 'Edited';
  assert.equal(snapshot.knowledge.title, 'Saved title');
  h.mounted.unmount();
});

test('minimal legacy draft and existing asset draft restore preserve target and CAS', async () => {
  const h = mount();
  h.detail({ draftId: 'legacy', revision: 3, state: 'DRAFT' });
  await h.state.resume('legacy');
  assert.equal(h.state.changeSummary.value, '');
  assert.equal(h.state.base.value, 0);
  h.detail({ draftId: 'existing', revision: 5, state: 'DRAFT', assetId: 'existing-asset', baseVersion: 7 });
  await h.state.resume('existing');
  await h.state.run('publish');
  assert.equal(h.writes[0].assetId, 'existing-asset');
  assert.equal(h.writes[0].baseVersion, 7);
  assert.equal(h.writes[0].expectedRevision, 5);
  h.mounted.unmount();
});
