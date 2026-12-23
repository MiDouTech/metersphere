<template>
  <a-drawer
    :visible="visible"
    title="导入预检与任务"
    :width="760"
    :footer="false"
    unmount-on-close
    @cancel="emit('update:visible', false)"
  >
    <a-alert class="mb-3"
      >预检已固定文件、模板和覆盖目标。提交后在后台逐条导入；关闭窗口不会停止任务，停止会保留已成功写入的用例。</a-alert
    >
    <a-alert v-if="error" type="error" class="mb-3">{{ error }}</a-alert>
    <template v-if="job">
      <p>{{ job.fileName }} · {{ labels[job.state] || job.state }} · 共 {{ job.total }} 条</p>
      <a-alert v-if="job.setup" class="mb-3" type="info">
        业务用例 {{ job.total }} 条，另含前置指引 {{ job.setup.guides }} 条。前置关联 {{ job.setup.linked }} /
        {{ job.setup.links }} 条，其中引用已有用例 {{ job.setup.existing }} 条。
        确认导入后，可在业务用例详情的“前置用例”页签查看。指引不计入本次计划和评审。
      </a-alert>
      <details v-if="job.dataRequirements?.length" open class="mb-3">
        <summary>测试数据需求 · {{ job.dataRequirements.length }} 行</summary>
        <a-alert class="my-2" type="warning">
          请核对用例条目编号，导入成功后逐行勾选并确认关联。未勾选的需求不会自动关联，关联不会占用实例。不按同名或别名匹配。
        </a-alert>
        <a-table :data="job.dataRequirements" :pagination="{ pageSize: 5 }" size="small">
          <template #columns>
            <a-table-column title="表 / 行" :width="80">
              <template #cell="{ record }">{{ record.declaration.sheet }} / {{ record.declaration.row }}</template>
            </a-table-column>
            <a-table-column title="用例条目" :width="90">
              <template #cell="{ record }"
                >{{ record.declaration.position || '—' }} <div class="break-all">{{ record.caseId }}</div></template
              >
            </a-table-column>
            <a-table-column title="数据集 / 版本">
              <template #cell="{ record }">
                <span class="break-all"
                  >{{ record.declaration.assetId || '—' }} / {{ record.declaration.versionId || '—' }}</span
                >
              </template>
            </a-table-column>
            <a-table-column title="数量" :width="65">
              <template #cell="{ record }">{{ record.declaration.quantity || '—' }}</template>
            </a-table-column>
            <a-table-column title="预检结果" :width="180">
              <template #cell="{ record }">
                <div v-if="record.bound">已关联 · 修订 {{ record.caseRevision }}</div>
                <div v-if="record.issue">{{ record.issue }}</div>
                <div v-else-if="!record.bound">版本匹配，未关联</div>
                <div v-if="record.selectable">
                  <a-checkbox
                    :model-value="chosen === choiceKey(record)"
                    :disabled="saving || loading"
                    @change="chosen = $event ? choiceKey(record) : ''"
                    >选择该行</a-checkbox
                  >
                  <a-popconfirm
                    content="确认将当前行的数据集版本和数量关联至该用例修订？"
                    @ok="bindRequirement(record)"
                  >
                    <a-button type="text" :disabled="chosen !== choiceKey(record) || loading || saving || queryFailed"
                      >确认关联</a-button
                    >
                  </a-popconfirm>
                </div>
              </template>
            </a-table-column>
          </template>
        </a-table>
      </details>
      <p v-else>测试数据需求 · 未声明</p>
      <div
        v-if="job.state === 'PRECHECKED' && followupOptions"
        class="mb-4 rounded border border-solid border-[var(--color-border-2)] p-4"
      >
        <template v-if="!policy">
          <p v-if="followupOptions.groups.length && !declinedUpdate"
            >检测到再次导入测试用例，是否更新已有测试计划和评审计划？</p
          >
          <a-space v-if="followupOptions.groups.length && !declinedUpdate"
            ><a-button @click="policy = 'APPEND_EXISTING'">是，更新已有</a-button
            ><a-button @click="declinedUpdate = true">否</a-button></a-space
          >
          <template v-else
            ><p>是否新建测试计划和评审计划，并关联本次成功导入的用例？</p
            ><a-space
              ><a-button :disabled="!followupOptions.canCreate" @click="policy = 'CREATE_NEW_PAIR'"
                >是，新建并关联</a-button
              ><a-button @click="policy = 'IMPORT_ONLY'">否，仅导入</a-button></a-space
            ></template
          >
        </template>
        <a-alert v-if="!followupOptions.canCreate" type="warning" class="mb-2"
          >当前账号缺少创建或关联权限；可选择仅导入，已有任务结果不会因此回滚。</a-alert
        >
        <a-select
          v-if="policy === 'APPEND_EXISTING'"
          v-model="targetGroup"
          placeholder="选择要更新的计划与评审"
          class="mb-3"
        >
          <a-option v-for="group in followupOptions.groups" :key="group.id" :value="group.id"
            >{{ group.planName }} / {{ group.reviewName }}</a-option
          >
        </a-select>
        <template v-if="policy === 'CREATE_NEW_PAIR'">
          <p>{{
            policy === 'CREATE_NEW_PAIR'
              ? '成功导入后自动创建测试计划和评审计划'
              : '增量关联到选定目标，保留原执行和评审记录'
          }}</p>
          <a-select
            v-model="reviewers"
            :options="reviewerOptions"
            multiple
            placeholder="选择评审人（必填）"
            allow-search
            class="mb-3"
          />
          <a-select
            v-if="policy === 'CREATE_NEW_PAIR'"
            v-model="reviewPassRule"
            :options="[
              { value: 'SINGLE', label: '单人通过' },
              { value: 'MULTIPLE', label: '多人通过' },
            ]"
          />
        </template>
        <a-space class="mt-3"
          ><a-button
            v-if="policy"
            type="text"
            @click="
              policy = '';
              declinedUpdate = false;
            "
            >重新选择</a-button
          ><a-button v-if="policy !== 'IMPORT_ONLY'" type="text" @click="policy = 'IMPORT_ONLY'"
            >仅导入，不创建或关联计划/评审</a-button
          ><span v-else>仅导入</span></a-space
        >
      </div>
      <a-alert
        v-if="job.followup && job.followup.state !== 'LEGACY'"
        class="mb-3"
        :type="job.followup.state === 'FAILED' ? 'warning' : 'info'"
      >
        计划/评审关联：{{ followupLabel }}
        <div v-if="job.followup.message">{{ job.followup.message }}</div>
        <a-button v-if="job.followup.planId" type="text" @click="openTarget(false)">{{
          job.followup.planName || '查看测试计划'
        }}</a-button>
        <a-button v-if="job.followup.reviewId" type="text" @click="openTarget(true)">{{
          job.followup.reviewName || '查看评审'
        }}</a-button>
        <a-button
          v-if="job.followup.state === 'FAILED'"
          :disabled="saving || loading || queryFailed"
          @click="retryFollowup"
          >重试未完成步骤</a-button
        >
      </a-alert>
      <a-space class="my-3" wrap>
        <span v-for="count in job.counts" :key="count.state"
          >{{ labels[count.state] || count.state }}：{{ count.total }}</span
        >
      </a-space>
      <a-space class="mb-3" wrap>
        <a-button
          v-if="job.state === 'PRECHECKED'"
          type="primary"
          :loading="saving"
          :disabled="
            loading ||
            queryFailed ||
            !policy ||
            (policy === 'CREATE_NEW_PAIR' && !reviewers.length) ||
            (policy === 'APPEND_EXISTING' && !targetGroup)
          "
          @click="action('commit')"
          >提交有效用例</a-button
        >
        <a-button
          v-if="['PRECHECKED', 'QUEUED', 'RUNNING'].includes(job.state)"
          status="danger"
          :loading="saving"
          :disabled="loading || queryFailed"
          @click="action('stop')"
          >停止导入</a-button
        >
        <a-button
          v-if="['STOPPED', 'PARTIAL', 'FAILED'].includes(job.state)"
          :loading="saving"
          :disabled="loading || queryFailed"
          @click="action('retry')"
          >重试未成功条目</a-button
        >
        <a-button :loading="loading" :disabled="saving" @click="load">刷新</a-button>
      </a-space>
      <a-table :data="job.items" row-key="position" :pagination="false">
        <template #columns>
          <a-table-column title="条目" data-index="position" :width="70" />
          <a-table-column title="处理"
            ><template #cell="{ record }">{{ labels[record.action] || record.action }}</template></a-table-column
          >
          <a-table-column title="状态"
            ><template #cell="{ record }">{{ labels[record.state] || record.state }}</template></a-table-column
          >
          <a-table-column title="说明" data-index="message" />
        </template>
      </a-table>
      <a-pagination
        class="mt-4"
        v-bind="paging.pagination"
        @change="paging.onPageChange"
        @page-size-change="paging.onPageSizeChange"
      />
    </template>
  </a-drawer>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';
  import { useRouter } from 'vue-router';

  import MSR from '@/api/http';
  import { getReviewUsers } from '@/api/modules/case-management/caseReview';
  import useClientTablePaging from '@/hooks/useClientTablePaging';
  import { ensureAppError, formatAppErrorMessage } from '@/utils/appError';

  import { TestPlanRouteEnum } from '@/enums/routeEnum';

  const props = defineProps<{ jobId: string; visible: boolean }>();
  const emit = defineEmits<{ (event: 'update:visible', value: boolean): void; (event: 'changed'): void }>();
  interface Requirement {
    declaration: { sheet: number; row: number; position: number; assetId: string; versionId: string; quantity: number };
    issue: string;
    caseId?: string;
    caseRevision?: number;
    bound: boolean;
    selectable: boolean;
  }
  const chosen = ref('');
  function choiceKey(record: Requirement) {
    return [record.declaration.sheet, record.declaration.row, record.caseId, record.caseRevision].join(':');
  }
  interface Job {
    jobId: string;
    state: string;
    fileName: string;
    total: number;
    counts: { state: string; total: number }[];
    setup?: { guides: number; links: number; existing: number; linked: number };
    dataRequirements?: Requirement[];
    items: { position: number; action: string; state: string; message?: string }[];
    followup?: {
      state: string;
      policy?: string;
      legacy?: boolean;
      stage?: string;
      message?: string;
      planId?: string;
      reviewId?: string;
      planName?: string;
      reviewName?: string;
    };
  }
  interface FollowupOptions {
    projectId: string;
    canCreate: boolean;
    canCreatePermission?: boolean;
    serviceGranted?: boolean;
    groups: { id: string; revision: number; planName: string; reviewName: string }[];
  }
  const followupOptions = ref<FollowupOptions>();
  const policy = ref('');
  const targetGroup = ref('');
  const declinedUpdate = ref(false);
  const reviewers = ref<string[]>([]);
  const reviewerOptions = ref<{ label: string; value: string }[]>([]);
  const reviewPassRule = ref('SINGLE');
  const router = useRouter();
  const job = ref<Job>();
  const followupLabel = computed(() => {
    const followup = job.value?.followup;
    if (!followup) return '';
    if (followup.state === 'SKIPPED') return '仅导入，未创建或关联计划';
    if (followup.stage === 'SKIPPED_ZERO_SUCCESS') return '无成功导入用例，未创建计划';
    if (followup.state === 'TERMINATED') return '原操作已终止或关联已变更，不会自动续建';
    // Older servers omit policy only for legacy IMPORT_ONLY results.
    const importOnly = followup.policy === 'IMPORT_ONLY' || (followup.legacy && !followup.policy);
    if (importOnly && ['PENDING', 'SUCCEEDED'].includes(followup.state)) {
      return followup.state === 'PENDING' ? '仅导入，等待处理完成' : '仅导入，未创建或关联计划';
    }
    if (followup.state === 'SUCCEEDED') {
      if (followup.policy === 'CREATE_NEW_PAIR') return '已创建并关联';
      return followup.policy === 'APPEND_EXISTING' ? '已完成关联' : '结果暂未确认，请刷新';
    }
    if (followup.state === 'PENDING') {
      if (['PRECHECKED', 'QUEUED', 'RUNNING'].includes(job.value?.state || '')) return '等待导入完成';
      if (followup.stage === 'TARGET_PENDING') return '关系已建立，正在同步用例';
      return followup.policy === 'CREATE_NEW_PAIR' ? '正在创建并关联' : '正在关联';
    }
    if (followup.state === 'FAILED') {
      if (followup.stage === 'TARGET_PENDING') return '用例已导入，计划关系已建立，评审用例同步未完成';
      if (followup.planId && followup.reviewId) return '用例已导入，计划已创建，关联后处理未完成';
      if (followup.planId) return '用例已导入，测试计划已创建，后续步骤未完成';
      return '用例已导入，计划创建或关联未完成';
    }
    return followup.state === 'LEGACY_ADOPTION_REQUIRED' ? '原任务需核对，成功结果保留' : '结果暂未确认，请刷新';
  });
  function openTarget(review: boolean) {
    const id = review ? job.value?.followup?.reviewId : job.value?.followup?.planId;
    if (id)
      router.push({
        name: review ? TestPlanRouteEnum.TEST_PLAN_REVIEW_DETAIL : TestPlanRouteEnum.TEST_PLAN_INDEX_DETAIL,
        query: { id },
      });
  }
  const paging = useClientTablePaging(
    'case-import-items',
    () => job.value?.total || 0,
    () => props.jobId
  );
  const loading = ref(false);
  const saving = ref(false);
  const error = ref('');
  const queryFailed = ref(false);
  const labels: Record<string, string> = {
    PRECHECKED: '等待提交',
    QUEUED: '排队中',
    RUNNING: '导入中',
    COMPLETED: '全部处理完成',
    PARTIAL: '部分未成功',
    STOPPED: '已停止',
    EXPIRED: '已过期',
    FAILED: '失败',
    PENDING: '待处理',
    SUCCESS: '成功',
    INVALID: '校验不通过',
    SKIPPED: '未覆盖，已跳过',
    CREATE: '新增',
    UPDATE: '覆盖',
  };
  let sequence = 0;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let previous = '';
  function clearTimer() {
    if (timer) clearTimeout(timer);
    timer = undefined;
  }
  let generation = 0;
  let optionsPromise: Promise<void> | undefined;
  let pendingLoad: { key: string; promise: Promise<void> } | undefined;
  let reviewersLoaded = false;
  let reviewersPromise: Promise<void> | undefined;
  function loadReviewers(context: number): Promise<void> {
    const options = followupOptions.value;
    if (!options || reviewersLoaded || policy.value !== 'CREATE_NEW_PAIR') return Promise.resolve();
    if (reviewersPromise) return reviewersPromise;
    const { projectId } = options;
    const promise = (async () => {
      try {
        const users = await getReviewUsers(projectId, '');
        if (context !== generation) return;
        reviewerOptions.value = users.map((user) => ({ label: user.name, value: user.id }));
        reviewersLoaded = true;
      } catch {
        if (context === generation) error.value = '无法加载评审人，请刷新重试或选择仅导入';
      }
    })();
    reviewersPromise = promise;
    return promise.finally(() => {
      if (reviewersPromise === promise) reviewersPromise = undefined;
    });
  }
  function loadOptions(id: string, context: number): Promise<void> {
    if (followupOptions.value) return loadReviewers(context);
    if (optionsPromise) return optionsPromise;
    const promise = (async () => {
      const options = await MSR.get<FollowupOptions>({
        url: `/ai/case-imports/${encodeURIComponent(id)}/followup-options`,
      });
      if (context !== generation) return;
      followupOptions.value = options;
      if (!options.groups.length && options.canCreate) policy.value = 'CREATE_NEW_PAIR';
      if (options.groups.length === 1) targetGroup.value = options.groups[0].id;
      await loadReviewers(context);
    })();
    optionsPromise = promise;
    return promise.finally(() => {
      if (optionsPromise === promise) optionsPromise = undefined;
    });
  }
  function load(): Promise<void> {
    if (!props.visible || !props.jobId) return Promise.resolve();
    clearTimer();
    const id = props.jobId;
    const context = generation;
    const { current } = paging.value.pagination;
    const { pageSize } = paging.value.pagination;
    const key = `${context}:${id}:${current}:${pageSize}`;
    if (pendingLoad?.key === key) return pendingLoad.promise;
    const request = ++sequence;
    loading.value = true;
    error.value = '';
    const promise = (async () => {
      try {
        const result = await MSR.get<Job>({
          url: `/ai/case-imports/${encodeURIComponent(id)}`,
          params: { current, pageSize },
        });
        if (request !== sequence || context !== generation) return;
        job.value = result;
        queryFailed.value = false;
        if (result.state === 'PRECHECKED') await loadOptions(id, context);
        if (request !== sequence || context !== generation) return;
        if (previous && previous !== result.state && ['COMPLETED', 'PARTIAL', 'STOPPED'].includes(result.state))
          emit('changed');
        previous = result.state;
        if (
          ['QUEUED', 'RUNNING'].includes(result.state) ||
          (result.state !== 'PRECHECKED' && result.followup?.state === 'PENDING')
        )
          timer = setTimeout(load, 3000);
      } catch (failure) {
        if (request === sequence && context === generation) {
          queryFailed.value = true;
          error.value = formatAppErrorMessage(ensureAppError(failure, '无法查询导入状态，请重试'));
        }
      } finally {
        if (request === sequence && context === generation) loading.value = false;
        if (pendingLoad?.key === key) pendingLoad = undefined;
      }
    })();
    pendingLoad = { key, promise };
    return promise;
  }
  watch(policy, () => loadReviewers(generation));
  async function action(value: string) {
    if (saving.value || loading.value || queryFailed.value) return;
    const id = props.jobId;
    const context = generation;
    saving.value = true;
    clearTimer();
    try {
      const group = followupOptions.value?.groups.find((item) => item.id === targetGroup.value);
      if (value === 'commit' && (!policy.value || (policy.value === 'APPEND_EXISTING' && !group))) {
        error.value = '请选择导入关联策略与目标';
        return;
      }
      await MSR.post({
        url: `/ai/case-imports/${encodeURIComponent(id)}/${value}`,
        data:
          value === 'commit'
            ? {
                policy: policy.value,
                targetGroupId: group?.id,
                expectedGroupRevision: group?.revision,
                reviewers: policy.value === 'CREATE_NEW_PAIR' ? reviewers.value : undefined,
                reviewPassRule: policy.value === 'CREATE_NEW_PAIR' ? reviewPassRule.value : undefined,
              }
            : undefined,
      });
      if (context === generation) await load();
    } catch (failure) {
      if (context === generation) {
        await load();
        if (
          context === generation &&
          (queryFailed.value ||
            !['COMPLETED', 'SUCCEEDED'].includes(job.value?.followup?.state || job.value?.state || ''))
        )
          error.value = `操作结果暂未确认，请先核对刷新后的原任务。${formatAppErrorMessage(
            ensureAppError(failure, '请刷新查询')
          )}`;
      }
    } finally {
      if (context === generation) saving.value = false;
    }
  }
  async function bindRequirement(record: Requirement) {
    if (!record.selectable || chosen.value !== choiceKey(record) || saving.value || loading.value || queryFailed.value)
      return;
    const context = generation;
    saving.value = true;
    error.value = '';
    try {
      await MSR.post({
        url: `/ai/case-imports/${encodeURIComponent(props.jobId)}/requirements`,
        data: {
          sheet: record.declaration.sheet,
          row: record.declaration.row,
          caseId: record.caseId,
          caseRevision: record.caseRevision,
          confirmed: true,
        },
      });
      if (context === generation) {
        chosen.value = '';
        await load();
      }
    } catch (failure) {
      if (context === generation) {
        await load();
        if (context === generation)
          error.value = formatAppErrorMessage(ensureAppError(failure, '关联结果待核实，请刷新后核对原任务。'));
      }
    } finally {
      if (context === generation) saving.value = false;
    }
  }
  async function retryFollowup() {
    if (saving.value || loading.value || queryFailed.value || job.value?.followup?.state !== 'FAILED') return;
    const id = props.jobId;
    const context = generation;
    saving.value = true;
    clearTimer();
    try {
      await MSR.post({ url: `/ai/case-imports/${encodeURIComponent(id)}/followup/retry` });
      if (context === generation) await load();
    } catch (failure) {
      if (context === generation) {
        await load();
        if (context === generation && (queryFailed.value || !['SUCCEEDED'].includes(job.value?.followup?.state || '')))
          error.value = `操作结果暂未确认，请先核对刷新后的原任务。${formatAppErrorMessage(
            ensureAppError(failure, '请刷新查询')
          )}`;
      }
    } finally {
      if (context === generation) saving.value = false;
    }
  }
  watch([() => paging.value.pagination.current, () => paging.value.pagination.pageSize], () => {
    if (props.visible) load();
  });
  watch(
    [() => props.jobId, () => props.visible],
    () => {
      ++generation;
      ++sequence;
      saving.value = false;
      loading.value = false;
      queryFailed.value = false;
      optionsPromise = undefined;
      pendingLoad = undefined;
      reviewersLoaded = false;
      reviewersPromise = undefined;
      reviewerOptions.value = [];
      clearTimer();
      chosen.value = '';
      job.value = undefined;
      followupOptions.value = undefined;
      policy.value = '';
      targetGroup.value = '';
      reviewers.value = [];
      declinedUpdate.value = false;
      previous = '';
      paging.value.onPageChange(1);
      if (props.visible) load();
    },
    { immediate: true }
  );
  onBeforeUnmount(() => {
    ++generation;
    ++sequence;
    clearTimer();
  });
</script>
