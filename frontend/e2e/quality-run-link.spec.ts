import { expect, test } from '@playwright/test';

test.use({ trace: 'off', screenshot: 'off', video: 'off' });

test('运行核查保留失败尝试，不将无明细的成功当作证据', async ({ page, baseURL }) => {
  const project = process.env.MS_QUALITY_PROJECT;
  const org = process.env.MS_QUALITY_ORG;
  test.skip(
    !project || !org || !process.env.PW_STORAGE_STATE || process.env.MS_QUALITY_HISTORY !== 'local-first',
    '仅限本机历史样例'
  );
  expect(['localhost', '127.0.0.1']).toContain(new URL(baseURL || '').hostname);
  const query = new URLSearchParams({ pId: String(project), orgId: String(org) });
  const requests: string[] = [];
  page.on('request', (request) => {
    const path = new URL(request.url()).pathname;
    if (path.includes('/execution-runs') || path.includes('/execution-progress'))
      requests.push(`${request.method()} ${path}`);
  });
  await page.goto(`/#/quality/overview?${query}`);
  await page.getByRole('button', { name: /成功但明细不足/ }).click();
  await expect(page.locator('.runs tbody')).toContainText('local-retry');
  await expect(page.locator('.runs tbody')).toContainText('明细不足，业务结果待核实');
  await page.getByRole('button', { name: /失败记录/ }).click();
  const failed = page.locator('.runs tr').filter({ hasText: 'local-first' });
  await expect(failed).toContainText('核查失败步骤');
  const target = page.waitForResponse((r) => new URL(r.url()).searchParams.get('sourceId') === 'local-first');
  const progress = page.waitForResponse((r) =>
    new URL(r.url()).pathname.endsWith('/execution-progress/TASK/quality-local-history')
  );
  await failed.getByRole('link', { name: '查看本次运行' }).click();
  const response = await target;
  expect(response.status()).toBe(200);
  const { data } = await response.json();
  expect(data.items).toHaveLength(1);
  expect(data.items[0]).toMatchObject({ id: 'local-first', sourceType: 'TASK', outcome: 'FAILED' });
  const progressResponse = await progress;
  expect(progressResponse.status()).toBe(200);
  expect((await progressResponse.json()).data).toMatchObject({ revision: 0, requiresReconciliation: [] });
  await expect(page.locator('.arco-drawer:visible')).toContainText('MISSING_EXPORT_ROW');
  await page.reload();
  await expect(page.locator('.arco-drawer:visible')).toContainText('MISSING_EXPORT_ROW');
  await page.goto(`/#/execution/runs?${query}&runSource=TASK&runAttempt=local-absent`);
  await expect(page.getByText(/找不到该次运行/)).toBeVisible();
  await expect(page.locator('.arco-drawer:visible')).toHaveCount(0);
  await page.goto(`/#/execution/runs?${query}&runSource=TASK&runAttempt=one&runAttempt=two`);
  await expect(page.getByText(/运行链接与项目/)).toBeVisible();
  await page.getByRole('button', { name: '返回全部运行' }).click();
  await expect(page.locator('.run-table')).toContainText('Local retry history');
  expect(requests.every((r) => r.startsWith('GET '))).toBe(true);
  expect(requests.some((r) => r.endsWith('/execution-progress/TASK/quality-local-history'))).toBe(true);
  expect(requests.some((r) => r.endsWith('/execution-progress/TASK/local-first'))).toBe(false);
});

test('模拟进度权限撤销时仍可读已授权的失败步骤', async ({ page, baseURL }) => {
  const project = process.env.MS_QUALITY_PROJECT;
  const org = process.env.MS_QUALITY_ORG;
  test.skip(
    !project || !org || !process.env.PW_STORAGE_STATE || process.env.MS_QUALITY_HISTORY !== 'local-first',
    '仅限本机历史样例'
  );
  expect(['localhost', '127.0.0.1']).toContain(new URL(baseURL || '').hostname);
  const query = new URLSearchParams({
    pId: String(project),
    orgId: String(org),
    runSource: 'TASK',
    runAttempt: 'local-first',
  });
  let denied = 0;
  await page.route('**/execution-progress/TASK/quality-local-history?*', async (route) => {
    denied++;
    await route.fulfill({
      status: 403,
      contentType: 'application/json',
      body: JSON.stringify({ code: 'RESOURCE_NOT_ACCESSIBLE', message: '当前身份无权读取恢复记录' }),
    });
  });
  await page.goto(`/#/execution/runs?${query}`);
  const drawer = page.locator('.arco-drawer:visible');
  await expect(drawer.locator('section[aria-labelledby="progress-heading"] [role="alert"]')).toBeVisible();
  await expect(drawer).toContainText('MISSING_EXPORT_ROW');
  expect(denied).toBe(1);
});
