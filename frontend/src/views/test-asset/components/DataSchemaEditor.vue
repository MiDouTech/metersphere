<template>
  <section aria-label="数据表头与字段映射">
    <h3>表头与字段映射</h3>
    <p>配置生成新版本，原文件和历史版本保留；首行作为表头时不再作为测试记录展示。已使用状态按原始记录保留。</p>
    <a-radio-group v-model="headerMode" :disabled="!editable || saving" aria-label="表头模式">
      <a-radio value="NONE">没有表头</a-radio><a-radio value="FIRST_ROW">首行是表头</a-radio>
    </a-radio-group>
    <div v-if="headerMode === schema?.headerMode && columns.length" class="schema-fields">
      <label v-for="(column, index) in columns" :key="column.key"
        >第 {{ index + 1 }} 列
        <a-input
          v-model="column.name"
          :disabled="!editable || saving"
          :aria-label="`第 ${index + 1} 列字段名称`"
          :max-length="255"
        />
      </label>
    </div>
    <p v-else>保存时从当前版本数据重新识别字段，不会改变原始单元格内容。</p>
    <a-alert v-if="error" type="error">{{ error }}</a-alert>
    <a-button v-if="editable" type="primary" :loading="saving" @click="save">保存字段配置并生成新版本</a-button>
    <p v-else>历史版本或只读资产的字段配置不可修改。</p>
  </section>
</template>

<script setup lang="ts">
  import { onBeforeUnmount, ref, watch } from 'vue';

  import {
    type DataColumn,
    type DataHeaderMode,
    saveDataAsset,
    type TabularSchema,
  } from '@/api/modules/test-data-assets';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';

  const props = defineProps<{ assetId: string; revision: number; schema?: TabularSchema; editable: boolean }>();
  const emit = defineEmits<{ (event: 'saved'): void }>();
  const app = useAppStore();
  const headerMode = ref<DataHeaderMode>('NONE');
  const columns = ref<DataColumn[]>([]);
  const saving = ref(false);
  const error = ref('');
  let generation = 0;
  watch(
    [() => props.assetId, () => props.revision, () => props.schema, () => app.currentOrgId],
    () => {
      ++generation;
      headerMode.value = props.schema?.headerMode || 'NONE';
      columns.value = props.schema?.columns.map((column) => ({ ...column })) || [];
      saving.value = false;
      error.value = '';
    },
    { immediate: true }
  );
  onBeforeUnmount(() => {
    ++generation;
  });
  async function save() {
    if (!props.editable || saving.value) return;
    const token = generation;
    const names = columns.value.map((column) => column.name.trim());
    if (
      headerMode.value === props.schema?.headerMode &&
      (names.some((name) => !name) || new Set(names).size !== names.length)
    ) {
      error.value = '字段名称不能为空或重复。';
      return;
    }
    saving.value = true;
    error.value = '';
    try {
      await saveDataAsset({
        id: props.assetId,
        expectedRevision: props.revision,
        tabularSchema: {
          headerMode: headerMode.value,
          ...(headerMode.value === props.schema?.headerMode
            ? { columns: columns.value.map((column) => ({ ...column, name: column.name.trim() })) }
            : {}),
        },
      });
      if (token === generation) emit('saved');
    } catch (reason) {
      if (token === generation) error.value = businessAssetError(reason, '字段配置保存失败，请刷新后重试。');
    } finally {
      if (token === generation) saving.value = false;
    }
  }
</script>

<style scoped>
  .schema-fields {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
    gap: 12px;
    margin-block: 16px;
  }
</style>
