import { expect, test } from '@playwright/test';

// UI regression with isolated API fixtures. Real MySQL/service tests run separately.
test.beforeEach(async ({ page, baseURL }) => {
  expect(new URL(baseURL!).hostname).toBe('127.0.0.1');
  await page.routeWebSocket('**/*', (socket) => socket.close());
  await page.addInitScript(() => {
    const role = { id: 'admin', name: '管理员', type: 'SYSTEM', enabled: true };
    document.cookie = 'access_token=local-fixture; path=/';
    localStorage.setItem('sessionId', 'fixture-session');
    localStorage.setItem('csrfToken', 'fixture-csrf');
    localStorage.setItem(
      'user',
      JSON.stringify({
        id: 'fixture-user',
        name: '本地测试用户',
        lastOrganizationId: 'fixture-org',
        lastProjectId: 'fixture-project',
        userRoles: [role],
        userRolePermissions: [{ userRole: role, userRolePermissions: [] }],
        userRoleRelations: [{ roleId: 'admin', sourceId: 'system', userRole: role, userRolePermissions: [] }],
        loginType: ['LOCAL'],
      })
    );
    localStorage.setItem('app', JSON.stringify({ currentOrgId: 'fixture-org', currentProjectId: 'fixture-project' }));
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: {
        writeText: async (text: string) => {
          (window as any).__fixtureClipboard = text;
        },
      },
    });
  });
});

async function fixture(page: import('@playwright/test').Page) {
  const reuse = {
    purpose: '验证活动查询',
    usageInstructions: '先只读核对活动仍存在，再执行查询',
    environmentRef: 'fixture-env',
    reuseConditions: '仅限授权测试环境只读查询',
    cleanupStatus: 'RETAINED',
    status: 'ACTIVE',
  };
  const ready: any = {
    id: 'ready',
    name: '活动查询测试数据',
    description: '包含图文和视频活动查询样本',
    format: 'JSON',
    revision: 1,
    currentVersionId: 'v-ready',
    parseStatus: 'READY',
    admissionStatus: 'REUSABLE',
    reuse,
  };
  const pending: any = {
    id: 'pending',
    name: 'execution-data-old',
    description: '',
    format: 'JSON',
    revision: 1,
    currentVersionId: 'v-pending',
    parseStatus: 'READY',
    admissionStatus: 'PENDING_CONFIRMATION',
    reuse: {},
  };
  const original = [{ activityId: 'fixture-activity-1' }];
  const changes: any[] = [];
  let used = false;
  await page.route('**/*', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.hostname !== '127.0.0.1') return route.abort();
    if (!/^\/(api|front)\//.test(url.pathname)) return route.continue();
    const endpoint = url.pathname.replace(/^\/(api|front)/, '');
    let data: any = [];
    if (endpoint.endsWith('/default-locale')) data = 'zh-CN';
    else if (endpoint === '/is-login' || endpoint === '/project/context/fixture-project') {
      const user = JSON.parse(await page.evaluate(() => localStorage.getItem('user') || '{}'));
      data =
        endpoint === '/is-login'
          ? { ...user, sessionId: 'fixture-session', csrfToken: 'fixture-csrf' }
          : {
              ...user,
              status: 'READY',
              projectId: 'fixture-project',
              orgId: 'fixture-org',
              moduleIds: [],
              uiPermissions: { project: {}, organization: {}, system: {} },
            };
    } else if (endpoint.includes('license')) data = false;
    else if (endpoint === '/test-data-assets/limits')
      data = { maxBytes: 31457280, maxRows: 100000, formats: ['CSV', 'JSON', 'TXT', 'XLS', 'XLSX'] };
    else if (endpoint === '/test-data-assets/legacy/auto/status' || endpoint === '/test-data-assets/legacy/auto/run')
      data = { counts: { done: 0, pending: 0, running: 0, failed: 0 }, canRun: false, hasMore: false, items: [] };
    else if (endpoint === '/test-data-assets/categories')
      data = [{ id: '__uncategorized__', name: '默认分类', assetCount: 2, protected: true }];
    else if (endpoint === '/test-data-assets/reuse-preview')
      data = {
        readOnly: true,
        items: [
          {
            ...pending,
            status: 'SUCCESS',
            missingFields: ['中文业务名称', '后续测试用途', '使用步骤', '适用环境', '复用条件', '数据保留状态'],
            suggestedAction: '补充业务名称、用途和复用条件',
          },
        ],
      };
    else if (endpoint === '/test-data-assets') {
      const state = url.searchParams.get('admissionStatus') || 'REUSABLE';
      const items = [ready, pending].filter((item) => state === 'ALL' || item.admissionStatus === state);
      data = { items, total: items.length };
    } else if (endpoint === '/test-data-assets/pending' && request.method() === 'PUT') {
      const patch = request.postDataJSON();
      changes.push(patch);
      Object.assign(pending, patch, { revision: 2, currentVersionId: 'v-pending-2', admissionStatus: 'REUSABLE' });
      data = pending;
    } else if (endpoint === '/test-data-assets/pending') data = pending;
    else if (endpoint === '/test-data-assets/ready') data = ready;
    else if (endpoint.endsWith('/content')) {
      const asset = endpoint.includes('/pending/') ? pending : ready;
      data = {
        complete: true,
        content: original,
        metadata: { ...asset },
        metadataAvailable: true,
        metadataSource: 'ASSET_VERSION',
      };
    } else if (endpoint.endsWith('/versions')) {
      const asset = endpoint.includes('/pending/') ? pending : ready;
      data = [
        { id: asset.currentVersionId, versionNo: asset.revision, metadata: { ...asset }, metadataAvailable: true },
      ];
    } else if (endpoint.endsWith('/records/copy'))
      data = { versionId: 'v-ready', content: '{"activityId":"fixture-activity-1"}' };
    else if (endpoint.endsWith('/records/used')) {
      used = true;
      data = { used: true, versionId: 'v-ready' };
    } else if (endpoint.endsWith('/records'))
      data = {
        versionId: 'v-ready',
        total: 2,
        page: 1,
        pageSize: 100,
        tabularSchema: {
          headerMode: 'NONE',
          columns: [
            { key: 'column_1', name: '记录名称', sourceKey: 'name', position: 0 },
            { key: 'column_2', name: '业务数据', sourceKey: 'values', position: 1 },
          ],
        },
        items: [1, 2].map((index) => ({
          recordIndex: index - 1,
          recordKey: `${index === 1 ? 'a'.repeat(64) : 'b'.repeat(64)}:1`,
          used: index === 1 && used,
          fields: {
            记录名称: index === 1 ? '图文活动查询样本' : '视频活动查询样本',
            业务数据: { activityId: `fixture-activity-${index}`, environment: 'fixture-env' },
          },
          content: { activityId: `fixture-activity-${index}` },
        })),
      };
    else if (endpoint.endsWith('/page')) data = { list: [], total: 0 };
    await route.fulfill({ json: { code: 100200, data } });
  });
  return { changes, original };
}

