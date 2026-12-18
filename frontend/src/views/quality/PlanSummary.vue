<template>
  <section class="summary">
    <div class="controls">
      <strong>计划质量</strong>
      <a-select
        placeholder="选择测试计划"
        :model-value="selected || undefined"
        :disabled="busy"
        @change="select(String($event))"
      >
        <a-option v-for="plan in plans" :key="plan.id" :value="plan.id">{{ plan.name }} · {{ plan.id }}</a-option>
      </a-select>
      <a-button :disabled="busy || page === 1" @click="load(page - 1)">上一页</a-button>
      <a-button :disabled="busy || plans.length < 30" @click="load(page + 1)">下一页</a-button>
      <a-button :loading="busy" @click="selected ? select(selected) : load(page)">刷新计划</a-button>
      <a-button v-if="canCapture && selected" :disabled="busy" @click="save">保存当前计划统计</a-button>
    </div>
    <a-alert v-if="error" type="error">{{ error }}</a-alert>
    <a-empty v-else-if="!busy && !plans.length" description="本页没有测试计划" />
    <template v-else-if="selected && !busy">
      <a-alert v-if="historyError" type="warning">{{ historyError }}</a-alert>
      <div v-if="canReadHistory && !historyError" class="controls">
        <a-select v-model="index">
          <a-option :value="-1">实时统计</a-option>
          <a-option v-for="(record, i) in history" :key="i" :value="i">
            {{ new Date(record.capturedAt).toLocaleString() }} · 快照 {{ i + 1 }}
          </a-option>
        </a-select>
        <small>仅列出最近 30 份快照，保存时以服务端重新读取的结果为准。</small>
      </div>
      <a-alert :type="risk.level">{{ risk.message }}</a-alert>
      <div class="scroll"
        ><table
          ><thead
            ><tr
              ><th>类型</th><th>总数</th><th>通过</th><th>失败</th><th>受阻</th><th>跳过</th><th>未执行</th><th>其他</th
              ><th>已判定</th><th>计划通过率</th></tr
            ></thead
          >
          <tbody
            ><tr v-for="row in summary" :key="row.name"
              ><td>{{ row.name }}</td
              ><td>{{ row.total }}</td
              ><td>{{ row.pass }}</td
              ><td>{{ row.fail }}</td
              ><td>{{ row.blocked }}</td
              ><td>{{ row.skip }}</td
              ><td>{{ row.pending }}</td
              ><td>{{ row.other }}</td
              ><td>{{ row.decidedRate }}</td
              ><td>{{ row.rate }}</td></tr
            ></tbody
          ></table
        ></div
      >
      <small
        >按有效计划关联的最近结果统计。已判定包括通过和失败，计划通过率分母包含未执行项。其他状态不推断结果。</small
      >
    </template>
  </section>
</template>

