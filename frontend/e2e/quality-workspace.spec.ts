import { expect, test } from '@playwright/test';

test.use({ trace: 'off', screenshot: 'off', video: 'off' });

test('业务知识编辑复用现有 v3 校验，不保存测试草稿或发布', async ({ page, baseURL }) => {
  const project = process.env.MS_QUALITY_PROJECT;
  const org = process.env.MS_QUALITY_ORG;
  test.skip(!project || !org || !process.env.PW_STORAGE_STATE, '需要隔离组织的知识编辑权限');
  expect(['localhost', '127.0.0.1']).toContain(new URL(baseURL || '').hostname);
  const scope = new URLSearchParams({ pId: String(project), orgId: String(org) });
  const posts: string[] = [];
  page.on('request', (request) => {
    const path = new URL(request.url()).pathname;
    if (request.method() === 'POST' && path.includes('/business-assets/knowledge/'))
      posts.push(path.split('/').pop() || '');
  });
  await page.goto(`/#/test-assets/business?${scope}`);
  await page.getByRole('button', { name: '新建业务理解' }).click();
  const editor = page.locator('.arco-modal:visible');
  const field = (name: string) =>
    editor
      .locator('.arco-form-item')
      .filter({ has: page.getByText(name, { exact: true }) })
      .getByRole('textbox')
      .first();
  await expect(editor.locator('details').filter({ hasText: '操作标识' }).locator('input')).toBeHidden();
  await field('标题').fill('订单处理');
  await field('页面导航（每行一个页面）').fill('订单列表');
  await field('流程').fill('订单列表进入详情');
  await field('业务范围').fill('零售订单');
  await field('业务目标').fill('形成有效订单');
  await field('数据知识 · 前置条件（每行一项）').fill('准备可售商品');
  await field('操作标题').fill('创建订单');
  await field('步骤标题').fill('保存');
  await field('步骤内容').fill('填写订单并保存');
  await field('验证方法 · 检查点（可选）').fill('订单出现在列表');
  await field('业务规则与异常经验（每行一项）').fill('库存充足才能下单\n【异常经验】超时先核对订单状态');
  const validation = page.waitForResponse((r) =>
    new URL(r.url()).pathname.endsWith('/business-assets/knowledge/validate')
  );
  await editor.getByRole('button', { name: '校验和预览' }).click();
  const response = await validation;
  expect(response.status()).toBe(200);
  expect((await response.json()).data.valid).toBe(true);
  await expect(editor.locator('pre')).toContainText('【异常经验】超时先核对订单状态');
  await expect(editor.locator('pre')).toContainText('订单出现在列表');
  expect(posts).toEqual(['validate']);
});

