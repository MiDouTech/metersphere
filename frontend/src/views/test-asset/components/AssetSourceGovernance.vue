<template>
  <a-drawer :visible="visible" title="系统来源治理" :width="880" @update:visible="emit('update:visible', $event)">
    <p
      >执行归档文档不属于用户测试数据。这里只列出来源已核实且未人工编辑的隔离项；原文件、历史版本和引用均保留。同名前缀的用户文件、独立执行测试数据不会仅凭名称被隔离。</p
    >
    <a-alert
      >含人工版本或混合来源的资产仍保留在原列表，不会自动隐藏。恢复会使所选资产重新出现在测试数据中，请先核对来源。</a-alert
    >
    <a-alert v-if="error" type="error">{{ error }}</a-alert>
    <a-button :loading="loading" @click="load">刷新来源记录</a-button>
    <AssetTable
      table-key="source-governance"
      :data="items"
      row-key="id"
      :loading="loading"
      :pagination="{ current: page, pageSize: 20, total }"
      @page-change="changePage"
    >
      <template #columns>
        <a-table-column title="名称" data-index="name" :width="260" ellipsis tooltip />
        <a-table-column title="识别来源" :width="180"><template #cell>执行归档文档</template></a-table-column>
        <a-table-column title="隔离时间" :width="190"
          ><template #cell="{ record }">{{ new Date(record.quarantinedAt).toLocaleString() }}</template></a-table-column
        >
        <a-table-column title="操作" :width="170" fixed="right"
          ><template #cell="{ record }"
            ><a-popconfirm content="确认恢复到测试数据列表？原文件和历史不会改变。" @ok="restore(record)"
              ><a-button :disabled="!canWrite || !!restoring" :loading="restoring === record.id"
                >恢复到测试数据</a-button
              ></a-popconfirm
            ></template
          ></a-table-column
        >
      </template>
    </AssetTable>
  </a-drawer>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';

  import MSR from '@/api/http/index';
  import useAppStore from '@/store/modules/app';
  import useUserStore from '@/store/modules/user';
  import businessAssetError from '@/utils/businessAssetError';
  import { hasAnyPermission } from '@/utils/permission';

  import AssetTable from './AssetTable';

  interface Item {
    id: string;
    name: string;
    revision: number;
    quarantinedAt: number;
  }
  const props = defineProps<{ visible: boolean }>();
  const emit = defineEmits<{ (event: 'update:visible', value: boolean): void; (event: 'restored'): void }>();
  const app = useAppStore();
  const user = useUserStore();
  const canWrite = computed(() => hasAnyPermission(['TEST_DATA_ASSET:READ+UPDATE'], ['ORGANIZATION', 'SYSTEM']));
  const items = ref<Item[]>([]);
  const page = ref(1);
  const total = ref(0);
  const loading = ref(false);
  const restoring = ref('');
  const error = ref('');
  const requests = new Map<string, string>();
  let restoreRequest = '';
  let generation = 0;
  async function load() {
    const token = ++generation;
    items.value = [];
    if (!props.visible) return;
    loading.value = true;
    error.value = '';
    try {
      const result = await MSR.get<{ items: Item[]; total: number }>(
        { url: '/test-data-assets/legacy/system-items', params: { page: page.value, pageSize: 20 } },
        { handleForbiddenLocally: true }
      );
      if (token === generation) {
        items.value = result.items;
        total.value = result.total;
      }
    } catch (reason) {
      if (token === generation) error.value = businessAssetError(reason, '无法读取来源记录，请检查权限或重试。');
    } finally {
      if (token === generation) loading.value = false;
    }
  }
  function changePage(value: number) {
    page.value = value;
    load();
  }
  async function restore(item: Item) {
    if (!canWrite.value || restoring.value) return;
    const token = generation;
    const key = `${item.id}:${item.revision}`;
    const requestId = requests.get(key) || crypto.randomUUID();
    requests.set(key, requestId);
    restoreRequest = requestId;
    restoring.value = item.id;
    error.value = '';
    try {
      await MSR.post(
        {
          url: `/test-data-assets/legacy/system-items/${encodeURIComponent(item.id)}/restore`,
          data: { expectedRevision: item.revision, requestId },
        },
        { handleForbiddenLocally: true }
      );
      if (token === generation) {
        emit('restored');
        await load();
      }
    } catch (reason) {
      if (token === generation) error.value = businessAssetError(reason, '恢复失败，请刷新版本与权限后重试。');
    } finally {
      if (restoreRequest === requestId) {
        restoring.value = '';
        restoreRequest = '';
      }
    }
  }
  watch([() => props.visible, () => app.currentOrgId, () => user.id], () => {
    ++generation;
    page.value = 1;
    total.value = 0;
    requests.clear();
    restoring.value = '';
    restoreRequest = '';
    load();
  });
  onBeforeUnmount(() => {
    ++generation;
  });
</script>
