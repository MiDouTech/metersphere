<template>
  <div>
    <div class="mb-4 flex items-center justify-between">
      <div>
        <a-button v-permission="['FUNCTIONAL_CASE:READ+UPDATE']" class="mr-3" type="primary" @click="addCase">
          {{ t('caseManagement.featureCase.addPresetCase') }}
        </a-button>
      </div>
      <div>
        <a-input-search
          v-model:model-value="keyword"
          :placeholder="t('caseManagement.featureCase.searchByName')"
          allow-clear
          class="mx-[8px] w-[240px]"
          @search="searchDependCase"
          @press-enter="searchDependCase"
          @clear="searchDependCase"
        ></a-input-search>
      </div>
    </div>
    <ms-base-table ref="tableRef" v-bind="propsRes" v-on="propsEvent">
      <template #num="{ record }">
        {{ record.num }}
      </template>
      <template #name="{ record }">
        <a-link :disabled="loadingGuide" @click="readGuide(record.caseId)">{{ record.name }}</a-link>
      </template>
      <template #operation="{ record }">
        <MsRemoveButton
          v-permission="['FUNCTIONAL_CASE:READ+UPDATE']"
          position="br"
          ok-text="common.confirm"
          remove-text="caseManagement.featureCase.cancelDependency"
          :title="t('caseManagement.featureCase.cancelDependencyTip', { name: characterLimit(record.name) })"
          :sub-title-tip="t('caseManagement.featureCase.cancelDependencyContent')"
          :loading="cancelLoading"
          @ok="cancelDependency(record)"
        />
      </template>
      <template v-if="(keyword || '').trim() === ''" #empty>
        <div class="flex w-full items-center justify-center text-[var(--color-text-4)]">
          <span v-if="hasAnyPermission(['FUNCTIONAL_CASE:READ+UPDATE'])">
            {{ t('caseManagement.caseReview.tableNoData') }}
          </span>
          <span v-else>{{ t('caseManagement.featureCase.tableNoData') }}</span>
          <MsButton v-if="hasAnyPermission(['FUNCTIONAL_CASE:READ+UPDATE'])" class="ml-[8px]" @click="addCase">
            {{ t('caseManagement.featureCase.addPresetCase') }}
          </MsButton>
        </div>
      </template>
    </ms-base-table>
    <a-modal
      v-model:visible="visibleGuide"
      title="前置用例详情"
      :footer="false"
      width="min(720px, 94vw)"
      @close="closeGuide"
    >
      <a-spin v-if="loadingGuide" tip="读取前置用例…" />
      <a-alert v-else-if="guideError" type="error">{{ guideError }}</a-alert>
      <div v-else-if="guide" class="max-h-[65vh] overflow-auto whitespace-pre-wrap break-words">
        <h3>{{ guide.name }}</h3>
        <h4>适用条件</h4>
        <p>{{ guide.prerequisite || '未填写' }}</p>
        <a-empty v-if="!guideSteps.length" description="暂无准备步骤" />
        <div v-for="(step, i) in guideSteps" :key="i">
          <h4>步骤 {{ i + 1 }}</h4>
          <p>{{ step.desc }}</p>
          <h4>预期结果</h4>
          <p>{{ step.result || '未填写' }}</p>
        </div>
        <h4>备注</h4>
        <p>{{ guide.description || '未填写' }}</p>
      </div>
    </a-modal>
    <PreAndPostCaseDrawer
      ref="drawerRef"
      v-model:visible="showDrawer"
      show-type="preposition"
      :case-id="props.caseId"
      @success="successHandler"
      @create="handleCreate"
    />
  </div>
</template>

