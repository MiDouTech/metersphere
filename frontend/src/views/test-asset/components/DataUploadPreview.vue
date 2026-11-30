<template>
  <a-modal
    :visible="visible"
    title="确认测试数据导入"
    :width="920"
    :ok-loading="saving"
    :ok-button-props="{ disabled: loading || !preview || !!error }"
    @cancel="emit('update:visible', false)"
    @ok="emit('confirm', headerMode)"
  >
    <p>{{ file?.name }} · {{ preview?.rowCount ?? '—' }} 条数据；确认前不会写入资产。</p>
    <a-radio-group v-model="headerMode" :disabled="saving" aria-label="首行含义">
      <a-radio value="NONE">没有表头，保留第一条数据</a-radio>
      <a-radio value="FIRST_ROW">首行是表头，作为字段名称</a-radio>
    </a-radio-group>
    <p>有表头时，列名须非空且不重复，每条数据的字段数须与表头一致。仅预览前 10 条，上传后保留完整数据。</p>
    <a-alert v-if="error || serverError" type="error">{{ error || serverError }}</a-alert>
    <AssetTable
      v-if="preview"
      table-key="data-upload-preview"
      :data="preview.items"
      :loading="loading"
      :pagination="false"
      :scroll="{ y: 360 }"
    >
      <template #columns>
        <a-table-column
          v-for="column in preview.tabularSchema.columns"
          :key="column.key"
          :title="column.name"
          :data-index="column.key"
          :width="180"
        >
          <template #cell="{ record }">{{ display(record.fields?.[column.name]) }}</template>
        </a-table-column>
        <a-table-column v-if="!preview.tabularSchema.columns.length" title="数据内容" :width="720"
          ><template #cell="{ record }">
            <pre class="preview-content">{{ display(record.content) }}</pre>
          </template></a-table-column
        >
      </template>
    </AssetTable>
    <a-spin v-else-if="loading" />
  </a-modal>
</template>

<script setup lang="ts">
  import { onBeforeUnmount, ref, watch } from 'vue';

  import { type DataHeaderMode, type DataImportPreview, previewDataAsset } from '@/api/modules/test-data-assets';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';

  import AssetTable from './AssetTable';

  const props = defineProps<{ visible: boolean; file?: File; saving: boolean; serverError?: string }>();
  const emit = defineEmits<{
    (event: 'update:visible', value: boolean): void;
    (event: 'confirm', mode: DataHeaderMode): void;
  }>();
  const app = useAppStore();
  const headerMode = ref<DataHeaderMode>('NONE');
  const preview = ref<DataImportPreview>();
  const loading = ref(false);
  const error = ref('');
  let generation = 0;
  watch(
    () => props.file,
    () => {
      headerMode.value = 'NONE';
    }
  );
  watch([() => props.visible, () => props.file, headerMode, () => app.currentOrgId], async () => {
    const token = ++generation;
    preview.value = undefined;
    error.value = '';
    if (!props.visible || !props.file) {
      loading.value = false;
      return;
    }
    loading.value = true;
    try {
      const result = await previewDataAsset(props.file, headerMode.value);
      if (token === generation) preview.value = result;
    } catch (reason) {
      if (token === generation) error.value = businessAssetError(reason, '预览失败，请检查文件格式和表头设置。');
    } finally {
      if (token === generation) loading.value = false;
    }
  });
  onBeforeUnmount(() => {
    ++generation;
  });
  function display(value: unknown) {
    return typeof value === 'string' ? value : JSON.stringify(value ?? '', null, 2);
  }
</script>

<style scoped>
  .preview-content {
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
</style>
