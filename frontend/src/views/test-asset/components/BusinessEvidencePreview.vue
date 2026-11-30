<template>
  <a-modal :visible="visible" title="业务理解来源证据" :footer="false" @cancel="close" @close="clear">
    <a-spin v-if="loading" />
    <div v-else-if="error" role="alert">
      <a-alert type="error">{{ error }}</a-alert>
      <a-button class="mt-3" @click="load">重试</a-button>
    </div>
    <img v-else-if="url" :src="url" alt="执行器上传的业务理解来源证据" class="max-w-full" />
  </a-modal>
</template>

<script setup lang="ts">
  import { onBeforeUnmount, ref, watch } from 'vue';

  import { getBusinessAssetEvidence } from '@/api/modules/business-assets';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';

  const props = defineProps<{ visible: boolean; assetId: string; versionId: string; evidenceId: string }>();
  const emit = defineEmits<{ (event: 'update:visible', value: boolean): void }>();
  const app = useAppStore();
  const loading = ref(false);
  const error = ref('');
  const url = ref('');
  let generation = 0;

  function clear() {
    generation += 1;
    loading.value = false;
    error.value = '';
    if (url.value) URL.revokeObjectURL(url.value);
    url.value = '';
  }
  function close() {
    clear();
    emit('update:visible', false);
  }
  async function load() {
    clear();
    if (!props.visible) return;
    if (!props.assetId || !props.versionId || !props.evidenceId) {
      error.value = '缺少资产版本或证据标识，请重新打开业务理解。';
      return;
    }
    const run = generation;
    const organization = app.currentOrgId;
    loading.value = true;
    try {
      const result = await getBusinessAssetEvidence(props.assetId, props.versionId, props.evidenceId);
      if (run !== generation || organization !== app.currentOrgId || !props.visible) return;
      if (!['image/png', 'image/jpeg'].includes(result.contentType)) throw new Error('Invalid evidence format');
      const bytes = Uint8Array.from(atob(result.content), (c) => c.charCodeAt(0));
      url.value = URL.createObjectURL(new Blob([bytes], { type: result.contentType }));
    } catch (failure) {
      if (run === generation && organization === app.currentOrgId && props.visible)
        error.value = businessAssetError(failure, '证据读取失败，请重试或检查证据来源权限。');
    } finally {
      if (run === generation) loading.value = false;
    }
  }
  watch(() => [props.visible, props.assetId, props.versionId, props.evidenceId], load, { immediate: true });
  watch(() => app.currentOrgId, close);
  onBeforeUnmount(clear);
</script>
