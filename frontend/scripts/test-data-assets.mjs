import ts from 'typescript';

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { compileFunction } from 'node:vm';

const source = readFileSync(new URL('../src/api/modules/test-data-assets.ts', import.meta.url), 'utf8');
const calls = [];
const client = Object.fromEntries(
  ['get', 'post', 'put', 'delete', 'uploadFile'].map((method) => [
    method,
    (...args) => {
      calls.push({ method, args });
      return Promise.resolve(
        method === 'uploadFile'
          ? {
              code: 100200,
              message: 'success',
              data: { id: 'inner-asset', rowCount: 2, items: [], tabularSchema: { columns: [] } },
            }
          : {}
      );
    },
  ])
);
const js = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, esModuleInterop: true },
}).outputText;
const api = {};
// eslint-disable-next-line no-new-func
compileFunction(js, ['exports', 'require'])(api, () => ({ __esModule: true, default: client }));
test('global data APIs need no current project and preserve version locks', async () => {
  await api.listDataAssets({ page: 1, pageSize: 20 });
  assert.deepEqual(calls.pop().args[0].params, { page: 1, pageSize: 20 });
  await api.saveDataAsset({ id: 'a/b', expectedRevision: 3, content: { rows: [['a,b']] } });
  const save = calls.pop();
  assert.equal(save.method, 'put');
  assert.equal(save.args[0].url, '/test-data-assets/a%2Fb');
  assert.equal(save.args[0].data.expectedRevision, 3);
  await api.deleteDataAsset({ id: 'a', revision: 4 });
  assert.equal(calls.pop().args[0].url, '/test-data-assets/a?expectedRevision=4');
});
test('content requests preserve selected immutable version', async () => {
  await api.getDataContent('a', 'v1');
  assert.equal(calls.pop().args[0].params.versionId, 'v1');
});
test('uploads use multipart transport rather than JSON request transformation', async () => {
  const file = { name: 'sample.csv' };
  await api.uploadDataAsset(file, 'category');
  const upload = calls.pop();
  assert.equal(upload.method, 'uploadFile');
  assert.equal(upload.args[1].fileList[0], file);
  assert.equal(upload.args[0].params.categoryId, 'category');
});
test('batch retries send only explicit selected items with revision', async () => {
  const items = [{ id: 'failed-item', expectedRevision: 8, delete: true }];
  await api.batchDataAssets(items);
  assert.deepEqual(calls.pop().args[0].data, { items });
});
test('replacement upload uses PUT and explicit revision plus stable caller request identity', async () => {
  const file = { name: 'replacement.csv' };
  await api.replaceDataFile('data/id', file, 4, 'stable-retry');
  const call = calls.pop();
  assert.equal(call.method, 'uploadFile');
  assert.equal(call.args[0].method, 'PUT');
  assert.equal(call.args[0].url, '/test-data-assets/data%2Fid/uploads');
  assert.deepEqual(call.args[0].params, { expectedRevision: 4, requestId: 'stable-retry' });
  assert.equal(call.args[1].fileList[0], file);
});

test('all multipart asset APIs unwrap the platform Result envelope', async () => {
  const file = { name: 'example.csv' };
  const uploaded = await api.uploadDataAsset(file, 'category');
  const replaced = await api.replaceDataFile('asset', file, 3, 'retry');
  const preview = await api.previewDataAsset(file, 'FIRST_ROW');
  [uploaded, replaced, preview].forEach((result) => {
    assert.equal(result.id, 'inner-asset');
    assert.equal(result.code, undefined);
    assert.equal(result.data, undefined);
  });
  assert.equal(preview.rowCount, 2);
  assert.deepEqual(preview.tabularSchema.columns, []);
});

test('actual MSAxios multipart method and actual response hook retain Result envelope', async () => {
  const indexSource = readFileSync(new URL('../src/api/http/index.ts', import.meta.url), 'utf8');
  const ast = ts.createSourceFile('index.ts', indexSource, ts.ScriptTarget.Latest, true, ts.ScriptKind.TS);
  let hook;
  function visit(node) {
    if (ts.isPropertyAssignment(node) && node.name.getText(ast) === 'transformRequestHook')
      hook = node.initializer.getText(ast);
    ts.forEachChild(node, visit);
  }
  visit(ast);
  assert.ok(hook, 'must execute the real platform response transformation');
  const hookJs = ts.transpileModule(`const hook = ${hook}; exports.hook = hook;`, {
    compilerOptions: { module: ts.ModuleKind.CommonJS },
  }).outputText;
  const hookExports = {};
  compileFunction(hookJs, ['exports', 'useI18n'])(hookExports, () => ({ t: (key) => key }));
  const axiosSource = readFileSync(new URL('../src/api/http/Axios.ts', import.meta.url), 'utf8');
  const axiosJs = ts.transpileModule(axiosSource, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, esModuleInterop: true },
  }).outputText;
  const result = { code: 100200, message: 'success', data: { rowCount: 2 } };
  let request;
  const fakeAxios = {
    create: () => ({
      interceptors: { request: { use: () => undefined }, response: { use: () => undefined } },
      request: async (config) => {
        request = config;
        return { data: result };
      },
    }),
  };
  const axiosExports = {};
  compileFunction(axiosJs, ['exports', 'require'])(axiosExports, (name) => {
    if (name === 'axios') return { __esModule: true, default: fakeAxios };
    if (name === 'lodash-es') return { cloneDeep: (value) => value };
    if (name === '@/utils/is') return { isFunction: (value) => typeof value === 'function' };
    if (name.includes('httpEnum')) return { ContentTypeEnum: { JSON: 'application/json' } };
    if (name === './axiosCancel') return { AxiosCanceler: class {} };
    return {};
  });
  const previousWindow = global.window;
  global.window = { FormData };
  try {
    const uploadClient = new axiosExports.MSAxios({
      transform: { transformRequestHook: hookExports.hook },
      requestOptions: { isTransformResponse: true },
    });
    assert.equal(await uploadClient.uploadFile({ url: '/preview' }, { fileList: [new Blob(['a,b'])] }), result);
    assert.equal(request.method, 'POST');
    assert.ok(request.data instanceof FormData);
  } finally {
    global.window = previousWindow;
  }
});
