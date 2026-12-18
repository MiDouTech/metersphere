<template>
  <div class="asset-page min-w-0 max-w-full p-4">
    <nav aria-label="用例资产目录视角" class="directory-navigation">
      <router-link
        v-if="projectDirectoryVisible"
        :to="{ name: TestAssetRouteEnum.TEST_ASSET_CASES_PROJECT, query: route.query }"
        :aria-current="!systemView ? 'page' : undefined"
        >项目目录</router-link
      >
      <router-link
        v-if="systemDirectoryVisible"
        :to="{ name: TestAssetRouteEnum.TEST_ASSET_CASES_SYSTEM, query: route.query }"
        :aria-current="systemView ? 'page' : undefined"
        >跨项目用例库（系统目录）</router-link
      >
    </nav>
    <SystemCaseAssets v-if="systemView" />
    <MsCard v-else auto-width simple :min-width="0">
      <div class="asset-layout">
        <aside class="catalog-panel">
          <div class="catalog-heading">
            <h2
              >目录 <span>{{ catalogTotal }}</span></h2
            >
            <a-button
              v-if="canAdd"
              v-visible-permission="{
                code: 'CASE_ASSET_ADD_BUTTON',
                permissions: ['CASE_ASSET:READ+ADD'],
                typeList: ['ORGANIZATION'],
              }"
              v-operable-permission="{
                code: 'CASE_ASSET_ADD_BUTTON',
                permissions: ['CASE_ASSET:READ+ADD'],
                typeList: ['ORGANIZATION'],
              }"
              type="text"
              size="small"
              @click="openCatalogCreate"
              >新建用例项目</a-button
            >
          </div>
          <a-input-search
            v-model="catalogQuery.keyword"
            class="catalog-search"
            allow-clear
            placeholder="搜索目录名称或 ID"
            @search="searchCatalogs"
            @clear="searchCatalogs"
          />
          <a-spin :loading="catalogLoading" class="mt-3 block">
            <a-empty v-if="!catalogs.length" description="暂无用例项目" />
            <div
              v-for="item in catalogs"
              :key="item.id"
              class="catalog-item"
              :class="{ selected: item.id === selectedCatalogId }"
            >
              <button
                type="button"
                class="catalog-name"
                :title="item.name + ' · ID ' + item.id"
                :aria-current="item.id === selectedCatalogId ? 'true' : undefined"
                @click="selectCatalog(item.id)"
              >
                <icon-pushpin v-if="item.pinned" aria-label="已置顶" /> {{ item.name }}
              </button>
              <a-dropdown v-if="canUpdate || canDelete" trigger="click" @click.stop>
                <a-button type="text" size="mini" :aria-label="item.name + '的目录操作'"><icon-more /></a-button>
                <template #content>
                  <a-doption v-if="canUpdate" @click="toggleCatalogPin(item)">{{
                    item.pinned ? '取消置顶' : '置顶（组织）'
                  }}</a-doption>
                  <a-doption
                    v-if="canUpdate"
                    v-operable-permission="{
                      code: 'CASE_ASSET_UPDATE_BUTTON',
                      permissions: ['CASE_ASSET:READ+UPDATE'],
                      typeList: ['ORGANIZATION'],
                    }"
                    @click="openCatalogEdit(item)"
                    >重命名</a-doption
                  >
                  <a-doption
                    v-if="canDelete"
                    v-operable-permission="{
                      code: 'CASE_ASSET_DELETE_BUTTON',
                      permissions: ['CASE_ASSET:READ+DELETE'],
                      typeList: ['ORGANIZATION'],
                    }"
                    class="text-red-6"
                    @click="confirmDeleteCatalog(item)"
                    >删除</a-doption
                  >
                </template>
              </a-dropdown>
            </div>
          </a-spin>
          <a-pagination
            class="mt-3"
            simple
            :current="catalogQuery.current"
            :page-size="catalogQuery.pageSize"
            :total="catalogTotal"
            @change="changeCatalogPage"
          />
        </aside>

        <main class="min-w-0 flex-1">
          <div class="case-heading">
            <h2
              >{{ selectedCatalog?.name || '请选择目录' }}
              <span v-if="selectedCatalogId">{{ caseTotal }} 条用例</span></h2
            >
            <CaseAssetSync :catalog-id="selectedCatalogId" @changed="loadCatalogs" />
          </div>
          <div class="case-toolbar mb-4">
            <div class="asset-toolbar-actions flex gap-2">
              <a-button
                v-if="canAdd"
                v-operable-permission="{
                  code: 'CASE_ASSET_ADD_BUTTON',
                  permissions: ['CASE_ASSET:READ+ADD'],
                  typeList: ['ORGANIZATION'],
                }"
                type="primary"
                :disabled="!selectedCatalogId"
                @click="caseModalVisible = true"
                >新建用例</a-button
              >
              <a-button
                v-if="canImport"
                v-visible-permission="{
                  code: 'CASE_ASSET_IMPORT_BUTTON',
                  permissions: ['CASE_ASSET:READ+IMPORT'],
                  typeList: ['ORGANIZATION'],
                }"
                v-operable-permission="{
                  code: 'CASE_ASSET_IMPORT_BUTTON',
                  permissions: ['CASE_ASSET:READ+IMPORT'],
                  typeList: ['ORGANIZATION'],
                }"
                :disabled="!selectedCatalogId"
                @click="importVisible = true"
                >导入测试用例</a-button
              >
              <a-button :loading="caseLoading" :disabled="!selectedCatalogId" @click="loadCases">刷新</a-button>
              <a-button v-permission="['TEST_ASSET_CATEGORY:MANAGE']" @click="categoryDrawerVisible = true"
                >分类管理</a-button
              >
            </div>
            <div class="case-toolbar-search">
              <a-input-search
                v-model="caseQuery.keyword"
                class="w-[218px]"
                allow-clear
                placeholder="搜索用例 ID 或名称"
                @search="searchCases"
                @clear="searchCases"
              />
              <a-button
                :type="showFilters || hasFilters ? 'outline' : 'secondary'"
                :aria-expanded="showFilters"
                @click="showFilters = !showFilters"
              >
                <icon-filter />{{ hasFilters ? '已筛选' : '筛选' }}
              </a-button>
              <a-checkbox v-model="expandedColumns">更多列</a-checkbox>
            </div>
          </div>
          <div v-if="showFilters" class="filters">
            <a-select
              v-model="caseQuery.creationSources"
              multiple
              allow-clear
              class="w-[200px]"
              placeholder="建立方式"
              @change="searchCases"
            >
              <a-option v-for="item in sourceOptions" :key="item.value" :value="item.value">{{ item.label }}</a-option>
            </a-select>
            <a-tree-select
              v-model="caseQuery.assetCategoryId"
              allow-clear
              allow-search
              class="w-[200px]"
              :data="assetCategories"
              :field-names="{ key: 'id', title: 'name', children: 'children' }"
              placeholder="资产分类"
              @change="searchCases"
            />
            <a-checkbox v-model="caseQuery.includeAssetCategoryDescendants" @change="searchCases">含子分类</a-checkbox>
            <a-button type="text" @click="resetFilters">重置筛选</a-button>
          </div>
          <a-space class="batch-actions" wrap>
            <span v-if="selectedAssetIds.length">已选择 {{ selectedAssetIds.length }} 条（当前页）</span>
            <CaseAssetBatchActions
              :catalog-id="selectedCatalogId"
              :ids="selectedAssetIds"
              :categories="assetCategories"
              @changed="loadCases"
            />
            <a-button
              v-if="canExport && selectedAssetIds.length"
              v-operable-permission="{
                code: 'CASE_ASSET_EXPORT_BUTTON',
                permissions: ['CASE_ASSET:READ+EXPORT'],
                typeList: ['ORGANIZATION'],
              }"
              :disabled="!selectedAssetIds.length || exportBusy"
              :loading="exportBusy"
              @click="exportSelectedAssets"
              >导出</a-button
            >
            <a-button v-if="exportTask?.state === 'SUCCEEDED'" @click="downloadExportResult">下载导出文件</a-button>
            <span v-if="exportTask"
              >导出任务：{{ exportTask.state }} {{ exportTask.message || '' }} {{ exportTask.traceId || '' }}</span
            >
          </a-space>
          <a-alert v-if="caseFailed" type="error">
            用例读取失败，请检查网络和目录权限。<a-link @click="loadCases">重试</a-link>
          </a-alert>
          <a-empty
            v-else-if="!caseLoading && !cases.length"
            :description="
              !selectedCatalogId
                ? '请选择目录'
                : hasFilters || caseQuery.keyword
                ? '没有符合条件的用例'
                : '当前目录暂无用例'
            "
            class="py-12"
          />
          <AssetTable
            v-show="caseLoading || cases.length > 0"
            v-model:selected-keys="selectedAssetIds"
            table-key="cases-1"
            :row-selection="{ type: 'checkbox', showCheckedAll: true }"
            class="case-list"
            :data="cases"
            :loading="caseLoading"
            :pagination="casePagination"
            row-key="id"
            @page-change="changeCasePage"
            @page-size-change="changeCasePageSize"
          >
            <template #empty
              ><a-empty :description="selectedCatalogId ? '当前目录暂无资产用例' : '请先选择用例项目'"
            /></template>
            <template #columns>
              <a-table-column v-if="expandedColumns" title="用例 ID" data-index="id" :width="205" ellipsis tooltip>
                <template #cell="{ record }"
                  ><a-link @click="viewCase(record)">{{ record.id }}</a-link></template
                >
              </a-table-column>
              <a-table-column title="用例名称" data-index="name" :width="300">
                <template #cell="{ record }"
                  ><button type="button" class="case-title" :title="record.name" @click="viewCase(record)">{{
                    record.name
                  }}</button></template
                >
              </a-table-column>
              <a-table-column title="等级" data-index="priority" :width="80"
                ><template #cell="{ record }">{{ getPriority(record) }}</template></a-table-column
              >
              <a-table-column v-if="expandedColumns" title="标签" data-index="tags" :width="160"
                ><template #cell="{ record }"
                  ><a-space wrap
                    ><a-tag v-for="tag in record.tags || []" :key="tag">{{ tag }}</a-tag></a-space
                  ></template
                ></a-table-column
              >
              <a-table-column v-if="expandedColumns" title="建立方式" data-index="creationSource" :width="120">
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
              <a-table-column title="资产分类" data-index="assetCategoryPath" :width="160">
                <template #cell="{ record }">
                  <a-tree-select
                    v-if="canAssignAssetCategory"
                    v-model="record.assetCategoryId"
                    class="asset-category-select w-full"
                    placeholder="未分类"
                    allow-clear
                    allow-search
                    :data="assetCategories"
                    :field-names="{ key: 'id', title: 'name', children: 'children' }"
                    @click.stop
                    @change="(value) => changeCaseCategory(record, value as string | undefined)"
                  >
                    <template #label
                      ><a-tooltip :content="record.assetCategoryPath || '未分类'">{{
                        record.assetCategoryPath || '未分类'
                      }}</a-tooltip></template
                    >
                  </a-tree-select>
                  <a-tooltip v-else :content="record.assetCategoryPath || '未分类'">
                    <span>{{ record.assetCategoryPath || '未分类' }}</span>
                  </a-tooltip>
                </template>
              </a-table-column>
              <a-table-column title="引用项目" data-index="referencedProjectCount" :width="110">
                <template #cell="{ record }">
                  <a-link v-if="record.referencedProjectCount" @click="openReferencedProjects(record)"
                    >{{ record.referencedProjectCount }} 个项目</a-link
                  >
                  <span v-else>—</span>
                </template>
              </a-table-column>
              <a-table-column
                v-if="expandedColumns"
                title="更新人"
                data-index="updateUserName"
                :width="110"
                ellipsis
                tooltip
              />
              <a-table-column v-if="expandedColumns" data-index="updateTime" title="更新时间" :width="165"
                ><template #cell="{ record }">{{ formatTime(record.updateTime) }}</template></a-table-column
              >
              <a-table-column v-if="canDelete" title="操作" :width="90" fixed="right"
                ><template #cell="{ record }"
                  ><a-link
                    v-operable-permission="{
                      code: 'CASE_ASSET_DELETE_BUTTON',
                      permissions: ['CASE_ASSET:READ+DELETE'],
                      typeList: ['ORGANIZATION'],
                    }"
                    status="danger"
                    @click="confirmDeleteCase(record)"
                    >删除</a-link
                  ></template
                ></a-table-column
              >
            </template>
          </AssetTable>
        </main>
      </div>
    </MsCard>

    <a-modal
      v-model:visible="catalogModalVisible"
      :title="editingCatalog ? '重命名用例项目' : '新建用例项目'"
      @before-ok="saveCatalog"
      @ok="loadCatalogs"
    >
      <a-form :model="{ catalogName }" layout="vertical"
        ><a-form-item label="目录名称" required
          ><a-input v-model="catalogName" :max-length="255" show-word-limit /></a-form-item
      ></a-form>
      <a-alert v-if="!editingCatalog">用例项目仅是资产分类目录，不会创建业务项目。</a-alert>
    </a-modal>
    <a-modal v-model:visible="caseModalVisible" title="新建资产用例" @ok="saveCase">
      <a-form :model="caseForm" layout="vertical">
        <a-form-item label="用例名称" required><a-input v-model="caseForm.name" /></a-form-item>
        <a-form-item label="编辑模式"
          ><a-radio-group v-model="caseForm.caseEditType"
            ><a-radio value="STEP">步骤</a-radio><a-radio value="TEXT">文本</a-radio></a-radio-group
          ></a-form-item
        >
        <a-form-item label="前置条件"><a-textarea v-model="caseForm.prerequisite" /></a-form-item>
        <a-form-item :label="caseForm.caseEditType === 'STEP' ? '用例步骤（JSON/文本）' : '用例描述'"
          ><a-textarea v-model="caseForm.body" :auto-size="{ minRows: 4, maxRows: 10 }"
        /></a-form-item>
        <a-form-item label="预期结果"><a-textarea v-model="caseForm.expectedResult" /></a-form-item>
      </a-form>
    </a-modal>
    <CaseAssetFileImport v-model:visible="importVisible" :catalog-id="selectedCatalogId" @success="loadCases" />
    <TestAssetCategoryDrawer
      v-model:visible="categoryDrawerVisible"
      @changed="
        async () => {
          assetCategories = await listTestAssetCategories();
          await loadCases();
        }
      "
    />
    <a-modal v-model:visible="referencedVisible" title="已引用项目" :footer="false">
      <AssetTable
        table-key="cases-2"
        :data="referencedProjects"
        :loading="referencedLoading"
        :pagination="referencedPagination"
        row-key="id"
        @page-change="changeReferencedPage"
      >
        <template #columns
          ><a-table-column title="项目名称" data-index="name" /><a-table-column title="项目 ID" data-index="id"
        /></template>
      </AssetTable>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
  import { computed, onUnmounted, reactive, ref, watch } from 'vue';
  import { useRoute, useRouter } from 'vue-router';
  import { Message, Modal } from '@arco-design/web-vue';
  import dayjs from 'dayjs';

  import MsCard from '@/components/pure/ms-card/index.vue';
  import CaseAssetBatchActions from './components/CaseAssetBatchActions.vue';
  import CaseAssetFileImport from './components/CaseAssetFileImport.vue';
  import CaseAssetSync from './components/CaseAssetSync.vue';
  import SystemCaseAssets from './components/SystemCaseAssets.vue';
  import TestAssetCategoryDrawer from './components/TestAssetCategoryDrawer.vue';

  import {
    assignTestAssetCategory,
    listTestAssetCategories,
    type TestAssetCategory,
    type TestAssetCreationSource,
  } from '@/api/modules/ai-execution';
  import {
    type AssetExportTask,
    type CaseAssetCatalog,
    createCaseAsset,
    createCaseAssetCatalog,
    deleteCaseAsset,
    deleteCaseAssetCatalog,
    downloadAssetExport,
    getAssetExportColumns,
    getAssetExportTask,
    getCaseAssetList,
    getCaseAssetReferencedProjects,
    pageCaseAssetCatalogs,
    setCaseAssetCatalogPinned,
    startAssetExport,
    updateCaseAssetCatalog,
  } from '@/api/modules/case-management/featureCase';
  import { hasAnyPermission, hasPageVisible, hasRouteVisible } from '@/utils/permission';

  import type { CaseManagementTable } from '@/models/caseManagement/featureCase';
  import { TestAssetRouteEnum } from '@/enums/routeEnum';

  import AssetTable from './components/AssetTable';

  const router = useRouter();
  const route = useRoute();
  const systemView = computed(() => route.name === TestAssetRouteEnum.TEST_ASSET_CASES_SYSTEM);
  const projectDirectoryVisible = computed(
    () => hasPageVisible('TEST_ASSET_CASE_PROJECT_TAB') && hasRouteVisible('testAssetCasesProject')
  );
  const systemDirectoryVisible = computed(
    () => hasPageVisible('TEST_ASSET_CASE_SYSTEM_TAB') && hasRouteVisible('testAssetCasesSystem')
  );
  const canAdd = hasAnyPermission(['CASE_ASSET:READ+ADD']);
  const canExport = hasAnyPermission(['CASE_ASSET:READ+EXPORT']);
  const selectedAssetIds = ref<string[]>([]);
  const exportTask = ref<AssetExportTask>();
  const exportBusy = ref(false);
  let exportTimer: ReturnType<typeof setTimeout> | undefined;
  const canUpdate = hasAnyPermission(['CASE_ASSET:READ+UPDATE']);
  const canDelete = hasAnyPermission(['CASE_ASSET:READ+DELETE']);
  const canImport = hasAnyPermission(['CASE_ASSET:READ+IMPORT']);
  const canAssignAssetCategory = hasAnyPermission(['TEST_ASSET_CATEGORY:ASSIGN']);
  const categoryDrawerVisible = ref(false);
  const catalogLoading = ref(false);
  const expandedColumns = ref(false);
  const showFilters = ref(false);
  const caseLoading = ref(false);
  const catalogs = ref<CaseAssetCatalog[]>([]);
  const catalogTotal = ref(0);
  const selectedCatalogId = ref('');
  const cases = ref<CaseManagementTable[]>([]);
  const caseTotal = ref(0);
  const catalogQuery = reactive({ current: 1, pageSize: 12, keyword: '' });
  const caseQuery = reactive({
    current: 1,
    pageSize: 20,
    keyword: '',
    creationSources: [] as TestAssetCreationSource[],
    assetCategoryId: undefined as string | undefined,
    includeAssetCategoryDescendants: true,
  });
  const assetCategories = ref<TestAssetCategory[]>([]);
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
  const selectedCatalog = computed(() => catalogs.value.find((item) => item.id === selectedCatalogId.value));
  const casePagination = computed(() => ({
    current: caseQuery.current,
    pageSize: caseQuery.pageSize,
    total: caseTotal.value,
    showTotal: true,
    showPageSize: true,
  }));
  const catalogModalVisible = ref(false);
  const editingCatalog = ref<CaseAssetCatalog>();
  const catalogName = ref('');
  const caseModalVisible = ref(false);
  const importVisible = ref(false);
  const referencedVisible = ref(false);
  const referencedLoading = ref(false);
  const referencedCaseId = ref('');
  const referencedProjects = ref<Array<{ id: string; name: string }>>([]);
  const referencedQuery = reactive({ current: 1, pageSize: 20, total: 0 });
  const referencedPagination = computed(() => ({
    current: referencedQuery.current,
    pageSize: referencedQuery.pageSize,
    total: referencedQuery.total,
  }));
  const caseForm = reactive({
    name: '',
    caseEditType: 'STEP' as 'STEP' | 'TEXT',
    prerequisite: '',
    body: '',
    expectedResult: '',
  });
  const formatTime = (value?: number | string) => (value ? dayjs(value).format('YYYY-MM-DD HH:mm:ss') : '-');
  const getPriority = (record: CaseManagementTable) =>
    record.priority ||
    record.customFields?.find((field: any) => field.internalFieldKey === 'functional_priority')?.value ||
    record.customFields?.find((field: any) => field.internalFieldKey === 'functional_priority')?.defaultValue ||
    '-';
  let projectActive = true;
  const caseFailed = ref(false);
  let caseLoadSequence = 0;
  async function loadCases() {
    if (systemView.value || !projectActive) return;
    const sequence = ++caseLoadSequence;
    const catalogId = selectedCatalogId.value;
    caseFailed.value = false;
    selectedAssetIds.value = [];
    if (!selectedCatalogId.value) {
      cases.value = [];
      caseTotal.value = 0;
      return;
    }
    caseLoading.value = true;
    try {
      const result = await getCaseAssetList({
        catalogId,
        ...caseQuery,
        keyword: caseQuery.keyword.trim() || undefined,
      });
      if (!projectActive || systemView.value || sequence !== caseLoadSequence || catalogId !== selectedCatalogId.value)
        return;
      cases.value = result.list || [];
      caseTotal.value = result.total || 0;
    } catch {
      if (!projectActive || systemView.value || sequence !== caseLoadSequence || catalogId !== selectedCatalogId.value)
        return;
      cases.value = [];
      caseTotal.value = 0;
      caseFailed.value = true;
    } finally {
      if (sequence === caseLoadSequence) caseLoading.value = false;
    }
  }
  async function pollAssetExport() {
    if (!exportTask.value) return;
    try {
      exportTask.value = await getAssetExportTask(exportTask.value.taskId);
      if (['SUCCEEDED', 'FAILED', 'EXPIRED', 'STOPPED'].includes(exportTask.value.state)) {
        exportBusy.value = false;
        return;
      }
      exportTimer = setTimeout(pollAssetExport, 2500);
    } catch {
      exportBusy.value = false;
      Message.error('无法读取导出任务，请稍后重新查询');
    }
  }
  async function exportSelectedAssets() {
    if (!selectedCatalogId.value || !selectedAssetIds.value.length || exportBusy.value) return;
    exportBusy.value = true;
    try {
      const fields = await getAssetExportColumns(selectedCatalogId.value);
      const headers = (values: Record<string, string>) => Object.entries(values).map(([id, name]) => ({ id, name }));
      exportTask.value = await startAssetExport(selectedCatalogId.value, {
        selectAll: false,
        selectIds: [...selectedAssetIds.value],
        requestId: crypto.randomUUID(),
        systemFields: headers(fields.systemColumns),
        customFields: headers(fields.customColumns),
        otherFields: headers(fields.otherColumns),
      });
      await pollAssetExport();
    } catch {
      exportBusy.value = false;
    }
  }
  async function downloadExportResult() {
    if (!exportTask.value) return;
    const blob = await downloadAssetExport(exportTask.value.taskId);
    const url = URL.createObjectURL(blob as Blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `用例资产.${exportTask.value.fileType === 'zip' ? 'zip' : 'xlsx'}`;
    link.click();
    URL.revokeObjectURL(url);
  }
  onUnmounted(() => clearTimeout(exportTimer));
  async function changeCaseCategory(record: CaseManagementTable, categoryId?: string) {
    const previous = record.assetCategoryId;
    try {
      const metadata = await assignTestAssetCategory(record.projectId, 'CASE', record.refId || record.id, categoryId);
      record.assetCategoryId = metadata.categoryId;
      record.assetCategoryName = metadata.categoryName;
      record.assetCategoryPath = metadata.categoryPath;
    } catch {
      record.assetCategoryId = previous;
    }
  }
  const pinLoading = ref(false);
  let catalogSequence = 0;
  async function loadCatalogs() {
    if (systemView.value || !projectActive) return;
    const token = ++catalogSequence;
    catalogLoading.value = true;
    try {
      const result = await pageCaseAssetCatalogs({
        ...catalogQuery,
        keyword: catalogQuery.keyword.trim() || undefined,
      });
      if (!projectActive || systemView.value || token !== catalogSequence) return;
      catalogs.value = result.list || [];
      catalogTotal.value = result.total || 0;
      if (!catalogs.value.some((item) => item.id === selectedCatalogId.value)) {
        selectedCatalogId.value = catalogs.value[0]?.id || '';
        caseQuery.current = 1;
      }
      await loadCases();
    } finally {
      if (token === catalogSequence) catalogLoading.value = false;
    }
  }
  async function toggleCatalogPin(item: CaseAssetCatalog) {
    if (pinLoading.value) return;
    pinLoading.value = true;
    try {
      await setCaseAssetCatalogPinned(item.id, !item.pinned);
      catalogQuery.current = 1;
      await loadCatalogs();
    } finally {
      pinLoading.value = false;
    }
  }
  function searchCatalogs() {
    catalogQuery.current = 1;
    loadCatalogs();
  }
  function changeCatalogPage(current: number) {
    catalogQuery.current = current;
    loadCatalogs();
  }
  function selectCatalog(id: string) {
    selectedCatalogId.value = id;
    caseQuery.current = 1;
    loadCases();
  }
  function searchCases() {
    caseQuery.current = 1;
    loadCases();
  }
  const hasFilters = computed(() => Boolean(caseQuery.assetCategoryId || caseQuery.creationSources?.length));
  function resetFilters() {
    caseQuery.creationSources = [];
    caseQuery.assetCategoryId = undefined;
    caseQuery.includeAssetCategoryDescendants = true;
    searchCases();
  }
  function changeCasePage(current: number) {
    caseQuery.current = current;
    loadCases();
  }
  function changeCasePageSize(pageSize: number) {
    caseQuery.current = 1;
    caseQuery.pageSize = pageSize;
    loadCases();
  }
  function openCatalogCreate() {
    editingCatalog.value = undefined;
    catalogName.value = '';
    catalogModalVisible.value = true;
  }
  function openCatalogEdit(item: CaseAssetCatalog) {
    editingCatalog.value = item;
    catalogName.value = item.name;
    catalogModalVisible.value = true;
  }
  async function saveCatalog() {
    if (!catalogName.value.trim()) {
      Message.warning('请输入目录名称');
      return false;
    }
    if (editingCatalog.value) await updateCaseAssetCatalog(editingCatalog.value.id, catalogName.value.trim());
    else await createCaseAssetCatalog(catalogName.value.trim());
    Message.success('保存成功');
    return true;
  }
  function confirmDeleteCatalog(item: CaseAssetCatalog) {
    Modal.warning({
      title: '删除用例项目',
      content: '仅空目录可删除，删除不会影响业务项目。',
      hideCancel: false,
      onOk: async () => {
        await deleteCaseAssetCatalog(item.id);
        await loadCatalogs();
      },
    });
  }
  async function saveCase() {
    if (!caseForm.name.trim()) {
      Message.warning('请输入用例名称');
      return false;
    }
    const created = await createCaseAsset({
      catalogId: selectedCatalogId.value,
      name: caseForm.name.trim(),
      caseEditType: caseForm.caseEditType,
      prerequisite: caseForm.prerequisite,
      steps: caseForm.caseEditType === 'STEP' ? caseForm.body : '',
      textDescription: caseForm.caseEditType === 'TEXT' ? caseForm.body : '',
      expectedResult: caseForm.expectedResult,
    });
    Object.assign(caseForm, { name: '', caseEditType: 'STEP', prerequisite: '', body: '', expectedResult: '' });
    Message.success('资产用例已创建');
    await router.push({
      name: TestAssetRouteEnum.TEST_ASSET_CASE_DETAIL,
      params: { catalogId: selectedCatalogId.value, caseId: created.id },
    });
    return true;
  }
  function viewCase(record: CaseManagementTable) {
    router.push({
      name: TestAssetRouteEnum.TEST_ASSET_CASE_DETAIL,
      params: { catalogId: selectedCatalogId.value, caseId: record.id },
      query: { keyword: caseQuery.keyword, page: String(caseQuery.current) },
    });
  }
  function confirmDeleteCase(record: CaseManagementTable) {
    Modal.warning({
      title: '删除资产用例',
      content: '删除后不能再被新导入；已创建的项目副本和历史测试计划不受影响。',
      hideCancel: false,
      onOk: async () => {
        await deleteCaseAsset(selectedCatalogId.value, record.id);
        await loadCases();
      },
    });
  }
  async function loadReferencedProjects() {
    referencedLoading.value = true;
    try {
      const result = await getCaseAssetReferencedProjects(
        selectedCatalogId.value,
        referencedCaseId.value,
        referencedQuery.current,
        referencedQuery.pageSize
      );
      referencedProjects.value = result.list || [];
      referencedQuery.total = result.total || 0;
    } finally {
      referencedLoading.value = false;
    }
  }
  function openReferencedProjects(record: CaseManagementTable) {
    referencedCaseId.value = record.id;
    referencedQuery.current = 1;
    referencedVisible.value = true;
    loadReferencedProjects();
  }
  function changeReferencedPage(current: number) {
    referencedQuery.current = current;
    loadReferencedProjects();
  }
  let projectGeneration = 0;
  watch(
    systemView,
    async (isSystem) => {
      const token = ++projectGeneration;
      ++catalogSequence;
      ++caseLoadSequence;
      catalogLoading.value = false;
      caseLoading.value = false;
      if (isSystem) return;
      const categories = await listTestAssetCategories();
      if (!projectActive || token !== projectGeneration || systemView.value) return;
      assetCategories.value = categories;
      await loadCatalogs();
    },
    { immediate: true }
  );
  onUnmounted(() => {
    projectActive = false;
    ++projectGeneration;
    ++catalogSequence;
    ++caseLoadSequence;
  });
</script>

<style scoped lang="less">
  .directory-navigation {
    display: flex;
    gap: 24px;
    margin-bottom: 16px;
    border-bottom: 1px solid var(--color-neutral-3);
  }
  .directory-navigation a {
    position: relative;
    padding: 12px 4px;
    text-decoration: none;
    color: var(--color-text-2);
  }
  .directory-navigation a[aria-current='page'] {
    color: rgb(var(--primary-6));
  }
  .directory-navigation a[aria-current='page']::after {
    content: '';
    position: absolute;
    inset: auto 0 0;
    border-bottom: 3px solid currentcolor;
  }
  .directory-navigation a:focus-visible {
    outline: 2px solid rgb(var(--primary-6));
    outline-offset: 2px;
  }
  .asset-page :deep(.ms-card-container),
  .asset-page :deep(.arco-spin),
  .asset-page :deep(.arco-scrollbar) {
    min-width: 0;
    max-width: 100%;
  }
  .asset-page {
    container-type: inline-size;
  }
  .asset-layout {
    display: flex;
    gap: 24px;
  }
  .catalog-panel {
    padding-right: 20px;
    width: clamp(222px, 19vw, 270px);
    border-right: 1px solid var(--color-neutral-3);
    flex: none;
  }
  .catalog-heading,
  .case-heading,
  .case-toolbar,
  .case-toolbar-search,
  .filters,
  .asset-toolbar-actions {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 10px;
  }
  .catalog-heading,
  .case-heading,
  .case-toolbar {
    justify-content: space-between;
    margin-bottom: 16px;
  }
  .catalog-heading,
  .case-heading {
    min-height: 32px;
  }
  h2 {
    font-size: 16px;
    font-weight: 600;
    line-height: 1.5;
    overflow-wrap: anywhere;
  }
  h2 span {
    margin-left: 6px;
    font-size: 13px;
    font-weight: 400;
    white-space: nowrap;
    color: var(--color-text-3);
  }
  .catalog-item {
    display: flex;
    align-items: center;
    margin-bottom: 4px;
    padding-right: 4px;
    border-radius: 6px;
    gap: 4px;
  }
  .catalog-item:hover {
    background: var(--color-fill-2);
  }
  .catalog-item.selected {
    color: rgb(var(--primary-6));
    background: rgb(var(--primary-1));
  }
  .catalog-item.selected .catalog-name {
    font-weight: 600;
  }
  .catalog-name,
  .case-title {
    border: none;
    text-align: left;
    white-space: normal;
    color: inherit;
    background: transparent;
    cursor: pointer;
    line-height: 1.6;
    overflow-wrap: anywhere;
  }
  .catalog-name {
    padding: 10px 12px;
    min-width: 0;
    font-size: 14px;
    flex: 1;
  }
  .case-title {
    display: block;
    overflow: hidden;
    padding: 0;
    max-height: 3.2em;
    font-size: 14px;
  }
  .case-title:hover {
    text-decoration: underline;
    color: rgb(var(--primary-6));
  }
  .case-toolbar-search :deep(.arco-input-wrapper) {
    max-width: 100%;
  }
  .filters {
    margin-bottom: 12px;
    padding: 12px;
    border-radius: 6px;
    background: var(--color-fill-1);
  }
  .batch-actions :deep(.arco-btn) {
    margin-bottom: 12px;
  }
  .case-list :deep(.arco-select-view-single) {
    border-color: transparent;
    background: transparent;
  }
  .case-list :deep(.arco-table-th) {
    background: var(--color-fill-1);
  }
  .batch-actions:not(:has(button, span)) {
    display: none;
  }
  .case-list :deep(.arco-select-view-single:hover) {
    background: var(--color-fill-2);
  }
  @container (max-width: 910px) {
    .asset-layout {
      flex-direction: column;
      gap: 16px;
    }
    .catalog-panel {
      overflow: auto;
      padding-right: 0;
      width: 100%;
      max-height: 240px;
      border-right: none;
    }
    .case-toolbar-search {
      width: 100%;
    }
  }
  @media (max-width: 1100px) {
    .asset-layout {
      flex-direction: column;
      gap: 16px;
    }
    .catalog-panel {
      overflow: auto;
      padding-right: 0;
      width: 100%;
      max-height: 240px;
      border-right: none;
    }
  }
</style>
