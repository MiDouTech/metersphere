<template>
  <div v-permission="['FUNCTIONAL_CASE:READ+IMPORT']" class="flex min-w-0 max-w-full flex-wrap items-center gap-[12px]">
    <a-button type="outline" @click="openImport">{{ t('common.import') }}</a-button>
    <a-button @click="legacyVisible = true">旧版导入记录</a-button>
    <a-button :disabled="!jobId" @click="jobVisible = true">最近导入任务</a-button>
  </div>
  <!-- Excel 导入 -->
  <ExportExcelModal
    v-model:visible="showExcelModal"
    v-model:validate-type="validateType"
    :confirm-loading="validateLoading"
    @save="validateTemplate"
    @close="showExcelModal = false"
  >
    <template #modes>
      <a-tabs :active-key="importMode" @change="switchImportMode">
        <a-tab-pane
          key="excel"
          :disabled="validateLoading || assetLoading"
          :title="t('caseManagement.featureCase.importExcelTab')"
        />
        <a-tab-pane
          key="asset"
          :disabled="validateLoading || assetLoading"
          :title="t('caseManagement.featureCase.importHubTab')"
        />
      </a-tabs>
      <p v-if="importMode === 'excel'" class="mb-2 text-[var(--color-text-2)]">
        需要 AI 准备数据时，在“前置用例”工作表每行填写一条指引。业务表“前置用例”列填写前置编号（如 PRE001）
        或当前项目已有用例的 ID（如 ID:12001），多项用逗号分隔。指引保存在项目根目录“AI
        造数指引”，不随本次导入加入计划或评审。
      </p>
      <p v-if="importMode === 'excel'" class="mb-2 text-[var(--color-text-2)]">
        可选工作表“测试数据需求”按表名识别，最多 500
        行。列名为用例序号、数据集ID、数据版本ID、数量。用例序号对应预检条目编号，从 1 开始。导入后需勾选确认才会关联。
      </p>
    </template>
  </ExportExcelModal>
  <LegacyImportHistory v-model:visible="legacyVisible" />
  <ImportJob v-model:visible="jobVisible" :job-id="jobId" @changed="onHubImportSuccess" />
  <ImportFromDefaultModal
    v-model:visible="showHubModal"
    :target-module-id="importTargetModuleId"
    @success="onHubImportSuccess"
    @busy="assetLoading = $event"
  >
    <template #modes>
      <a-tabs :active-key="importMode" @change="switchImportMode">
        <a-tab-pane
          key="excel"
          :disabled="validateLoading || assetLoading"
          :title="t('caseManagement.featureCase.importExcelTab')"
        />
        <a-tab-pane
          key="asset"
          :disabled="validateLoading || assetLoading"
          :title="t('caseManagement.featureCase.importHubTab')"
        />
      </a-tabs>
    </template>
  </ImportFromDefaultModal>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue';

  import ExportExcelModal from './exportCaseModal.vue';
  import ImportFromDefaultModal from './importFromDefaultModal.vue';
  import ImportJob from './importJob.vue';
  import LegacyImportHistory from './LegacyImportHistory.vue';

  import MSR from '@/api/http';
  import { useI18n } from '@/hooks/useI18n';
  import { useUserStore } from '@/store';
  import useAppStore from '@/store/modules/app';
  import { ensureAppError, formatAppErrorMessage } from '@/utils/appError';
  import { showHttpErrorMessage } from '@/utils/httpMessage';

  import type { FileItem } from '@arco-design/web-vue';

  const props = withDefaults(
    defineProps<{
      /** 左树当前选中文件夹，导入目标 */
      activeFolder?: string;
    }>(),
    { activeFolder: 'all' }
  );

  const emit = defineEmits<{
    (e: 'confirmImport'): void;
    (e: 'initModules'): void;
  }>();

  const appStore = useAppStore();
  const { t } = useI18n();

  const validateLoading = ref(false);
  const assetLoading = ref(false);
  const importMode = ref<'excel' | 'asset'>('excel');
  const showExcelModal = ref<boolean>(false);
  const showHubModal = ref(false);

  const importTargetModuleId = computed(() => {
    const id = props.activeFolder;
    if (!id || id === 'all' || id === 'recycle' || id === 'root') {
      return '';
    }
    return id;
  });

  function switchImportMode(value: string | number) {
    if (validateLoading.value || assetLoading.value) return;
    importMode.value = value === 'asset' ? 'asset' : 'excel';
    showExcelModal.value = importMode.value === 'excel';
    showHubModal.value = importMode.value === 'asset';
  }

  function openImport() {
    if (importMode.value === 'asset') {
      showHubModal.value = true;
      return;
    }
    showExcelModal.value = true;
  }

  /** 兼容外部仍调用 importCase 打开 Excel */
  function importCase() {
    importMode.value = 'excel';
    showExcelModal.value = true;
  }

  function onHubImportSuccess() {
    emit('confirmImport');
    emit('initModules');
  }

  const validateType = ref<'Excel' | 'Xmind'>('Excel');

  const jobId = ref('');
  const jobVisible = ref(false);
  const legacyVisible = ref(false);
  const userStore = useUserStore();
  const storageKey = computed(() => `ms:case-import:${userStore.id}:${appStore.currentProjectId}`);
  let pendingFile: File | undefined;
  let pendingOptions = '';
  let requestId = '';
  watch(
    storageKey,
    () => {
      jobVisible.value = false;
      try {
        jobId.value = localStorage.getItem(storageKey.value) || '';
      } catch {
        jobId.value = '';
      }
    },
    { immediate: true }
  );
  async function validateTemplate(files: FileItem[], cover: boolean) {
    const file = files[0]?.file;
    if (!file || validateLoading.value) return;
    const key = storageKey.value;
    const request = {
      projectId: appStore.currentProjectId,
      versionId: '',
      cover,
      moduleId: importTargetModuleId.value || undefined,
    };
    const options = JSON.stringify(request);
    if (pendingFile !== file || pendingOptions !== options) {
      pendingFile = file;
      pendingOptions = options;
      requestId = crypto.randomUUID();
    }
    validateLoading.value = true;
    try {
      const response = await MSR.uploadFile<{ data: { jobId: string } }>(
        { url: '/ai/case-imports/precheck', params: { requestId } },
        { request, fileList: [file] }
      );
      if (key !== storageKey.value) return;
      jobId.value = response.data.jobId;
      try {
        localStorage.setItem(key, jobId.value);
      } catch {
        /* The server retains the job even when browser storage is unavailable. */
      }
      jobVisible.value = true;
      showExcelModal.value = false;
      pendingFile = undefined;
    } catch (failure) {
      if (key === storageKey.value)
        showHttpErrorMessage(formatAppErrorMessage(ensureAppError(failure, '导入预检失败，请检查文件后重试')));
    } finally {
      validateLoading.value = false;
    }
  }

  defineExpose({
    importCase,
  });
</script>
