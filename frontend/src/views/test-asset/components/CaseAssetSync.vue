<template>
  <a-space>
    <a-button
      v-if="canAdd"
      v-visible-permission="addPermission"
      v-operable-permission="addPermission"
      :disabled="busy || running"
      @click="start(false)"
      >同步历史项目及用例</a-button
    >
    <a-button @click="open">
      <icon-history /> 同步记录
      <span v-if="running"> · 同步中</span>
      <span v-else-if="attention" class="attention"> · 有失败项</span>
    </a-button>
  </a-space>
  <a-drawer v-model:visible="visible" title="同步记录" :width="'min(520px, 100vw)'" :footer="false" unmount-on-close>
    <div class="heading">
      <h3>最近一次历史同步</h3>
      <a-button size="small" :disabled="busy" @click="refresh">刷新</a-button>
    </div>
    <a-alert v-if="failed" type="warning">无法读取最新进度，请刷新后再试。</a-alert>
    <a-spin v-if="busy && !job" />
    <template v-if="job">
      <div class="summary">
        <strong>{{ statusText }}</strong>
        <span>{{ job.success || 0 }} / {{ job.total || 0 }} 个项目成功</span>
      </div>
      <p
        >新增 {{ job.caseCreated || 0 }} 条 · 更新 {{ job.caseUpdated || 0 }} 条 · 跳过 {{ job.caseSkipped || 0 }} 条</p
      >
      <template v-if="hasFailures">
        <a-space class="my-3" wrap>
          <a-button
            v-if="canAdd"
            v-visible-permission="addPermission"
            v-operable-permission="addPermission"
            :disabled="busy"
            type="primary"
            @click="start(true)"
            >重试失败项</a-button
          >
          <a-button v-if="attention" :disabled="busy" @click="dismiss">清除失败提醒</a-button>
          <span v-else>本次提醒已清除</span>
        </a-space>
        <p v-if="!persisted">浏览器无法保存设置，本次关闭仅在当前页面生效。</p>
        <p v-if="!failures.length">没有可显示的失败明细，请联系管理员核对任务记录。</p>
        <details v-for="item in failures" :key="item.projectId" class="failure">
          <summary>{{ item.projectName || '未命名项目' }}</summary>
          <p>项目 ID {{ item.projectId }}</p>
          <p>{{ item.failureReason || '未能同步该项目，请重试或联系管理员。' }}</p>
        </details>
      </template>
    </template>
    <a-empty v-else-if="!busy && !failed" description="暂无历史同步记录" />
    <section v-if="catalogId" class="continuous">
      <h3>当前目录同步</h3>
      <a-spin v-if="loading" />
      <a-alert v-else-if="catalogFailed" type="warning">目录同步状态读取失败，请刷新重试。</a-alert>
      <template v-else-if="status && status.state !== 'NOT_BOUND'">
        <p>{{ status.message }}</p>
        <p
          >源用例 {{ status.sourceCount }} · 未同步 {{ status.missingCount }} · 待处理 {{ status.pending }} · 失败
          {{ status.failed }}</p
        >
        <a-button v-if="canUpdate && status.enabled && status.missingCount > 0" :loading="updating" @click="repair()"
          >补同步最多 100 条</a-button
        >
        <details v-if="pending.length" class="failure">
          <summary>查看待处理记录（最近 {{ pending.length }} 条）</summary>
          <div v-for="item in pending" :key="item.id" class="my-2">
            用例 {{ item.caseId }} · {{ item.message || (item.attempts ? '请联系管理员核查' : '等待首次处理') }}
            <a-button
              v-if="canUpdate && item.state === 'FAILED'"
              size="mini"
              :disabled="updating"
              @click="repair(item.id)"
              >重试</a-button
            >
          </div>
        </details>
      </template>
      <p v-else>此目录未关联持续同步。</p>
    </section>
  </a-drawer>
</template>

