import { expect, test } from '@playwright/test';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';

// Real deployed UI/API only. No route interception, fabricated login or simulated results.
const projectId = process.env.MSP_E2E_PROJECT_ID;
const zipPath = process.env.MSP_E2E_PACKAGE_ZIP;
const manifestPath = process.env.MSP_E2E_PACKAGE_MANIFEST;
test.use({ trace: 'off', video: 'off' });

test.beforeEach(async ({ page }) => {
  test.skip(!projectId || !process.env.PW_STORAGE_STATE, '需要已部署环境、真实授权登录态和项目；跳过不代表验收通过');
  await page.addInitScript((selectedProject) => {
    const app = JSON.parse(localStorage.getItem('app') || '{}');
    app.currentProjectId = selectedProject;
    localStorage.setItem('app', JSON.stringify(app));
  }, projectId);
});

test('执行包入口读取真实授权项目并可打开版本清单', async ({ page }) => {
  const listing = page.waitForResponse((response) => {
    const url = new URL(response.url());
    return (
      url.pathname.endsWith('/ai/execution-packages') &&
      response.request().method() === 'GET' &&
      url.searchParams.get('projectId') === projectId
    );
  });
  await page.goto('/#/execution/reuse-packages');
  await expect(page.getByRole('heading', { name: '测试执行包', exact: true })).toBeVisible();
  const response = await listing;
  expect(response.status()).toBe(200);
  const body = await response.json();
  const packages = Array.isArray(body) ? body : body.data;
  expect(Array.isArray(packages)).toBeTruthy();
  if (packages.length === 0) {
    await expect(page.getByText('当前项目暂无执行包')).toBeVisible();
    return;
  }
  await page.getByRole('button', { name: '查看版本', exact: true }).first().click();
  await page.getByRole('button', { name: '查看清单', exact: true }).first().click();
  await expect(page.getByRole('heading', { name: '固定版本清单', exact: true })).toBeVisible();
});

test('保存候选并上传真实ZIP，服务端返回的文件hash与输入一致', async ({ page }) => {
  test.skip(
    process.env.MSP_E2E_ALLOW_WRITES !== '1' || !zipPath || !manifestPath,
    '写入冒烟需要明确启用和真实执行包/manifest；保留测试数据'
  );
  const [zip, manifest] = await Promise.all([readFile(zipPath!), readFile(manifestPath!, 'utf-8')]);
  const expectedHash = createHash('sha256').update(zip).digest('hex');
  await page.goto('/#/execution/reuse-packages');
  await page.getByRole('button', { name: '新增执行包', exact: true }).click();
  const form = page.locator('form');
  await form.getByRole('textbox').nth(0).fill(`执行包冒烟-${Date.now()}`);
  await form.getByRole('textbox').nth(1).fill(manifest);
  await page.locator('#package-zip').setInputFiles(zipPath!);
  const completion = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname.endsWith('/ai/execution-packages/uploads/complete') &&
      response.request().method() === 'POST'
  );
  await page.getByRole('button', { name: '保存并上传候选', exact: true }).click();
  const response = await completion;
  expect(response.status()).toBe(200);
  const body = await response.json();
  expect((body.data || body).sha256).toBe(expectedHash);
  await expect(page.getByRole('status').filter({ hasText: '候选文件已保存' })).toBeVisible();
});
