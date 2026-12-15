import { expect, type Page, test } from '@playwright/test';

const datasetDescription = `保留已实际读取的历史数据资产元信息，用于后续分类和记录展示。${'ABC123'.repeat(40)}`;

const project = {
  id: 'project-browser-1',
  num: 1001,
  name: '浏览器验收项目',
  organizationId: 'org-browser-1',
  organizationName: '浏览器验收组织',
  memberCount: 2,
  memberPreview: ['管理员', '成员'],
  enable: true,
  description: '用于浏览器验收',
  createUser: '管理员',
  createTime: 1_700_000_000_000,
  canAddMember: true,
};

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    const currentProjectId = window.location.hash.startsWith('#/test-assets/datasets')
      ? 'project-browser-1'
      : 'no_such_project';
    const adminRole = { id: 'admin', name: '管理员', type: 'SYSTEM', scopeId: 'global', enabled: true };
    localStorage.setItem('sessionId', 'playwright-session');
    localStorage.setItem('csrfToken', 'playwright-csrf');
    localStorage.setItem(
      'user',
      JSON.stringify({
        id: 'playwright-admin',
        name: '浏览器验收管理员',
        role: 'admin',
        lastOrganizationId: 'org-browser-1',
        lastProjectId: currentProjectId,
        userRoles: [adminRole],
        userRolePermissions: [{ userRole: adminRole, userRolePermissions: [] }],
        userRoleRelations: [
          {
            id: 'admin-relation',
            userId: 'playwright-admin',
            roleId: 'admin',
            sourceId: 'system',
            organizationId: 'system',
            userRole: adminRole,
            userRolePermissions: [],
          },
        ],
        loginType: ['LOCAL'],
      })
    );
    localStorage.setItem('app', JSON.stringify({ currentOrgId: 'org-browser-1', currentProjectId }));
  });
  await page.route('**/*', async (route) => {
    const request = route.request();
    const requestPath = new URL(request.url()).pathname;
    if (!/^\/(?:front|api)\//.test(requestPath)) {
      await route.continue();
      return;
    }
    const pathname = requestPath.replace(/^\/(?:front|api)/, '');
    let data: unknown = [];
    if (pathname === '/user/local/config/default-locale') {
      data = 'zh-CN';
    } else if (pathname === '/is-login' && page.url().includes('/test-assets/datasets')) {
      data = {
        ...JSON.parse(await page.evaluate(() => localStorage.getItem('user') || '{}')),
        sessionId: 'playwright-session',
        csrfToken: 'playwright-csrf',
        lastProjectId: project.id,
        lastOrganizationId: project.organizationId,
      };
    } else if (pathname === `/project/context/${project.id}`) {
      data = {
        ...JSON.parse(await page.evaluate(() => localStorage.getItem('user') || '{}')),
        status: 'READY',
        projectId: project.id,
        orgId: project.organizationId,
        moduleIds: [],
        uiPermissions: { project: {}, organization: {}, system: {} },
      };
    } else if (pathname === '/test-data-assets') {
      const row = {
        id: 'dataset-long',
        name: 'execution-data-'.repeat(18),
        description: datasetDescription,
        admissionStatus: 'PENDING_CONFIRMATION',
        categoryId: 'long',
        owner: 'owner'.repeat(40),
        format: 'JSON',
        revision: 12,
      };
      data = { items: [row, { ...row, id: 'empty', name: '空说明', description: '' }], total: 2 };
    } else if (pathname === '/test-data-assets/categories') {
      data = [{ id: 'long', name: '长分类'.repeat(30), assetCount: 2 }];
    } else if (pathname === '/test-data-assets/limits') {
      data = { formats: ['JSON'], maxBytes: 31457280, maxRows: 100000 };
    } else if (pathname === '/test-data-assets/legacy/auto/status') {
      data = { counts: { done: 0, running: 0, pending: 0, failed: 0 } };
    } else if (pathname === `/project/has-permission/${project.id}`) {
      data = true;
    } else if (pathname === `/project/get/${project.id}`) {
      data = project;
    } else if (pathname === '/case-asset/catalog/page' || pathname === '/case-asset/case/page') {
      data = { list: [], total: 0 };
    } else if (pathname === '/project/page') {
      data = { list: [project], total: 1 };
    } else if (pathname === '/functional/case/asset/page') {
      data = { list: [], total: 0 };
    } else if (pathname === '/permission-control/role/list') {
      data = [
        { id: 'admin', name: '管理员', internal: true, type: 'SYSTEM', scopeId: 'global', enabled: true },
        { id: 'permission_member', name: '成员', internal: false, type: 'SYSTEM', scopeId: 'global', enabled: true },
      ];
    } else if (pathname === '/personal/agent-tokens') {
      data = { list: [], total: 0 };
    } else if (pathname === '/personal/agent-package/manifest') {
      data = { available: true, fileName: 'metersphere-agent-skill.zip' };
    } else if (pathname === '/ai/user-agent/features') {
      data = { enabled: true };
    } else if (pathname === '/ai/agent-bridge/install-info') {
      data = { managedDownloadAvailable: false };
    } else if (pathname === '/ai/user-agent/connections' || pathname === '/ai/agent-bridge/devices') {
      data = [];
    } else if (pathname.includes('/license')) {
      data = false;
    }
    await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ code: 0, data }) });
  });
});

