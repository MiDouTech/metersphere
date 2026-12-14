import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import ts from 'typescript';

const output = ts.transpileModule(readFileSync(new URL('../src/utils/dataAssetDisplay.ts', import.meta.url), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS } }).outputText;
const exports = {};
new Function('exports', output)(exports);

test('metadata enums are readable without changing business strings', () => {
  assert.equal(exports.dataValueText('REUSABLE', '复用资格'), '可复用');
  assert.equal(exports.dataValueText('RETAINED', 'cleanupStatus'), '仍保留');
  assert.equal(exports.dataValueText('DECLARED', '核验状态'), '提交者声明');
  assert.equal(exports.dataValueText('REUSABLE', '业务状态'), 'REUSABLE');
  assert.equal(exports.dataValueText('', '输入值'), '（空字符串）');
  assert.equal(exports.dataValueText(null), '未提供');
});

test('parse labels distinguish readable files from reusable data', () => {
  assert.equal(exports.dataParseLabel('READY'), '解析完成');
  assert.equal(exports.dataParseLabel('FAILED'), '解析失败');
  assert.equal(exports.dataParseLabel('PENDING'), '等待解析');
  assert.equal(exports.dataParseLabel('unexpected'), '未确认');
});
