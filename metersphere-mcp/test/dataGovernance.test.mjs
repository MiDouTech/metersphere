import { test } from 'node:test';
import assert from 'node:assert/strict';
import { z } from 'zod';
import { caseLibraryTools } from '../dist/tools/caseLibrary.js';
import { dataAssetTools } from '../dist/tools/dataAssets.js';

test('archive v2 forwards business naming and reuse declarations intact', async () => {
  const tool = caseLibraryTools.find((entry) => entry.name === 'metersphere.functional.archive.data');
  const args = { projectId: 'fixture-project', archiveId: 'fixture-archive', dataset: {
    name: '活动查询测试数据', summary: '用于后续只读活动查询', purpose: '验证活动详情', environmentRef: 'fixture-env',
    usageInstructions: '先只读确认对象存在', records: [{ recordKey: 'activity-1', name: '活动查询样本', sourceObjectId: 'fixture-activity-1', reusePurpose: '查询活动详情', reuseConditions: '仅测试环境只读操作', cleanupStatus: 'RETAINED', values: { activityId: 'fixture-activity-1' } }],
  } };
  const parsed = z.object(tool.inputSchema).parse(args);
  await tool.handler({ callNativeTool: async (name, request) => { assert.equal(name, tool.name); assert.deepEqual(request, args); return { admissionStatus: 'REUSABLE' }; } }, parsed);
});

test('legacy declarations remain transport-compatible without claiming admission', async () => {
  const tool = caseLibraryTools.find((entry) => entry.name === 'metersphere.functional.archive.data');
  const args = { projectId: 'p', archiveId: 'a', records: [{ sourceObjectId: '1', reuseConditions: '待确认', cleanupStatus: 'UNKNOWN', values: { id: '1' } }] };
  const result = await tool.handler({ callNativeTool: async (_name, request) => { assert.deepEqual(request, args); return { admissionStatus: 'PENDING_CONFIRMATION' }; } }, z.object(tool.inputSchema).parse(args));
  assert.equal(result.admissionStatus, 'PENDING_CONFIRMATION');
});

test('governance preview and qualification filtering are not stripped by the client schema', async () => {
  const tool = dataAssetTools[0];
  for (const args of [{ sourceProjectId: 'p', action: 'reuse_preview', ids: ['a'] }, { sourceProjectId: 'p', action: 'list', admissionStatus: 'PENDING_CONFIRMATION' }]) {
    await tool.handler({ callNativeTool: async (_name, request) => { assert.deepEqual(request, args); return {}; } }, z.object(tool.inputSchema).parse(args));
  }
  assert.throws(() => z.object(tool.inputSchema).parse({ sourceProjectId: 'p', action: 'list', admissionStatus: 'APPROVED' }));
});

test('manual correction requires authorization context and preserves JSON objects', () => {
  const tool = dataAssetTools[0];
  const payload = { sourceProjectId: 'fixture-project', action: 'create', requestId: 'fixture-create-1', data: {
    name: '活动查询测试数据', format: 'JSON', content: [{ 活动编号: 'fixture-activity-1' }],
    reuse: { purpose: '后续只读查询', usageInstructions: '先核对对象存在', environmentRef: 'fixture-env', reuseConditions: '仅授权测试环境', cleanupStatus: 'RETAINED', status: 'ACTIVE' },
  } };
  assert.deepEqual(z.object(tool.inputSchema).parse(payload), payload);
  assert.throws(() => z.object(tool.inputSchema).parse({ ...payload, sourceProjectId: undefined }));
});
