import * as vue from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { compileFunction } from 'node:vm';
import { compileScript, parse } from 'vue/compiler-sfc';

const source = readFileSync(
  new URL('../src/views/test-asset/components/KnowledgeMigration.vue', import.meta.url),
  'utf8'
);
const code = ts.transpileModule(compileScript(parse(source).descriptor, { id: 'migration' }).content, {
  compilerOptions: { module: ts.ModuleKind.CommonJS },
}).outputText;
function fixture(storage) {
  const writes = [];
  const emitted = [];
  let fail = false;
  let deferred;
  const props = vue.reactive({ visible: true, assetId: 'asset', sourceProjectId: 'project' });
  const app = vue.reactive({ currentOrgId: 'org' });
  const user = vue.reactive({ id: 'actor' });
  const api = {
    get: async ({ url }) => {
      writes.push({ url });
      if (fail) throw Error('denied');
      return { id: 'job', revision: 3, state: 'PAUSED', items: [] };
    },
    post: async ({ url, data }) => {
      writes.push({ url, data });
      if (url.endsWith('/preview') && deferred) return deferred;
      if (url.endsWith('/preview'))
        return {
          previewId: 'preview',
          revision: 2,
          items: [
            {
              assetId: 'asset',
              sourceVersionId: 'v1',
              sourceHash: 'hash',
              legacyMarkdown: 'original',
              suggestedKnowledge: { classification: {}, branches: [] },
              fragments: [],
            },
          ],
        };
      if (url.endsWith('/validate')) return { valid: true };
      if (fail) throw Error('network');
      return { id: 'job', revision: 3, state: 'RUNNING', items: [{ state: 'PENDING' }] };
    },
  };
  const exports = {};
  compileFunction(code, ['exports', 'require', 'crypto', 'sessionStorage'])(
    exports,
    (name) => {
      if (name === 'vue') return vue;
      if (name.includes('modules/app')) return { default: () => app };
      if (name.includes('modules/user')) return { default: () => user };
      if (name.includes('businessAssetError')) return { default: () => 'safe retry' };
      return { default: api };
    },
    { randomUUID },
    storage
  );
  const state = exports.default.setup(props, { expose: () => undefined, emit: (...args) => emitted.push(args) });
  return {
    state,
    writes,
    emitted,
    props,
    app,
    user,
    delay: (p) => {
      deferred = p;
    },
    fail: (value) => {
      fail = value;
    },
  };
}
test('server validation gates commit; retry retains request and original input; RUNNING does not complete', async () => {
  const h = fixture();
  await h.state.preview();
  await h.state.commit();
  assert.equal(h.writes.length, 1);
  await h.state.validate();
  assert.equal(h.state.validated.value, true);
  h.fail(true);
  await h.state.commit();
  const request = h.writes.at(-1).data.requestId;
  assert.equal(h.state.edits.value[0].legacyMarkdown, 'original');
  assert.equal(h.state.error.value, 'safe retry');
  h.fail(false);
  await h.state.commit();
  assert.equal(h.writes.at(-1).data.requestId, request);
  assert.equal(h.state.job.value.state, 'RUNNING');
  assert.equal(h.emitted.length, 0);
  await h.state.control('PAUSE');
  assert.equal(h.writes.at(-1).data.action, 'PAUSE');
  assert.equal(h.writes.at(-1).data.expectedRevision, 3);
});
test('editing invalidates validation and commit request; malformed JSON never reaches server', async () => {
  const h = fixture();
  await h.state.preview();
  await h.state.validate();
  h.state.invalidate();
  assert.equal(h.state.validated.value, false);
  h.state.edits.value[0].knowledgeText = '{';
  const count = h.writes.length;
  await h.state.validate();
  assert.equal(h.writes.length, count);
  assert.equal(h.state.validated.value, false);
});

['project', 'asset', 'org', 'close'].forEach((change) => {
  test(`delayed preview invalidates on ${change}`, async () => {
    const h = fixture();
    let resolve;
    h.delay(
      new Promise((r) => {
        resolve = r;
      })
    );
    const pending = h.state.preview();
    if (change === 'project') h.props.sourceProjectId = 'other';
    if (change === 'asset') h.props.assetId = 'other';
    if (change === 'org') h.app.currentOrgId = 'other';
    if (change === 'close') {
      h.props.visible = false;
      await vue.nextTick();
      h.props.visible = true;
    }
    await vue.nextTick();
    resolve({ previewId: 'old', revision: 9, items: [{ legacyMarkdown: 'PRIVATE OLD', suggestedKnowledge: {} }] });
    await pending;
    assert.equal(h.state.edits.value.length, 0);
    assert.equal(h.state.previewId.value, '');
    assert.equal(h.state.validated.value, false);
    assert.equal(h.state.revision.value, 0);
  });
});

test('session recovery reauthorizes job after reload and isolates actor/org/asset with denial cleanup', async () => {
  const values = new Map();
  const storage = {
    getItem: (k) => values.get(k) || null,
    setItem: (k, v) => values.set(k, v),
    removeItem: (k) => values.delete(k),
  };
  const first = fixture(storage);
  await first.state.preview();
  await first.state.validate();
  await first.state.commit();
  assert.equal(values.size, 1);
  assert.equal([...values.values()][0], 'job');
  const reload = fixture(storage);
  await new Promise((r) => {
    setImmediate(r);
  });
  assert.equal(reload.state.job.value.state, 'PAUSED');
  assert.ok(reload.writes.some((r) => r.url.endsWith('/job')));
  reload.user.id = 'other';
  assert.equal(reload.state.job.value, undefined);
  reload.app.currentOrgId = 'other';
  reload.props.assetId = 'other';
  assert.equal(reload.state.job.value, undefined);
  const denied = fixture(storage);
  await new Promise((r) => {
    setImmediate(r);
  });
  denied.fail(true);
  denied.props.visible = false;
  denied.props.visible = true;
  await new Promise((r) => {
    setImmediate(r);
  });
  assert.equal(denied.state.job.value, undefined);
  assert.equal(values.size, 0);
  assert.equal(denied.state.edits.value.length, 0);
});
