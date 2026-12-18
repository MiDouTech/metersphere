<template>
  <div class="selector-layout">
    <aside class="catalogs">
      <a-radio-group v-if="canBrowseLibrary" v-model="byPlatform" type="button" class="mb-2" @change="switchDirectory">
        <a-radio :value="true">平台与模块</a-radio>
        <a-radio :value="false">项目目录</a-radio>
      </a-radio-group>
      <template v-if="byPlatform">
        <a-spin :loading="treeLoading" class="block">
          <a-alert v-if="treeFailed" type="error">目录读取失败 <a-link @click="loadTree">重试</a-link></a-alert>
          <a-tree v-else :data="tree" :selected-keys="[selectedKey]" block-node @select="selectDirectory" />
        </a-spin>
      </template>
      <template v-else>
        <a-input-search
          v-model="catalogQuery.keyword"
          allow-clear
          placeholder="搜索用例项目"
          @search="changeCatalogPage(1)"
          @clear="changeCatalogPage(1)"
        />
        <a-alert v-if="treeFailed" type="error">目录读取失败 <a-link @click="loadCatalogs">重试</a-link></a-alert>
        <a-spin :loading="catalogLoading" class="mt-2 block">
          <button
            v-for="item in catalogs"
            :key="item.id"
            type="button"
            class="catalog"
            :aria-pressed="item.id === catalogId"
            @click="selectCatalog(item.id)"
          >
            <span class="name">{{ item.name }}</span>
            <span class="id">{{ item.id }}</span>
          </button>
        </a-spin>
        <a-pagination
          simple
          :current="catalogQuery.current"
          :page-size="catalogQuery.pageSize"
          :total="catalogTotal"
          @change="changeCatalogPage"
        />
      </template>
    </aside>
    <main class="min-w-0 flex-1">
      <div class="mb-2 flex items-center gap-2">
        <a-input-search
          v-model="caseQuery.keyword"
          class="w-[260px]"
          allow-clear
          placeholder="搜索用例 ID 或名称"
          @search="searchCases"
          @clear="searchCases"
        />
        <span class="text-sm text-[var(--color-text-3)]">已选 {{ selectedMap.size }} / {{ max }} 条</span>
      </div>
      <a-alert v-if="caseFailed" type="error">用例读取失败 <a-link @click="loadCases">重试</a-link></a-alert>
      <a-table
        v-else
        v-model:selected-keys="pageSelectedKeys"
        row-key="id"
        :data="cases"
        :loading="caseLoading"
        :row-selection="rowSelection"
        :pagination="pagination"
        @selection-change="changeSelection"
        @page-change="changePage"
      >
        <template #columns>
          <a-table-column
            v-if="byPlatform"
            title="来源项目目录"
            data-index="assetCatalogName"
            :width="160"
            ellipsis
            tooltip
          />
          <a-table-column v-else title="用例 ID" data-index="id" :width="190" ellipsis tooltip />
          <a-table-column title="用例名称" ellipsis tooltip>
            <template #cell="{ record }">
              <router-link
                v-if="record.assetCatalogId && canPreview"
                target="_blank"
                rel="noopener"
                :to="{
                  name: TestAssetRouteEnum.TEST_ASSET_CASE_DETAIL,
                  params: { catalogId: record.assetCatalogId, caseId: record.id },
                }"
              >
                {{ record.name }}
              </router-link>
              <span v-else>{{ record.name }}</span>
            </template>
          </a-table-column>
          <a-table-column title="已引用项目" :width="120"
            ><template #cell="{ record }">{{ record.referencedProjectCount || 0 }}</template></a-table-column
          >
        </template>
      </a-table>
      <div v-if="selectedMap.size" class="selected-box">
        <a-tag v-for="item in selectedItems" :key="item.id" closable @close="remove(item.id)"
          >{{ item.assetCatalogName ? item.assetCatalogName + ' / ' : '' }}{{ item.name }}</a-tag
        >
      </div>
    </main>
  </div>
</template>

