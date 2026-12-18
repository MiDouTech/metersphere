<template>
  <section>
    <h3>按计划查找用例数据需求</h3>
    <p
      >同一用例在多个集合中出现只列一次。只有当前用例修订和可复用数据版本都匹配时才能切换。切换后请手工选取记录，不会自动预约。</p
    >
    <a-alert v-if="error" type="error">{{ error }}</a-alert>
    <div class="toolbar">
      <a-select
        v-model="selected"
        class="plans"
        placeholder="选择测试计划"
        :disabled="busy || disabled"
        @change="requirements(1)"
      >
        <a-option v-for="plan in plans" :key="plan.id" :value="plan.id">{{ plan.name }} · {{ plan.id }}</a-option>
      </a-select>
      <a-button :disabled="busy || disabled || planPage === 1" @click="loadPlans(planPage - 1)">上页计划</a-button>
      <span>第 {{ planPage }} 页</span>
      <a-button :disabled="busy || disabled || plans.length !== 30" @click="loadPlans(planPage + 1)">下页计划</a-button>
      <a-button :disabled="busy || disabled" @click="selected ? requirements(1) : loadPlans(planPage)">刷新</a-button>
    </div>
    <a-spin :loading="busy" class="list">
      <a-empty v-if="!busy && !error && !plans.length" description="本页暂无计划" />
      <a-empty v-else-if="!busy && !error && selected && !rows.length" description="暂无可见的计划功能用例" />
      <article v-for="item in rows" :key="item.caseId + ':' + item.assetId">
        <div>
          <strong>{{ item.caseName }} · {{ item.caseId }}</strong>
          <p>用例修订 {{ item.revision }} · 声明修订 {{ item.declaredRevision ?? '—' }}</p>
          <div v-if="item.assetId">{{ item.assetName }} · {{ item.assetId }} · 需求量 {{ item.quantity }}</div>
          <small v-if="item.assetId"
            >绑定版本 {{ item.versionId || '缺失' }} · 当前版本 {{ item.currentVersionId || '缺失' }}</small
          >
        </div>
        <div class="toolbar">
          <a-tag :color="item.status === 'REUSABLE' ? 'green' : 'orange'">{{
            labels[item.status] || '无法确认'
          }}</a-tag>
          <a-button
            v-if="writable && item.status === 'REUSABLE'"
            :disabled="busy || disabled"
            @click="requirements(page, item)"
            >按此需求选数</a-button
          >
        </div>
      </article>
    </a-spin>
    <div v-if="selected && (page > 1 || hasMore)" class="toolbar">
      <a-button :disabled="busy || disabled || page === 1" @click="requirements(page - 1)">上页需求</a-button>
      <span>第 {{ page }} 页</span>
      <a-button :disabled="busy || disabled || !hasMore" @click="requirements(page + 1)">下页需求</a-button>
    </div>
  </section>
</template>

