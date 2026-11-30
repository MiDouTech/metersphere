<template>
  <TestAssetPage>
    <div class="asset-heading"><h2>资产版本</h2><p>统一查看历史快照、比较变化与切换当前版本。</p></div>
    <section class="asset-panel">
      <a-empty
        v-if="!canReadData && !canReadBusiness && !canReadConfiguration && !canReadLegacy"
        description="暂无可查看的资产版本"
      /><a-tabs v-else v-model:active-key="versionTab"
        ><a-tab-pane v-if="canReadData" key="data" title="测试数据" :destroy-on-hide="false"
          ><DataVersions
        /></a-tab-pane>
        <a-tab-pane v-if="canReadBusiness" key="business" title="业务资产" :destroy-on-hide="false"
          ><BusinessVersions
        /></a-tab-pane>
        <a-tab-pane v-if="canReadConfiguration" key="configuration" title="公共配置" :destroy-on-hide="false"
          ><SharedConfigurationVersions
        /></a-tab-pane>
        <a-tab-pane v-if="canReadLegacy" key="other" title="其他资产" :destroy-on-hide="false">
          <MsCard v-if="canReadLegacy" simple>
            <a-alert v-if="error" type="error" class="mb-4">{{ error }}</a-alert>
            <div class="mb-4">
              <div class="text-base font-medium">资产版本</div>
              <div class="mt-1 text-sm text-[var(--color-text-3)]"
                >每一行都是不可变内容快照；任务引用固定版本，不随正式资产后续更新漂移。</div
              >
            </div>
            <div class="asset-toolbar"
              ><div class="asset-actions"
                ><a-button :loading="loading" @click="load">刷新</a-button>
                <a-link
                  v-if="query.assetType && catalogPaths[query.assetType]"
                  @click="router.push(catalogPaths[query.assetType])"
                >
                  查看此类资产目录
                </a-link></div
              ><div class="asset-search">
                <a-input-search
                  v-model="query.keyword"
                  class="w-[260px]"
                  allow-clear
                  placeholder="搜索资产名称或 ID"
                  @search="search"
                />
                <a-select
                  v-model="query.assetType"
                  class="w-[160px]"
                  allow-clear
                  placeholder="资产类型"
                  @change="search"
                >
                  <a-option value="DOCUMENT">业务文档</a-option><a-option value="CASE">功能用例</a-option>
                  <a-option value="DATASET">测试数据</a-option><a-option value="ENVIRONMENT">测试环境</a-option>
                  <a-option value="COMMON_STEP">公共步骤</a-option><a-option value="API_DEFINITION">接口资产</a-option>
                  <a-option value="EVIDENCE">执行证据</a-option><a-option value="BUG">缺陷资产</a-option>
                  <a-option value="TASK">测试任务</a-option><a-option value="STEP">执行步骤</a-option>
                </a-select>
                <a-input
                  v-model="query.assetId"
                  class="w-[260px]"
                  allow-clear
                  placeholder="精确资产 ID"
                  @press-enter="search"
                />
                <a-select
                  v-model="query.creationSources"
                  multiple
                  allow-clear
                  class="w-[190px]"
                  placeholder="建立方式"
                  @change="search"
                >
                  <a-option v-for="item in sourceOptions" :key="item.value" :value="item.value">{{
                    item.label
                  }}</a-option>
                </a-select>
                <a-tree-select
                  v-model="query.categoryId"
                  allow-clear
                  allow-search
                  class="w-[190px]"
                  :data="categories"
                  :field-names="{ key: 'id', title: 'name', children: 'children' }"
                  placeholder="资产分类"
                  @change="search"
                />
                <a-checkbox v-model="query.includeDescendants" @change="search">含子分类</a-checkbox>
              </div>
            </div>
            <AssetTable
              table-key="versions-1"
              :data="versions"
              :loading="loading"
              row-key="id"
              :pagination="pagination"
              @page-change="changePage"
              @page-size-change="changePageSize"
            >
              <template #empty><a-empty description="暂无符合条件的资产版本。" /></template>
              <template #columns>
                <a-table-column title="类型" :width="120"
                  ><template #cell="{ record }"
                    ><a-tag>{{ record.assetType }}</a-tag></template
                  ></a-table-column
                >
                <a-table-column title="资产" :width="330"
                  ><template #cell="{ record }"
                    ><div class="font-medium">{{ record.assetName || record.assetId }}</div
                    ><div class="mt-1 text-xs text-[var(--color-text-3)]">{{ record.assetId }}</div></template
                  ></a-table-column
                >
                <a-table-column title="版本" :width="100"
                  ><template #cell="{ record }">v{{ record.versionNo }}</template></a-table-column
                >
                <a-table-column title="建立方式" :width="120"
                  ><template #cell="{ record }">
                    <a-tag :color="sourceMeta(record.creationSource).color">{{
                      sourceMeta(record.creationSource).label
                    }}</a-tag>
                  </template></a-table-column
                >
                <a-table-column title="资产分类" data-index="categoryPath" :width="210" ellipsis tooltip />
                <a-table-column title="来源版本" data-index="sourceVersion" :width="180" />
                <a-table-column title="状态" :width="120"
                  ><template #cell="{ record }"
                    ><a-tag color="green">{{ record.status }}</a-tag></template
                  ></a-table-column
                >
                <a-table-column title="内容摘要" :width="230"
                  ><template #cell="{ record }"
                    ><span class="font-mono text-xs">{{ shortHash(record.contentHash) }}</span></template
                  ></a-table-column
                >
                <a-table-column title="发布时间" :width="180"
                  ><template #cell="{ record }">{{ formatTime(record.publishedAt) }}</template></a-table-column
                >
                <a-table-column title="操作" :width="160" fixed="right"
                  ><template #cell="{ record }"
                    ><a-space
                      ><a-link @click="trace(record)">追溯</a-link
                      ><a-popconfirm
                        v-if="record.status === 'PUBLISHED'"
                        content="停用后新任务不能再选择该版本，已冻结任务不受影响。"
                        @ok="deprecate(record)"
                        ><a-link v-permission="['TEST_ASSET_VERSION:MANAGE']" status="danger"
                          >停用</a-link
                        ></a-popconfirm
                      ></a-space
                    ></template
                  ></a-table-column
                >
              </template>
            </AssetTable>
          </MsCard>
        </a-tab-pane>
      </a-tabs>
    </section>
  </TestAssetPage>
