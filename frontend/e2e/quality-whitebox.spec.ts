import { expect, test } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { basename, join } from 'node:path';

test.use({ trace: 'off', screenshot: 'off', video: 'off' });

test('白盒测试拒绝错配提交，真实 JaCoCo 分支缺口在刷新后保留', async ({ page, baseURL }) => {
  const project = process.env.MS_QUALITY_PROJECT;
  const org = process.env.MS_QUALITY_ORG;
  const folder = process.env.MS_QUALITY_CI_FIXTURE;
  test.skip(!project || !org || !folder || !process.env.PW_STORAGE_STATE, '仅供本机独立白盒样例使用');
  expect(['localhost', '127.0.0.1']).toContain(new URL(baseURL || '').hostname);
  expect(basename(String(folder))).toMatch(/^whitebox-ci-[a-z0-9_-]+$/);
  const path = join(String(folder), 'target');
  const manifest = join(path, 'manifest.json');
  const { base, target, build, sha256 } = JSON.parse(readFileSync(manifest, 'utf8'));
  expect(build).toBe(basename(String(folder)));
  const query = new URLSearchParams({ pId: String(project), orgId: String(org) });
  await page.goto(`/#/quality/whitebox?${query}`);
  const card = page.locator('.whitebox article');
  await page.getByText('手工导入 CI 报告', { exact: true }).click();
  const revisions = page.getByPlaceholder('完整 Git SHA');
  await revisions.first().fill(base);
  await revisions.last().fill(target.replace(/^./, target.startsWith('0') ? '1' : '0'));
  await page.getByPlaceholder('与 CI 清单一致').fill(build);
  await page.locator('.whitebox input[type=file]').first().setInputFiles(manifest);
  await page.locator('.whitebox input[type=file]').last().setInputFiles(join(path, 'site', 'jacoco', 'jacoco.xml'));
  async function submit() {
    const pending = page.waitForResponse(
      (r) => new URL(r.url()).pathname.endsWith('/ai/whitebox') && r.request().method() === 'POST'
    );
    await page.getByRole('button', { name: '核对并保存' }).click();
    return pending;
  }
  const wrong = await submit();
  expect([400, 409, 422]).toContain(wrong.status());
  await revisions.last().fill(target);
  const saved = await submit();
  expect(saved.status()).toBe(200);
  const { data } = await saved.json();
  expect(data).toMatchObject({
    build,
    sha256,
    base,
    target,
    tests: 1,
    failed: 0,
    status: 'MEASURED',
    lines: 1,
    coveredLines: 1,
    coveredBranches: 1,
    missedBranches: 1,
  });
  await expect(card).toContainText(build);
  await page.reload();
  await expect(card).toContainText(data.requestId);
  await expect(card).toContainText('已定位未覆盖分支 1');
  await card.getByText('未覆盖分支', { exact: true }).click();
  await expect(card).toContainText('sample/Order.java');
});
