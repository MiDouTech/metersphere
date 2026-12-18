import { expect, test } from '@playwright/test';

test.use({ trace: 'off', screenshot: 'off', video: 'off' });

test('按计划选择实例，核对单条需求上限并释放', async ({ page, baseURL }) => {
  const project = process.env.MS_QUALITY_PROJECT;
  const org = process.env.MS_QUALITY_ORG;
  const planId = process.env.MS_QUALITY_WRITE_PLAN;
  const caseId = process.env.MS_QUALITY_WRITE_CASE;
  const fixture = process.env.MS_QUALITY_RESERVATION_FIXTURE;
  test.skip(
    !project || !org || !planId || !caseId || !process.env.PW_STORAGE_STATE || fixture !== 'quality-night-orders',
    '仅针对隔离库中的指定预约样例执行'
  );
  expect(['localhost', '127.0.0.1']).toContain(new URL(baseURL || '').hostname);
  const query = new URLSearchParams({ pId: String(project), orgId: String(org) });
  const path = '/ai/reservations';
  const dropdown = page.locator('.arco-select-dropdown:visible .arco-select-option');
  let writes = 0;
  page.on('request', (r) => {
    if (new URL(r.url()).pathname.endsWith(path) && r.method() === 'POST') writes++;
  });
  const loaded = page.waitForResponse((r) => new URL(r.url()).pathname.endsWith('/ai/quality/plans'));
  await page.goto(`/#/quality/reservations?${query}`);
  await loaded;
  await page.locator('.plans.arco-select').click();
  const details = page.waitForResponse((r) => new URL(r.url()).pathname.endsWith('/ai/quality/plans/requirements'));
  await dropdown.filter({ hasText: String(planId) }).click();
  const response = await details;
  const { data } = await response.json();
  const row = data.items.find((r: { caseId: string; assetId: string }) => r.caseId === caseId && r.assetId === fixture);
  expect(row).toMatchObject({ quantity: 1, status: 'REUSABLE', versionId: 'quality-night-v1' });
  const selection = page
    .locator('article')
    .filter({ hasText: String(caseId) })
    .filter({ hasText: String(fixture) })
    .filter({ has: page.getByRole('button', { name: '按此需求选数' }) });
  await selection.getByRole('button', { name: '按此需求选数' }).click();
  const pick = page.getByPlaceholder('选择记录');
  async function choose(tail: string) {
    await pick.click();
    await dropdown.filter({ hasText: tail }).click();
  }
  async function apply(prompt: string) {
    const confirm = page
      .locator('.arco-popconfirm:visible')
      .filter({ hasText: prompt })
      .getByRole('button', { name: '确定' });
    const posted = page.waitForResponse(
      (r) => new URL(r.url()).pathname.endsWith(path) && r.request().method() === 'POST'
    );
    await confirm.click();
    return posted;
  }
  await choose('1001');
  const reserve = page.getByRole('button', { name: '确认预约' });
  await reserve.click();
  expect(writes).toBe(0);
  const saved = await apply('确认按当前计划需求预约');
  expect(saved.status()).toBe(200);
  const { data: held } = await saved.json();
  expect(held).toMatchObject({ state: 'HELD', assetId: fixture, planId, caseId, caseRevision: row.revision });
  const item = page.locator('article').filter({ hasText: held.id });
  await expect(item).toContainText(String(caseId));
  await choose('1002');
  await reserve.click();
  const refused = await apply('确认按当前计划需求预约');
  expect(refused.status()).toBe(409);
  await expect(page.getByText(/该计划用例的需求量已满/)).toBeVisible();
  await item.getByRole('button', { name: '未使用，释放' }).click();
  const released = await apply('确认实例没有使用且没有在途操作');
  expect(released.status()).toBe(200);
  expect((await released.json()).data).toMatchObject({ id: held.id, state: 'RELEASED', planId, caseId });
  await page.reload();
  await expect(item).toContainText('已释放');
  expect(writes).toBe(3);
});
