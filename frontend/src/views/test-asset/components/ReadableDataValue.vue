<template>
  <span v-if="value === null || value === undefined">未提供</span>
  <details v-else-if="typeof value === 'string' && value.length > 160"
    ><summary>{{ value.slice(0, 80) }}…（展开全文）</summary><pre>{{ value }}</pre>
  </details>
  <details v-else-if="typeof value === 'object'">
    <summary>{{ Array.isArray(value) ? `查看 ${value.length} 项` : '查看字段详情' }}</summary>
    <dl v-if="depth < 8" class="data-fields">
      <template v-for="(item, key) in value" :key="String(key)">
        <dt>{{ Array.isArray(value) ? `第 ${Number(key) + 1} 项` : label(String(key)) }}</dt>
        <dd><ReadableDataValue :value="item" :depth="depth + 1" :field="String(key)" /></dd>
      </template>
    </dl>
    <pre v-else>{{ JSON.stringify(value, null, 2) }}</pre>
  </details>
  <span v-else class="data-value">{{ dataValueText(value, field) }}</span>
</template>

<script setup lang="ts">
  import { dataValueText } from '@/utils/dataAssetDisplay';

  withDefaults(defineProps<{ value: unknown; depth?: number; field?: string }>(), { depth: 0 });
  const labels: Record<string, string> = {
    sourceObjectId: '来源对象编号',
    reuseConditions: '复用条件',
    cleanupStatus: '清理状态',
    values: '业务数据',
    activityId: '活动编号',
    createdFor: '创建用途',
    environment: '来源环境',
    name: '名称',
    reusePurpose: '复用用途',
    availability: '可用状态',
    validUntil: '有效期',
    verificationStatus: '核验状态',
    recordKey: '条目标识',
  };
  const label = (key: string) => labels[key] || (/[㐀-鿿]/.test(key) ? key : `${key}（待补充说明）`);
</script>

<style scoped>
  .data-fields {
    display: grid;
    grid-template-columns: minmax(5em, auto) minmax(0, 1fr);
    gap: 8px;
  }
  .data-fields dd {
    margin: 0;
    overflow-wrap: anywhere;
  }
  .data-fields dt {
    color: var(--color-text-3);
  }
  .data-value,
  pre {
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
  summary {
    cursor: pointer;
    min-height: 24px;
  }
</style>
