import { expect, test } from '@playwright/test';
// Component isolation with explicit transport fixtures; not deployed-system acceptance.
test.beforeEach(async ({ page }) => {
  await page.route('**/ai/execution-flow/**', async (route) => {
    const url = route.request().url();
    let body: Record<string, unknown>;
    if (url.endsWith('/policy')) body = { mode: 'OBSERVE', revision: 1 };
    else if (url.includes('/advice')) body = { items: [], hasMore: false, nextCursor: 0 };
    else
      body = {
        available: true,
        telemetryCoverage: 'BOUNDARY_ONLY',
        completed: 2,
        pending: 1,
        ready: 0,
        running: 0,
        suspended: 1,
        excluded: 0,
        remainingKeys: ['remaining'],
        unknownOperations: [],
        accuracy: 'UNKNOWN',
        unnecessaryInterventions: 'UNKNOWN',
      };
    await route.fulfill({ json: body });
  });
});
test('quiet accessible summary does not open dialog or shift focus', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByText('仅阶段上报，无法评估逐动作重复')).toBeVisible();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.getByRole('button', { name: '刷新执行摘要' }).focus();
  await page.getByRole('button', { name: '刷新执行摘要' }).press('Enter');
  await expect(page.getByRole('button', { name: '刷新执行摘要' })).toBeFocused();
  await expect(page.getByRole('group', { name: '项目自动建议模式' })).toBeVisible();
  await expect(page.getByRole('radio', { name: '仅观察（默认）' })).toBeChecked();
});
test('permission hides policy mutation and read-only empty advice stays usable', async ({ page }) => {
  await page.goto('/?readonly=1');
  await expect(page.getByText('当前建议模式：仅观察（默认）')).toBeVisible();
  await expect(page.getByRole('button', { name: '保存建议模式' })).toHaveCount(0);
  await page.getByText('执行建议历史（0）').click();
  await expect(page.getByText('暂无自动建议。人工纠正指令仍在原区域处理。')).toBeVisible();
});
test('network failure preserves existing summary and exposes safe retry', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByText('仅阶段上报，无法评估逐动作重复')).toBeVisible();
  await page.route('**/ai/execution-flow/**', (route) => route.abort());
  await page.getByRole('button', { name: '刷新执行摘要' }).click();
  await expect(page.getByRole('alert')).toContainText('执行摘要暂时不可用');
  await expect(page.getByText('仅阶段上报，无法评估逐动作重复')).toBeVisible();
});
test('closed summary ignores late old-session response', async ({ page }) => {
  await page.route('**/ai/execution-flow/s1/metrics', async (route) => {
    await new Promise((r) => {
      setTimeout(r, 400);
    });
    await route.fulfill({ json: { available: true, telemetryCoverage: 'ACTION_SUMMARY', completed: 999 } });
  });
  await page.goto('/');
  await page.getByRole('button', { name: '切换会话' }).click();
  await expect(page.getByText('仅阶段上报，无法评估逐动作重复')).toBeVisible();
  await page.waitForTimeout(500);
  await expect(page.getByText('已接入动作摘要；判断仍以可观察证据为准')).toHaveCount(0);
});

test('changed policy intent uses a new idempotency key after failed attempt', async ({ page }) => {
  const writes: Record<string, unknown>[] = [];
  await page.route('**/ai/execution-flow/policy', async (route) => {
    if (route.request().method() === 'PUT') {
      const body = route.request().postDataJSON();
      writes.push(body);
      await route.fulfill(
        writes.length === 1
          ? { status: 409, json: { code: 'FLOW_VERSION_CONFLICT' } }
          : { json: { mode: body.mode, revision: 2 } }
      );
    } else await route.fulfill({ json: { mode: 'OBSERVE', revision: 1 } });
  });
  await page.goto('/');
  await page.getByRole('radio', { name: '有限建议' }).check();
  await page.getByRole('button', { name: '保存建议模式' }).click();
  await expect(page.getByRole('alert')).toContainText('保存未确认');
  await page.getByRole('radio', { name: '关闭自动观察与建议' }).check();
  await page.getByRole('button', { name: '保存建议模式' }).click();
  await expect(page.getByRole('status')).toContainText('建议模式已保存');
  expect(writes.length).toBe(2);
  expect(writes[0].requestId).not.toBe(writes[1].requestId);
});

test('refresh during policy write does not leave save permanently disabled', async ({ page }) => {
  let release;
  const gate = new Promise((r) => {
    release = r;
  });
  await page.route('**/ai/execution-flow/policy', async (route) => {
    if (route.request().method() === 'PUT') {
      await gate;
      await route.fulfill({ json: { mode: 'ADVISE', revision: 2 } });
    } else await route.fulfill({ json: { mode: 'OBSERVE', revision: 1 } });
  });
  await page.goto('/');
  await page.getByRole('radio', { name: '有限建议' }).check();
  await page.getByRole('button', { name: '保存建议模式' }).click();
  await expect(page.getByRole('button', { name: '正在保存' })).toBeDisabled();
  await page.getByRole('button', { name: '刷新执行摘要' }).click();
  await expect(page.getByRole('button', { name: '刷新执行摘要' })).toHaveAttribute('aria-disabled', 'false');
  release();
  await expect(page.getByRole('button', { name: '保存建议模式' })).toBeEnabled();
  await expect(page.getByRole('radio', { name: '有限建议' })).toBeChecked();
});
