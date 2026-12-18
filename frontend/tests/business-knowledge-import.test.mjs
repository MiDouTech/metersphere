import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { compileFunction } from 'node:vm';

const source = readFileSync(new URL('../src/utils/assetImportTemplates.ts', import.meta.url), 'utf8');
const api = {};
compileFunction(ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS } }).outputText, [
  'exports',
])(api);
test('downloaded schema3 template imports without executor context and minimal schema2 works', () => {
  const value = api.businessSchema2Example;
  assert.ok(value);
  const result = api.readBusinessImport(
    'knowledge.json',
    JSON.stringify({ ...value, source: { executorId: 'untrusted' }, requestId: 'untrusted' })
  );
  assert.equal(result.ok, true);
  assert.equal(result.value.schemaVersion, '3.0');
  assert.equal(result.value.source, undefined);
  assert.equal(result.value.requestId, undefined);
  assert.equal(
    api.readBusinessImport(
      'minimal.json',
      JSON.stringify({ schemaVersion: '2.0', knowledge: { classification: {}, branches: [] }, baseVersion: 0 })
    ).ok,
    true
  );
});
test('legacy markdown remains isolated format and malformed knowledge gives field error', () => {
  assert.equal(api.readBusinessImport('old.md', '# old').value.schemaVersion, '1.0');
  const result = api.readBusinessImport(
    'invalid.json',
    JSON.stringify({ schemaVersion: '2.0', knowledge: [], baseVersion: 0 })
  );
  assert.equal(result.ok, false);
  assert.match(result.message, /knowledge/);
});

test('render shape failures retain precise paths', () => {
  [
    [{}, 'classification'],
    [{ classification: {}, branches: [null] }, 'branches[0]'],
    [{ classification: {}, branches: [{}] }, 'preconditions'],
    [
      { classification: {}, branches: [{ preconditions: [], rules: [], parameters: [null], steps: [] }] },
      'parameters[0]',
    ],
    [
      { classification: {}, branches: [{ preconditions: [], rules: [], parameters: [], steps: [{}] }] },
      'inputBindings',
    ],
  ].forEach(([knowledge, path]) => {
    const result = api.readBusinessImport(
      'bad.json',
      JSON.stringify({ schemaVersion: '2.0', baseVersion: 0, knowledge })
    );
    assert.equal(result.ok, false);
    assert.ok(result.message.includes(path));
  });
});