<script setup lang="ts">
  import { onBeforeUnmount, ref } from 'vue';
  import { Message } from '@arco-design/web-vue';

  import MsButton from '@/components/pure/ms-button/index.vue';
  import MsBaseTable from '@/components/pure/ms-table/base-table.vue';
  import type { MsTableColumn } from '@/components/pure/ms-table/type';
  import useTable from '@/components/pure/ms-table/useTable';
  import MsRemoveButton from '@/components/business/ms-remove-button/MsRemoveButton.vue';
  import PreAndPostCaseDrawer from './preAndPostCaseDrawer.vue';

  import { cancelPreOrPostCase, getCaseDetail, getDependOnCase } from '@/api/modules/case-management/featureCase';
  import { useI18n } from '@/hooks/useI18n';
  import { useAppStore } from '@/store';
  import useFeatureCaseStore from '@/store/modules/case/featureCase';
  import { characterLimit } from '@/utils';
  import { ensureAppError, formatAppErrorMessage } from '@/utils/appError';
  import { hasAnyPermission } from '@/utils/permission';

  import type { DetailCase } from '@/models/caseManagement/featureCase';

  const featureCaseStore = useFeatureCaseStore();
  const visibleGuide = ref(false);
  const loadingGuide = ref(false);
  const guide = ref<DetailCase>();
  const guideError = ref('');
  const guideSteps = ref<{ desc: string; result: string }[]>([]);
  let pending: AbortController | undefined;
  function closeGuide() {
    pending?.abort();
    pending = undefined;
    loadingGuide.value = false;
    guide.value = undefined;
    guideSteps.value = [];
    guideError.value = '';
  }
  onBeforeUnmount(closeGuide);
  async function readGuide(caseId: string) {
    closeGuide();
    visibleGuide.value = true;
    loadingGuide.value = true;
    const controller = new AbortController();
    pending = controller;
    try {
      const detail: DetailCase = await getCaseDetail(caseId, controller.signal);
      if (controller.signal.aborted) return;
      const steps =
        detail.caseEditType === 'TEXT'
          ? [{ desc: detail.textDescription, result: detail.expectedResult }]
          : JSON.parse(detail.steps || '[]');
      if (!Array.isArray(steps) || steps.some((step) => !step || typeof step !== 'object')) {
        guideError.value = '前置步骤格式异常，请联系用例维护人检查';
        return;
      }
      guide.value = detail;
      guideSteps.value = steps;
    } catch (error) {
      if (!controller.signal.aborted)
        guideError.value = formatAppErrorMessage(ensureAppError(error, '前置用例读取失败，请刷新后重试'));
    } finally {
      if (pending === controller) loadingGuide.value = false;
    }
  }

  const appStore = useAppStore();

  const currentProjectId = computed(() => appStore.currentProjectId);
  const { t } = useI18n();
  const keyword = ref<string>('');
  const props = defineProps<{
    caseId: string;
  }>();

  const emit = defineEmits<{
    (e: 'create'): void;
  }>();

  const columns: MsTableColumn = [
    {
      title: 'caseManagement.featureCase.tableColumnID',
      dataIndex: 'num',
      slotName: 'num',
      width: 200,
      showInTable: true,
      showTooltip: true,
    },
    {
      title: 'caseManagement.featureCase.tableColumnName',
      slotName: 'name',
      dataIndex: 'name',
      showInTable: true,
      showTooltip: true,
      width: 300,
    },
    // {
    //   title: 'caseManagement.featureCase.tableColumnVersion',
    //   slotName: 'versionName',
    //   dataIndex: 'versionName',
    //   showInTable: true,
    //   showTooltip: true,
    //   width: 300,
    // },
    {
      title: 'caseManagement.featureCase.tableColumnCreateUser',
      slotName: 'userName',
      dataIndex: 'userName',
      showInTable: true,
      showTooltip: true,
      width: 300,
    },
    {
      title: 'caseManagement.featureCase.tableColumnActions',
      slotName: 'operation',
      dataIndex: 'operation',
      fixed: 'right',
      width: 140,
      showInTable: true,
    },
  ];

  const { propsRes, propsEvent, loadList, setLoadListParams } = useTable(getDependOnCase, {
    columns,
    scroll: { x: '100%' },
    heightUsed: 360,
    selectable: false,
    noDisable: true,
    showSetting: false,
  });

  function getParams() {
    setLoadListParams({
      projectId: currentProjectId.value,
      keyword: keyword.value,
      type: 'PRE',
      id: props.caseId,
    });
  }

  async function initData() {
    getParams();
    await loadList();
    featureCaseStore.getCaseCounts(props.caseId);
  }

  const cancelLoading = ref<boolean>(false);
  // 取消依赖
  async function cancelDependency(record: any) {
    cancelLoading.value = true;
    try {
      const params = {
        id: record.id,
        caseId: record.caseId,
        type: 'PRE',
      };
      await cancelPreOrPostCase(params);
      Message.success(t('caseManagement.featureCase.cancelLinkSuccess'));
      initData();
    } catch (error) {
      Message.error(formatAppErrorMessage(ensureAppError(error, '取消关联失败，请刷新后重试')));
    } finally {
      cancelLoading.value = false;
    }
  }

  const showDrawer = ref<boolean>(false);
  const drawerRef = ref();

  // 添加前后置用例
  function addCase() {
    showDrawer.value = true;
    drawerRef.value.initModules();
  }

  function successHandler() {
    initData();
  }

  async function searchDependCase() {
    getParams();
    await loadList();
  }

  function handleCreate() {
    emit('create');
    showDrawer.value = false;
  }

  watch(
    () => props.caseId,
    (val) => {
      if (val) {
        initData();
      }
    }
  );

  onMounted(() => {
    initData();
  });
</script>

<style scoped></style>