test('质量工作台从计划统计进入导出核对，保留前导零并发现少一条记录', async ({ page, baseURL }) => {
  const project = process.env.MS_QUALITY_PROJECT;
  const org = process.env.MS_QUALITY_ORG;
  test.skip(!project || !org || !process.env.PW_STORAGE_STATE, '需要独立环境的项目、组织和登录态');
  const host = new URL(baseURL || '').hostname;
  expect(['localhost', '127.0.0.1']).toContain(host);
  const query = new URLSearchParams({ pId: String(project), orgId: String(org) });
  const plans = page.waitForResponse((r) => new URL(r.url()).pathname.endsWith('/ai/quality/plans'));
  const runs = page.waitForResponse((r) => new URL(r.url()).pathname.endsWith('/execution-runs'));
  await page.goto(`/#/quality/overview?${query.toString()}`);
  await expect(page.getByRole('heading', { name: '质量工作台' })).toBeVisible();
  await Promise.all(
    [plans, runs].map(async (pending) => {
      const response = await pending;
      expect(response.status()).toBe(200);
      expect((await response.json()).code).toBe(100200);
      expect(new URL(response.url()).searchParams.get('projectId')).toBe(project);
    })
  );
  const context = page.getByRole('navigation', { name: '测试上下文' });
  const entries = {
    业务知识: '/test-assets/business',
    用例资产: '/test-assets/cases/project',
    测试数据: '/test-assets/datasets',
    执行任务: '/execution/tasks',
    运行结果: '/execution/runs',
  };
  await Promise.all(
    Object.entries(entries).map(async ([name, path]) => {
      const link = context.getByRole('link', { name, exact: true });
      await expect(link).toBeVisible();
      const href = (await link.getAttribute('href')) || '';
      expect(href.split('?')[0].endsWith(path)).toBe(true);
      const scope = new URLSearchParams(href.split('?')[1]);
      expect(scope.get('pId')).toBe(project);
      expect(scope.get('orgId')).toBe(org);
    })
  );
  await expect(context.getByText('白盒测试')).toBeHidden();
  await context.getByText('辅助工具').click();
  await expect(context.getByRole('link', { name: '白盒测试' })).toBeVisible();
  await expect(context.getByRole('link', { name: '小程序协助' })).toBeVisible();
  await page.getByText('执行证据分析', { exact: true }).first().click();
  await expect(page.getByRole('heading', { name: '执行证据分析' })).toBeVisible();
  await page.locator('.evidence input:not([type="file"]):not([type="radio"])').first().fill('id');
  const files = page.locator('.evidence input[type="file"]');
  await files
    .nth(0)
    .setInputFiles({ name: 'reference.csv', mimeType: 'text/csv', buffer: Buffer.from('id\n001\n1\n') });
  await files.nth(1).setInputFiles({ name: 'actual.csv', mimeType: 'text/csv', buffer: Buffer.from('id\n1\n') });
  const result = page.waitForResponse((r) => new URL(r.url()).pathname.endsWith('/ai/quality/evidence'));
  await page.getByRole('button', { name: '分析文件' }).click();
  expect((await (await result).json()).data.missingSample).toEqual(['001']);
  await expect(page.locator('.evidence article')).toContainText('遗漏 1 个 001');
});

