<template>
  <section class="flow-summary" aria-label="执行完整度与流畅度">
    <h3>执行完整度与流畅度</h3>
    <p>自动建议在自然边界处理，不中断业务操作，也不会自动跳过用例。</p>
    <button type="button" :aria-disabled="loading" @click="load(false)">刷新执行摘要</button>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="loading && !metrics">正在读取执行摘要…</p>
    <template v-if="metrics">
      <p v-if="!metrics.available">未接入执行流程协议，不能评估逐动作重复。</p>
      <template v-else>
        <p>{{
          metrics.telemetryCoverage === 'ACTION_SUMMARY'
            ? '已接入动作摘要；判断仍以可观察证据为准'
            : '仅阶段上报，无法评估逐动作重复'
        }}</p>
        <p
          >原始范围 {{ metrics.originalTotal ?? '未知' }} 项；完整执行 {{ metrics.completionNumerator ?? '未知' }} /
          {{ metrics.completionDenominator ?? '未知' }}（用户明确排除单列，受阻保留在分母）。</p
        >
        <p
          >就绪项完整执行 {{ metrics.declaredReadyNumerator ?? '未知' }} /
          {{ metrics.declaredReadyDenominator ?? '未知' }}；失败场景 {{ metrics.failedItems ?? '未知' }}。步骤判定：通过
          {{ metrics.stepVerdictCounts?.PASS ?? '未知' }}，失败 {{ metrics.stepVerdictCounts?.FAIL ?? '未知' }}，不适用
          {{ metrics.stepVerdictCounts?.NOT_APPLICABLE ?? '未知' }}。</p
        >
        <p
          >最近进展：{{
            metrics.lastProgressAt ? new Date(metrics.lastProgressAt).toLocaleString() : '未知或尚无进展摘要'
          }}</p
        >
        <ul v-if="metrics.currentItems?.length" aria-label="已保存进度中的待确认步骤（最多20项）"
          ><li v-for="item in metrics.currentItems" :key="item.itemKey"
            >{{ item.itemKey }} · {{ item.state }} · {{ item.currentStep }}</li
          ></ul
        >
        <dl class="flow-counts">
          <div v-for="entry in counts" :key="entry.label"
            ><dt>{{ entry.label }}</dt
            ><dd>{{ entry.value }}</dd></div
          >
        </dl>
        <p>完整执行包含已检查完毕的失败场景；受阻不计完整。判断准确率与不必要介入情况尚需独立复核。</p>
        <p v-if="metrics.remainingKeys?.length">待继续：{{ metrics.remainingKeys.join('、') }}</p>
        <p v-if="metrics.unknownOperations?.length">待核对操作：{{ metrics.unknownOperations.join('、') }}</p>
      </template>
    </template>
    <form v-if="policy && canManage" aria-label="项目自动建议设置" @submit.prevent="save">
      <fieldset>
        <legend>项目自动建议模式</legend>
        <label v-for="option in modes" :key="option.value">
          <input v-model="selectedMode" type="radio" name="flow-mode" :value="option.value" />{{ option.label }}
        </label>
      </fieldset>
      <p
        >策略 {{ policy.policyVersion || '未知' }} / 修订 {{ policy.revision }}：普通建议最少间隔
        {{ policy.minimumIntervalMs ? policy.minimumIntervalMs / 60000 : '未知' }} 分钟，每小时最多
        {{ policy.hourlyLimit ?? '未知' }} 条；不会改变原始测试范围。</p
      >
      <button type="submit" :disabled="saving">{{ saving ? '正在保存' : '保存建议模式' }}</button>
    </form>
    <p v-else-if="policy">当前建议模式：{{ modeLabel(policy.mode) }}</p>
    <ExecutionAdviceList :items="advice" :has-more="hasMore" :loading="loading" @more="load(true)" />
  </section>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';

  import ExecutionAdviceList from './ExecutionAdviceList.vue';

  import type { FlowAdvice, FlowMetrics, FlowPolicy } from '@/api/modules/execution-flow';
  import { getFlowAdvice, getFlowMetrics, getFlowPolicy, saveFlowPolicy } from '@/api/modules/execution-flow';
  import businessAssetError from '@/utils/businessAssetError';
  import { hasAnyPermission } from '@/utils/permission';

  const props = defineProps<{ projectId: string; sessionId: string; active: boolean }>();
  const metrics = ref<FlowMetrics>();
  const policy = ref<FlowPolicy>();
  const advice = ref<FlowAdvice[]>([]);
  const selectedMode = ref<FlowPolicy['mode']>('OBSERVE');
  const loading = ref(false);
  const saving = ref(false);
  const error = ref('');
  const notice = ref('');
  const hasMore = ref(false);
  let cursor = 0;
  let generation = 0;
  let contextGeneration = 0;
  let policyGeneration = 0;
  let saveAttempt: { project: string; mode: FlowPolicy['mode']; revision: number; requestId: string } | undefined;
  const canManage = computed(() => hasAnyPermission(['AI_EXECUTION:ADMIN']));
  const modes = [
    { value: 'OFF', label: '关闭自动观察与建议' },
    { value: 'OBSERVE', label: '仅观察（默认）' },
    { value: 'ADVISE', label: '有限建议' },
  ];
  const modeLabel = (mode: string) => modes.find((m) => m.value === mode)?.label || mode;
  const counts = computed(() => [
    { label: '完整执行', value: metrics.value?.completed || 0 },
    { label: '待准备/检查', value: metrics.value?.pending || 0 },
    { label: '可执行', value: metrics.value?.ready || 0 },
    { label: '执行中', value: metrics.value?.running || 0 },
    { label: '暂挂待回补', value: metrics.value?.suspended || 0 },
    { label: '用户排除', value: metrics.value?.excluded || 0 },
  ]);
  async function load(more: boolean) {
    if (!props.active || !props.projectId || !props.sessionId || loading.value) return;
    const token = ++generation;
    const policyToken = policyGeneration;
    loading.value = true;
    try {
      const [value, records, setting] = await Promise.all([
        getFlowMetrics(props.projectId, props.sessionId),
        getFlowAdvice(props.projectId, props.sessionId, more ? cursor : 0),
        getFlowPolicy(props.projectId),
      ]);
      if (token !== generation || !props.active) return;
      metrics.value = value;
      advice.value = more ? [...advice.value, ...records.items] : records.items;
      cursor = records.nextCursor;
      hasMore.value = records.hasMore;
      if (policyToken === policyGeneration && !saving.value) {
        policy.value = setting;
        selectedMode.value = setting.mode;
      }
      error.value = '';
    } catch (failure) {
      if (token === generation)
        error.value = businessAssetError(failure, '执行摘要暂时不可用，请检查权限或网络后重试。');
    } finally {
      if (token === generation) loading.value = false;
    }
  }
  async function save() {
    if (!policy.value || saving.value) return;
    const token = contextGeneration;
    ++policyGeneration;
    const project = props.projectId;
    saving.value = true;
    if (
      !saveAttempt ||
      saveAttempt.project !== project ||
      saveAttempt.mode !== selectedMode.value ||
      saveAttempt.revision !== policy.value.revision
    )
      saveAttempt = {
        project,
        mode: selectedMode.value,
        revision: policy.value.revision,
        requestId: crypto.randomUUID(),
      };
    try {
      const result = await saveFlowPolicy(
        project,
        { ...policy.value, mode: selectedMode.value },
        saveAttempt.requestId
      );
      if (token !== contextGeneration || project !== props.projectId) return;
      policy.value = { ...policy.value, ...result };
      selectedMode.value = result.mode;
      saveAttempt = undefined;
      notice.value = '建议模式已保存，正常执行不会被自动中断。';
      error.value = '';
    } catch (failure) {
      if (token === contextGeneration)
        error.value = businessAssetError(failure, '保存未确认，请刷新配置后核对；输入已保留。');
    } finally {
      if (token === contextGeneration) saving.value = false;
    }
  }
  watch(
    () => [props.projectId, props.sessionId, props.active],
    () => {
      ++generation;
      ++contextGeneration;
      metrics.value = undefined;
      advice.value = [];
      policy.value = undefined;
      loading.value = false;
      saving.value = false;
      saveAttempt = undefined;
      cursor = 0;
      error.value = '';
      notice.value = '';
      if (props.active) load(false);
    },
    { immediate: true }
  );
  onBeforeUnmount(() => {
    ++generation;
    ++contextGeneration;
  });
</script>

<style scoped>
  .flow-summary {
    margin-block: 1rem;
    padding-block: 1rem;
    border-block: 1px solid var(--color-border-2);
    overflow-wrap: anywhere;
  }
  .flow-counts {
    display: flex;
    flex-wrap: wrap;
    gap: 1rem;
    margin-block: 1rem;
  }
  .flow-counts dd {
    margin: 0;
  }
  fieldset {
    display: flex;
    flex-wrap: wrap;
    gap: 1rem;
  }
  button {
    min-block-size: 2.5rem;
    padding-inline: 0.75rem;
    margin-block: 0.5rem;
  }
</style>
