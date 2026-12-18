<template>
  <div class="p-4">
    <h1>全部运行</h1>
    <a-alert v-if="linked" type="info"
      >正在核查来自质量工作台的指定运行。<a-button type="text" @click="clearLink()">返回全部运行</a-button></a-alert
    >
    <p>查看测试准备、执行、终态和归档。无需先选择业务资产；连接中断不代表测试结束。</p>
    <a-space wrap>
      <label for="run-source"
        >来源
        <select id="run-source" v-model="sourceType" @change="reset"
          ><option value="">全部</option
          ><option value="EXTERNAL_SESSION">外部执行器</option
          ><option value="TASK">托管任务</option
          ><option value="SUBMISSION">用例提交</option></select
        ></label
      >
      <label for="run-keyword"
        >任务名称 <input id="run-keyword" v-model="keyword" maxlength="255" @keyup.enter="reset"
      /></label>
      <label for="run-status"
        >状态
        <select id="run-status" v-model="status" @change="reset"
          ><option value="">全部</option
          ><option
            v-for="value in ['PREPARING', 'EXECUTING', 'WAITING', 'SUCCESS', 'FAILED', 'CANCELED', 'BLOCKED']"
            :key="value"
            :value="value"
            >{{ label(value) }}</option
          ></select
        ></label
      >
      <label for="run-created-after"
        >开始时间从 <input id="run-created-after" v-model="createdAfter" type="datetime-local"
      /></label>
      <label for="run-created-before"
        >开始时间至 <input id="run-created-before" v-model="createdBefore" type="datetime-local"
      /></label>
      <a-button :loading="loading" @click="reset">查询 / 刷新</a-button>
      <a-button v-if="canReadReuse" @click="router.push('/execution/reuse-records')">独立执行事实</a-button>
    </a-space>
    <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
    <a-spin :loading="loading">
      <a-empty v-if="!loading && !rows.length && !error" description="当前条件下暂无可读取的运行" />
      <div v-if="rows.length" class="run-table" tabindex="0" role="region" aria-label="测试运行列表">
        <table>
          <caption>当前项目运行记录</caption>
          <thead
            ><tr
              ><th scope="col">任务</th><th scope="col">来源</th><th scope="col">执行器</th
              ><th scope="col">阶段 / 结论</th><th scope="col">连接</th><th scope="col">归档</th
              ><th scope="col">开始时间</th><th scope="col">结束时间</th><th scope="col">知识处理</th
              ><th scope="col">操作</th></tr
            ></thead
          >
          <tbody
            ><tr v-for="row in rows" :key="`${row.sourceType}:${row.id}`">
              <th scope="row">{{ row.title }}</th
              ><td>{{ label(row.sourceType) }}</td
              ><td>{{
                row.sourceType === 'SUBMISSION'
                  ? `提交用户：${row.submittedBy || '未记录'}`
                  : row.executorId || '未记录'
              }}</td
              ><td
                >{{ label(row.phase) }} / {{ label(row.outcome) }}
                <p v-if="row.resultSummary"
                  >通过 {{ row.resultSummary.passed }} / 失败 {{ row.resultSummary.failed }} / 未执行
                  {{ row.resultSummary.notExecuted }}</p
                > </td
              ><td>{{ row.connection === 'NOT_APPLICABLE' ? '无需持续连接' : label(row.connection) }}</td
              ><td>{{ label(row.archive.state) }}</td
              ><td>{{ time(row.createdAt) }}</td> <td>{{ time(row.finishedAt) }}</td
              ><td
                >{{ knowledgeLabel(row.knowledgeState)
                }}<p v-if="row.knowledge?.origin === 'PARENT'">来自所属运行</p></td
              >
              <td><a-button :aria-label="`查看 ${row.title} 详情`" @click="open(row)">详情</a-button></td>
            </tr></tbody
          >
        </table>
      </div>
    </a-spin>
    <a-space class="my-4"
      ><a-button :disabled="loading || !cursorHistory.length" @click="previous">上一批</a-button
      ><a-button :disabled="loading || !hasMore" @click="next">下一批</a-button></a-space
    >
    <a-drawer :visible="visible" title="运行详情" :width="760" :footer="false" @cancel="close">
      <a-alert v-if="detailError" type="error" role="alert">{{ detailError }}</a-alert>
      <a-spin :loading="detailLoading">
        <template v-if="detail">
          <h2>{{ detail.title }}</h2
          ><p>{{ label(detail.phase) }} / {{ label(detail.outcome) }}</p>
          <p v-if="selected">来源运行编号：{{ selected.id }}</p>
          <ExecutionFlowSummary
            v-if="selected?.sourceType === 'EXTERNAL_SESSION'"
            :project-id="app.currentProjectId"
            :session-id="selected.id"
            :active="visible"
          />
          <p v-if="selected?.sourceType === 'TASK'">下方恢复进度属于整个任务，实际结果仅展示本次尝试。</p>
          <MsExecutionProgress
            v-if="
              selected &&
              (selected.sourceType === 'EXTERNAL_SESSION' || (selected.sourceType === 'TASK' && selected.rootId))
            "
            :project-id="app.currentProjectId"
            :source-type="selected.sourceType"
            :source-id="selected.sourceType === 'TASK' ? selected.rootId : selected.id"
          />
          <p v-if="detail.previousSessionId"
            >前次运行：{{ detail.previousSessionId }}
            <a-button @click="openRelated('EXTERNAL_SESSION', detail.previousSessionId)">查看前次运行</a-button></p
          >
          <h3>关联用例提交</h3>
          <a-button
            v-for="submissionId in detail.submissionIds || []"
            :key="submissionId"
            @click="openRelated('SUBMISSION', submissionId)"
            >查看提交 {{ submissionId }}</a-button
          >
          <p v-if="!detail.submissionIds?.length">没有显式关联的用例提交。</p>
          <h3>资料版本</h3
          ><ul
            ><li v-for="(material, index) in detail.materials || []" :key="index"
              >{{ material.title || material.id }} · {{ material.version || material.hash || '版本未记录' }}</li
            ></ul
          >
          <h3>固定测试范围</h3
          ><ul
            ><li v-for="key in detail.scope" :key="key">{{ key }}</li></ul
          >
          <h3>实际结果</h3
          ><ul
            ><li v-for="item in detail.results.results || []" :key="item.key"
              >{{ item.key }}：{{ label(item.result) }}；{{ item.actual
              }}<span v-if="item.reason">；原因：{{ item.reason }}</span></li
            ></ul
          >
          <p>数据留存：{{ detail.results.retention || '尚未提交' }}</p>
          <h3>独立事实与证据</h3>
          <a-button
            v-for="record in detail.reuseRecords || []"
            :key="record.recordId"
            @click="showRecord(record.recordId)"
            >查看记录 {{ record.recordId }}</a-button
          >
          <p v-if="!detail.reuseRecords?.length">尚无可读取的独立执行记录；运行结果与派生文档归档分别显示。</p>
          <h3>关键事件</h3
          ><ul
            ><li v-for="event in detail.events || []" :key="event.id"
              >{{ event.stage }}：{{ event.summary }} · {{ time(event.createTime) }}</li
            ></ul
          >
          <h3>知识处理</h3
          ><p>{{ knowledgeLabel(detail.knowledge.state) }}：{{ detail.knowledge.reason || '暂无评估说明' }}</p>
          <p v-if="detail.closure"
            >测试事实：{{ detail.closure.facts === 'DONE' ? '已保存' : '待保存' }}；知识收尾：{{
              detail.closure.complete ? '已完成' : '待处理'
            }}</p
          >
          <p v-if="detail.knowledgeJob?.state"
            >评估任务：{{ knowledgeLabel(detail.knowledgeJob.state) }}；已尝试 {{ detail.knowledgeJob.attempts }} 次</p
          >
          <a-button v-if="canRetryKnowledge" :loading="knowledgeRetrying" @click="retryKnowledge">{{
            detail.knowledge.state === 'NOT_ASSESSED' ? '为本运行补建知识评估待办' : '重试知识评估'
          }}</a-button>
          <a-button v-if="canReadReuse" @click="router.push('/test-assets/business')">查看业务知识资产</a-button>
          <h3>等待与恢复</h3>
          <p>{{ detail.waiting?.reason || '暂无等待原因' }}</p>
          <p v-if="detail.waiting?.requiredSupport">所需支持：{{ detail.waiting.requiredSupport }}</p>
          <p v-if="detail.waiting?.recoverySteps">恢复步骤：{{ detail.waiting.recoverySteps }}</p>
          <p v-if="detail.checkpointId"
            >检查点：{{ detail.checkpointId }}；恢复前必须核对未知操作回执，不能自动重复操作。</p
          >
          <p v-if="detail.knowledge.environment">适用环境：{{ detail.knowledge.environment }}</p>
          <p v-if="detail.knowledge.baseline"
            >原知识基线：{{
              detail.knowledge.baseline.newKnowledge
                ? '首次建立知识'
                : `${detail.knowledge.baseline.assetId} / ${detail.knowledge.baseline.versionId}`
            }}</p
          >
          <h3>资料与知识处理修订</h3>
          <a-button
            v-for="operation in detail.operationHistory || []"
            :key="operation.requestId"
            @click="loadReceipt(operation.requestId)"
            >{{ time(operation.createTime) }} · {{ label(operation.action) }}</a-button
          >
          <a-alert v-if="receiptError" type="error">{{ receiptError }}</a-alert>
          <a-spin :loading="receiptLoading"
            ><template v-if="receiptData">
              <p>{{ label(receiptData.action) }}：{{ receiptData.data.reason || '已记录' }}</p>
              <p v-if="receiptData.data.phase">阶段：{{ label(receiptData.data.phase) }}</p>
              <p v-if="receiptData.data.state"
                >知识：{{ label(receiptData.data.state) }}；{{ receiptData.data.difference }}；{{
                  receiptData.data.basis
                }}</p
              >
              <p v-if="receiptData.data.environment">适用环境：{{ receiptData.data.environment }}</p>
              <p v-if="receiptData.data.baseline"
                >原知识基线：{{
                  receiptData.data.baseline.newKnowledge
                    ? '首次建立知识'
                    : `${receiptData.data.baseline.assetId} / ${receiptData.data.baseline.versionId}`
                }}</p
              >
              <ul
                ><li v-for="(material, index) in receiptData.data.materials || []" :key="index"
                  >{{ material.title || material.id }} · {{ material.version || material.hash }}</li
                ></ul
              >
            </template></a-spin
          >
          <h3>归档回执</h3><p>{{ label(detail.archive?.state) }}</p>
          <a-alert v-if="detail.archive?.message" :type="detail.archive.state === 'UNAVAILABLE' ? 'warning' : 'info'">{{
            detail.archive.message
          }}</a-alert>
          <p v-if="detail.archive?.id"
            >归档编号：{{ detail.archive.id }}；尝试次数：{{ detail.archive.attempts ?? '未记录' }}</p
          >
          <p v-if="detail.archive?.documentId">事实文档：{{ detail.archive.documentId }}</p>
          <p v-if="detail.archive?.datasetId">数据资产：{{ detail.archive.datasetId }}</p>
          <a-button v-if="detail.archive?.state === 'FAILED'" :loading="retrying" @click="retryArchive"
            >重试归档</a-button
          >
          <a-button v-if="selected" @click="open(selected)">刷新归档回执</a-button>
          <a-alert v-if="selected?.connection === 'DISCONNECTED'"
            >原执行器连接中断；让原执行器恢复当前运行，核对最后检查点后继续。连接超时不改变测试结论。</a-alert
          >
          <a-button v-if="canReadReuse" @click="showFacts">查看独立事实及证据</a-button>
          <a-button
            v-if="selected?.sourceType === 'TASK'"
            @click="router.push(`/execution/tasks/${encodeURIComponent(selected.rootId)}`)"
            >查看托管任务管理</a-button
          >
          <a-button
            v-if="canReadReuse && selected?.sourceType === 'EXTERNAL_SESSION'"
            @click="router.push('/execution/executors')"
            >查看执行事件与纠正</a-button
          >
        </template>
      </a-spin>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';
  import { useRoute, useRouter } from 'vue-router';

  import MsExecutionProgress from '@/components/business/ms-execution-progress/index.vue';
  import ExecutionFlowSummary from './components/ExecutionFlowSummary.vue';

  import MSR from '@/api/http';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';
  import { hasAnyPermission } from '@/utils/permission';

  type Value = Record<string, any>;
  const app = useAppStore();
  const router = useRouter();
  const route = useRoute();
  const linked = ref(false);
  const canReadReuse = computed(() => hasAnyPermission(['BUSINESS_ASSET:READ']));
  const knowledgeRetrying = ref(false);
  const rows = ref<Value[]>([]);
  const sourceType = ref('');
  const keyword = ref('');
  const status = ref('');
  const createdAfter = ref('');
  const createdBefore = ref('');
  const loading = ref(false);
  const error = ref('');
  const cursor = ref('');
  const cursorHistory = ref<string[]>([]);
  const nextCursor = ref('');
  const hasMore = ref(false);
  const visible = ref(false);
  const detail = ref<Value>();
  const selected = ref<Value>();
  const detailError = ref('');
  const detailLoading = ref(false);
  const retrying = ref(false);
  const receiptData = ref<Value>();
  const receiptError = ref('');
  const receiptLoading = ref(false);
  let generation = 0;
  let detailGeneration = 0;
  let receiptSequence = 0;
  const options = { handleForbiddenLocally: true, ignoreCancelToken: true };
  const canRetryKnowledge = computed(
    () =>
      selected.value?.sourceType === 'EXTERNAL_SESSION' &&
      detail.value?.phase === 'TERMINAL' &&
      ['NOT_ASSESSED', 'FAILED'].includes(detail.value?.knowledge?.state) &&
      hasAnyPermission(['AI_EXECUTION:RUN']) &&
      hasAnyPermission(['BUSINESS_ASSET:WRITE'])
  );
  const labels: Record<string, string> = {
    PREPARING: '准备中',
    EXECUTING: '执行中',
    WAITING: '等待中',
    TERMINAL: '已结束',
    LEGACY: '历史信息不足',
    UNKNOWN: '未知',
    SUCCESS: '成功',
    FAILED: '失败',
    CANCELED: '已取消',
    BLOCKED: '受阻',
    PASS: '通过',
    FAIL: '失败',
    NOT_EXECUTED: '未执行',
    EXTERNAL_SESSION: '外部执行器',
    TASK: '托管任务',
    SUBMISSION: '用例提交',
    ONLINE: '在线',
    DISCONNECTED: '连接中断',
    NOT_APPLICABLE: '不适用',
    NOT_READY: '尚未归档',
    PENDING: '待归档',
    PROCESSING: '归档中',
    DONE: '已归档',
    NOT_ASSESSED: '未评估',
    NO_CHANGE: '无需更新',
    CANDIDATE: '候选待确认',
    PUBLISHED: '已发布并回读',
    ERROR: '失败',
    RUNNING: '执行中',
    UNAVAILABLE: '暂不可读',
    CLOSED: '已结束连接',
    UPDATE: '资料与阶段更新',
    FINISH: '测试结束',
    KNOWLEDGE: '知识处理',
    LINK: '关联提交',
  };
  const label = (value: string) => labels[value] || value;
  const knowledgeLabel = (value: string) =>
    ({
      PENDING: '待评估',
      PROCESSING: '评估处理中',
      FAILED: '知识处理失败',
      UNLINKED: '未关联可读取的运行评估',
      UNSUPPORTED: '该来源尚未接入评估',
      NOT_ASSESSED: '历史记录尚未评估',
    }[value] || label(value));
  const time = (value: number) => (value ? new Date(value).toLocaleString() : '未记录');
  function close() {
    detailGeneration++;
    receiptSequence++;
    visible.value = false;
    detail.value = undefined;
    detailLoading.value = false;
    receiptData.value = undefined;
    receiptError.value = '';
    receiptLoading.value = false;
  }
  async function open(row: Value) {
    close();
    selected.value = row;
    visible.value = true;
    detailLoading.value = true;
    detailError.value = '';
    const epoch = ++detailGeneration;
    try {
      const [source, run] = await Promise.all([
        MSR.get<Value>(
          {
            url: `/execution-runs/source/${row.sourceType}/${encodeURIComponent(row.id)}`,
            params: { projectId: app.currentProjectId },
          },
          options
        ),
        row.sourceType === 'EXTERNAL_SESSION' && row.phase !== 'LEGACY'
          ? MSR.get<Value>(
              { url: `/execution-runs/${encodeURIComponent(row.id)}`, params: { projectId: app.currentProjectId } },
              options
            )
          : Promise.resolve(undefined),
      ]);
      if (epoch !== detailGeneration) return;
      const pointer = source.archive || row.archive || { state: 'NOT_READY' };
      const archive = pointer.id
        ? await MSR.get<Value>({ url: `/ai/execution-archives/${encodeURIComponent(pointer.id)}` }, options).catch(
            (failure) => ({
              state: 'UNAVAILABLE',
              message: businessAssetError(failure, '归档回执暂不可读，可刷新重试；运行事实仍独立保留。'),
            })
          )
        : pointer;
      if (epoch === detailGeneration)
        detail.value = run
          ? { ...run, reuseRecords: source.reuseRecords, events: source.events, archive }
          : {
              title: row.title,
              phase: row.phase,
              outcome: row.outcome,
              scope:
                row.sourceType === 'TASK'
                  ? (source.steps || []).map((step: Value) => step.step_id)
                  : (source.facts?.definition?.steps || []).map((step: Value) => step.description),
              results: {
                results: (row.sourceType === 'TASK' ? source.steps || [] : source.facts?.steps || []).map(
                  (step: Value, index: number) => ({
                    key:
                      row.sourceType === 'TASK'
                        ? `${step.step_id}-${step.attempt}-${index}`
                        : `${step.stepNum}-${index}`,
                    result: row.sourceType === 'TASK' ? step.status : step.result,
                    actual:
                      row.sourceType === 'TASK'
                        ? step.output_summary || step.assertion_result || '未记录'
                        : step.actual,
                    reason: row.sourceType === 'TASK' ? step.error_code : undefined,
                  })
                ),
              },
              knowledge: row.knowledge || { state: 'UNLINKED' },
              reuseRecords: source.reuseRecords,
              events: source.events,
              archive,
            };
    } catch (failure) {
      if (epoch === detailGeneration) detailError.value = businessAssetError(failure, '运行详情读取失败。');
    } finally {
      if (epoch === detailGeneration) detailLoading.value = false;
    }
  }
  function clearLink(all = true) {
    const query = { ...route.query };
    delete query.runAttempt;
    delete query.runSource;
    if (all) {
      sourceType.value = '';
      keyword.value = '';
      status.value = '';
      createdAfter.value = '';
      createdBefore.value = '';
    }
    router.replace({ path: route.path, query });
  }
  async function load(target?: { sourceType: string; sourceId: string }) {
    const epoch = ++generation;
    rows.value = [];
    error.value = '';
    hasMore.value = false;
    if (!app.currentProjectId) {
      loading.value = false;
      return;
    }
    loading.value = true;
    try {
      const after = createdAfter.value ? new Date(createdAfter.value).getTime() : undefined;
      const before = createdBefore.value ? new Date(createdBefore.value).getTime() : undefined;
      if (
        (after !== undefined && !Number.isFinite(after)) ||
        (before !== undefined && !Number.isFinite(before)) ||
        (after !== undefined && before !== undefined && after > before)
      ) {
        error.value = '请填写有效时间，且开始时间不能晚于结束时间。';
        return;
      }
      const value = await MSR.get<Value>(
        {
          url: '/execution-runs',
          params: {
            projectId: app.currentProjectId,
            size: 20,
            cursor: cursor.value || undefined,
            sourceType: target?.sourceType || sourceType.value || undefined,
            sourceId: target?.sourceId,
            keyword: keyword.value || undefined,
            status: status.value || undefined,
            createdAfter: after,
            createdBefore: before,
          },
        },
        options
      );
      if (epoch === generation) {
        if (target) {
          if (
            value.items.length !== 1 ||
            value.items[0].id !== target.sourceId ||
            value.items[0].sourceType !== target.sourceType
          ) {
            error.value = '找不到该次运行，请核对当前项目和读取权限。';
            return;
          }
          open(value.items[0]);
        }
        rows.value = value.items;
        hasMore.value = value.hasMore;
        nextCursor.value = value.nextCursor;
      }
    } catch (failure) {
      if (epoch === generation) error.value = businessAssetError(failure, '运行读取失败，请检查权限或网络。');
    } finally {
      if (epoch === generation) loading.value = false;
    }
  }
  function reset() {
    if (linked.value) return clearLink(false);
    linked.value = false;
    cursor.value = '';
    cursorHistory.value = [];
    return load();
  }
  function next() {
    cursorHistory.value.push(cursor.value);
    cursor.value = nextCursor.value;
    load();
  }
  function previous() {
    cursor.value = cursorHistory.value.pop() || '';
    load();
  }
  function showFacts() {
    router.push({
      path: '/execution/reuse-records',
      query: {
        sourceProjectId: app.currentProjectId,
        sourceType: selected.value?.sourceType,
        sourceId: selected.value?.id,
      },
    });
  }
  function openRelated(source: string, id: string) {
    return open({
      sourceType: source,
      id,
      phase: source === 'EXTERNAL_SESSION' ? 'PREPARING' : 'TERMINAL',
      title: source === 'SUBMISSION' ? `关联提交 ${id}` : '前次运行',
      archive: { state: 'NOT_READY' },
    });
  }
  function showRecord(recordId: string) {
    router.push({ path: '/execution/reuse-records', query: { sourceProjectId: app.currentProjectId, recordId } });
  }
  async function loadReceipt(requestId: string) {
    if (!selected.value) return;
    const epoch = detailGeneration;
    const sequence = ++receiptSequence;
    const { id } = selected.value;
    receiptLoading.value = true;
    receiptError.value = '';
    receiptData.value = undefined;
    try {
      const result = await MSR.get<Value>(
        {
          url: `/execution-runs/${encodeURIComponent(id)}/operations/${encodeURIComponent(requestId)}`,
          params: { projectId: app.currentProjectId },
        },
        options
      );
      if (epoch === detailGeneration && sequence === receiptSequence && selected.value?.id === id)
        receiptData.value = result.status === 'RECORDED' ? result : undefined;
    } catch (failure) {
      if (epoch === detailGeneration && sequence === receiptSequence)
        receiptError.value = businessAssetError(failure, '修订回执读取失败。');
    } finally {
      if (epoch === detailGeneration && sequence === receiptSequence) receiptLoading.value = false;
    }
  }
  async function retryArchive() {
    if (!detail.value?.archive?.id) return;
    retrying.value = true;
    const epoch = detailGeneration;
    try {
      await MSR.post({ url: `/ai/execution-archives/${encodeURIComponent(detail.value.archive.id)}/retry` }, options);
      if (epoch === detailGeneration) {
        close();
        await load();
      }
    } catch (failure) {
      if (epoch === detailGeneration) detailError.value = businessAssetError(failure, '归档重试失败。');
    } finally {
      retrying.value = false;
    }
  }
  async function retryKnowledge() {
    if (!canRetryKnowledge.value || !selected.value || knowledgeRetrying.value) return;
    const epoch = detailGeneration;
    const current = selected.value;
    knowledgeRetrying.value = true;
    try {
      await MSR.post(
        {
          url: `/execution-runs/${encodeURIComponent(current.id)}/knowledge-job/retry`,
          data: {
            projectId: app.currentProjectId,
            requestId: `knowledge-retry:${current.id}:${detail.value?.revision}`,
            data: { expectedRevision: detail.value?.revision },
          },
        },
        options
      );
      if (epoch === detailGeneration) {
        await open(current);
        await load();
      }
    } catch (failure) {
      if (epoch === detailGeneration)
        detailError.value = businessAssetError(failure, '知识评估待办创建失败，请刷新处理状态后重试。');
    } finally {
      knowledgeRetrying.value = false;
    }
  }
  watch(
    [
      () => app.currentProjectId,
      () => app.currentOrgId,
      () => route.path,
      () => route.query.runSource,
      () => route.query.runAttempt,
      () => route.query.pId,
      () => route.query.orgId,
    ],
    () => {
      close();
      generation++;
      loading.value = false;
      rows.value = [];
      linked.value = false;
      if (route.path.replace(/\/$/, '') !== '/execution/runs') return;
      const { runSource, runAttempt, pId, orgId } = route.query;
      if (runSource === undefined && runAttempt === undefined) {
        reset();
        return;
      }
      linked.value = true;
      cursor.value = '';
      cursorHistory.value = [];
      hasMore.value = false;
      keyword.value = '';
      status.value = '';
      createdAfter.value = '';
      createdBefore.value = '';
      sourceType.value = '';
      if (
        !app.currentProjectId ||
        !app.currentOrgId ||
        pId !== app.currentProjectId ||
        orgId !== app.currentOrgId ||
        typeof runSource !== 'string' ||
        !['TASK', 'EXTERNAL_SESSION', 'SUBMISSION'].includes(runSource) ||
        typeof runAttempt !== 'string' ||
        !/^[a-zA-Z0-9_-]{1,64}$/.test(runAttempt)
      ) {
        error.value = '运行链接与项目、组织或来源不匹配，请重新选择运行。';
        return;
      }
      sourceType.value = runSource;
      load({ sourceType: runSource, sourceId: runAttempt });
    },
    { immediate: true }
  );
  onBeforeUnmount(() => {
    generation++;
    close();
  });
</script>

<style scoped>
  .run-table {
    overflow: auto;
    max-inline-size: 100%;
    max-block-size: 65vh;
  }
  table {
    border-collapse: separate;
    border-spacing: 0;
    width: 100%;
  }
  th,
  td {
    padding: 12px;
    text-align: start;
    border-block-end: 1px solid var(--color-border-2);
  }
  thead {
    position: sticky;
    inset-block-start: 0;
    background: var(--color-bg-2);
  }
</style>
