<template>
  <main class="whitebox">
    <h2>白盒测试 · 变更覆盖</h2>
    <p
      >按 CI 批次统计。提交、构建和差异由 CI 提供，文件摘要用于匹配，未独立验证 CI
      身份。不能据此推断单条用例的分支覆盖。</p
    >
    <a-alert v-if="error" type="error">{{ error }}</a-alert>
    <a-spin :loading="busy" class="full">
      <section v-if="canWrite">
        <details>
          <summary>手工导入 CI 报告</summary>
          <p>仅手工核对时需要填写两次提交及构建标识。请使用同一批次的清单和覆盖文件。</p>
          <div class="fields">
            <label>预期基准提交<a-input v-model="base" placeholder="完整 Git SHA" /></label>
            <label>预期目标提交<a-input v-model="target" placeholder="完整 Git SHA" /></label>
            <label>预期构建标识<a-input v-model="build" placeholder="与 CI 清单一致" /></label>
            <label
              >CI 清单（JSON）<input
                :key="project + 'json'"
                type="file"
                accept=".json"
                @change="selectFile($event, true)"
            /></label>
            <label
              >JaCoCo XML（缺失时留空）<input
                :key="project + 'xml'"
                type="file"
                accept=".xml"
                @change="selectFile($event, false)"
            /></label>
            <a-button type="primary" :disabled="busy || !project" @click="receive">核对并保存</a-button>
          </div>
          <details>
            <summary>CI 清单格式和排除规则</summary>
            <p
              >请仅填写脱敏信息。changes 逐行列出目标提交中新增或修改的 Java 行，路径从包名开始。exclusions
              将实际排除的文件对应到规则。tests 和 failed 是 CI 测试总数与失败数，可同时省略。未采集时 collected 填
              false，缺失 XML 时可省略 sha256。</p
            >
            <pre>{{ schema }}</pre>
            <p>本仓库根 pom.xml 的 JaCoCo 排除范围（均位于 io/metersphere/ 下）</p>
            <code
              >*/mapper/**、*/domain/**、handler/**、**/dto/**、**/config/**、**/constants/**、**/utils/**、*/excel/**、sdk/**、provider/**、plugin/**、*/job/**、system/notice/**、system/schedule/**、system/security/**、system/controller/handler/**</code
            >
          </details>
        </details>
      </section>
      <p v-else>当前仅可读取报告，导入需申请项目 AI 执行运行权限。</p>
      <section>
        <div class="toolbar">
          <h3>报告历史</h3>
          <a-button :disabled="busy || page === 1" @click="load(page - 1)">上一页</a-button>
          <a-select v-model="selected" class="history" placeholder="选择构建" :disabled="busy" @change="openSelected">
            <a-option v-for="item in history" :key="item.requestId" :value="item.requestId"
              >{{ item.build }} · {{ new Date(item.createdAt).toLocaleString() }} · {{ item.requestId }}</a-option
            >
          </a-select>
          <a-button :disabled="busy || history.length < 20" @click="load(page + 1)">下一页</a-button>
          <a-button :disabled="busy" @click="load(page)">刷新</a-button>
        </div>
        <a-empty v-if="!report && !busy && !error" description="本页暂无报告" />
        <article v-if="report">
          <h3>{{ report.build }} · {{ labels[report.status] }}</h3>
          <details
            ><summary>查看提交与文件标识</summary><p>{{ report.base }} → {{ report.target }}</p>
            <p>请求号 {{ report.requestId }} · XML SHA-256 {{ report.sha256 || '缺失' }}</p></details
          >
          <p>CI 测试 {{ report.tests ?? '未提供' }} · 失败 {{ report.failed ?? '未提供' }}</p>
          <div class="metrics">
            <strong>变更行 {{ rate(report.coveredLines, report.lines) }}</strong>
            <strong>变更分支 {{ rate(report.coveredBranches, report.coveredBranches + report.missedBranches) }}</strong>
            <strong>已定位未覆盖分支 {{ report.missedBranches }}</strong>
          </div>
          <details>
            <summary>排除清单（{{ Object.keys(report.exclusions).length }}）</summary>
            <div v-for="(rule, path) in report.exclusions" :key="path">{{ path }} · {{ rule }}</div>
          </details>
          <a-radio-group v-model="filter" type="button">
            <a-radio value="all">全部变更</a-radio>
            <a-radio value="gap">未覆盖分支</a-radio>
            <a-radio value="unknown">无法映射</a-radio>
            <a-radio value="excluded">已排除</a-radio>
          </a-radio-group>
          <a-table :data="rows" :pagination="{ pageSize: 12 }" row-key="location" :columns="columns" />
        </article>
      </section>
    </a-spin>
  </main>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue';

  import MSR from '@/api/http/index';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';
  import { hasAnyPermission } from '@/utils/permission';

  interface Detail {
    change: { file: string; line: number; condition?: string; data?: string; suggestion?: string };
    state: string;
    coveredBranches: number;
    missedBranches: number;
  }
  interface Summary {
    requestId: string;
    build: string;
    createdAt: number;
  }
  interface Report {
    requestId: string;
    build: string;
    base: string;
    target: string;
    sha256?: string;
    tests?: number;
    failed?: number;
    status: string;
    exclusions: Record<string, string>;
    details: Detail[];
    lines: number;
    coveredLines: number;
    coveredBranches: number;
    missedBranches: number;
  }

  const labels: Record<string, string> = {
    COLLECTION_FAILED: '采集失败或无会话数据',
    MISSING: '缺失覆盖报告',
    UNMAPPED: '无法可靠映射，整体覆盖率未知',
    NOT_APPLICABLE: '无可执行变更',
    MEASURED: '已统计',
    COVERED: '已覆盖',
    MISSED: '未覆盖',
    EXCLUDED: '已排除',
    UNKNOWN: '未知',
    NON_EXECUTABLE: '无可执行指令',
  };
  const schema = JSON.stringify(
    {
      base: '基准提交',
      target: '目标提交',
      build: '构建编号',
      collected: true,
      sha256: 'XML 文件 SHA-256 小写十六进制',
      changes: [{ file: 'app/Order.java', line: 12, condition: '业务条件', data: '可用数据', suggestion: '建议测试' }],
      exclusions: { 'app/dto/Item.java': '**/dto/**' },
    },
    null,
    2
  );
  const columns = [
    { title: '文件与行', dataIndex: 'location' },
    { title: '行状态', dataIndex: 'status' },
    { title: '分支已覆盖 / 未覆盖', dataIndex: 'branches' },
    { title: '业务条件', dataIndex: 'condition' },
    { title: '可用数据', dataIndex: 'data' },
    { title: '建议测试', dataIndex: 'suggestion' },
  ];
  const app = useAppStore();
  const project = computed(() => app.currentProjectId);
  const canWrite = computed(() => hasAnyPermission(['AI_EXECUTION:RUN']));
  const base = ref('');
  const target = ref('');
  const build = ref('');
  const manifestFile = ref<File>();
  const xmlFile = ref<File>();
  const url = '/ai/whitebox';
  const history = ref<Summary[]>([]);
  const selected = ref('');
  const report = ref<Report>();
  const busy = ref(false);
  const error = ref('');
  const filter = ref('all');
  const page = ref(1);
  let generation = 0;
  let requestId = '';
  const rows = computed(() =>
    (report.value?.details || [])
      .filter(
        (d) =>
          filter.value === 'all' ||
          (filter.value === 'gap' && d.missedBranches > 0) ||
          (filter.value === 'unknown' && d.state === 'UNMAPPED') ||
          (filter.value === 'excluded' && d.state === 'EXCLUDED')
      )
      .map((d) => ({
        ...d.change,
        location: `${d.change.file}:${d.change.line}`,
        status: labels[d.state],
        branches: d.coveredBranches + d.missedBranches ? `${d.coveredBranches} / ${d.missedBranches}` : '—',
      }))
  );
  function rate(hit: number, total: number) {
    if (report.value?.status === 'NOT_APPLICABLE') return '不适用';
    if (report.value?.status !== 'MEASURED') return '未知';
    return total ? `${hit}/${total}（${((hit / total) * 100).toFixed(1)}%）` : '不适用';
  }
  function selectFile(e: Event, isManifest: boolean) {
    const file = (e.target as HTMLInputElement).files?.[0];
    if (isManifest) manifestFile.value = file;
    else xmlFile.value = file;
  }
  async function run(action: (id: string, token: number) => Promise<void>) {
    const token = ++generation;
    error.value = '';
    report.value = undefined;
    filter.value = 'all';
    busy.value = true;
    try {
      if (!project.value) error.value = '请先选择项目';
      else await action(project.value, token);
    } catch (e) {
      if (token === generation) error.value = businessAssetError(e, '读取失败，请检查文件、网络和项目权限后重试。');
    } finally {
      if (token === generation) busy.value = false;
    }
  }
  async function detail(projectId: string, token: number) {
    if (!selected.value) return;
    const value = await MSR.get<Report>({ url: `${url}/${encodeURIComponent(selected.value)}`, params: { projectId } });
    if (token === generation) report.value = value;
  }
  function openSelected() {
    run(detail);
  }
  function load(n: number) {
    history.value = [];
    selected.value = '';
    page.value = n;
    run(async (projectId, token) => {
      const list = await MSR.get<Summary[]>({ url, params: { projectId, page: n } });
      if (token !== generation) return;
      history.value = list;
      selected.value = list[0]?.requestId || '';
      await detail(projectId, token);
    });
  }
  function receive() {
    run(async (projectId, token) => {
      if (
        !base.value ||
        !target.value ||
        !build.value ||
        !manifestFile.value ||
        manifestFile.value.size > 2000000 ||
        (xmlFile.value?.size || 0) > 10000000
      ) {
        error.value = '请填写提交和构建，选择 2 MB 以内的清单。XML 上限为 10 MB。';
        return;
      }
      if (!requestId) requestId = Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-');
      const inputs = { projectId, requestId, base: base.value, target: target.value, build: build.value };
      const file = xmlFile.value;
      let manifest;
      try {
        manifest = JSON.parse(await manifestFile.value.text());
      } catch {
        if (token === generation) error.value = 'CI 清单必须是有效的 JSON 文件';
        return;
      }
      const xml = file
        ? new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(await file.arrayBuffer())
        : null;
      if (token !== generation) return;
      const value = await MSR.post<Report>({ url, data: { ...inputs, manifest, xml } });
      if (token !== generation) return;
      report.value = value;
      selected.value = value.requestId;
      page.value = 1;
      history.value = [];
      const list = await MSR.get<Summary[]>({ url, params: { projectId, page: 1 } });
      if (token === generation) history.value = list;
    });
  }
  watch([base, target, build, manifestFile, xmlFile], () => {
    requestId = '';
  });
  watch(
    project,
    () => {
      base.value = '';
      target.value = '';
      build.value = '';
      manifestFile.value = undefined;
      xmlFile.value = undefined;
      load(1);
    },
    { immediate: true }
  );
</script>

<style scoped>
  .whitebox {
    overflow: auto;
    padding: 24px;
    height: 100%;
    color: var(--color-text-1);
    overflow-wrap: anywhere;
  }
  .full {
    width: 100%;
  }
  section {
    margin-top: 16px;
    padding: 20px;
    border-radius: 8px;
    background: var(--color-bg-2);
  }
  summary {
    cursor: pointer;
    font-weight: 500;
  }
  .fields {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
    gap: 16px;
    align-items: end;
  }
  label {
    display: grid;
    gap: 8px;
  }
  .toolbar,
  .metrics {
    display: flex;
    align-items: center;
    gap: 12px;
    flex-wrap: wrap;
  }
  .metrics strong {
    padding: 16px;
    border-radius: 6px;
    background: var(--color-fill-2);
    flex: 1;
  }
  .history {
    width: min(450px, 100%);
  }
  details {
    margin: 16px 0;
  }
  summary {
    cursor: pointer;
    color: rgb(var(--primary-6));
  }
  pre {
    white-space: pre-wrap;
  }
</style>