[true, false].forEach((lost) => {
  test(
    lost ? '登记已落库但回包中断，按请求号核实失败结果' : '隔离计划从网页确认 CSV 正式执行，重复回读保持同一回执',
    async ({ page, baseURL }) => {
      const projectId = process.env.MS_QUALITY_PROJECT;
      const org = process.env.MS_QUALITY_ORG;
      const planId = process.env.MS_QUALITY_WRITE_PLAN;
      const caseId = process.env.MS_QUALITY_WRITE_CASE;
      test.skip(
        !projectId || !org || !planId || !caseId || !process.env.PW_STORAGE_STATE,
        '只在指定的可写测试计划中执行'
      );
      expect(['localhost', '127.0.0.1']).toContain(new URL(baseURL || '').hostname);
      const query = new URLSearchParams({ pId: String(projectId), orgId: String(org) });
      let submitted = 0;
      page.on('request', (request) => {
        if (request.url().endsWith('/ai/quality/evidence/commit')) submitted++;
      });
      await page.goto(`/#/quality/evidence?${query.toString()}`);
      await page.getByPlaceholder('输入两个文件共用的列名').fill('id');
      const files = page.locator('.evidence input[type=file]');
      await files
        .nth(0)
        .setInputFiles({ name: 'reference.csv', mimeType: 'text/csv', buffer: Buffer.from('id\n001\n1\n') });
      await files.nth(1).setInputFiles({
        name: 'actual.csv',
        mimeType: 'text/csv',
        buffer: Buffer.from(lost ? 'id\n1\n' : 'id\n1\n001\n'),
      });
      await page.getByRole('button', { name: '分析文件' }).click();
      await expect(page.locator('.evidence article')).toContainText(lost ? '遗漏 1 个 001' : '编号集合一致');
      await page.getByRole('button', { name: '登记到测试计划' }).click();
      const region = page.locator('.registration');
      const dropdown = page.locator('.arco-select-dropdown:visible .arco-select-option');
      await expect(region.locator('.arco-spin-loading')).toHaveCount(0);
      await region.locator('.arco-select').first().click();
      await dropdown.filter({ hasText: String(planId) }).click();
      await expect(region.locator('.arco-spin-loading')).toHaveCount(0);
      await region.locator('.arco-select').nth(1).click();
      await dropdown.filter({ hasText: String(caseId) }).click();
      await region.getByText('编号一致且无重复', { exact: true }).click();
      const button = region.getByRole('button', { name: '确认登记' });
      await expect(button).toBeDisabled();
      expect(submitted).toBe(0);
      await region.getByText(/已核对用例预期/).click();
      if (lost) {
        await page.route(
          '**/ai/quality/evidence/commit',
          async (route) => {
            const saved = await route.fetch({ maxRetries: 0 });
            expect(saved.status()).toBe(200);
            expect((await saved.json()).data).toMatchObject({ caseId, planId, result: 'ERROR', missing: 1 });
            await route.abort('connectionreset');
          },
          { times: 1 }
        );
        await button.click();
        const verify = region.getByRole('button', { name: '核实本次结果' });
        await expect(verify).toBeEnabled();
        await verify.click();
        const status = region.locator('[role=status]');
        await expect(status).toContainText('登记成功');
        await expect(status).toContainText('失败');
        await region.getByRole('link', { name: '查看计划统计' }).click();
        const row = page.locator('.summary tbody tr').filter({ hasText: '功能用例' });
        await expect(row.locator('td').last()).toHaveText('50.0%');
        expect(submitted).toBe(1);
        return;
      }
      const posted = page.waitForResponse((r) => r.url().endsWith('/ai/quality/evidence/commit'));
      await button.click();
      const response = await posted;
      expect(response.status()).toBe(200);
      const { data } = await response.json();
      expect(data).toMatchObject({
        caseId,
        planId,
        result: 'SUCCESS',
        expectation: 'EQUAL',
        missing: 0,
        extra: 0,
        duplicateRows: 0,
      });
      await expect(region).toContainText('登记成功');
      await region.getByRole('link', { name: '查看计划统计' }).click();
      const row = page.locator('.summary tbody tr').filter({ hasText: '功能用例' });
      await expect(row.locator('td').last()).toHaveText('100.0%');
      await page.goBack();
      await page.reload();
      await region.getByRole('button', { name: '我的登记记录' }).click();
      const latest = region.locator('.receipts details').first();
      await latest.locator('summary').click();
      await expect(latest).toContainText(data.requestId);
      await expect(latest).toContainText('通过');
      await page.getByRole('button', { name: '按请求号查回执' }).click();
      await page.getByPlaceholder('本人的登记请求号').fill(data.requestId);
      await page.getByRole('button', { name: '查询回执' }).click();
      await expect(region).toContainText('查询结果');
      await expect(region).toContainText(String(caseId));
      expect(submitted).toBe(1);
    }
  );
});

test('业务实例占用可以按计划核对数据需求，查看不产生预约', async ({ page, baseURL }) => {
  const projectId = process.env.MS_QUALITY_PROJECT;
  const planId = process.env.MS_QUALITY_READ_PLAN;
  const org = process.env.MS_QUALITY_ORG;
  test.skip(!projectId || !planId || !org || !process.env.PW_STORAGE_STATE, '需要可读计划和组织资产权限');
  expect(['localhost', '127.0.0.1']).toContain(new URL(baseURL || '').hostname);
  const query = new URLSearchParams({ pId: String(projectId), orgId: String(org) });
  let writes = 0;
  page.on('request', (r) => {
    if (r.url().includes('/ai/reservations') && r.method() === 'POST') writes++;
  });
  const loaded = page.waitForResponse((r) => new URL(r.url()).pathname.endsWith('/ai/quality/plans'));
  await page.goto(`/#/quality/reservations?${query.toString()}`);
  expect((await loaded).status()).toBe(200);
  await page.locator('.plans.arco-select').click();
  const details = page.waitForResponse((r) => new URL(r.url()).pathname.endsWith('/ai/quality/plans/requirements'));
  await page
    .locator('.arco-select-dropdown:visible .arco-select-option')
    .filter({ hasText: String(planId) })
    .click();
  const response = await details;
  expect(response.status()).toBe(200);
  const { data } = await response.json();
  expect(data.items.length).toBeGreaterThan(0);
  await expect(page.getByText(data.items[0].caseId, { exact: false }).first()).toBeVisible();
  expect(writes).toBe(0);
});