async function openAuthenticated(page: Page, path: string) {
  await page.goto(path, { waitUntil: 'domcontentloaded' });
  await expect(page, `访问 ${path} 时被重定向到登录页；请通过 PW_STORAGE_STATE 提供已登录状态`).not.toHaveURL(
    /\/login(?:[/?#]|$)/
  );
}

test.describe.configure({ mode: 'default' });

test('无当前项目时仍可进入项目管理，并展示完整项目列表字段与操作', async ({ page }) => {
  const responsePromise = page.waitForResponse(
    (response) => response.request().method() === 'POST' && new URL(response.url()).pathname.endsWith('/project/page')
  );
  await openAuthenticated(page, '/#/project-management/projects');
  const response = await responsePromise;
  expect(response.ok(), `项目分页接口失败：${response.status()} ${response.url()}`).toBeTruthy();
  await expect(page.getByRole('main').getByText('项目列表', { exact: true })).toBeVisible();
  await expect(
    page.getByRole('row', {
      name: '进入项目 项目 ID 项目名称 成员 状态 描述 创建人 创建时间 操作',
      exact: true,
    })
  ).toBeVisible();
  await expect(
    page
      .getByText('暂无可访问项目', { exact: true })
      .or(page.getByRole('button', { name: '进入项目', exact: true }).first())
  ).toBeVisible();
});

test('用例资产读取独立用例目录，并可切换到系统目录', async ({ page }) => {
  const requestedPaths: string[] = [];
  page.on('request', (request) => requestedPaths.push(new URL(request.url()).pathname));
  await openAuthenticated(page, '/#/test-assets/cases/project');
  await expect.poll(() => requestedPaths.some((path) => path.endsWith('/case-asset/catalog/page'))).toBeTruthy();
  expect(requestedPaths.some((path) => path.endsWith('/project/page'))).toBeFalsy();
  expect(requestedPaths.some((path) => path.endsWith('/project/case-asset/page'))).toBeFalsy();
  await expect(page.getByText('暂无用例项目', { exact: true })).toBeVisible();
  await page.goto('/#/test-assets/cases/system');
  await expect(page.getByRole('heading', { name: '系统目录' })).toBeVisible();
  await expect(page.getByRole('complementary', { name: '业务系统和模块' })).toBeVisible();
});

test('权限控制只暴露角色入口，角色表头完整且管理员不可修改', async ({ page }) => {
  await openAuthenticated(page, '/#/setting/system/permission-control');
  await expect(page.getByText('角色设置', { exact: true })).toBeVisible();
  await expect(page.getByRole('row', { name: '角色名称 权限范围 启用状态 编辑', exact: true })).toBeVisible();
  const adminRow = page.getByRole('row').filter({ hasText: '管理员' }).first();
  await expect(adminRow).toBeVisible();
  await expect(adminRow.getByText('查看', { exact: true })).toBeVisible();
  await expect(page.getByText('用户组', { exact: true })).toHaveCount(0);
});

test('个人接入仅保留一套导航，旧 Agent 地址转到同一 Token 维护页', async ({ page }) => {
  await page.setViewportSize({ width: 1920, height: 1080 });
  await openAuthenticated(page, '/#/agent/access');
  await expect(page).toHaveURL(/\/setting\/personal-access\/access/);
  const personal = page.locator('.ms-personal-page-window');
  await expect(personal.getByText('个人中心', { exact: true })).toBeVisible();
  await expect(personal.getByText('Agent配置', { exact: true })).toHaveCount(1);
  await expect(page.getByText('个人接入', { exact: true })).toHaveCount(0);
  await expect(page.getByText('接入配置', { exact: true })).toHaveCount(0);
  await expect(page.getByText('我的 Agent Token', { exact: true }).first()).toBeVisible();
  await expect(
    page
      .getByRole('button', { name: '创建 Token', exact: true })
      .first()
      .or(page.getByText('当前账号没有个人 Agent 接入读取权限', { exact: true }))
  ).toBeVisible();
});

test('页面内容超出可视区域时提供横向和纵向滚动', async ({ page }) => {
  await page.setViewportSize({ width: 800, height: 600 });
  await openAuthenticated(page, '/#/agent/access');

  const pageContent = page.locator('.page-content').first();
  const layoutScrollContainer = page.locator('.layout-scroll-container').first();
  await expect(pageContent).toBeVisible();
  await expect(layoutScrollContainer).toBeVisible();
  await pageContent.evaluate((element) => {
    const overflowProbe = document.createElement('div');
    overflowProbe.dataset.testid = 'layout-overflow-probe';
    overflowProbe.style.width = '1600px';
    overflowProbe.style.height = '1200px';
    element.appendChild(overflowProbe);
  });

  await expect
    .poll(() =>
      pageContent.evaluate((element) => ({
        canScrollHorizontally: element.scrollWidth > element.clientWidth,
        overflowX: getComputedStyle(element).overflowX,
      }))
    )
    .toEqual({
      canScrollHorizontally: true,
      overflowX: 'auto',
    });

  await expect
    .poll(() =>
      layoutScrollContainer.evaluate((element) => ({
        canScrollVertically: element.scrollHeight > element.clientHeight,
        overflowY: getComputedStyle(element).overflowY,
      }))
    )
    .toEqual({ canScrollVertically: true, overflowY: 'auto' });

  await pageContent.evaluate((element) => element.scrollTo({ left: 300 }));
  await layoutScrollContainer.evaluate((element) => element.scrollTo({ top: 300 }));
  await expect.poll(() => pageContent.evaluate((element) => element.scrollLeft > 0)).toBeTruthy();
  await expect.poll(() => layoutScrollContainer.evaluate((element) => element.scrollTop > 0)).toBeTruthy();
});

test('测试数据长文本不跨列，缩窄说明后仍能查看全文', async ({ page }) => {
  await page.setViewportSize({ width: 1920, height: 1000 });
  await openAuthenticated(page, '/#/test-assets/datasets');
  const table = page.getByRole('region', { name: '测试数据列表' });
  const row = table.locator('tbody tr').filter({ hasText: datasetDescription }).first();
  await expect(row).toBeVisible();
  const description = row.locator('td').filter({ hasText: datasetDescription });
  async function checkWidth(width: number) {
    await page.setViewportSize({ width, height: 900 });
    if (width === 1280) {
      const resize = table.getByRole('separator', { name: '调整说明列宽' });
      await resize.press('Shift+ArrowLeft');
      await expect(resize).toHaveAttribute('aria-valuenow', '140');
      const actions = table.getByRole('separator', { name: '调整操作列宽' });
      await actions.press('Shift+ArrowLeft');
      await actions.press('Shift+ArrowLeft');
      await expect(actions).toHaveAttribute('aria-valuenow', '190');
    }
    await expect(row.getByText('待确认', { exact: true })).toBeVisible();
    await expect(row.getByText('更多操作', { exact: true })).toBeVisible();
    await expect
      .poll(() =>
        row
          .locator('td:not(:first-child)')
          .evaluateAll((cells) =>
            cells
              .filter(
                (cell) => cell.scrollWidth > cell.clientWidth + 1 && getComputedStyle(cell).overflowX === 'visible'
              )
              .map((cell) => (cell as HTMLTableCellElement).cellIndex)
          )
      )
      .toEqual([]);
    await description.hover();
    await expect(page.locator('.arco-tooltip-content').filter({ hasText: datasetDescription })).toBeVisible();
    await page.mouse.move(1, 1);
  }
  await checkWidth(1920);
  await checkWidth(1280);
  const distance = await row.evaluate((element) => {
    let parent = element.parentElement;
    while (parent) {
      if (parent.scrollWidth > parent.clientWidth && ['auto', 'scroll'].includes(getComputedStyle(parent).overflowX)) {
        parent.scrollLeft = parent.scrollWidth;
        return parent.scrollLeft;
      }
      parent = parent.parentElement;
    }
    return 0;
  });
  expect(distance).toBeGreaterThan(0);
  await expect(row.getByText('更多操作', { exact: true })).toBeInViewport();
});