<script setup lang="ts">
  import { computed, getCurrentInstance, onBeforeUnmount, ref, watch } from 'vue';

  import MSR from '@/api/http';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';
  import { hasAnyPermission } from '@/utils/permission';

  const app = useAppStore();
  const view = getCurrentInstance()?.proxy;
  const historyError = ref('');
  const plans = ref<{ id: string; name: string }[]>([]);
  const counts = ref<{ kind: string; result: string | null; amount: number }[]>([]);
  const canReadHistory = computed(() => hasAnyPermission(['PROJECT_TEST_PLAN_REPORT:READ']));
  const canCapture = computed(() => canReadHistory.value && hasAnyPermission(['PROJECT_TEST_PLAN:READ+EXECUTE']));
  type Snapshot = { capturedAt: number; counts: typeof counts.value };
  const history = ref<Snapshot[]>([]);
  const index = ref(-1);
  let requestId = '';
  const busy = ref(false);
  const selected = ref('');
  const page = ref(1);
  const error = ref('');
  const url = '/ai/quality/plans';
  let epoch = 0;
  const summary = computed(() =>
    Object.entries({ FUNCTIONAL: '功能用例', API_CASE: '接口用例', API_SCENARIO: '接口场景' }).map(([kind, name]) => {
      const source = index.value < 0 ? counts.value : history.value[index.value]?.counts || [];
      const list = source.filter((item) => item.kind === kind);
      const sum = (...keys: string[]) =>
        list
          .filter((item) => !keys.length || keys.includes(item.result || 'PENDING'))
          .reduce((a, b) => a + Number(b.amount), 0);
      const total = sum();
      const pass = sum('SUCCESS', 'PASS');
      const fail = sum('ERROR', 'FAIL', 'FAILED');
      const blocked = sum('BLOCKED');
      const skip = sum('SKIP', 'SKIPPED');
      const pending = sum('PENDING', 'NOT_EXECUTED');
      const ratio = (n: number) => (total ? `${((n * 100) / total).toFixed(1)}%` : '不适用');
      return {
        name,
        total,
        pass,
        fail,
        blocked,
        skip,
        pending,
        other: total - pass - fail - blocked - skip - pending,
        decidedRate: ratio(pass + fail),
        rate: ratio(pass),
      };
    })
  );
  const risk = computed(() => {
    const rows = summary.value;
    if (rows.some((r) => r.fail)) return { level: 'error', message: '存在失败项，请核实缺陷并复测。' } as const;
    if (!rows.some((r) => r.total)) return { level: 'info', message: '计划暂无有效用例或场景。' } as const;
    if (rows.some((r) => r.total !== r.pass))
      return { level: 'warning', message: '仍有未通过或缺少判定的项目，请核实跳过和受阻原因。' } as const;
    return { level: 'success', message: '现有计划项均通过。仍需核对必测范围、性能、白盒与真机证据。' } as const;
  });
  async function fetchData(id: string, n: number, target = '', warning = '') {
    const ticket = ++epoch;
    requestId = '';
    history.value = [];
    historyError.value = '';
    index.value = -1;
    selected.value = id;
    counts.value = [];
    error.value = '';
    const projectId = app.currentProjectId;
    if (!id) plans.value = [];
    busy.value = Boolean(projectId);
    if (!projectId) return;
    try {
      const opts = { handleForbiddenLocally: true, ignoreCancelToken: true };
      if (!id) {
        const result = await MSR.get<typeof plans.value>({ url, params: { projectId, page: n } }, opts);
        if (ticket !== epoch) return;
        plans.value = result;
        page.value = n;
        if (!target) {
          error.value = warning;
          return;
        }
        if (result.filter((plan) => plan.id === target).length !== 1) {
          error.value = '本页无法唯一定位登记的计划，列表可能已变化，请重新选择计划。';
          return;
        }
        selected.value = target;
      }
      const planId = selected.value;
      const result = await MSR.get<typeof counts.value>({ url: `${url}/summary`, params: { projectId, planId } }, opts);
      if (ticket !== epoch) return;
      counts.value = result;
      if (canReadHistory.value) {
        try {
          const snapshots = await MSR.get<Snapshot[]>({ url: `${url}/snapshots`, params: { projectId, planId } }, opts);
          if (ticket === epoch) history.value = snapshots;
        } catch (e) {
          if (ticket === epoch) historyError.value = businessAssetError(e, '历史快照读取失败，当前展示实时统计。');
        }
      }
    } catch (e) {
      if (ticket === epoch) error.value = businessAssetError(e, '计划读取失败，请检查网络和权限。');
    } finally {
      if (ticket === epoch) busy.value = false;
    }
  }
  async function save() {
    if (!canCapture.value || busy.value || !selected.value) return;
    const ticket = ++epoch;
    busy.value = true;
    error.value = '';
    try {
      if (!requestId) requestId = Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-');
      const data = { projectId: app.currentProjectId, planId: selected.value, requestId };
      const snapshot = await MSR.post<Snapshot>({ url: `${url}/snapshots`, data });
      if (ticket !== epoch) return;
      requestId = '';
      await fetchData(data.planId, page.value);
      if (epoch === ticket + 1) index.value = history.value.findIndex((s) => s.capturedAt === snapshot.capturedAt);
    } catch (e) {
      if (ticket === epoch) error.value = businessAssetError(e, '保存结果待核实，请重试或刷新快照。');
    } finally {
      if (ticket === epoch) busy.value = false;
    }
  }
  function select(id: string) {
    return fetchData(id, page.value);
  }
  function load(n: number) {
    return fetchData('', n);
  }
  watch(
    [
      () => app.currentProjectId,
      () => app.currentOrgId,
      () => view?.$route?.path,
      () => view?.$route?.query.pId,
      () => view?.$route?.query.orgId,
      () => view?.$route?.query.qualityPlanId,
      () => view?.$route?.query.qualityPlanPage,
    ],
    () => {
      page.value = 1;
      const route = view?.$route;
      if (route && route.path.replace(/\/$/, '') !== '/quality/overview') {
        epoch++;
        busy.value = false;
        return;
      }
      const { pId, orgId, qualityPlanId, qualityPlanPage } = route?.query || {};
      if (qualityPlanId === undefined && qualityPlanPage === undefined) {
        load(1);
        return;
      }
      if (
        !app.currentProjectId ||
        !app.currentOrgId ||
        pId !== app.currentProjectId ||
        orgId !== app.currentOrgId ||
        typeof qualityPlanId !== 'string' ||
        !/^[A-Za-z0-9_-]{1,64}$/.test(qualityPlanId) ||
        typeof qualityPlanPage !== 'string' ||
        !/^[1-9]\d{0,5}$/.test(qualityPlanPage) ||
        Number(qualityPlanPage) > 100000
      ) {
        fetchData('', 1, '', '计划链接与当前项目、组织或页码不匹配，请重新选择计划。');
        return;
      }
      fetchData('', Number(qualityPlanPage), qualityPlanId);
    },
    { immediate: true }
  );
  onBeforeUnmount(() => {
    epoch++;
  });
</script>

<style scoped>
  .summary {
    margin-bottom: 20px;
    padding: 18px;
    border-radius: 12px;
    background: var(--color-bg-2);
  }
  .controls {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    align-items: center;
  }
  .controls :deep(.arco-select) {
    max-width: 360px;
  }
  .scroll {
    overflow: auto;
  }
  table {
    width: 100%;
    text-align: left;
    white-space: nowrap;
  }
  td,
  th {
    padding: 10px;
  }
</style>
