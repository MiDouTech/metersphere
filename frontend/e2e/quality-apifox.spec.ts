import { expect, test } from '@playwright/test';
import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { join, resolve } from 'node:path';

test.use({ trace: 'off', screenshot: 'off', video: 'off' });

test('本机 Apifox 只执行一次，回读的脱敏摘要能在工作台识别业务失败', async ({ page, baseURL }) => {
  const project = process.env.MS_QUALITY_PROJECT;
  const org = process.env.MS_QUALITY_ORG;
  const entry = process.env.MS_APIFOX_CLI_ENTRY;
  test.skip(
    !project || !org || !process.env.PW_STORAGE_STATE || !entry,
    '需要隔离项目、登录态和本机可验证的 Apifox CLI'
  );
  expect(['localhost', '127.0.0.1']).toContain(new URL(baseURL || '').hostname);
  test.setTimeout(95000);
  let calls = 0;
  const server = createServer((req, res) => {
    calls++;
    res.end('{"code":401,"private":"local-test-private"}');
  });
  const root = await mkdtemp(resolve('../metersphere-mcp/node_modules/quality-evidence-'));
  try {
    await new Promise<void>((ok, fail) => {
      server.once('error', fail);
      server.listen(0, '127.0.0.1', ok);
    });
    const address = server.address();
    if (!address || typeof address === 'string') throw Error('本机回环端口不可用');
    const url = `http://127.0.0.1:${address.port}/check`;
    const snapshot = JSON.stringify({
      apifoxCli: '1.1',
      info: { name: 'offline' },
      item: [
        { name: 'scenario', item: [{ name: 'check', metaInfo: { type: 'http' }, request: { method: 'GET', url } }] },
      ],
    });
    const sha = (text: string) => createHash('sha256').update(text).digest('hex');
    const approval = JSON.stringify({
      projectId: project,
      scenarioId: 'local-orders',
      environmentId: 'local-qa',
      snapshotSha256: sha(snapshot),
      allowedUrls: [url],
      timeoutMs: 60000,
      expiresAt: Date.now() + 80000,
      expectedBusinessCode: 0,
    });
    await writeFile(join(root, 'snapshot.json'), snapshot);
    await writeFile(join(root, 'approval.json'), approval);
    const check = (action: string) =>
      new Promise<string>((ok, fail) => {
        const args = [resolve('../metersphere-mcp/dist/msp.js'), 'apifox', action, sha(approval)];
        if (action === 'run') args.push('--confirm');
        execFile(
          process.execPath,
          args,
          {
            windowsHide: true,
            timeout: 70000,
            env: {
              SystemRoot: process.env.SystemRoot,
              MS_APIFOX_CLI_ENTRY: action === 'run' ? entry : undefined,
              MS_PROJECT_ID: project,
              MS_APIFOX_WORK_ROOT: root,
            },
          },
          (error, stdout) => {
            if (error?.code !== 3) fail(Error('本地摘要必须报告业务码不符'));
            else ok(stdout.trim());
          }
        );
      });
    const first = await check('run');
    const result = await check('result');
    expect(result).toBe(first);
    expect(result).not.toMatch(/local-test-private|127\.0\.0\.1|responseDetails/);
    expect(calls).toBe(1);
    const query = new URLSearchParams({ pId: String(project), orgId: String(org) });
    await page.goto(`/#/quality/evidence?${query}`);
    await page.getByText('Apifox 执行摘要', { exact: true }).click();
    await page
      .locator('.evidence input[type=file]')
      .setInputFiles({ name: 'summary.json', mimeType: 'application/json', buffer: Buffer.from(result) });
    await page.getByRole('button', { name: '分析文件' }).click();
    const card = page.locator('.evidence article');
    await expect(card).toContainText('场景 local-orders');
    await expect(card).toContainText('HTTP 异常 0');
    await expect(card).toContainText('业务码不符 1');
    await expect(card).toContainText('断言 0');
    await expect(page.locator('.registration')).toHaveCount(0);
    expect(calls).toBe(1);
  } finally {
    server.close();
    server.closeAllConnections();
    await rm(root, { recursive: true, force: true });
  }
});
