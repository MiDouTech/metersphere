<template>
  <TestAssetPage>
    <MsCard simple>
      <div class="mb-4"
        ><div class="text-base font-medium">关联追溯</div
        ><div class="mt-1 text-sm text-[var(--color-text-3)]"
          >从业务文档、用例或任务任一端检索，查看来源与执行关系。当前追溯项目：{{
            route.query.projectId || appStore.currentProjectId || '未选择'
          }}</div
        ></div
      >
      <div class="mb-4 flex flex-wrap items-center gap-3">
        <a-input-search
          v-model="query.keyword"
          class="w-[240px]"
          allow-clear
          placeholder="搜索任一端名称或 ID"
          @search="search"
        />
        <a-select v-model="query.relationType" class="w-[170px]" allow-clear placeholder="关系类型" @change="search">
          <a-option value="DERIVED_FROM">来源于</a-option><a-option value="USES">使用</a-option
          ><a-option value="EXECUTES">执行</a-option><a-option value="COVERS">覆盖</a-option
          ><a-option value="PRODUCES">产出</a-option><a-option value="REPORTS">报告缺陷</a-option
          ><a-option value="REPLACES">替代</a-option>
        </a-select>
        <a-select v-model="query.assetType" class="w-[150px]" allow-clear placeholder="端点类型" @change="search"
          ><a-option value="DOCUMENT">文档</a-option><a-option value="CASE">用例</a-option
          ><a-option value="TASK">任务</a-option><a-option value="STEP">执行步骤</a-option
          ><a-option value="DATASET">测试数据</a-option><a-option value="ENVIRONMENT">环境</a-option
          ><a-option value="COMMON_STEP">公共步骤</a-option><a-option value="API_DEFINITION">接口</a-option
          ><a-option value="EVIDENCE">证据</a-option><a-option value="BUG">缺陷</a-option></a-select
        >
        <a-input
          v-model="query.assetId"
          class="w-[240px]"
          allow-clear
          placeholder="任一端资产 ID"
          @press-enter="search"
        />
        <a-select
          v-model="query.creationSources"
          multiple
          allow-clear
          class="w-[190px]"
          placeholder="任一端建立方式"
          @change="search"
        >
          <a-option v-for="item in sourceOptions" :key="item.value" :value="item.value">{{ item.label }}</a-option>
        </a-select>
        <a-tree-select
          v-model="query.categoryId"
          allow-clear
          allow-search
          class="w-[190px]"
          :data="categories"
          :field-names="{ key: 'id', title: 'name', children: 'children' }"
          placeholder="任一端分类"
          @change="search"
        />
        <a-checkbox v-model="query.includeDescendants" @change="search">含子分类</a-checkbox>
        <a-button :loading="loading" @click="load">刷新</a-button>
      </div>
      <AssetTable
        table-key="relations-1"
        :data="relations"
        :loading="loading"
        row-key="id"
        :pagination="pagination"
        @page-change="changePage"
        @page-size-change="changePageSize"
      >
        <template #empty><a-empty description="暂无符合条件的资产关系。" /></template>
        <template #columns>
          <a-table-column title="来源资产" :width="310"
            ><template #cell="{ record }"
              ><AssetEndpoint
                :id="record.sourceAssetId"
                :type="record.sourceAssetType"
                :name="record.sourceAssetName"
                :source="record.sourceCreationSource"
                :category="record.sourceCategoryPath"
                :version="record.sourceVersionNo" /></template
          ></a-table-column>
          <a-table-column title="关系" :width="150"
            ><template #cell="{ record }"
              ><a-tag color="arcoblue">{{ record.relationType }}</a-tag></template
            ></a-table-column
          >
          <a-table-column title="目标资产" :width="310"
            ><template #cell="{ record }"
              ><AssetEndpoint
                :id="record.targetAssetId"
                :type="record.targetAssetType"
                :name="record.targetAssetName"
                :source="record.targetCreationSource"
                :category="record.targetCategoryPath"
                :version="record.targetVersionNo" /></template
          ></a-table-column>
          <a-table-column title="创建人" data-index="createdBy" :width="140" /><a-table-column
            title="创建时间"
            :width="180"
            ><template #cell="{ record }">{{ formatTime(record.createdAt) }}</template></a-table-column
          >
        </template>
      </AssetTable>
    </MsCard>
  </TestAssetPage>
</template>

