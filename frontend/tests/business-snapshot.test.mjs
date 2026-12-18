import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { compileFunction } from 'node:vm';

const source = readFileSync(new URL('../src/api/modules/business-assets.ts', import.meta.url), 'utf8');
const api = {};
compileFunction(ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS } }).outputText, [
  'exports',
  'require',
])(api, () => ({}));
test('read snapshots render legacy markdown and v2/v3 projections without write request fields', () => {
  ['1.0', '2.0', '3.0'].forEach((schemaVersion) => {
    const snapshot = {
      schemaVersion,
      title: 'Read title',
      changeSummary: 'Read revision',
      ...(schemaVersion === '1.0'
        ? { document: { format: 'markdown', content: '# Legacy' }, branches: [] }
        : { knowledge: {}, renderedMarkdown: '# Document' }),
    };
    assert.equal(api.businessSnapshotMarkdown(snapshot), schemaVersion === '1.0' ? '# Legacy' : '# Document');
    assert.equal('idempotencyKey' in snapshot, false);
  });
  assert.equal(api.businessSnapshotMarkdown(undefined), '');
});
