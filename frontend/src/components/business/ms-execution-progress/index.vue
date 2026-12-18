<template>
  <section aria-labelledby="progress-heading" class="mb-4">
    <h3 id="progress-heading">恢复检查点</h3>
    <a-button :loading="loading" @click="load">刷新进度</a-button>
    <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
    <p v-else-if="!loading && !progress?.revision">尚无可靠恢复记录，请核查当前业务状态。</p>
    <template v-if="progress?.revision">
      <p>进度修订 {{ progress.revision }}；读取进度不会重新执行业务动作。</p>
      <a-alert v-if="progress.requiresReconciliation.length" type="warning">
        以下动作结果不明，恢复前先查询结果：{{ progress.requiresReconciliation.join('、') }}
      </a-alert>
      <details
        ><summary>已保存的恢复状态</summary>
        <pre
          tabindex="0"
          role="region"
          aria-label="恢复状态"
        ><code>{{ JSON.stringify(progress.state, null, 2) }}</code></pre>
      </details>
    </template>
  </section>
</template>

<script setup lang="ts">
  import { ref, watch } from 'vue';

  import MSR from '@/api/http';
  import businessAssetError from '@/utils/businessAssetError';

  const props = defineProps<{ projectId: string; sourceType: string; sourceId: string }>();
  const progress = ref<{ revision: number; state: Record<string, unknown>; requiresReconciliation: string[] }>();
  const loading = ref(false);
  const error = ref('');
  let sequence = 0;
  async function load() {
    const current = ++sequence;
    progress.value = undefined;
    error.value = '';
    loading.value = false;
    if (!props.projectId || !props.sourceId || !['TASK', 'EXTERNAL_SESSION'].includes(props.sourceType)) return;
    loading.value = true;
    try {
      const result = await MSR.get<{
        revision: number;
        state: Record<string, unknown>;
        requiresReconciliation: string[];
      }>(
        {
          url: `/ai/execution-progress/${encodeURIComponent(props.sourceType)}/${encodeURIComponent(props.sourceId)}`,
          params: { projectId: props.projectId },
        },
        { handleForbiddenLocally: true, ignoreCancelToken: true }
      );
      if (current === sequence) progress.value = result;
    } catch (failure) {
      if (current === sequence)
        error.value = businessAssetError(failure, '无法读取恢复记录，请检查当前来源权限或稍后重试。');
    } finally {
      if (current === sequence) loading.value = false;
    }
  }
  watch(() => [props.projectId, props.sourceType, props.sourceId], load, { immediate: true });
</script>