<script setup lang="ts">
  import { computed, onUnmounted, ref, watch } from 'vue';
  import { Message } from '@arco-design/web-vue';

  import {
    type AssetSyncFailure,
    type AssetSyncStatus,
    backfillCaseAssetCatalogs,
    type CaseAssetHistorySyncJob,
    getAssetSyncFailures,
    getAssetSyncStatus,
    getCaseAssetHistorySyncJob,
    getLatestCaseAssetHistorySyncJob,
    reconcileAssetSync,
    retryAssetSyncFailure,
    retryCaseAssetHistorySyncJob,
  } from '@/api/modules/case-management/featureCase';
  import useAppStore from '@/store/modules/app';
  import useUserStore from '@/store/modules/user';
  import { hasAnyPermission } from '@/utils/permission';

  const props = defineProps<{ catalogId: string }>();
  const emit = defineEmits<{ (e: 'changed'): void }>();
  const app = useAppStore();
  const user = useUserStore();
  const addPermission = {
    code: 'CASE_ASSET_ADD_BUTTON',
    permissions: ['CASE_ASSET:READ+ADD'],
    typeList: ['ORGANIZATION'],
  };
  const canAdd = computed(() => hasAnyPermission(addPermission.permissions));
  const canUpdate = computed(() => hasAnyPermission(['CASE_ASSET:READ+UPDATE']));
  const visible = ref(false);
  const job = ref<CaseAssetHistorySyncJob>();
  const failed = ref(false);
  const busy = ref(false);
  const persisted = ref(true);
  const dismissed = ref('');
  const running = computed(() => ['PENDING', 'RUNNING'].includes(job.value?.status || ''));
  const labels: Record<string, string> = {
    PENDING: '等待同步',
    RUNNING: '正在同步',
    SUCCESS: '同步成功',
    FAILED: '同步失败',
    PARTIAL_SUCCESS: '部分项目同步失败',
  };
  const statusText = computed(() => labels[job.value?.status || ''] || '状态待确认');
  const failures = computed(() => job.value?.items?.filter((item) => item.status === 'FAILED') || []);
  const hasFailures = computed(() => ['FAILED', 'PARTIAL_SUCCESS'].includes(job.value?.status || ''));
  const key = computed(() => JSON.stringify(['case-sync-dismissed', user.id, app.currentOrgId]));
  const version = computed(() =>
    JSON.stringify([job.value?.jobId, job.value?.finishTime || job.value?.updateTime, job.value?.status])
  );
  const attention = computed(() => hasFailures.value && dismissed.value !== version.value);
  function dismiss() {
    dismissed.value = version.value;
    try {
      localStorage.setItem(key.value, dismissed.value);
      persisted.value = true;
    } catch {
      persisted.value = false;
    }
  }

  const status = ref<AssetSyncStatus>();
  const pending = ref<AssetSyncFailure[]>([]);
  const loading = ref(false);
  const catalogFailed = ref(false);
  const updating = ref(false);
  let catalogSequence = 0;
  let generation = 0;
  let timer: number | undefined;
  async function loadDirectory() {
    const request = ++catalogSequence;
    const id = props.catalogId;
    if (!visible.value || !id) return;
    loading.value = true;
    catalogFailed.value = false;
    try {
      const [info, items] = await Promise.all([getAssetSyncStatus(id), getAssetSyncFailures(id)]);
      if (request !== catalogSequence) return;
      status.value = info;
      pending.value = items;
    } catch {
      if (request === catalogSequence) catalogFailed.value = true;
    } finally {
      if (request === catalogSequence) loading.value = false;
    }
  }
  async function repair(id?: string) {
    if (!canUpdate.value || updating.value) return;
    const catalog = props.catalogId;
    updating.value = true;
    try {
      if (id) await retryAssetSyncFailure(catalog, id);
      else await reconcileAssetSync(catalog);
      if (props.catalogId !== catalog) return;
      Message.success('已提交同步请求，请稍后刷新进度');
      await loadDirectory();
    } finally {
      updating.value = false;
    }
  }
  async function read(jobId?: string, deadline = Date.now() + 600000) {
    const request = ++generation;
    window.clearTimeout(timer);
    busy.value = true;
    try {
      const result = jobId ? await getCaseAssetHistorySyncJob(jobId) : await getLatestCaseAssetHistorySyncJob();
      if (request !== generation) return;
      failed.value = false;
      job.value = result && 'jobId' in result ? result : undefined;
      if (running.value && job.value) {
        const id = job.value.jobId;
        if (Date.now() < deadline) timer = window.setTimeout(() => read(id, deadline), 2000);
        else Message.info('仍在后台同步，请稍后刷新记录');
      } else if (jobId && job.value) {
        if (hasFailures.value) Message.warning('部分项目未同步，请在同步记录中查看');
        else if (job.value.status === 'SUCCESS') Message.success('历史用例已同步');
        emit('changed');
        loadDirectory();
      }
    } catch {
      if (request === generation) failed.value = true;
    } finally {
      if (request === generation) busy.value = false;
    }
  }
  function refresh() {
    if (!busy.value) read();
    loadDirectory();
  }
  function open() {
    visible.value = true;
    refresh();
  }
  async function start(retry: boolean) {
    if (!canAdd.value || busy.value || running.value || (retry && !job.value)) return;
    const request = ++generation;
    busy.value = true;
    try {
      const result =
        retry && job.value ? await retryCaseAssetHistorySyncJob(job.value.jobId) : await backfillCaseAssetCatalogs();
      if (request !== generation) return;
      dismissed.value = '';
      visible.value = true;
      job.value = undefined;
      loadDirectory();
      await read(result.jobId);
    } finally {
      if (request === generation) busy.value = false;
    }
  }
  watch(() => props.catalogId, loadDirectory);
  watch(
    key,
    () => {
      visible.value = false;
      job.value = undefined;
      try {
        dismissed.value = localStorage.getItem(key.value) || '';
      } catch {
        dismissed.value = '';
        persisted.value = false;
      }
      read();
    },
    { immediate: true }
  );
  onUnmounted(() => {
    ++generation;
    ++catalogSequence;
    window.clearTimeout(timer);
  });
</script>

<style scoped lang="less">
  .heading,
  .summary {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 12px;
    gap: 12px;
  }
  .attention {
    color: rgb(var(--orange-6));
  }
  .failure,
  .continuous {
    margin-top: 16px;
    padding-top: 16px;
    border-top: 1px solid var(--color-neutral-3);
    overflow-wrap: anywhere;
  }
  summary {
    cursor: pointer;
    font-weight: 500;
  }
  p {
    margin-top: 8px;
    line-height: 1.7;
    color: var(--color-text-2);
  }
  h3 {
    font-size: 16px;
    font-weight: 600;
  }
</style>
