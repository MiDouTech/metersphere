<template>
  <div class="p-4">
    <h2>独立复用记录</h2>
    <a-alert
      >选择业务知识资产后关联真实执行根。TASK 使用 executionId；外部执行选择已有真实会话；提交使用 SUBMISSION
      ID。知识读取权限不授予原运行事实权限。</a-alert
    >
    <a-alert v-if="error" type="error">{{ error }}</a-alert>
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
      v-if="(selected || recordId) && project"
      :key="`${app.currentOrgId}:${project}:${selected}`"
      :asset-id="selected"
      :source-project-id="project"
      :version-id="versionId"
      :branch-keys="branchKeys"
      :initial-record-id="recordId"
      @version="showVersion"
    />
    <a-empty v-else description="请选择真实来源项目和业务知识资产" />
  </div>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue';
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
  const options = { handleForbiddenLocally: true, ignoreCancelToken: true };
  let generation = 0;
  let selectionGeneration = 0;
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
</script>
