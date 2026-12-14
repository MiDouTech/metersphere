<template>
  <details>
    <summary>执行建议历史（{{ items.length }}）</summary>
    <p v-if="!items.length">暂无自动建议。人工纠正指令仍在原区域处理。</p>
    <ul v-else class="flow-advice-list">
      <li v-for="item in items" :key="item.id">
        <p>{{ item.reason }} · {{ statusLabel(item.status) }}</p>
        <p>建议下一步：{{ item.nextAction }}</p>
        <p v-if="item.response">处理说明：{{ item.response.reason }}</p>
      </li>
    </ul>
    <button v-if="hasMore" type="button" :disabled="loading" @click="$emit('more')">加载更多建议</button>
  </details>
</template>

<script setup lang="ts">
  import type { FlowAdvice } from '@/api/modules/execution-flow';

  defineProps<{ items: FlowAdvice[]; hasMore: boolean; loading: boolean }>();
  defineEmits<{ (event: 'more'): void }>();
  const statusLabel = (status: string) =>
    ({
      PENDING: '待处理',
      OBSERVED: '仅观察',
      APPLIED: '已采纳',
      DEFERRED: '已延后',
      DISMISSED: '未采纳',
      EXPIRED: '已过期',
      RESOLVED: '已恢复进展',
    }[status] || status);
</script>

<style scoped>
  .flow-advice-list {
    padding-inline-start: 1.5rem;
  }
  .flow-advice-list li {
    margin-block: 0.75rem;
    overflow-wrap: anywhere;
  }
  summary,
  button {
    min-block-size: 2rem;
  }
</style>
