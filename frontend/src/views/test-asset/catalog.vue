<template>
  <TestAssetPage class="asset-page-bounded">
    <MsCard auto-width simple>
      <a-alert v-if="error" type="error" class="mb-4">{{ error }}</a-alert>
      <div class="mb-4 flex flex-wrap items-start justify-between gap-3">
        <div>
          <div class="text-base font-medium">{{ config.title }}</div>
          <div class="mt-1 text-sm text-[var(--color-text-3)]">{{ config.description }}</div>
        </div>
        <div class="flex flex-wrap gap-2">
          <a-input-search
            v-model="query.keyword"
            class="w-[260px]"
            allow-clear
            placeholder="搜索名称、ID 或摘要"
            @search="search"
            @clear="search"
          />
          <a-input v-model="query.status" class="w-[150px]" allow-clear placeholder="状态" @press-enter="search" />
          <a-select
            v-model="query.creationSources"
            multiple
            allow-clear
            class="w-[210px]"
            placeholder="建立方式"
            @change="search"
          >
            <a-option v-for="item in sourceOptions" :key="item.value" :value="item.value">{{ item.label }}</a-option>
          </a-select>
          <a-tree-select
            v-model="query.categoryId"
            allow-clear
            allow-search
            class="w-[200px]"
            :data="categories"
            :field-names="{ key: 'id', title: 'name', children: 'children' }"
            placeholder="资产分类"
            @change="search"
          />
          <a-checkbox v-model="query.includeDescendants" @change="search">含子分类</a-checkbox>
          <a-button :loading="loading" @click="load">刷新</a-button>
          <a-button v-permission="['TEST_ASSET_CATEGORY:MANAGE']" @click="categoryDrawerVisible = true"
            >分类管理</a-button
          >
          <a-button v-if="canAssignCategory" :disabled="!selectedAssetIds.length" @click="batchCategoryVisible = true"
            >批量归类</a-button
          >
          <a-button @click="openSource">打开原业务模块</a-button>
        </div>
      </div>
      <AssetTable
        v-model:selected-keys="selectedAssetIds"
        table-key="catalog-1"
        :data="records"
        :loading="loading"
        :row-key="(record: TestAssetCatalogItem) => `${record.projectId}:${record.assetType}:${record.id}`"
        :pagination="pagination"
        :row-selection="canAssignCategory ? { type: 'checkbox', showCheckedAll: true } : undefined"
        @page-change="changePage"
        @page-size-change="changePageSize"
      >
        <template #empty><a-empty :description="`暂无${config.title}`" /></template>
        <template #columns>
          <a-table-column title="名称" data-index="name" :width="240" ellipsis tooltip />
          <a-table-column title="类型" data-index="category" :width="140" />
          <a-table-column title="建立方式" :width="120">
            <template #cell="{ record }">
              <a-tooltip v-if="record.creationSource === 'UNKNOWN'" content="历史来源信息不足，待治理">
                <a-tag :color="sourceMeta(record.creationSource).color">{{
                  sourceMeta(record.creationSource).label
                }}</a-tag>
              </a-tooltip>
              <a-tag v-else :color="sourceMeta(record.creationSource).color">{{
                sourceMeta(record.creationSource).label
              }}</a-tag>
            </template>
          </a-table-column>
          <a-table-column title="资产分类" :width="220">
            <template #cell="{ record }">
              <a-tree-select
                v-if="canAssignCategory"
                v-model="record.categoryId"
                class="asset-category-select w-full"
                allow-clear
                allow-search
                :data="categories"
                :field-names="{ key: 'id', title: 'name', children: 'children' }"
                @click.stop
                @change="(value) => changeCategory(record, value as string | undefined)"
              >
                <template #label
                  ><a-tooltip :content="record.categoryPath || '未分类'">{{
                    record.categoryPath || '未分类'
                  }}</a-tooltip></template
                >
              </a-tree-select>
              <a-tooltip v-else :content="record.categoryPath || '未分类'">
                <span :class="{ 'text-[var(--color-text-3)]': !record.categoryId }">{{
                  record.categoryPath || '未分类'
                }}</span>
              </a-tooltip>
            </template>
          </a-table-column>
          <a-table-column title="状态" :width="120"
            ><template #cell="{ record }"
              ><a-tag>{{ record.status || '-' }}</a-tag></template
            ></a-table-column
          >
          <a-table-column title="摘要" data-index="summary" :width="300" ellipsis tooltip />
          <a-table-column title="资产版本" :width="110"
            ><template #cell="{ record }"
              ><a-link v-if="record.assetVersionId" @click="openVersions(record)">v{{ record.assetVersionNo }}</a-link
              ><a-tag v-else color="orange">未发布</a-tag></template
            ></a-table-column
          >
          <a-table-column title="负责人" data-index="owner" :width="130" />
          <a-table-column title="更新时间" :width="170"
            ><template #cell="{ record }">{{ formatTime(record.updateTime) }}</template></a-table-column
          >
          <a-table-column title="操作" :width="230" fixed="right">
            <template #cell="{ record }">
              <a-space>
                <a-link @click="openDetail(record)">详情</a-link>
                <a-link
                  v-if="assetType === 'DATASET' && canImportData"
                  :disabled="Boolean(importingData)"
                  @click="importData(record)"
                  >导入全局数据</a-link
                >
                <a-link @click="openRelations(record)">追溯</a-link>
                <a-link v-if="assetType === 'EVIDENCE'" @click="previewEvidence(record)">预览</a-link>
                <a-link v-if="assetType === 'EVIDENCE'" @click="downloadEvidence(record)">下载</a-link>
                <a-link
                  v-if="canGovernSource && record.creationSource === 'UNKNOWN'"
                  @click="openSourceGovernance(record)"
                  >治理来源</a-link
                >
                <a-link v-permission="['TEST_ASSET_VERSION:MANAGE']" @click="publishAsset(record)">发布资产版本</a-link>
                <a-link
                  v-permission="['AI_EXECUTION:RUN']"
                  :disabled="!record.assetVersionId"
                  @click="useInTask(record)"
                  >用于任务</a-link
                >
              </a-space>
            </template>
          </a-table-column>
        </template>
      </AssetTable>
    </MsCard>
    <a-drawer v-model:visible="detailVisible" :title="`${config.title}详情`" :width="560" unmount-on-close>
      <a-space v-if="detail" class="mb-4">
        <a-link @click="openVersions(detail)">版本与历史快照</a-link>
        <a-link @click="openRelations(detail)">引用关系与关联缺陷</a-link>
      </a-space>
      <a-descriptions v-if="detail" :column="1" bordered>
        <a-descriptions-item label="名称">{{ detail.name }}</a-descriptions-item>
        <a-descriptions-item label="资产 ID">{{ detail.id }}</a-descriptions-item>
        <a-descriptions-item label="类型">{{ detail.assetType }} / {{ detail.category || '-' }}</a-descriptions-item>
        <a-descriptions-item label="状态">{{ detail.status || '-' }}</a-descriptions-item>
        <a-descriptions-item label="建立方式">
          <a-tag :color="sourceMeta(detail.creationSource).color">{{ sourceMeta(detail.creationSource).label }}</a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="所属分类">{{ detail.categoryPath || '未分类' }}</a-descriptions-item>
        <a-descriptions-item v-if="detail.sourceReferenceId" label="来源引用">
          {{ detail.sourceReferenceType || '来源记录' }} / {{ detail.sourceReferenceId }}
        </a-descriptions-item>
        <template v-if="detailMetadata?.creationSource === 'AI'">
          <a-descriptions-item label="AI 生成批次">{{
            detailMetadata.aiGenerationId || detailMetadata.sourceReferenceId || '-'
          }}</a-descriptions-item>
          <a-descriptions-item label="Provider / 模型">{{
            [detailMetadata.aiProvider, detailMetadata.aiModelName || detailMetadata.aiModelId]
              .filter(Boolean)
              .join(' / ') || '-'
          }}</a-descriptions-item>
          <a-descriptions-item label="提示模板版本">{{
            detailMetadata.promptTemplateVersion || '-'
          }}</a-descriptions-item>
          <a-descriptions-item label="来源文档">{{ detailMetadata.sourceDocumentId || '-' }}</a-descriptions-item>
          <a-descriptions-item label="发起人 / 生成时间"
            >{{ detailMetadata.generationInitiator || '-' }} /
            {{ formatTime(detailMetadata.generationTime) }}</a-descriptions-item
          >
          <a-descriptions-item label="评审"
            >{{ detailMetadata.reviewStatus || '-' }} / {{ detailMetadata.reviewedBy || '-' }}</a-descriptions-item
          >
          <a-descriptions-item label="正式发布时间">{{ formatTime(detailMetadata.publishedAt) }}</a-descriptions-item>
        </template>
        <a-descriptions-item label="版本">v{{ detail.assetVersionNo || 1 }}</a-descriptions-item>
        <a-descriptions-item label="内容哈希"
          ><span class="break-all font-mono text-xs">{{ detail.contentHash || '-' }}</span></a-descriptions-item
        >
        <a-descriptions-item label="摘要">{{ detail.summary || '-' }}</a-descriptions-item>
      </a-descriptions>
    </a-drawer>
    <a-modal
      v-model:visible="previewVisible"
      title="执行证据预览"
      :footer="false"
      unmount-on-close
      @close="clearPreview"
    >
      <a-image v-if="previewUrl" :src="previewUrl" width="100%" fit="contain" />
      <pre
        v-else-if="previewText"
        class="max-h-[60vh] overflow-auto whitespace-pre-wrap break-all rounded bg-[var(--color-fill-2)] p-3 text-xs"
        >{{ previewText }}</pre
      >
      <a-empty v-else description="该证据无法安全预览，请下载后查看" />
    </a-modal>
    <TestAssetCategoryDrawer
      :key="appStore.currentOrgId"
      v-model:visible="categoryDrawerVisible"
      @changed="handleCategoryChanged"
    />
    <a-modal
      v-model:visible="batchCategoryVisible"
      title="批量归类"
      :ok-loading="batchCategoryLoading"
      @ok="applyBatchCategory"
    >
      <a-form :model="{ batchCategoryId }" layout="vertical">
        <a-form-item label="目标分类">
          <a-tree-select
            v-model="batchCategoryId"
            allow-clear
            allow-search
            :data="categories"
            :field-names="{ key: 'id', title: 'name', children: 'children' }"
            placeholder="不选择则移动到未分类"
          />
        </a-form-item>
      </a-form>
      <a-alert>将对已选 {{ selectedAssetIds.length }} 项逐项校验权限；部分失败会单独提示。</a-alert>
    </a-modal>
    <a-modal
      v-model:visible="sourceGovernanceVisible"
      title="治理历史来源"
      :ok-loading="sourceGovernanceLoading"
      @before-ok="applySourceGovernance"
      @ok="load"
    >
      <a-form :model="sourceGovernanceForm" layout="vertical">
        <a-form-item label="确认建立方式" required>
          <a-select v-model="sourceGovernanceForm.creationSource">
            <a-option
              v-for="item in sourceOptions.filter((item) => item.value !== 'UNKNOWN')"
              :key="item.value"
              :value="item.value"
              >{{ item.label }}</a-option
            >
          </a-select>
        </a-form-item>
        <a-form-item label="来源依据" required
          ><a-textarea v-model="sourceGovernanceForm.evidence" :max-length="500" show-word-limit
        /></a-form-item>
        <a-form-item label="来源引用类型"><a-input v-model="sourceGovernanceForm.sourceReferenceType" /></a-form-item>
        <a-form-item label="来源引用 ID"><a-input v-model="sourceGovernanceForm.sourceReferenceId" /></a-form-item>
      </a-form>
      <a-alert type="warning">仅“来源不明”可治理为确定来源，确认后不可再次修改。</a-alert>
    </a-modal>
  </TestAssetPage>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
  import { useRoute, useRouter } from 'vue-router';
  import { Message } from '@arco-design/web-vue';
  import dayjs from 'dayjs';

  import MsCard from '@/components/pure/ms-card/index.vue';
  import TestAssetCategoryDrawer from './components/TestAssetCategoryDrawer.vue';
  import TestAssetPage from './components/TestAssetPage.vue';

  import type {
    TestAssetCatalogItem,
    TestAssetCatalogType,
    TestAssetCategory,
    TestAssetCreationSource,
    TestAssetMetadata,
  } from '@/api/modules/ai-execution';
  import {
    assignTestAssetCategory,
    batchAssignTestAssetCategory,
    downloadTestAssetEvidence,
    getTestAssetCatalogDetail,
    getTestAssetMetadata,
    governTestAssetSource,
    listTestAssetCategories,
    pageGlobalAssetCatalog,
    publishTestAssetCatalog,
  } from '@/api/modules/ai-execution';
  import { importLegacyData } from '@/api/modules/test-data-assets';
  import useAppStore from '@/store/modules/app';
  import { downloadByteFile } from '@/utils';
  import { hasAnyPermission } from '@/utils/permission';

  import { CaseManagementRouteEnum } from '@/enums/routeEnum';

  import AssetTable from './components/AssetTable';

  const route = useRoute();
  const appStore = useAppStore();
  const router = useRouter();
  const canAssignCategory = hasAnyPermission(['TEST_ASSET_CATEGORY:ASSIGN']);
  const canGovernSource = hasAnyPermission(['TEST_ASSET_SOURCE:GOVERN']);
  const canImportData = computed(() => hasAnyPermission(['TEST_DATA_ASSET:READ+UPDATE'], ['ORGANIZATION', 'SYSTEM']));
  const importingData = ref('');
  const configs: Record<string, { type: TestAssetCatalogType; title: string; description: string; source: string }> = {
    'datasets': {
      type: 'DATASET',
      title: '测试数据',
      description: '项目 CSV、JSON 和表格测试数据的统一版本与任务引用。',
      source: '/project-management/fileManagement',
    },
    'environments': {
      type: 'ENVIRONMENT',
      title: '测试环境',
      description: '环境元数据的脱敏资产版本；密钥不会进入任务快照。',
      source: '/project-management/environmentManagement',
    },
    'common-steps': {
      type: 'COMMON_STEP',
      title: '公共步骤',
      description: '公共脚本、前后置处理及断言能力的统一资产目录。',
      source: '/project-management/commonScript',
    },
    'apis': {
      type: 'API_DEFINITION',
      title: '接口资产',
      description: '项目接口定义最新版本及其任务引用关系。',
      source: '/api-test/management',
    },
    'evidence': {
      type: 'EVIDENCE',
      title: '执行证据',
      description: '已发布用例执行、执行器引用和缺陷图片证据；暂存文件不计入。',
      source: '/test-assets/business',
    },
    'bugs': {
      type: 'BUG',
      title: '缺陷资产',
      description: '缺陷及其与用例、任务和证据的追溯入口。',
      source: '/bug-management/index',
    },
  };
  const segment = computed(() => route.path.split('/').filter(Boolean).at(-1) || 'datasets');
  const config = computed(() => configs[segment.value] || configs.datasets);
  const assetType = computed(() => config.value.type);
  const loading = ref(false);
  const records = ref<TestAssetCatalogItem[]>([]);
  const error = ref('');
  const total = ref(0);
  const detailVisible = ref(false);
  const detail = ref<TestAssetCatalogItem>();
  const detailMetadata = ref<TestAssetMetadata>();
  const previewVisible = ref(false);
  const previewUrl = ref('');
  const previewText = ref('');
  const categories = ref<TestAssetCategory[]>([]);
  const categoryDrawerVisible = ref(false);
  const selectedAssetIds = ref<string[]>([]);
  const batchCategoryVisible = ref(false);
  const batchCategoryLoading = ref(false);
  const batchCategoryId = ref<string>();
  const sourceGovernanceVisible = ref(false);
  const sourceGovernanceLoading = ref(false);
  const governingAsset = ref<TestAssetCatalogItem>();
  const sourceGovernanceForm = reactive({
    creationSource: 'MANUAL' as Exclude<TestAssetCreationSource, 'UNKNOWN'>,
    evidence: '',
    sourceReferenceType: '',
    sourceReferenceId: '',
  });
  const query = reactive({
    keyword: '',
    status: '',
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
  const sourceMeta = (source?: TestAssetCreationSource) =>
    sourceOptions.find((item) => item.value === source) || sourceOptions.at(-1)!;
  const pagination = computed(() => ({
    current: query.current,
    pageSize: query.pageSize,
    total: total.value,
    showTotal: true,
    showPageSize: true,
  }));
  const formatTime = (value?: number) => (value ? dayjs(value).format('YYYY-MM-DD HH:mm:ss') : '-');

  let listGeneration = 0;
  let detailGeneration = 0;
  async function load() {
    const generation = ++listGeneration;
    const organization = appStore.currentOrgId;
    loading.value = true;
    error.value = '';
    try {
      const result = await pageGlobalAssetCatalog({
        projectId: '',
        assetType: assetType.value,
        keyword: query.keyword.trim() || undefined,
        status: query.status.trim() || undefined,
        creationSources: query.creationSources.length ? query.creationSources : undefined,
        categoryId: query.categoryId,
        includeDescendants: query.includeDescendants,
        current: query.current,
        pageSize: query.pageSize,
      });
      if (organization !== appStore.currentOrgId || generation !== listGeneration) return;
      records.value = result.list || [];
      total.value = result.total || 0;
    } catch {
      if (generation === listGeneration && organization === appStore.currentOrgId)
        error.value = `${config.value.title}加载失败，请检查权限或网络后重试`;
    } finally {
      if (generation === listGeneration && organization === appStore.currentOrgId) loading.value = false;
    }
  }
  async function loadCategories() {
    const organization = appStore.currentOrgId;
    const result = await listTestAssetCategories();
    if (organization === appStore.currentOrgId) categories.value = result;
  }
  async function handleCategoryChanged() {
    await loadCategories();
    await load();
  }
  async function changeCategory(record: TestAssetCatalogItem, categoryId?: string) {
    const previous = record.categoryId;
    try {
      const metadata = await assignTestAssetCategory(record.projectId, record.assetType, record.id, categoryId);
      record.categoryId = metadata.categoryId;
      record.categoryName = metadata.categoryName;
      record.categoryPath = metadata.categoryPath;
    } catch (reason) {
      record.categoryId = previous;
    }
  }
  async function applyBatchCategory() {
    batchCategoryLoading.value = true;
    try {
      const selected = records.value.filter((record) =>
        selectedAssetIds.value.includes(`${record.projectId}:${record.assetType}:${record.id}`)
      );
      const results = await batchAssignTestAssetCategory({
        categoryId: batchCategoryId.value,
        items: selected.map((record) => ({
          projectId: record.projectId,
          assetType: record.assetType,
          assetId: record.id,
        })),
      });
      const failed = results.filter((item) => !item.success);
      if (failed.length) Message.warning(`归类成功 ${results.length - failed.length} 项，失败 ${failed.length} 项`);
      else Message.success(`已归类 ${results.length} 项`);
      batchCategoryVisible.value = false;
      selectedAssetIds.value = [];
      await load();
    } finally {
      batchCategoryLoading.value = false;
    }
  }
  function openSourceGovernance(record: TestAssetCatalogItem) {
    governingAsset.value = record;
    sourceGovernanceForm.creationSource = 'MANUAL';
    sourceGovernanceForm.evidence = '';
    sourceGovernanceForm.sourceReferenceType = '';
    sourceGovernanceForm.sourceReferenceId = '';
    sourceGovernanceVisible.value = true;
  }
  async function applySourceGovernance() {
    const record = governingAsset.value;
    if (!record || !sourceGovernanceForm.evidence.trim()) {
      Message.warning('请填写可审计的来源依据');
      return false;
    }
    sourceGovernanceLoading.value = true;
    try {
      await governTestAssetSource({
        projectId: record.projectId,
        assetType: record.assetType,
        assetId: record.id,
        creationSource: sourceGovernanceForm.creationSource,
        evidence: sourceGovernanceForm.evidence.trim(),
        sourceReferenceType: sourceGovernanceForm.sourceReferenceType.trim() || undefined,
        sourceReferenceId: sourceGovernanceForm.sourceReferenceId.trim() || undefined,
      });
      Message.success('来源治理已记录');
      return true;
    } finally {
      sourceGovernanceLoading.value = false;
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
    query.current = 1;
    query.pageSize = pageSize;
    load();
  }
  async function openDetail(record: TestAssetCatalogItem) {
    const generation = ++detailGeneration;
    const organization = appStore.currentOrgId;
    detail.value = undefined;
    detailMetadata.value = undefined;
    detailVisible.value = true;
    try {
      const [asset, metadata] = await Promise.all([
        getTestAssetCatalogDetail(record.projectId, record.assetType, record.id),
        getTestAssetMetadata(record.projectId, record.assetType, record.id),
      ]);
      if (generation !== detailGeneration || organization !== appStore.currentOrgId || !detailVisible.value) return;
      detail.value = asset;
      detailMetadata.value = metadata;
    } catch {
      if (generation === detailGeneration && organization === appStore.currentOrgId)
        error.value = '资产详情读取失败，请检查权限或网络后重试';
    }
  }
  async function importData(record: TestAssetCatalogItem) {
    if (importingData.value) return;
    const organization = appStore.currentOrgId;
    importingData.value = record.id;
    try {
      const asset = await importLegacyData(record.projectId, record.id);
      if (organization !== appStore.currentOrgId) return;
      Message.success('已导入全局数据，原项目文件保持不变');
      await router.push({ name: 'testAssetDataDetail', params: { dataId: asset.id } });
    } catch {
      if (organization === appStore.currentOrgId)
        Message.error('导入未完成，请核对源文件权限、格式和大小后重试，原文件保持不变。');
    } finally {
      importingData.value = '';
    }
  }
  function openVersions(record: TestAssetCatalogItem) {
    router.push({
      path: '/test-assets/versions',
      query: { projectId: record.projectId, assetType: record.assetType, assetId: record.id },
    });
  }
  function openRelations(record: TestAssetCatalogItem) {
    router.push({
      path: '/test-assets/relations',
      query: { projectId: record.projectId, assetType: record.assetType, assetId: record.id },
    });
  }
  function openSource() {
    router.push(config.value.source);
  }
  function useInTask(record: TestAssetCatalogItem) {
    if (!record.assetVersionId) return;
    router.push({
      name: CaseManagementRouteEnum.CASE_MANAGEMENT_AUTOMATION_EXECUTION,
      query: {
        creating: '1',
        assetType: record.assetType,
        assetId: record.id,
        assetName: record.name,
        assetVersionId: record.assetVersionId,
      },
    });
  }
  async function publishAsset(record: TestAssetCatalogItem) {
    await publishTestAssetCatalog(record.projectId, record.assetType, record.id);
    await load();
  }
  async function downloadEvidence(record: TestAssetCatalogItem) {
    const project = record.projectId;
    const bytes = await downloadTestAssetEvidence(project, record.id);

    downloadByteFile(bytes, record.name || `evidence-${record.id}`);
  }
  let evidenceRequest = 0;
  function clearPreview() {
    ++evidenceRequest;
    previewVisible.value = false;
    if (previewUrl.value) URL.revokeObjectURL(previewUrl.value);
    previewUrl.value = '';
    previewText.value = '';
  }
  async function previewEvidence(record: TestAssetCatalogItem) {
    clearPreview();
    const request = evidenceRequest;
    const project = record.projectId;
    const bytes = await downloadTestAssetEvidence(project, record.id);
    if (request !== evidenceRequest) return;
    const blob = bytes instanceof Blob ? bytes : new Blob([bytes]);
    const textEvidence =
      /\.(txt|log|json|xml|csv|har)$/i.test(record.name || '') ||
      ['text/plain', 'text/csv', 'application/json', 'application/xml', 'text/xml'].includes(blob.type);
    if (textEvidence) {
      const text = (await blob.text()).slice(0, 1_000_000);
      if (request !== evidenceRequest) return;
      previewText.value = text;
    } else previewUrl.value = URL.createObjectURL(blob);
    previewVisible.value = true;
  }
  watch(
    () => [segment.value, appStore.currentOrgId],
    () => {
      ++listGeneration;
      ++detailGeneration;
      records.value = [];
      categories.value = [];
      selectedAssetIds.value = [];
      detail.value = undefined;
      detailMetadata.value = undefined;
      detailVisible.value = false;
      clearPreview();
      query.current = 1;
      loadCategories();
      load();
    }
  );
  onMounted(async () => {
    await loadCategories();
    await load();
  });
  onBeforeUnmount(clearPreview);
</script>

<style scoped lang="less">
  .asset-page-bounded {
    overflow-x: auto;
    min-width: 0;
    max-width: 100%;
  }
  :deep(.arco-card-body) {
    min-width: 0;
    max-width: 100%;
  }
  :deep(.arco-space) {
    max-width: 100%;
    flex-wrap: wrap;
  }
  :deep(.arco-table) {
    max-width: 100%;
  }
  :deep(.asset-category-select .arco-select-view-single) {
    border-color: transparent;
    background: transparent;
    &:hover,
    &.arco-select-view-focus {
      border-color: rgb(var(--primary-5));
      color: rgb(var(--primary-6));
      background: rgb(var(--primary-1));
    }
  }
</style>