<script setup lang="ts">
  import { computed, defineComponent, h, onMounted, reactive, ref, watch } from 'vue';
  import { useRoute } from 'vue-router';
  import dayjs from 'dayjs';

  import TestAssetPage from './components/TestAssetPage.vue';

  import type { TestAssetCategory, TestAssetCreationSource, TestAssetRelation } from '@/api/modules/ai-execution';
  import { listTestAssetCategories, pageTestAssetRelations } from '@/api/modules/ai-execution';
  import useAppStore from '@/store/modules/app';

  import AssetTable from './components/AssetTable';

  const relationSourceOptions: Array<{ value: string; label: string }> = [
    { value: 'MANUAL', label: '人工建立' },
    { value: 'AI', label: 'AI 建立' },
    { value: 'IMPORT', label: '导入建立' },
    { value: 'SYNC', label: '同步建立' },
    { value: 'AUTOMATION', label: '自动化建立' },
    { value: 'UNKNOWN', label: '来源不明' },
  ];
  function relationSourceLabel(value?: string) {
    return relationSourceOptions.find((item) => item.value === value)?.label || '来源不明';
  }

  const AssetEndpoint = defineComponent({
    props: { type: String, name: String, id: String, version: Number, source: String, category: String },
    setup(props) {
      return () =>
        h('div', [
          h('div', { class: 'flex items-center gap-2 font-medium' }, [
            h('span', props.name || props.id),
            props.version ? h('span', { class: 'text-xs text-[var(--color-text-3)]' }, `v${props.version}`) : null,
          ]),
          h('div', { class: 'mt-1 text-xs text-[var(--color-text-3)]' }, `${props.type || '-'} · ${props.id || '-'}`),
          h(
            'div',
            { class: 'mt-1 text-xs text-[var(--color-text-3)]' },
            `${relationSourceLabel(props.source)} · ${props.category || '未分类'}`
          ),
        ]);
    },
  });
  const appStore = useAppStore();
  const route = useRoute();
  const loading = ref(false);
  const relations = ref<TestAssetRelation[]>([]);
  const categories = ref<TestAssetCategory[]>([]);
  const total = ref(0);
  const query = reactive({
    keyword: '',
    relationType: undefined as string | undefined,
    assetType: String(route.query.assetType || '') || (undefined as string | undefined),
    assetId: String(route.query.assetId || ''),
    creationSources: [] as TestAssetCreationSource[],
    categoryId: undefined as string | undefined,
    includeDescendants: true,
    current: 1,
    pageSize: 20,
  });
  const sourceOptions: Array<{ value: TestAssetCreationSource; label: string }> = [
    { value: 'MANUAL', label: '人工建立' },
    { value: 'AI', label: 'AI 建立' },
    { value: 'IMPORT', label: '导入建立' },
    { value: 'SYNC', label: '同步建立' },
    { value: 'AUTOMATION', label: '自动化建立' },
    { value: 'UNKNOWN', label: '来源不明' },
  ];
  const pagination = computed(() => ({
    current: query.current,
    pageSize: query.pageSize,
    total: total.value,
    showTotal: true,
    showPageSize: true,
  }));
  const formatTime = (value?: number) => (value ? dayjs(value).format('YYYY-MM-DD HH:mm:ss') : '-');
  let generation = 0;
  async function load() {
    const run = ++generation;
    const organization = appStore.currentOrgId;
    const project = String(route.query.projectId || appStore.currentProjectId || '');
    if (!project) {
      relations.value = [];
      total.value = 0;
      loading.value = false;
      return;
    }
    loading.value = true;
    try {
      const result = await pageTestAssetRelations({
        projectId: project,
        ...query,
        keyword: query.keyword.trim() || undefined,
        assetId: query.assetId.trim() || undefined,
      });
      if (run !== generation || organization !== appStore.currentOrgId) return;
      relations.value = result.list || [];
      total.value = result.total || 0;
    } finally {
      if (run === generation && organization === appStore.currentOrgId) loading.value = false;
    }
  }
  function search() {
    query.current = 1;
    load();
  }
  function changePage(current: number) {
    query.current = current;
    load();
  }
  function changePageSize(pageSize: number) {
    query.pageSize = pageSize;
    query.current = 1;
    load();
  }
  watch(
    () => [
      appStore.currentOrgId,
      String(route.query.projectId || appStore.currentProjectId || ''),
      route.query.assetType,
      route.query.assetId,
    ],
    () => {
      query.current = 1;
      ++generation;
      relations.value = [];
      total.value = 0;
      query.assetType = String(route.query.assetType || '') || undefined;
      query.assetId = String(route.query.assetId || '');
      load();
    }
  );
  onMounted(async () => {
    categories.value = await listTestAssetCategories();
    await load();
  });
</script>
