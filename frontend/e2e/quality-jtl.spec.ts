import { expect, test } from '@playwright/test';

test('JTL 仅展示已有计时字段并定位慢样本，普通请求不归因到 GC 或 SQL', async ({ page, baseURL }) => {
  const project = process.env.MS_QUALITY_PROJECT;
  const org = process.env.MS_QUALITY_ORG;
  test.skip(!project || !org || !process.env.PW_STORAGE_STATE, '需要隔离项目及登录态');
  test.setTimeout(60000);
  expect(['localhost', '127.0.0.1']).toContain(new URL(baseURL || '').hostname);
  const query = new URLSearchParams({ pId: String(project), orgId: String(org) });
  await page.goto(`/#/quality/evidence?${query}`);
  await page.getByText('JMeter 采样', { exact: true }).click();
  const upload = async (text: string) => {
    await page.locator('.evidence input[type=file]').setInputFiles({
      name: 'samples.jtl',
      mimeType: 'text/csv',
      buffer: Buffer.from(text),
    });
    const report = page.waitForResponse((r) => new URL(r.url()).pathname.endsWith('/ai/quality/evidence'));
    await page.getByRole('button', { name: '分析文件' }).click();
    expect(await (await report).text()).not.toContain('private-label');
  };
  const card = page.locator('.evidence article');
  await upload('timeStamp,elapsed,success,label\n1000,200,true,private-label');
  await expect(card).toContainText('无法确认 GC 停顿或慢查询');
  await upload(
    'timeStamp,elapsed,success,Connect,Latency,gcPauseMs,sqlDurationMs,label\n1000,200,true,5,80,0,40,private-label\n1030,400,false,2,380,20,290,other'
  );
  await expect(card).toContainText('JVM GC 停顿');
  await expect(card).toContainText('SQL 耗时');
  await card.locator('summary').click();
  await expect(card).toContainText('第 2 条 · 400 ms · 失败');
  await expect(card).toContainText('SQL 耗时 290 ms');
  await expect(card).not.toContainText('private-label');
});
