<template>
  <div class="p-4">
    <h2>独立复用记录</h2>
    <a-alert
      >业务知识资产为可选筛选；没有知识资产也可以保存和查看真实执行事实。TASK 使用
      executionId；外部执行选择已有真实会话；提交使用 SUBMISSION ID。知识读取权限不授予原运行事实权限。</a-alert
    >
    <a-alert v-if="error" type="error">{{ error }}</a-alert>
    <section v-if="sourceType && sourceId">
      <h3>当前来源事实</h3><p>{{ sourceType }} · {{ sourceId }}</p>
      <a-alert v-if="sourceError" type="error">{{ sourceError }}</a-alert>
      <a-spin :loading="sourceLoading"
        ><template v-if="sourceDetail">
          <p>结论：{{ sourceDetail.runFacts?.outcome || sourceDetail.status || '尚未提交终态' }}</p>
          <ul
            ><li v-for="(step, index) in sourceSteps" :key="index"
              >{{ step.key || step.stepNum || step.step_id }}：{{ step.actual || step.output_summary }} ·
              {{ step.result || step.status }}</li
            ></ul
          >
          <p v-if="!sourceSteps.length">来源尚无步骤结果；独立记录为空不等于该运行不存在。</p>
          <p v-if="sourceDetail.runFacts?.results?.retention"
            >数据留存：{{ sourceDetail.runFacts.results.retention }}</p
          >
        </template></a-spin
      >
    </section>
    <a-space class="my-4">
      <a-select
        v-model="selected"
        :loading="loading"
        placeholder="选择业务知识资产"
        :options="assets.map((a) => ({ label: a.title || a.id, value: a.id }))"
        @change="selectAsset"
      />
      <a-button @click="load">刷新资产</a-button>
    </a-space>
    <BusinessReuseRecords
      v-if="project"
      :key="`${app.currentOrgId}:${project}:${selected}:${sourceType}:${sourceId}`"
      :asset-id="selected"
      :source-project-id="project"
      :version-id="versionId"
      :branch-keys="branchKeys"
      :initial-record-id="recordId"
      :source-type="sourceType"
      :source-id="sourceId"
      @version="showVersion"
    />
    <a-empty v-else description="请选择真实来源项目" />
  </div>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';
  import { useRoute, useRouter } from 'vue-router';

  import BusinessReuseRecords from '@/views/execution/components/BusinessReuseRecords.vue';

  import MSR from '@/api/http';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';

  const app = useAppStore();
  const route = useRoute();
  const router = useRouter();
  const selected = ref('');
  const assets = ref<Record<string, any>[]>([]);
  const loading = ref(false);
  const error = ref('');
  const versionId = ref('');
  const branchKeys = ref<string[]>([]);
  const project = computed(() =>
    typeof route.query.sourceProjectId === 'string' ? route.query.sourceProjectId : app.currentProjectId
  );
  const recordId = computed(() => (typeof route.query.recordId === 'string' ? route.query.recordId : undefined));
  const sourceType = computed(() => (typeof route.query.sourceType === 'string' ? route.query.sourceType : undefined));
  const sourceId = computed(() => (typeof route.query.sourceId === 'string' ? route.query.sourceId : undefined));
  const sourceDetail = ref<Record<string, any>>();
  const sourceError = ref('');
  const sourceLoading = ref(false);
  const sourceSteps = computed(
    () =>
      sourceDetail.value?.runFacts?.results?.results ||
      sourceDetail.value?.facts?.steps ||
      sourceDetail.value?.steps ||
      []
  );
  let sourceGeneration = 0;
  const options = { handleForbiddenLocally: true, ignoreCancelToken: true };
  let generation = 0;
  let selectionGeneration = 0;
  watch(
    () => [project.value, app.currentOrgId, sourceType.value, sourceId.value],
    async () => {
      const epoch = ++sourceGeneration;
      sourceDetail.value = undefined;
      sourceError.value = '';
      sourceLoading.value = false;
      if (!project.value || !sourceType.value || !sourceId.value) return;
      sourceLoading.value = true;
      try {
        const result = await MSR.get<Record<string, any>>(
          {
            url: `/execution-runs/source/${encodeURIComponent(sourceType.value)}/${encodeURIComponent(sourceId.value)}`,
            params: { projectId: project.value },
          },
          options
        );
        if (epoch === sourceGeneration) sourceDetail.value = result;
      } catch (failure) {
        if (epoch === sourceGeneration) sourceError.value = businessAssetError(failure, '来源事实读取失败。');
      } finally {
        if (epoch === sourceGeneration) sourceLoading.value = false;
      }
    },
    { immediate: true }
  );
  async function load() {
    const epoch = ++generation;
    assets.value = [];
    loading.value = true;
    error.value = '';
    if (!project.value) {
      loading.value = false;
      return;
    }
    try {
      const rows = await MSR.get<Record<string, any>[]>(
        { url: '/business-assets', params: { projectId: project.value } },
        options
      );
      if (epoch === generation) assets.value = rows;
    } catch (failure) {
      if (epoch === generation) error.value = businessAssetError(failure, '读取业务知识资产失败。');
    } finally {
      if (epoch === generation) loading.value = false;
    }
  }
  async function selectAsset() {
    const epoch = generation;
    const selectionEpoch = ++selectionGeneration;
    const assetId = selected.value;
    const isCurrent = () =>
      epoch === generation && selectionEpoch === selectionGeneration && assetId === selected.value;
    error.value = '';
    versionId.value = '';
    branchKeys.value = [];
    if (!selected.value) return;
    try {
      const value = await MSR.get<Record<string, any>>(
        {
          url: `/business-assets/knowledge/assets/${encodeURIComponent(assetId)}`,
          params: { sourceProjectId: project.value },
        },
        options
      );
      if (!isCurrent()) return;
      versionId.value = value.versionId || value.currentVersionId || '';
      branchKeys.value = (value.knowledge?.operations || value.knowledge?.branches || []).map(
        (b: Record<string, any>) => b.operationKey || b.branchKey
      );
      await router.replace({ query: { ...route.query, assetId: selected.value } });
    } catch (failure) {
      if (isCurrent()) error.value = businessAssetError(failure, '读取知识版本失败。');
    }
  }
  function showVersion(value: { assetId: string; versionId: string }) {
    router.push({
      path: '/test-assets/business',
      query: { assetId: value.assetId, versionId: value.versionId, sourceProjectId: project.value },
    });
  }
  watch(
    () => [project.value, app.currentOrgId],
    async () => {
      selected.value = '';
      versionId.value = '';
      branchKeys.value = [];
      await load();
      if (typeof route.query.assetId === 'string') {
        selected.value = route.query.assetId;
        await selectAsset();
      }
    },
    { immediate: true }
  );
  onBeforeUnmount(() => {
    sourceGeneration++;
    generation++;
    selectionGeneration++;
  });
</script>