<script setup lang="ts">
  import { onUnmounted, ref, watch } from 'vue';

  import MSR from '@/api/http/index';
  import businessAssetError from '@/utils/businessAssetError';

  export interface PlanChoice {
    projectId: string;
    planId: string;
    planName: string;
    caseId: string;
    caseName: string;
    caseRevision: number;
    quantity: number;
    assetId: string;
    versionId: string;
  }

  interface Requirement {
    caseId: string;
    caseName: string;
    revision: number;
    declaredRevision?: number;
    assetId: string;
    assetName: string;
    versionId: string;
    currentVersionId: string;
    status: string;
    quantity: number;
  }
  const props = defineProps<{ projectId: string; disabled: boolean; writable: boolean }>();
  const emit = defineEmits<{
    (event: 'choose', choice: PlanChoice): void;
    (event: 'reset'): void;
  }>();
  const labels: Record<string, string> = {
    UNDECLARED: '未声明',
    STALE_CASE: '用例修订已变化',
    UNAVAILABLE: '数据不可用',
    STALE_VERSION: '数据版本已变化',
    EXPIRED: '数据已过期',
    UNSUPPORTED: '非 JSON 业务记录',
    PENDING_CONFIRMATION: '复用资格待确认',
    REUSABLE: '版本匹配 · 待核实实例',
  };
  const api = '/ai/quality/plans';
  const selected = ref('');
  const plans = ref<{ id: string; name: string }[]>([]);
  const rows = ref<Requirement[]>([]);
  const planPage = ref(1);
  const page = ref(1);
  const hasMore = ref(false);
  const busy = ref(false);
  const error = ref('');
  let generation = 0;
  async function run(action: (token: number) => Promise<void>) {
    const token = ++generation;
    busy.value = true;
    error.value = '';
    rows.value = [];
    hasMore.value = false;
    try {
      if (props.projectId) await action(token);
    } catch (e) {
      if (token === generation) error.value = businessAssetError(e, '需求查询失败，请检查项目权限和网络后重试。');
    } finally {
      if (token === generation) busy.value = false;
    }
  }
  function loadPlans(n: number) {
    if (selected.value) emit('reset');
    plans.value = [];
    selected.value = '';
    planPage.value = n;
    run(async (token) => {
      const data = await MSR.get<{ id: string; name: string }[]>({
        url: api,
        params: { projectId: props.projectId, page: n },
      });
      if (token === generation) plans.value = data;
    });
  }
  function requirements(n: number, choice?: Requirement) {
    emit('reset');
    const planId = selected.value;
    const { projectId } = props;
    const matchingPlans = plans.value.filter((entry) => entry.id === planId);
    const plan = matchingPlans.length === 1 ? matchingPlans[0] : undefined;
    page.value = n;
    run(async (token) => {
      const result = await MSR.get<{ items: Requirement[]; hasMore: boolean }>({
        url: `${api}/requirements`,
        params: { projectId, planId, page: n },
      });
      if (token !== generation || planId !== selected.value || projectId !== props.projectId) return;
      rows.value = result.items;
      hasMore.value = result.hasMore;
      if (!choice) return;
      const matches = rows.value.filter((item) => item.caseId === choice.caseId && item.assetId === choice.assetId);
      const item = matches[0];
      if (
        !plan ||
        matches.length !== 1 ||
        !item ||
        !item.caseId ||
        !item.assetId ||
        !item.versionId ||
        item.versionId !== choice.versionId ||
        item.currentVersionId !== item.versionId ||
        item.revision !== choice.revision ||
        item.declaredRevision !== item.revision ||
        !Number.isSafeInteger(item.revision) ||
        item.revision <= 0 ||
        !Number.isSafeInteger(item.quantity) ||
        item.quantity <= 0 ||
        item.quantity !== choice.quantity ||
        item.status !== 'REUSABLE' ||
        !props.writable ||
        props.disabled
      ) {
        error.value = '需求或权限已变化，请核对刷新后的用例与版本。';
        return;
      }
      emit('choose', {
        projectId,
        planId,
        planName: plan.name,
        caseId: item.caseId,
        caseName: item.caseName,
        caseRevision: item.revision,
        quantity: item.quantity,
        assetId: item.assetId,
        versionId: item.versionId,
      });
    });
  }
  watch(
    () => props.projectId,
    () => loadPlans(1),
    { immediate: true }
  );
  onUnmounted(() => {
    generation += 1;
  });
</script>

<style scoped>
  section {
    margin-top: 16px;
    padding: 20px;
    border-radius: 8px;
    background: var(--color-bg-2);
  }
  .list {
    width: 100%;
  }
  .plans {
    width: min(100%, 460px);
  }
  .toolbar,
  article {
    display: flex;
    gap: 12px;
    align-items: center;
    flex-wrap: wrap;
  }
  .toolbar {
    margin: 12px 0;
  }
  article {
    justify-content: space-between;
    padding: 16px 0;
    border-top: 1px solid var(--color-border-2);
    overflow-wrap: anywhere;
  }
  small {
    color: var(--color-text-3);
  }
</style>
