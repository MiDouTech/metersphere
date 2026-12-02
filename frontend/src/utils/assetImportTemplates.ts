import type { BusinessSubmission } from '@/api/modules/business-assets';
import type { Knowledge } from '@/api/modules/business-knowledge';

export interface KnowledgeImport {
  schemaVersion: '2.0' | '3.0';
  scope?: Record<string, unknown>;
  knowledge: Knowledge;
  baseVersion: number;
  assetId?: string;
  title?: string;
  changeSummary?: string;
}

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
export const businessMarkdownExample = `# Refund approval example

## 流程
Submit and review a refund request.

## 业务范围
Refund applications and approvals.

## 业务目标
Apply approved business rules.

## 前置条件
- Approval permission is required.

## 操作分支
### Approve refund
#### step 1 Review application
Review the order and requested amount.

## 关联流程

## 业务规则
- Example only; business owner approval required.
- Markdown imports remain isolated drafts. Complete the new editor chapters and validate before publishing.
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
export const businessSchema2Example = {
  schemaVersion: '3.0',
  sourceProjectId: 'replace-project-id',
  baseVersion: 0,
  requestId: 'replace-unique-request-id',
  title: 'Refund approval example',
  knowledge: {
    title: 'Refund approval example',
    process: 'Submit and review a refund request.',
    businessScope: 'Refund applications',
    businessGoal: 'Handle requests according to approved rules.',
    preconditions: ['Approval permission is required'],
    operations: [
      {
        operationKey: 'approve',
        title: 'Approve refund',
        steps: [
          { stepKey: 'review', title: 'Review application', content: 'Review the order and amount before approval.' },
        ],
      },
    ],
    relatedProcesses: [],
    businessRules: ['Example only; business owner approval required'],
  },
  changeSummary: 'Document structure example',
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
  businessSchema2: {
    fileName: '业务知识-schema3案例.json',
    type: 'application/json',
    content: JSON.stringify(businessSchema2Example, null, 2),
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

/** Rendering safety only; business validity remains the server contract. */
export function knowledgeShapeError(value: unknown): string {
  const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
  if (!object(value)) return 'knowledge：需要对象';
  if ('operations' in value) {
    // eslint-disable-next-line no-restricted-syntax
    for (const key of ['title', 'process', 'businessScope', 'businessGoal']) {
      if (typeof value[key] !== 'string') return `knowledge.${key}: text required`;
    }
    // eslint-disable-next-line no-restricted-syntax
    for (const key of ['preconditions', 'businessRules']) {
      if (!Array.isArray(value[key]) || !(value[key] as unknown[]).every((v) => typeof v === 'string'))
        return `knowledge.${key}: text array required`;
    }
    if (!Array.isArray(value.operations) || !Array.isArray(value.relatedProcesses))
      return 'operations/relatedProcesses: array required';
    // eslint-disable-next-line no-restricted-syntax
    for (const operation of value.operations) {
      if (
        !object(operation) ||
        typeof operation.operationKey !== 'string' ||
        typeof operation.title !== 'string' ||
        !Array.isArray(operation.steps)
      )
        return 'operations: invalid shape';
      // eslint-disable-next-line no-restricted-syntax
      for (const step of operation.steps) {
        if (!object(step) || !['stepKey', 'title', 'content'].every((key) => typeof step[key] === 'string'))
          return 'steps: invalid shape';
      }
    }
    if (!value.relatedProcesses.every((r) => object(r) && typeof r.assetId === 'string'))
      return 'relatedProcesses: invalid shape';
    return '';
  }
  if (!object(value.classification)) return 'knowledge.classification：需要对象';
  if (!Array.isArray(value.branches)) return 'knowledge.branches：需要数组';
  for (let b = 0; b < value.branches.length; b += 1) {
    const branch = value.branches[b];
    const path = `knowledge.branches[${b}]`;
    if (!object(branch)) return `${path}：需要对象`;
    // eslint-disable-next-line no-restricted-syntax
    for (const key of ['preconditions', 'rules', 'parameters', 'steps'])
      if (!Array.isArray(branch[key])) return `${path}.${key}：需要数组`;
    // eslint-disable-next-line no-restricted-syntax
    for (const key of ['preconditions', 'rules'])
      if (!(branch[key] as unknown[]).every((v) => typeof v === 'string')) return `${path}.${key}：需要文本数组`;
    const parameters = branch.parameters as unknown[];
    for (let i = 0; i < parameters.length; i += 1)
      if (!object(parameters[i])) return `${path}.parameters[${i}]：需要对象`;
    const steps = branch.steps as unknown[];
    for (let i = 0; i < steps.length; i += 1) {
      const step = steps[i];
      if (!object(step)) return `${path}.steps[${i}]：需要对象`;
      if (!Array.isArray(step.inputBindings) || !step.inputBindings.every((v) => typeof v === 'string'))
        return `${path}.steps[${i}].inputBindings：需要文本数组`;
    }
  }
  return '';
}

export function readBusinessImport(
  fileName: string,
  text: string
): { ok: true; value: BusinessSubmission | KnowledgeImport } | { ok: false; message: string } {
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
    const parsed = JSON.parse(content);
    if (['2.0', '3.0'].includes(parsed?.schemaVersion)) {
      const shapeError = knowledgeShapeError(parsed.knowledge);
      if (shapeError) return { ok: false, message: shapeError };
      if (!parsed.knowledge || typeof parsed.knowledge !== 'object' || Array.isArray(parsed.knowledge))
        return { ok: false, message: 'knowledge：需要知识对象' };
      if (
        !Number.isInteger(parsed.baseVersion) ||
        parsed.baseVersion < 0 ||
        (parsed.assetId !== undefined && typeof parsed.assetId !== 'string')
      )
        return { ok: false, message: 'baseVersion/assetId：版本或资产标识无效' };
      return {
        ok: true,
        value: {
          scope: parsed.scope,
          schemaVersion: parsed.schemaVersion,
          knowledge: parsed.knowledge,
          baseVersion: parsed.baseVersion,
          assetId: parsed.assetId,
          title: typeof parsed.title === 'string' ? parsed.title : '',
          changeSummary: typeof parsed.changeSummary === 'string' ? parsed.changeSummary : '导入结构化知识',
        },
      };
    }
    const value = parsed as BusinessSubmission;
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
