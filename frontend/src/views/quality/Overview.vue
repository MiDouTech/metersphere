<template>
  <div class="quality">
    <div class="heading">
      <h1>质量工作台</h1>
      <a-button type="primary" :loading="busy" :disabled="!app.currentProjectId" @click="load">刷新记录</a-button>
    </div>
    <nav v-if="app.currentProjectId && (shortcuts.length || tools.length)" aria-label="测试上下文" class="context">
      <h2>测试上下文</h2>
      <router-link v-for="item in shortcuts" :key="item.path" :to="destination(item.path)">{{
        item.label
      }}</router-link>
      <details v-if="tools.length">
        <summary>辅助工具</summary>
        <div class="tools">
          <router-link v-for="item in tools" :key="item.path" :to="destination(item.path)">{{
            item.label
          }}</router-link>
        </div>
      </details>
    </nav>
    <PlanSummary v-if="canViewPlan" />
    <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
    <a-empty v-else-if="!app.currentProjectId" description="请选择项目" />
    <a-spin v-else :loading="busy" class="runs">
      <p class="range">最近 50 次运行，含重试。</p>
      <div class="metrics">
        <button
          v-for="item in metrics"
          :key="item.name"
          type="button"
          :aria-pressed="filter === item.name"
          @click="filter = item.name"
          >{{ item.name }}<b>{{ item.list.length }}</b></button
        >
      </div>
      <div class="heading"
        ><h2>{{ filter }}</h2
        ><p v-if="filter === '连接中断'">连接中断时，请核对最后一次执行结果。</p></div
      >
      <a-empty v-if="!busy && !visible.length" description="本次查询没有匹配的运行记录" />
      <div v-else class="scroll">
        <table>
          <thead
            ><tr
              ><th>名称</th><th>来源</th><th>运行阶段</th><th>来源结果</th><th>核对明细</th><th>开始时间</th
              ><th>核查入口</th></tr
            ></thead
          >
          <tbody>
            <tr v-for="row in visible" :key="row.sourceType + ':' + row.id">
              <td
                ><b>{{ row.title || '未命名运行' }}</b
                ><details
                  ><summary>运行编号</summary><small>{{ row.id }}</small></details
                ></td
              >
              <td>{{ sources[row.sourceType] }}</td>
              <td>{{ label(row.phase) }}<small v-if="row.connection === 'DISCONNECTED'">连接中断</small></td>
              <td>{{ label(row.outcome) }}</td>
              <td>
                <template v-if="row.resultSummary.total">
                  {{ row.summaryUnit === 'CASE' ? '用例' : '检查点' }} {{ row.resultSummary.total }}
                  <small
                    >通过 {{ row.resultSummary.passed }} · 失败 {{ row.resultSummary.failed }} · 未执行
                    {{ row.resultSummary.notExecuted }}</small
                  >
                </template>
                <template v-else>暂无结果</template>
              </td>
              <td>{{ row.createdAt ? new Date(row.createdAt).toLocaleString() : '未记录' }}</td>
              <td>
                <router-link v-if="canInspect" :to="runLink(row)">查看本次运行</router-link>
                <small>{{ reviewHint(row) }}</small>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </a-spin>
  </div>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';
  import { useRouter } from 'vue-router';

  import PlanSummary from './PlanSummary.vue';

  import MSR from '@/api/http';
  import usePermission from '@/hooks/usePermission';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';

  const app = useAppStore();
  const router = useRouter();
  const { accessRouter } = usePermission();
  function allowed(path: string) {
    const route = router.resolve(path);
    return Boolean(route.matched.length) && route.matched.every((record) => accessRouter(record));
  }
  function destination(path: string) {
    return { path, query: { pId: app.currentProjectId, orgId: app.currentOrgId } };
  }
  const shortcuts = computed(() =>
    [
      { label: '业务知识', path: '/test-assets/business' },
      { label: '用例资产', path: '/test-assets/cases/project' },
      { label: '测试数据', path: '/test-assets/datasets' },
      { label: '执行任务', path: '/execution/tasks' },
      { label: '运行结果', path: '/execution/runs' },
    ].filter(({ path }) => allowed(path) && (!path.startsWith('/test-assets/cases/') || allowed('/test-assets/cases')))
  );
  const tools = computed(() =>
    [
      { label: '业务实例占用', path: '/quality/reservations' },
      { label: '白盒测试', path: '/quality/whitebox' },
      { label: '小程序协助', path: '/quality/mini' },
    ].filter(({ path }) => allowed(path))
  );
  const canViewPlan = computed(() => allowed('/test-plan/testPlanIndex'));
  const sources = { TASK: '托管任务', EXTERNAL_SESSION: '外部执行器', SUBMISSION: '用例提交' };
  interface Run {
    id: string;
    title: string;
    sourceType: keyof typeof sources;
    phase: string;
    outcome: string;
    connection: string;
    createdAt: number;
    summaryUnit: string;
    archive?: { state: string };
    executionHealth?: { state: string };
    resultSummary: { total: number; passed: number; failed: number; notExecuted: number };
  }
  const canInspect = computed(() => allowed('/execution/runs'));
  function runLink(row: Run) {
    return {
      path: '/execution/runs',
      query: { pId: app.currentProjectId, orgId: app.currentOrgId, runSource: row.sourceType, runAttempt: row.id },
    };
  }
  function needsReview(row: Run) {
    return (
      ['SUCCESS', 'PASS', 'PASSED'].includes(row.outcome) &&
      (!row.resultSummary.total || row.resultSummary.passed !== row.resultSummary.total)
    );
  }
  function reviewHint(row: Run) {
    if (row.connection === 'DISCONNECTED') return '先核实心跳与操作回执';
    if (row.resultSummary.failed || ['FAIL', 'FAILED', 'ERROR'].includes(row.outcome)) return '核查失败步骤与各次尝试';
    if (row.outcome === 'BLOCKED' || row.phase === 'WAITING') return '核查阻塞原因与检查点';
    if (needsReview(row)) return '明细不足，业务结果待核实';
    if (row.executionHealth?.state === 'REPORTED_ISSUE') return '已上报执行异常';
    if (row.archive?.state === 'FAILED') return '归档失败，核对回执';
    if (row.archive?.state === 'DONE') return '已归档';
    return '查看步骤与归档状态';
  }
  const states: Record<string, string> = {
    PREPARING: '准备中',
    PREPARING_BROWSER: '准备浏览器',
    EXECUTING: '执行中',
    RUNNING: '运行中',
    WAITING: '等待中',
    TERMINAL: '已结束',
    LEGACY: '历史记录',
    UNKNOWN: '未判定',
    SUCCESS: '成功',
    FAILED: '失败',
    CANCELED: '已取消',
    BLOCKED: '受阻',
    PASS: '通过',
    FAIL: '失败',
    NOT_EXECUTED: '未执行',
    ERROR: '失败',
    SKIP: '跳过',
    PENDING: '等待中',
  };
  const label = (s: string) => states[s] || '未判定';
  const filter = ref('全部记录');
  const rows = ref<Run[]>([]);
  const error = ref('');
  const busy = ref(false);
  const metrics = computed(() => [
    { name: '全部记录', list: rows.value },
    { name: '失败记录', list: rows.value.filter((r) => ['FAIL', 'FAILED', 'ERROR'].includes(r.outcome)) },
    { name: '执行受阻', list: rows.value.filter((r) => r.outcome === 'BLOCKED') },
    { name: '连接中断', list: rows.value.filter((r) => r.connection === 'DISCONNECTED') },
    { name: '成功但明细不足', list: rows.value.filter(needsReview) },
    { name: '归档失败', list: rows.value.filter((r) => r.archive?.state === 'FAILED') },
  ]);
  const visible = computed(() => metrics.value.find((item) => item.name === filter.value)?.list ?? []);
  let generation = 0;
  async function load() {
    const ticket = ++generation;
    const projectId = app.currentProjectId;
    error.value = '';
    rows.value = [];
    busy.value = Boolean(projectId);
    if (!projectId) return;
    try {
      const result = await MSR.get<{ items: Run[] }>(
        { url: '/execution-runs', params: { projectId, size: 50 } },
        { handleForbiddenLocally: true, ignoreCancelToken: true }
      );
      if (ticket === generation) rows.value = result.items;
    } catch (e) {
      if (ticket === generation) error.value = businessAssetError(e, '运行记录不可用，请检查网络或项目权限后重试。');
    } finally {
      if (ticket === generation) busy.value = false;
    }
  }
  watch(
    () => [app.currentOrgId, app.currentProjectId],
    () => {
      filter.value = '全部记录';
      load();
    },
    { immediate: true }
  );
  onBeforeUnmount(() => {
    generation++;
  });
