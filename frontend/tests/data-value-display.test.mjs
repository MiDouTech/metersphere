import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { compileFunction } from 'node:vm';

const output = ts.transpileModule(readFileSync(new URL('../src/utils/dataAssetDisplay.ts', import.meta.url), 'utf8'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS },
}).outputText;
const api = {};
compileFunction(output, ['exports'])(api);

test('metadata enums are readable without changing business strings', () => {
  assert.equal(api.dataValueText('REUSABLE', '复用资格'), '可复用');
  assert.equal(api.dataValueText('RETAINED', 'cleanupStatus'), '仍保留');
  assert.equal(api.dataValueText('DECLARED', '核验状态'), '提交者声明');
  assert.equal(api.dataValueText('REUSABLE', '业务状态'), 'REUSABLE');
  assert.equal(api.dataValueText('', '输入值'), '（空字符串）');
  assert.equal(api.dataValueText(null), '未提供');
});

test('parse labels distinguish readable files from reusable data', () => {
  assert.equal(api.dataParseLabel('READY'), '解析完成');
  assert.equal(api.dataParseLabel('FAILED'), '解析失败');
  assert.equal(api.dataParseLabel('PENDING'), '等待解析');
  assert.equal(api.dataParseLabel('unexpected'), '未确认');
});
