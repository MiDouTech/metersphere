import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import { parse, compileScript } from 'vue/compiler-sfc';
import * as vue from 'vue';
import ts from 'typescript';
const source = readFileSync(new URL('../src/views/test-asset/components/BusinessKnowledgeEditor.vue', import.meta.url), 'utf8');
const code = ts.transpileModule(compileScript(parse(source).descriptor, { id: 'editor' }).content, { compilerOptions: { module: ts.ModuleKind.CommonJS } }).outputText;
function mount() {
  const writes = [], emitted = [];
  let invalid = false, fail = false;
  const app = vue.reactive({ currentOrgId: 'org', currentProjectId: 'project' });
  const api = {
    validateKnowledge: async () => ({ valid: !invalid, errors: invalid ? [{ path: 'branches[0].purpose', message: 'required' }] : [], warnings: [] }),
    saveKnowledgeDraft: async (body) => { writes.push(JSON.parse(JSON.stringify(body))); if (fail) throw Error('network'); return { draftId: 'draft', revision: 1 }; },
    publishKnowledge: async (body) => { writes.push(JSON.parse(JSON.stringify(body))); return { assetId: 'asset', versionId: 'version' }; },
  };
  const exports = {};
  new Function('exports', 'require', 'crypto', code)(exports, (name) => name === 'vue' ? vue : name.includes('modules/app') ? { default: () => app } : name.includes('business-knowledge') ? api : name.includes('businessAssetError') ? { default: () => 'safe retry' } : {}, { randomUUID });
  let state;
  const renderer = vue.createRenderer({ patchProp() {}, insert() {}, remove() {}, createElement: () => ({}), createText: () => ({}), createComment: () => ({}), setText() {}, setElementText() {}, parentNode() {}, nextSibling() {} });
  const mounted = renderer.createApp({ setup() { state = exports.default.setup({ visible: true, baseVersion: 0 }, { expose() {}, emit: (...args) => emitted.push(args) }); return () => vue.h('div'); } });
  mounted.mount({});
  return { state, writes, emitted, mounted, invalid: value => { invalid = value; }, fail: value => { fail = value; } };
}
test('invalid knowledge can remain a draft but never publishes; errors retain input', async () => {
  const h = mount(); h.invalid(true); h.state.knowledge.value.classification.platform = 'draft input';
  await h.state.run('publish'); assert.equal(h.writes.length, 0); assert.match(h.state.error.value, /校验/);
  await h.state.run('draft'); assert.equal(h.writes.length, 1); assert.equal(h.writes[0].knowledge.classification.platform, 'draft input');
  assert.equal(h.state.draftId.value, 'draft'); h.mounted.unmount();
});
test('uncertain save retry reuses request id; changed input gets a new id and successful publish closes', async () => {
  const h = mount(); h.fail(true); await h.state.run('draft'); const first = h.writes[0].requestId;
  assert.equal(h.state.error.value, 'safe retry'); await h.state.run('draft'); assert.equal(h.writes[1].requestId, first);
  h.state.knowledge.value.classification.platform = 'changed'; h.fail(false); await h.state.run('draft'); assert.notEqual(h.writes[2].requestId, first);
  await h.state.run('publish'); assert.equal(h.writes.at(-1).expectedRevision, 1); assert.ok(h.emitted.some(([name, value]) => name === 'update:visible' && value === false)); h.mounted.unmount();
});
