import type { AssetSystem } from '../src/api/modules/case-management/assetSystems';
import { expect, test } from '@playwright/test';

test.use({ serviceWorkers: 'block', trace: 'off', video: 'off', screenshot: 'off' });

function requiredId(name: string) {
  const value = process.env[name] || '';
  expect(value, name).toMatch(/^[a-zA-Z0-9_-]{1,64}$/);
  return value;
}

test('隔离项目按平台与模块跨目录导入，保留来源且重复导入不覆盖', async ({ page, baseURL }) => {
  test.skip(!process.env.MS_LIBRARY_SOURCE_IDS, '仅使用专门创建的本地用例库样本');
  test.setTimeout(180000);
  expect(process.env.PW_BASE_URL).toBeTruthy();
  expect(process.env.PW_STORAGE_STATE).toBeTruthy();
  const { origin } = new URL(baseURL!);
  expect(origin).toMatch(/^http:\/\/(127\.0\.0\.1|localhost):\d+$/);
  expect(baseURL).toBe(origin);
  const project = requiredId('MS_QUALITY_PROJECT');
  const org = requiredId('MS_QUALITY_ORG');
  const platformId = requiredId('MS_LIBRARY_PLATFORM');
  const moduleId = requiredId('MS_LIBRARY_MODULE');
  const ids = (process.env.MS_LIBRARY_SOURCE_IDS || '').split(',').sort();
  expect(ids).toHaveLength(2);
  expect(new Set(ids).size).toBe(2);
  ids.forEach((id) => expect(id).toMatch(/^[a-zA-Z0-9_-]{1,64}$/));
  let submissions = 0;
  await page.context().route('**/*', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin) return route.abort();
    if (url.pathname.endsWith('/case-asset/import/project')) {
      const data = request.postDataJSON();
      if (
        request.method() !== 'POST' ||
        data.targetProjectId !== project ||
        data.conflictStrategy !== 'SKIP' ||
        data.selectMode !== 'CASE_IDS' ||
        !Array.isArray(data.ids) ||
        JSON.stringify([...data.ids].sort()) !== JSON.stringify(ids) ||
        data.followup?.policy !== 'IMPORT_ONLY' ||
        submissions >= 2
      )
        return route.abort();
      submissions += 1;
    }
    return route.continue();
  });
  const path = `?${new URLSearchParams({ orgId: org, pId: project })}`;
  const directory = page.waitForResponse((response) =>
    new URL(response.url()).pathname.endsWith('/case-asset/systems')
  );
  await page.goto(`/#/test-assets/cases/system${path}`);
  await expect(page.getByRole('heading', { name: /跨项目用例库/ })).toBeVisible({ timeout: 25000 });
  const { systems }: { systems: AssetSystem[] } = (await (await directory).json()).data;
  const platform = systems.find((item) => item.id === platformId);
  const child = platform?.modules.find((item) => item.id === moduleId);
  if (!platform || !child) throw new Error('请核对隔离项目的平台与模块');
  const title = `${platform.name} (${platform.caseCount})`;
  const moduleTitle = `${child.name} (${child.caseCount})`;
  await expect(page.getByText(title, { exact: true })).toBeVisible();

  async function importCases() {
    await page.goto(`/#/case-management/featureCase${path}`);
    await page.getByRole('button', { name: '导入', exact: true }).first().click({ timeout: 18000 });
    await page.getByText('从用例资产导入', { exact: true }).last().click();
    const panel = page.locator('.selector-layout:visible');
    await expect(panel.getByText('平台与模块')).toBeVisible({ timeout: 12000 });
    await panel.getByText(title, { exact: true }).click();
    const selectedModule = panel.getByText(moduleTitle, { exact: true });
    if (!(await selectedModule.isVisible())) {
      await panel
        .locator('.arco-tree-node')
        .filter({ has: page.getByText(title, { exact: true }) })
        .locator('.arco-tree-node-switcher')
        .click();
    }
    const filtered = page.waitForResponse((response) => {
      if (!new URL(response.url()).pathname.endsWith('/case-asset/case/page')) return false;
      const body = response.request().postDataJSON();
      return body.systemModuleId === moduleId && body.systemId === platformId && body.targetProjectId === project;
    });
    await selectedModule.click();
    const rows: { id: string; assetCatalogId: string; assetCatalogName: string }[] = (await (await filtered).json())
      .data.list;
    expect(rows.map((row) => row.id).sort()).toEqual(ids);
    expect(new Set(rows.map((row) => row.assetCatalogId)).size).toBe(2);
    await Promise.all(
      rows.map((row) => {
        expect(row.assetCatalogId).toBeTruthy();
        return expect(panel.getByText(row.assetCatalogName, { exact: true })).toBeVisible();
      })
    );
    await panel.locator('thead .arco-checkbox').first().click();
    await expect(panel.getByText(/已选 2 /)).toBeVisible();
    await panel.getByText('项目目录', { exact: true }).click();
    await expect(panel.getByPlaceholder('搜索用例项目')).toBeVisible();
    const catalog = panel.locator('.catalogs').getByRole('button', { pressed: true });
    await expect(catalog).toHaveCount(1);
    await catalog.focus();
    await catalog.press('Enter');
    await expect(catalog).toBeFocused();
    await expect(panel.getByText(/已选 2 /)).toBeVisible();
    await page.getByRole('button', { name: '仅导入，不关联' }).click();
    const job = page.waitForResponse((response) =>
      new URL(response.url()).pathname.endsWith('/case-asset/import/project')
    );
    const result = page.waitForResponse((response) => /case-asset\/import\/job\/[^/]+\/result/.test(response.url()), {
      timeout: 40000,
    });
    await page.getByRole('button', { name: '导入选中用例' }).click();
    const { jobId } = (await (await job).json()).data;
    expect(jobId).toBeTruthy();
    const response = await result;
    expect(new URL(response.url()).pathname.endsWith(`/case-asset/import/job/${jobId}/result`)).toBe(true);
    const items: {
      sourceCaseId: string;
      targetProjectId: string;
      targetCaseId: string;
      action: string;
      status: string;
    }[] = (await response.json()).data;
    const skipped = items.filter((item) => item.status === 'SKIPPED').length;
    await expect(page.getByText(`新增 ${2 - skipped} 条，覆盖 0 条，跳过 ${skipped} 条，失败 0 条`)).toBeVisible();
    expect(items.map((item) => item.sourceCaseId).sort()).toEqual(ids);
    items.forEach((item) => {
      expect(item.targetProjectId).toBe(project);
      expect(item.targetCaseId).toBeTruthy();
      expect(['CREATED', 'SKIPPED']).toContain(item.action);
      expect(item.status).toBe(item.action === 'SKIPPED' ? 'SKIPPED' : 'SUCCESS');
    });
    expect(new Set(items.map((item) => item.targetCaseId)).size).toBe(2);
    return { jobId, skipped, copies: Object.fromEntries(items.map((item) => [item.sourceCaseId, item.targetCaseId])) };
  }
  const first = await importCases();
  if (process.env.MS_LIBRARY_EXPECT_NEW === '1') expect(first.skipped).toBe(0);
  await page.reload();
  const second = await importCases();
  expect(submissions).toBe(2);
  expect(second.jobId).not.toBe(first.jobId);
  expect(second.skipped).toBe(2);
  expect(second.copies).toEqual(first.copies);
});