</template>

<script setup lang="ts">
  import { computed, onMounted, reactive, ref, watch } from 'vue';
  import { useRoute, useRouter } from 'vue-router';
  import dayjs from 'dayjs';

  import BusinessVersions from './components/BusinessVersions.vue';
  import DataVersions from './components/DataVersions.vue';
  import SharedConfigurationVersions from './components/SharedConfigurationVersions.vue';
  import TestAssetPage from './components/TestAssetPage.vue';

  import type { TestAssetCategory, TestAssetCreationSource, TestAssetVersion } from '@/api/modules/ai-execution';
  import {
    deprecateTestAssetVersion,
    listTestAssetCategories,
    pageGlobalAssetVersions,
  } from '@/api/modules/ai-execution';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';
  import { hasAnyPermission } from '@/utils/permission';

  import AssetTable from './components/AssetTable';

  const globalScope = '';
  const app = useAppStore();
  const route = useRoute();
  const router = useRouter();
  const loading = ref(false);
  const canReadData = computed(() => hasAnyPermission(['TEST_DATA_ASSET:READ'], ['ORGANIZATION', 'SYSTEM']));
  const canReadBusiness = computed(() => hasAnyPermission(['BUSINESS_ASSET:READ']));
  const canReadConfiguration = computed(() => hasAnyPermission(['SHARED_CONFIGURATION:READ']));
  const canReadLegacy = computed(() =>
    hasAnyPermission([
      'CASE_ASSET:READ',
      'PROJECT_API_SCENARIO:READ',
      'PROJECT_API_DEFINITION:READ',
      'PROJECT_BUG:READ',
      'FUNCTIONAL_CASE:READ',
      'FUNCTIONAL_CASE_AI:READ',
      'PROJECT_FILE_MANAGEMENT:READ',
      'PROJECT_ENVIRONMENT:READ',
      'AI_EXECUTION:READ',
    ])
  );

  function initialVersionTab() {
    if (route.query.configurationId && canReadConfiguration.value) return 'configuration';
    if (route.query.businessAssetId && canReadBusiness.value) return 'business';
    if ((route.query.assetType || route.query.assetId) && canReadLegacy.value) return 'other';
    if (canReadData.value && route.query.dataId) return 'data';
    if (canReadBusiness.value) return 'business';
    if (canReadConfiguration.value) return 'configuration';
    if (canReadData.value) return 'data';
    return 'other';
  }
  const versionTab = ref(initialVersionTab());
  watch(
    () => route.query.configurationId,
    (id) => {
      if (id && canReadConfiguration.value) versionTab.value = 'configuration';
    }
  );
  watch(
    () => route.query.businessAssetId,
    (id) => {
      if (id && canReadBusiness.value) versionTab.value = 'business';
    }
  );

  watch([canReadData, canReadBusiness, canReadConfiguration, canReadLegacy], () => {
    const available = {
      data: canReadData.value,
      business: canReadBusiness.value,
      configuration: canReadConfiguration.value,
      other: canReadLegacy.value,
    };
    if (!available[versionTab.value as keyof typeof available]) versionTab.value = initialVersionTab();
  });
  const error = ref('');
  const versions = ref<TestAssetVersion[]>([]);
  const categories = ref<TestAssetCategory[]>([]);
  const total = ref(0);
  const catalogPaths: Record<string, string> = {
    DOCUMENT: '/test-assets/documents',
    CASE: '/test-assets/cases/project',
    DATASET: '/test-assets/datasets',
    ENVIRONMENT: '/test-assets/environments',
    COMMON_STEP: '/test-assets/common-steps',
    API_DEFINITION: '/test-assets/apis',
    EVIDENCE: '/test-assets/evidence',
    BUG: '/test-assets/bugs',
  };
  const query = reactive({
    keyword: '',
    assetType: String(route.query.assetType || '') || (undefined as string | undefined),
    assetId: String(route.query.assetId || ''),
    creationSources: [] as TestAssetCreationSource[],
    categoryId: undefined as string | undefined,
    includeDescendants: true,
    current: 1,
    pageSize: 20,
  });
  const sourceOptions: Array<{ value: TestAssetCreationSource; label: string; color: string }> = [
    { value: 'MANUAL', label: '人工建立', color: 'blue' },
    { value: 'AI', label: 'AI 建立', color: 'purple' },
    { value: 'IMPORT', label: '导入建立', color: 'cyan' },
    { value: 'SYNC', label: '同步建立', color: 'orange' },
    { value: 'AUTOMATION', label: '自动化建立', color: 'green' },
    { value: 'UNKNOWN', label: '来源不明', color: 'gray' },
  ];
  const sourceMeta = (value?: TestAssetCreationSource) =>
    sourceOptions.find((item) => item.value === value) || sourceOptions.at(-1)!;
  const pagination = computed(() => ({
    current: query.current,
    pageSize: query.pageSize,
    total: total.value,
    showTotal: true,
    showPageSize: true,
  }));
  const formatTime = (value?: number) => (value ? dayjs(value).format('YYYY-MM-DD HH:mm:ss') : '-');
  const shortHash = (value?: string) => (value ? `${value.slice(0, 12)}…${value.slice(-8)}` : '-');
  let legacyGeneration = 0;
  async function load() {
    const run = ++legacyGeneration;
    const project = app.currentOrgId;
    versions.value = [];
    total.value = 0;
    error.value = '';
    if (!canReadLegacy.value) {
      loading.value = false;
      return;
    }
    loading.value = true;
    error.value = '';
    try {
      const result = await pageGlobalAssetVersions(
        {
          projectId: globalScope,
          ...query,
          keyword: query.keyword.trim() || undefined,
          assetId: query.assetId.trim() || undefined,
        },
        { handleForbiddenLocally: true }
      );
      if (run !== legacyGeneration || project !== app.currentOrgId || !canReadLegacy.value) return;
      versions.value = result.list || [];
      total.value = result.total || 0;
    } catch (reason) {
      if (run === legacyGeneration && project === app.currentOrgId && canReadLegacy.value)
        error.value = businessAssetError(reason, '资产版本加载失败，请稍后重试');
    } finally {
      if (run === legacyGeneration && project === app.currentOrgId) loading.value = false;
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
  function trace(record: TestAssetVersion) {
    router.push({
      path: '/test-assets/relations',
      query: { assetType: record.assetType, assetId: record.assetId, projectId: record.projectId },
    });
  }
  async function deprecate(record: TestAssetVersion) {
    try {
      await deprecateTestAssetVersion(record.projectId || '', record);
      await load();
    } catch (reason) {
      error.value = businessAssetError(reason, '资产版本停用失败，请稍后重试');
    }
  }
  watch([() => route.query.assetType, () => route.query.assetId], () => {
    query.assetType = String(route.query.assetType || '') || undefined;
    query.assetId = String(route.query.assetId || '');
    if ((query.assetType || query.assetId) && canReadLegacy.value) versionTab.value = 'other';
    query.current = 1;
    load();
  });
  watch([() => app.currentOrgId, canReadLegacy], () => {
    ++legacyGeneration;
    versions.value = [];
    total.value = 0;
    error.value = '';
    loading.value = false;
    query.current = 1;
    load();
  });
  onMounted(async () => {
    if (!canReadLegacy.value) return;
    try {
      categories.value = await listTestAssetCategories(undefined, { handleForbiddenLocally: true });
      await load();
    } catch (failure) {
      error.value = businessAssetError(failure, '资产分类加载失败，请重试');
    }
  });
</script>
