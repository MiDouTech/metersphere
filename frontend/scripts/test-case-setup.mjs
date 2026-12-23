/* eslint-disable no-new-func -- Run the actual SFC setup with isolated service dependencies. */
import { computed, effectScope, ref, watch } from 'vue';

import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { compileScript, compileTemplate, parse } from 'vue/compiler-sfc';

const view = (file) =>
  readFileSync(
    new URL(`../src/views/case-management/caseManagementFeature/components/${file}`, import.meta.url),
    'utf8'
  );
const panel = view('tabContent/tabDependency/tabDependency.vue');

test('detail tab provides both functional PRE and the original API / scenario associations', () => {
  const drawer = view('caseDetailDrawer.vue');
  assert.match(drawer, /<TabDependency\s+v-if="preCaseKind === 'functional'"/);
  assert.match(drawer, /<TabCaseTable v-else/);
  [panel, drawer, view('tabContent/tabDependency/preAndPostCaseDrawer.vue')].forEach((source) => {
    const { descriptor, errors } = parse(source);
    assert.deepEqual(errors, []);
    const setup = compileScript(descriptor, { id: 'case-setup' });
    const render = compileTemplate({
      source: descriptor.template.content,
      filename: 'case-setup.vue',
      id: 'case-setup',
      compilerOptions: { bindingMetadata: setup.bindings },
    });
    assert.deepEqual(render.errors, []);
  });
});

test('functional PRE rows open target details and cancel using the edge id, including stale reads', async () => {
  let query;
  let cancel;
  let stale;
  const deps = {
    ref,
    computed,
    watch,
    defineProps: () => ({ caseId: 'business' }),
    defineEmits: () => () => undefined,
    useFeatureCaseStore: () => ({ getCaseCounts: () => undefined }),
    useAppStore: () => ({ currentProjectId: 'p' }),
    useI18n: () => ({ t: (s) => s }),
    getDependOnCase: () => undefined,
    Message: { success: () => undefined, error: assert.fail },
    onMounted: (fn) => fn(),
    onBeforeUnmount: () => undefined,
    ensureAppError: () => 'safe',
    formatAppErrorMessage: (value) => value,
    useTable: () => ({
      loadList: async () => undefined,
      setLoadListParams: (params) => {
        query = params;
      },
    }),
    cancelPreOrPostCase: async (params) => {
      cancel = params;
    },
    getCaseDetail: async (id) => {
      if (id === 'stale')
        return new Promise((resolve) => {
          stale = resolve;
        });
      if (id === 'denied') throw new Error('private');
      if (id === 'text') return { caseEditType: 'TEXT', textDescription: 'prepare', expectedResult: 'ready' };
      return { caseEditType: 'STEP', steps: JSON.stringify([{ desc: 'action', result: 'verified' }]) };
    },
  };
  const code = parse(panel).descriptor.scriptSetup.content.replace(/^\s*import .*?;\s*$/gm, '');
  const js = ts.transpileModule(code, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.ESNext },
  }).outputText;
  const scope = effectScope();
  const app = scope.run(() =>
    new Function(...Object.keys(deps), `${js}\nreturn { readGuide, guideSteps, guideError, cancelDependency }`)(
      ...Object.values(deps)
    )
  );
  assert.deepEqual(query, { projectId: 'p', keyword: '', type: 'PRE', id: 'business' });
  const first = app.readGuide('stale');
  await app.readGuide('text');
  stale({ steps: '[]' });
  await first;
  assert.equal(app.guideSteps.value[0].result, 'ready');
  await app.readGuide('guide');
  assert.equal(app.guideSteps.value[0].desc, 'action');
  await app.readGuide('denied');
  assert.equal(app.guideError.value, 'safe');
  assert.equal(app.guideSteps.value.length, 0);
  await app.cancelDependency({ id: 'edge', caseId: 'guide' });
  assert.deepEqual(cancel, { id: 'edge', caseId: 'guide', type: 'PRE' });
  scope.stop();
});