</script>

<style scoped>
  .quality {
    padding: 24px;
    color: var(--color-text-1);
  }
  .heading {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 18px;
    gap: 12px;
    flex-wrap: wrap;
  }
  h1,
  h2,
  p {
    margin: 0;
  }
  h1 {
    font-size: 24px;
  }
  h2 {
    font-size: 17px;
  }
  p,
  small {
    display: block;
    margin-top: 6px;
    font-size: 13px;
    color: var(--color-text-3);
  }
  .context,
  .tools,
  .metrics {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
  }
  .context {
    margin-bottom: 16px;
    padding: 14px 18px;
    border-radius: 10px;
    background: var(--color-bg-2);
  }
  .context h2 {
    margin-right: 10px;
  }
  .context a {
    padding: 6px 10px;
    border-radius: 6px;
    color: rgb(var(--primary-6));
  }
  .context a:hover,
  .context a:focus-visible {
    background: var(--color-fill-2);
  }
  .context details {
    margin-left: auto;
  }
  summary {
    font-size: 13px;
    color: var(--color-text-3);
    cursor: pointer;
  }
  .range {
    margin: 0 0 10px;
  }
  .metrics {
    margin-bottom: 16px;
  }
  .metrics button,
  .runs {
    padding: 18px;
    border: 1px solid var(--color-border);
    border-radius: 12px;
    text-align: left;
    text-decoration: none;
    color: inherit;
    background: var(--color-bg-2);
  }
  .metrics button {
    padding: 6px 10px;
    cursor: pointer;
  }
  .metrics b {
    margin-left: 8px;
    font-size: 14px;
  }
  .metrics button[aria-pressed='true'] {
    border-color: rgb(var(--primary-6));
    color: rgb(var(--primary-6));
  }
  .runs {
    width: 100%;
    box-sizing: border-box;
  }
  .scroll {
    overflow: auto;
    max-height: 54vh;
  }
  table {
    width: 100%;
    text-align: left;
    border-collapse: collapse;
    white-space: nowrap;
  }
  td,
  th {
    padding: 13px;
    border-bottom: 1px solid var(--color-border);
  }
  td:first-child {
    max-width: 330px;
    white-space: normal;
    overflow-wrap: anywhere;
  }
  th {
    background: var(--color-fill-1);
  }
</style>
