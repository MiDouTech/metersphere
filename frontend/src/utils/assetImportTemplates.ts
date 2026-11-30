import type { BusinessSubmission } from '@/api/modules/business-assets';

export const dataExampleRows = [
  ['大标', '中标', '小标', '智能营销码流水号', '智能营销码二维码'],
  ['2111872', '0103201', '09123273', '00300001', 'https://example.invalid/codes/00300001'],
  ['2111872', '0103201', '09123274', '00300002', 'https://example.invalid/codes/00300002'],
];
const csvCell = (value: string) => `"${value.replaceAll('"', '""')}"`;
export const dataCsvExample = `${dataExampleRows.map((row) => row.map(csvCell).join(',')).join('\r\n')}\r\n`;
export const dataJsonExample = dataExampleRows
  .slice(1)
  .map((row) => Object.fromEntries(dataExampleRows[0].map((name, index) => [name, row[index]])));
export const businessMarkdownExample = `# 订单退款审批（示例）

## 适用范围
演示订单系统 / 退款模块 / 退款申请与审批页面。

## 业务流程
1. 申请人提交退款单，填写原因与金额。
2. 审批人核对订单和退款金额。
3. 审批通过后进入退款处理；驳回则保留原因。

## 规则与待确认事项
本文件是格式案例，不是真实业务规则。退款上限、角色与审批条件需要业务人员确认。
编号应作为文本保存，例如 00300001；敏感凭据不得放入普通业务文档。
`;
export const businessJsonExample: BusinessSubmission = {
  projectId: '',
  schemaVersion: '1.0',
  operation: 'CREATE',
  baseVersion: 0,
  idempotencyKey: 'replace-with-a-unique-request-id',
  scope: { systemKey: '演示订单系统', moduleKey: '退款模块', pageKeys: ['退款申请', '退款审批'], flowKey: '退款审批' },
  title: '订单退款审批（示例）',
  document: { format: 'markdown', content: businessMarkdownExample },
  branches: [
    { branchKey: 'approved', title: '审批通过', understandingStatus: 'UNCONFIRMED', evidenceRefs: [] },
    { branchKey: 'rejected', title: '审批驳回', understandingStatus: 'UNCONFIRMED', evidenceRefs: [] },
  ],
  changeSummary: '导入业务理解案例，实际规则待确认',
};
export const configurationJsonExample = [
  {
    name: '演示订单系统-测试环境',
    systemKey: '演示订单系统',
    environmentKey: 'test',
    kind: 'PLAIN',
    value: 'baseUrl=https://example.invalid\nrequestTimeoutMs=3000',
    expectedVersion: 0,
  },
];

export const importTemplates = {
  dataCsv: { fileName: '测试数据-含表头案例.csv', type: 'text/csv;charset=utf-8', content: `\uFEFF${dataCsvExample}` },
  dataTxt: { fileName: '测试数据-含表头案例.txt', type: 'text/plain;charset=utf-8', content: dataCsvExample },
  dataJson: {
    fileName: '测试数据-命名字段案例.json',
    type: 'application/json',
    content: JSON.stringify(dataJsonExample, null, 2),
  },
  businessMd: {
    fileName: '业务资产-业务理解案例.md',
    type: 'text/markdown;charset=utf-8',
    content: businessMarkdownExample,
  },
  businessJson: {
    fileName: '业务资产-协议案例.json',
    type: 'application/json',
    content: JSON.stringify(businessJsonExample, null, 2),
  },
  configurationJson: {
    fileName: '公共配置-批量导入案例.json',
    type: 'application/json',
    content: JSON.stringify(configurationJsonExample, null, 2),
  },
};

export function downloadImportTemplate(key: keyof typeof importTemplates) {
  const template = importTemplates[key];
  const url = URL.createObjectURL(new Blob([template.content], { type: template.type }));
  const link = document.createElement('a');
  link.href = url;
  link.download = template.fileName;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function readBusinessImport(
  fileName: string,
  text: string
): { ok: true; value: BusinessSubmission } | { ok: false; message: string } {
  const content = text.replace(/^\uFEFF/, '');
  if (!content.trim()) return { ok: false, message: '文件内容为空，请下载案例并填写业务内容。' };
  if (/\.md$/i.test(fileName)) {
    return {
      ok: true,
      value: {
        ...structuredClone(businessJsonExample),
        title: fileName.replace(/\.md$/i, ''),
        document: { format: 'markdown', content },
        branches: [],
        changeSummary: '上传业务理解文档',
      },
    };
  }
  if (!/\.json$/i.test(fileName))
    return { ok: false, message: '业务资产支持 .md 或 .json；测试数据文件请在“测试数据”页面上传。' };
  try {
    const value = JSON.parse(content) as BusinessSubmission;
    if (
      !value ||
      value.schemaVersion !== '1.0' ||
      typeof value.title !== 'string' ||
      !value.title.trim() ||
      !value.scope ||
      !['systemKey', 'moduleKey', 'flowKey'].every(
        (key) => typeof value.scope[key as keyof typeof value.scope] === 'string'
      ) ||
      !Array.isArray(value.scope.pageKeys) ||
      !value.scope.pageKeys.every((key) => typeof key === 'string') ||
      !['CREATE', 'UPDATE'].includes(value.operation) ||
      !Number.isInteger(value.baseVersion) ||
      value.baseVersion < 0 ||
      typeof value.changeSummary !== 'string' ||
      !value.changeSummary.trim() ||
      value.document?.format !== 'markdown' ||
      typeof value.document.content !== 'string' ||
      !value.document.content.trim() ||
      !Array.isArray(value.branches) ||
      !value.branches.every(
        (branch) =>
          branch &&
          typeof branch.branchKey === 'string' &&
          typeof branch.title === 'string' &&
          ['OBSERVED', 'INFERRED', 'UNCONFIRMED'].includes(branch.understandingStatus) &&
          Array.isArray(branch.evidenceRefs) &&
          branch.evidenceRefs.every((id) => typeof id === 'string')
      )
    )
      return {
        ok: false,
        message:
          'JSON 不符合业务资产协议：请使用模板中的 schemaVersion、title、scope、document 和 branches 结构。普通数据数组请上传到“测试数据”。',
      };
    return { ok: true, value };
  } catch {
    return { ok: false, message: 'JSON 语法无效，请检查引号、逗号和括号，或下载协议案例后填写。' };
  }
}