test('governance preview is read-only and corrected metadata retains complete data', async ({ page }) => {
  const renderingErrors: string[] = [];
  page.on('pageerror', (error) => renderingErrors.push(error.message));
  page.on('console', (message) => {
    if (message.type() === 'error') renderingErrors.push(message.text());
  });
  const state = await fixture(page);
  await page.goto('/#/test-assets/datasets?orgId=fixture-org&pId=fixture-project');
  await expect(page.getByText('活动查询测试数据', { exact: true })).toBeVisible();
  await expect(page.getByText('execution-data-old', { exact: true })).toBeVisible();
  await page.locator('[aria-label="复用资格筛选"]').click();
  await page
    .locator('.arco-select-option')
    .filter({ hasText: /^可复用$/ })
    .click();
  await expect(page.getByText('execution-data-old', { exact: true })).toHaveCount(0);
  await page.locator('[aria-label="复用资格筛选"]').click();
  await page
    .locator('.arco-select-option')
    .filter({ hasText: /^待确认$/ })
    .click();
  const row = page.getByRole('row').filter({ hasText: 'execution-data-old' });
  await row.locator('.arco-checkbox').click();
  await expect(row.getByRole('checkbox')).toBeChecked();
  await page.getByRole('button', { name: '治理预览', exact: true }).click();
  const preview = page.locator('.arco-modal:visible');
  await expect(preview.getByText('中文业务名称', { exact: false })).toBeVisible();
  await expect(
    preview.locator('td.arco-table-col-fixed-right').getByRole('button', { name: '补充说明' })
  ).toBeVisible();
  expect(state.changes).toHaveLength(0);
  await preview.getByRole('button', { name: '补充说明', exact: true }).click();
  const editor = page.locator('.arco-modal:visible');
  await editor.locator('.arco-form-item').filter({ hasText: /^名称/ }).getByRole('textbox').fill('活动查询留存样本');
  await [
    ['后续测试用途', '验证活动查询'],
    ['使用步骤', '先只读确认活动仍存在'],
    ['适用环境标识', 'fixture-env'],
    ['复用条件与限制', '仅限测试环境只读查询'],
  ].reduce(
    (sequence, [label, value]) =>
      sequence.then(() =>
        editor.locator('.arco-form-item').filter({ hasText: label }).getByRole('textbox').fill(value)
      ),
    Promise.resolve()
  );
  await editor.locator('.arco-form-item').filter({ hasText: '数据保留状态' }).locator('.arco-select').click();
  await page.locator('.arco-select-option').filter({ hasText: '仍保留，可供后续测试' }).click();
  await editor.getByRole('button', { name: '保存', exact: true }).click();
  await expect(editor).toBeHidden();
  expect(state.changes).toHaveLength(1);
  expect(state.changes[0].content).toEqual(state.original);
  expect(state.changes[0].reuse.purpose).toBe('验证活动查询');
  expect(state.changes[0].expectedRevision).toBe(1);
  expect(renderingErrors).toEqual([]);
});

test('details display individual records and nested Chinese fields without changing copied values', async ({
  page,
}) => {
  await fixture(page);
  await page.goto('/#/test-assets/datasets/ready?orgId=fixture-org&pId=fixture-project');
  await expect(page.getByText('所选版本怎么用', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: '图文活动查询样本', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: '视频活动查询样本', exact: true })).toBeVisible();
  await page.getByText('查看字段详情', { exact: true }).first().click();
  await expect(page.getByText('活动编号', { exact: true }).first()).toBeVisible();
  await expect(page.getByText('fixture-activity-1', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: '图文活动查询样本', exact: true }).click();
  await expect
    .poll(() => page.evaluate(() => (window as any).__fixtureClipboard))
    .toBe('{"activityId":"fixture-activity-1"}');
  await expect(page.getByText('已使用', { exact: true })).toBeVisible();
  await page.screenshot({ path: '../.superpowers/sdd/dataset-governance/data-detail-ui.png', fullPage: true });
});