<script setup lang="ts">
  import { computed, onMounted, reactive, ref, watch } from 'vue';
  import { Message } from '@arco-design/web-vue';

  import { type AssetSystem, getAssetSystems } from '@/api/modules/case-management/assetSystems';
  import type { CaseAssetCatalog } from '@/api/modules/case-management/featureCase';
  import {
    getCaseAssetList,
    getCaseAssetOptions,
    pageCaseAssetCatalogs,
  } from '@/api/modules/case-management/featureCase';
  import { hasAnyPermission, hasPageVisible, hasRouteVisible } from '@/utils/permission';

  import type { CaseManagementTable } from '@/models/caseManagement/featureCase';
  import { TestAssetRouteEnum } from '@/enums/routeEnum';

  import assetDirectory from './directory';

  const props = withDefaults(
    defineProps<{
      selectedIds?: string[];
      max?: number;
      mode?: 'single' | 'multiple';
      targetProjectId?: string;
      scene?: string;
    }>(),
    { selectedIds: () => [], max: 500, mode: 'multiple', scene: 'PROJECT_IMPORT' }
  );
  const emit = defineEmits<{ (e: 'change', ids: string[], items: CaseManagementTable[]): void }>();
  const canBrowseLibrary = computed(
    () =>
      hasAnyPermission(['CASE_ASSET:READ']) &&
      hasPageVisible('TEST_ASSET_CASE_SYSTEM_TAB') &&
      hasRouteVisible('testAssetCasesSystem')
  );
  const canPreview = computed(() => hasRouteVisible(TestAssetRouteEnum.TEST_ASSET_CASE_DETAIL));
  const byPlatform = ref(canBrowseLibrary.value && props.scene === 'PROJECT_IMPORT');
  const systems = ref<AssetSystem[]>([]);
  const unclassifiedCount = ref(0);
  const selectedKey = ref('__all__');
  const tree = computed(() => assetDirectory(systems.value, unclassifiedCount.value));
  const treeLoading = ref(false);
  const treeFailed = ref(false);
  const caseFailed = ref(false);
  let directorySequence = 0;
  let caseSequence = 0;
  const catalogs = ref<CaseAssetCatalog[]>([]);
  const catalogTotal = ref(0);
  const catalogId = ref('');
  const catalogLoading = ref(false);
  const cases = ref<CaseManagementTable[]>([]);
  const caseTotal = ref(0);
  const caseLoading = ref(false);
  const catalogQuery = reactive({ current: 1, pageSize: 10, keyword: '' });
  const caseQuery = reactive({ current: 1, pageSize: 10, keyword: '' });
  const selectedMap = reactive(new Map<string, CaseManagementTable & { assetCatalogName?: string }>());
  const selectedItems = computed(() => Array.from(selectedMap.values()));
  const max = computed(() => (props.mode === 'single' ? 1 : props.max));
  const pageSelectedKeys = computed({
    get: () => cases.value.filter((item) => selectedMap.has(item.id)).map((item) => item.id),
    set: () => undefined,
  });
  const rowSelection = computed<any>(() => ({
    type: props.mode === 'single' ? 'radio' : 'checkbox',
    showCheckedAll: props.mode !== 'single',
  }));
  const pagination = computed(() => ({
    current: caseQuery.current,
    pageSize: caseQuery.pageSize,
    total: caseTotal.value,
    showTotal: true,
  }));
  async function loadCases() {
    const request = ++caseSequence;
    caseFailed.value = false;
    if (byPlatform.value ? treeFailed.value || treeLoading.value || !canBrowseLibrary.value : !catalogId.value) {
      caseLoading.value = false;
      cases.value = [];
      caseTotal.value = 0;
      return;
    }
    caseLoading.value = true;
    cases.value = [];
    try {
      const key = selectedKey.value;
      const system = systems.value.find((item) => item.id === key || item.modules.some((m) => m.id === key));
      const result = await getCaseAssetList({
        ...(byPlatform.value
          ? {
              dimension: 'SYSTEM',
              systemId: system?.id,
              systemModuleId: system?.modules.find((m) => m.id === key)?.id,
              unclassifiedSystem: key === '__unclassified__',
            }
          : { catalogId: catalogId.value }),
        targetProjectId: props.targetProjectId,
        scene: props.scene,
        ...caseQuery,
        keyword: caseQuery.keyword.trim() || undefined,
      });
      if (request !== caseSequence) return;
      cases.value = result.list || [];
      caseTotal.value = result.total || 0;
      cases.value.forEach((item) => {
        if (props.selectedIds.includes(item.id) && !selectedMap.has(item.id)) selectedMap.set(item.id, item);
      });
    } catch {
      if (request !== caseSequence) return;
      cases.value = [];
      caseTotal.value = 0;
      caseFailed.value = true;
    } finally {
      if (request === caseSequence) caseLoading.value = false;
    }
  }
  function searchCases() {
    caseQuery.current = 1;
    loadCases();
  }
  function selectDirectory(keys: Array<string | number>) {
    selectedKey.value = String(keys[0] || '__all__');
    searchCases();
  }
  async function loadTree() {
    const request = ++directorySequence;
    treeLoading.value = true;
    treeFailed.value = false;
    try {
      const result = await getAssetSystems();
      if (request !== directorySequence) return;
      systems.value = result.systems;
      unclassifiedCount.value = result.unclassifiedCount;
    } catch {
      if (request === directorySequence) treeFailed.value = true;
      return;
    } finally {
      if (request === directorySequence) treeLoading.value = false;
    }
    await loadCases();
  }
  async function loadCatalogs() {
    const request = ++directorySequence;
    catalogLoading.value = true;
    treeFailed.value = false;
    try {
      const result = await pageCaseAssetCatalogs({
        ...catalogQuery,
        keyword: catalogQuery.keyword.trim() || undefined,
      });
      if (request !== directorySequence) return;
      catalogs.value = result.list || [];
      catalogTotal.value = result.total || 0;
      if (!catalogs.value.some((item) => item.id === catalogId.value)) catalogId.value = catalogs.value[0]?.id || '';
      caseQuery.current = 1;
      await loadCases();
    } catch {
      if (request !== directorySequence) return;
      treeFailed.value = true;
      catalogs.value = [];
      catalogId.value = '';
      catalogTotal.value = 0;
      await loadCases();
    } finally {
      if (request === directorySequence) catalogLoading.value = false;
    }
  }
  function emitChange() {
    emit('change', Array.from(selectedMap.keys()), selectedItems.value);
  }
  function changeSelection(keys: (string | number)[]) {
    const keySet = new Set(keys.map(String));
    let exceeded = false;
    cases.value.forEach((item) => {
      if (keySet.has(item.id)) {
        if (props.mode === 'single') selectedMap.clear();
        if (selectedMap.size < max.value || selectedMap.has(item.id)) selectedMap.set(item.id, item);
        else exceeded = true;
      } else selectedMap.delete(item.id);
    });
    if (exceeded) Message.warning(`最多选择 ${max.value} 条用例`);
    emitChange();
  }
  function remove(id: string) {
    selectedMap.delete(id);
    emitChange();
  }
  function selectCatalog(id: string) {
    catalogId.value = id;
    caseQuery.current = 1;
    loadCases();
  }
  function changeCatalogPage(current: number) {
    catalogQuery.current = current;
    loadCatalogs();
  }
  function changePage(current: number) {
    caseQuery.current = current;
    loadCases();
  }
  async function hydrateSelection(ids: string[]) {
    Array.from(selectedMap.keys()).forEach((id) => {
      if (!ids.includes(id)) selectedMap.delete(id);
    });
    const missing = ids.filter((id) => !selectedMap.has(id)).slice(0, max.value);
    if (missing.length) {
      const options = await getCaseAssetOptions({
        ids: missing,
        targetProjectId: props.targetProjectId,
        scene: props.scene,
      });
      options.forEach((item) => selectedMap.set(item.id, item));
    }
  }
  function switchDirectory() {
    ++caseSequence;
    caseLoading.value = false;
    caseFailed.value = false;
    cases.value = [];
    caseTotal.value = 0;
    caseQuery.current = 1;
    selectedKey.value = '__all__';
    if (byPlatform.value) loadTree();
    else loadCatalogs();
  }
  watch(() => props.selectedIds, hydrateSelection, { deep: true });
  onMounted(async () => {
    await hydrateSelection(props.selectedIds);
    switchDirectory();
  });
</script>

<style scoped lang="less">
  .selector-layout {
    display: flex;
    min-height: 400px;
    gap: 12px;
  }
  .catalogs {
    overflow: auto;
    padding-right: 12px;
    width: 240px;
    max-height: 480px;
    border-right: 1px solid var(--color-neutral-3);
    flex: none;
  }
  .catalog {
    display: block;
    margin: 6px 0;
    padding: 8px;
    width: 100%;
    border: 0;
    border-radius: 4px;
    text-align: left;
    background: transparent;
    font: inherit;
    overflow-wrap: anywhere;
    cursor: pointer;
  }
  .catalog:focus-visible {
    outline: 2px solid rgb(var(--primary-6));
    outline-offset: -2px;
  }
  .catalog[aria-pressed='true'],
  .catalog:hover {
    background: rgb(var(--primary-1));
  }
  .catalog .name {
    font-weight: 700;
    color: #722ed1;
  }
  .catalog .id {
    display: block;
    font-size: 11px;
    color: var(--color-text-3);
  }
  .selected-box {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    margin-top: 8px;
    padding: 8px;
    border: 1px solid var(--color-neutral-3);
    border-radius: 4px;
  }
</style>
