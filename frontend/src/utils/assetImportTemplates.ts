import type { BusinessSubmission } from '@/api/modules/business-assets';
import type { Knowledge } from '@/api/modules/business-knowledge';

export interface KnowledgeImport {
  schemaVersion: '2.0';
  knowledge: Knowledge;
  baseVersion: number;
  assetId?: string;
  title?: string;
  changeSummary?: string;
  supportRecordIds?: string[];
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
export const businessSchema2Example = {
  source: { taskId: 'replace-real-task-id', executorId: 'replace-real-executor-id' },
  schemaVersion: '2.0',
  sourceProjectId: 'replace-project-id',
  operation: 'CREATE',
  baseVersion: 0,
  requestId: 'replace-unique-request-id',
  idempotencyKey: 'replace-unique-request-id',
  scope: {
    systemKey: '订单系统',
    moduleKey: '退款',
    pageKeys: ['审批'],
    flowKey: '退款审批',
  },
  title: '退款审批知识格式示例（待业务确认）',
  knowledge: {
    classification: {
      platform: '订单系统',
      module: '退款',
      page: '审批',
      function: '退款审批',
    },
    branches: [
      {
        branchKey: 'approve',
        purpose: '审批退款',
        businessExplanation: '核对退款申请并按规则审批',
        preconditions: ['具备审批权限'],
        parameters: [],
        steps: [
          {
            stepKey: 'review',
            actionTemplate: '核对申请后按业务规则审批',
            inputBindings: [],
            expectedCheckpoint: '审批状态与决策一致',
          },
        ],
        expectedOutcome: '审批结论可回查',
        rules: ['示例规则需业务确认'],
        applicability: '退款审批功能',
      },
    ],
  },
  changeSummary: '格式示例，业务规则待确认',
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
    fileName: '业务知识-schema2案例.json',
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
    if (parsed?.schemaVersion === '2.0') {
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
          schemaVersion: '2.0',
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
