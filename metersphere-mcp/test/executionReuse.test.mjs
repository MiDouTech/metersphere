import test from 'node:test';
import assert from 'node:assert/strict';
import { z } from 'zod';
import { executionPackageTools } from '../dist/tools/executionPackages.js';

test('intent submission keeps frozen hashes, blocked verdict and original coverage when forwarded', async () => {
  const tool = executionPackageTools.find(item => item.name === 'metersphere.functional.execution.submit_v2');
  const schema = z.object(tool.inputSchema);
  const request = { projectId: 'project', caseId: 'case', requestId: 'same-request', contentHash: 'a'.repeat(64), policyHash: 'b'.repeat(64),
    intent: { goal: '验证禁用后的参与限制', actualPath: ['复用等价活动', '尝试参与'] }, evidenceIds: ['evidence'],
    assertionResults: [{ assertionId: 'participation', originalStepNums: [1, 2], status: 'BLOCKED', actual: '必要外部条件不可用', reason: '服务不可用', evidenceIds: ['evidence'] }] };
  assert.equal(schema.safeParse(request).success, true);
  assert.equal(schema.safeParse({ ...request, contentHash: undefined }).success, false);
  assert.equal(schema.safeParse({ ...request, intent: {} }).success, false);
  const calls = [];
  const client = { callNativeTool: async (name, args) => { calls.push({ name, args }); return { content: [] }; } };
  await tool.handler(client, request);
  await tool.handler(client, request);
  assert.deepEqual(calls[0], calls[1]);
  assert.equal(calls[0].args.assertionResults[0].status, 'BLOCKED');
});

test('progress ownership and transport retries preserve source identities without extra token grants', async () => {
  const names = executionPackageTools.map(item => item.name);
  assert.equal(new Set(names).size, names.length);
  const tool = executionPackageTools.find(item => item.name === 'metersphere.execution_progress.claim');
  const args = { projectId: 'project', sourceType: 'EXTERNAL_SESSION', sourceId: 'session', ownerKey: 'a'.repeat(36) };
  assert.equal(z.object(tool.inputSchema).safeParse(args).success, true);
  assert.equal(z.object(tool.inputSchema).safeParse({ ...args, sourceType: 'TASK' }).success, false);
  let forwarded;
  await tool.handler({ callNativeTool: async (name, value) => { forwarded = { name, value }; return { content: [] }; } }, args);
  assert.deepEqual(forwarded, { name: tool.name, value: args });
});
