<template>
  <section class="execution-records" aria-label="独立执行记录">
    <a-space wrap aria-label="执行记录筛选">
      <a-select
        v-model="recordStatus"
        allow-clear
        placeholder="全部结果"
        :options="
          ['RUNNING', 'PASS', 'FAIL', 'BLOCKED', 'CANCELED', 'NOT_EXECUTED'].map((value) => ({
            value,
            label: statusLabel(value),
          }))
        "
        style="width: 160px"
      />
      <a-select
        v-model="knowledgeUsage"
        allow-clear
        placeholder="全部知识关联"
        :options="[
          { value: 'NONE', label: '未关联知识资产' },
          { value: 'REFERENCED', label: '已引用知识版本' },
        ]"
        style="width: 180px"
      />
      <a-input v-model="recordKeyword" placeholder="记录或来源编号" :max-length="255" @press-enter="resetPages" />
      <a-button :loading="loading" @click="resetPages">查询</a-button>
      <a-button @click="resetFilters">重置</a-button>
    </a-space>
    <a-space wrap class="record-toolbar"
      ><a-button @click="resetPages">刷新记录</a-button><a-button @click="createRecord">关联运行 / 新增记录</a-button
      ><span>实际运行事实与业务知识独立保存</span></a-space
    >
    <a-alert v-if="error" type="error">{{ error }}</a-alert>
    <a-spin :loading="loading">
      <a-empty v-if="!loading && !records.length && !error" description="暂无可读取的执行记录" />
      <a-list v-if="records.length" aria-label="执行记录列表">
        <a-list-item v-for="row in records" :key="row.recordId" class="record-item">
          <article class="record-content">
            <div class="record-heading"
              ><h3>{{ row.title || row.recordId }}</h3
              ><a-button :aria-label="`查看 ${row.title || row.recordId} 详情`" @click="open(row.recordId)"
                >查看详情</a-button
              ></div
            >
            <p class="record-meta"
              >{{ sourceLabel(row.sourceType) }} ·
              {{ row.sourceType === 'LEGACY_UNATTRIBUTED' ? '历史未归属片段（非实测）' : statusLabel(row.status) }} ·
              {{ recordTime(row.createdAt) }} · 修订 {{ row.revision }}</p
            >
            <p v-if="row.resultSummary"
              >通过 {{ row.resultSummary.passed }} / 失败 {{ row.resultSummary.failed }} / 未执行
              {{ row.resultSummary.notExecuted }}</p
            >
            <p
              >{{
                row.knowledgeUsage?.referenceCount
                  ? `已引用 ${row.knowledgeUsage.referenceCount} 项固定知识版本`
                  : '未关联知识资产'
              }}；{{ archiveLabel(row.archiveState) }}</p
            >
            <p class="record-id">记录编号：{{ row.recordId }}</p>
          </article>
        </a-list-item>
      </a-list>
    </a-spin>
    <a-space
      ><a-button :disabled="loading || page <= 1" @click="changePage(page - 1)">上一批</a-button
      ><span>第 {{ page }} 批；本批可见 {{ total }} 条（非全量总数）</span
      ><a-button :disabled="loading || !hasMore" @click="changePage(page + 1)">下一批</a-button></a-space
    >
    <a-drawer :visible="visible" title="独立运行事实" :width="760" :footer="false" @cancel="close">
      <a-alert v-if="detailError" type="error">{{ detailError }}</a-alert>
      <a-spin :loading="detailLoading">
        <template v-if="detail">
          <template v-if="creating">
            <a-form :model="detail" layout="vertical">
              <a-form-item label="真实来源类型"
                ><a-select v-model="detail.sourceType" :options="['EXTERNAL_SESSION', 'TASK', 'SUBMISSION']"
              /></a-form-item>
              <a-form-item label="来源项目 ID"><a-input v-model="detail.sourceProjectId" /></a-form-item>
              <a-form-item label="真实来源 ID（TASK 填 executionId，SUBMISSION 填提交 ID）"
                ><a-input v-model="detail.sourceId"
              /></a-form-item>
              <a-button v-if="detail.sourceType === 'EXTERNAL_SESSION'" @click="loadSessions"
                >选择已有真实会话</a-button
              >
              <a-select
                v-if="sessions.length"
                v-model="detail.sourceId"
                :options="sessions.map((s) => ({ label: s.id, value: s.id }))"
              />
              <a-form-item label="知识分支"
                ><a-select v-model="newBranch" :options="branchKeys || []" :disabled="!singleKnowledgeRef"
              /></a-form-item>
              <a-button @click="loadKnowledge">固定知识版本及步骤清单</a-button>
              <a-form-item v-if="newRefs.knowledgeRefs === '[]'" label="本次检查点标识（JSON 数组，无知识引用时填写）"
                ><a-textarea v-model="ownScope"
              /></a-form-item>
              <a-alert
                >配置仅填写 id/version；数据填写
                id/versionId/recordKeys/usageStatus/reuseConditions；证据必须为原来源真实 ID。不得填写秘密值。</a-alert
              >
              <a-form-item v-for="key in refKeys" :key="key" :label="`${key}（JSON 数组）`"
                ><a-textarea v-model="newRefs[key]"
              /></a-form-item>
              <a-form-item label="本轮状态（TASK/SUBMISSION 必须与原结论一致）"
                ><a-select v-model="status" :options="['RUNNING', 'PASS', 'FAIL', 'BLOCKED']"
              /></a-form-item>
              <a-button v-if="!editable" :loading="saving" @click="save">关联原始执行记录</a-button>
            </a-form>
          </template>
          <p>{{ detail.sourceType }} · {{ detail.sourceId || '无运行/会话归属' }} · 修订 {{ detail.revision }}</p>
          <a-alert v-if="detail.sourceType === 'LEGACY_UNATTRIBUTED'"
            >历史片段不代表真实运行，不计入通过或失败次数。</a-alert
          >
          <a-alert v-else-if="!editable">原执行事实只读；修正须进入原执行流程。</a-alert>
          <h3>执行时知识版本</h3>
          <p v-for="reference in detail.knowledgeRefs || []" :key="`${reference.versionId}:${reference.branchKey}`">
            <a-link @click="emit('version', { assetId: reference.assetId, versionId: reference.versionId })"
              >{{ reference.assetId }} / {{ reference.versionId }} / {{ reference.branchKey }}</a-link
            >
          </p>
          <h3>配置与数据版本（只读引用）</h3>
          <pre>{{ pretty({ configRefs: detail.configRefs || [], datasetRefs: detail.datasetRefs || [] }) }}</pre>
          <h3>原始事实</h3><pre>{{ pretty(detail.facts) }}</pre>
          <template v-if="editable">
            <a-form :model="inputs" layout="vertical">
              <a-form-item label="本轮结论"
                ><a-select v-model="status" :options="['RUNNING', 'PASS', 'FAIL', 'BLOCKED']"
              /></a-form-item>
              <a-form-item label="修订理由（保存新修订必填）"><a-input v-model="reason" /></a-form-item>
              <a-alert
                >冻结版本引用不可修改。步骤必须覆盖 frozenStepKeys；BLOCKED 需要
                blockedReason、attempts、requiredSupport、recoverySteps
                和真实证据引用。秘密仅保存配置版本引用。</a-alert
              >
              <a-form-item v-for="field in fields" :key="field.key" :label="field.label">
                <a-textarea
                  v-model="inputs[field.key]"
                  :auto-size="{ minRows: 2, maxRows: 10 }"
                  :placeholder="field.example"
                />
              </a-form-item>
              <a-space
                ><a-button type="primary" :loading="saving" @click="save">保存修订</a-button
                ><a-button @click="checkRequest">查询请求状态</a-button></a-space
              >
            </a-form>
          </template>
          <template v-else
            ><h3>补充事实 / 来源片段</h3><pre>{{ pretty(detail.supplement) }}</pre>
          </template>
          <h3>真实证据</h3>
          <a-button
            v-for="reference in detail.evidenceRefs || []"
            :key="reference.evidenceId"
            @click="viewEvidence(reference.evidenceId)"
            >{{ reference.evidenceId }}</a-button
          >
          <img v-if="imageUrl" :src="imageUrl" alt="当前记录的原始执行证据" style="max-width: 100%" />
        </template>
      </a-spin>
    </a-drawer>
  </section>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue';

  import MSR from '@/api/http';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';

  const app = useAppStore();
  const props = defineProps<{
    assetId: string;
    sourceProjectId: string;
    versionId?: string;
    branchKeys?: string[];
    initialRecordId?: string;
    sourceType?: string;
    sourceId?: string;
  }>();
  const emit = defineEmits<{ (e: 'version', value: { assetId: string; versionId: string }): void }>();
  type Value = Record<string, any>;
  const options = { handleForbiddenLocally: true, ignoreCancelToken: true };
  const recordStatus = ref('');
  const knowledgeUsage = ref('');
  const recordKeyword = ref('');
  const statusLabels: Record<string, string> = {
    RUNNING: '执行中',
    PASS: '通过',
    FAIL: '存在测试失败',
    BLOCKED: '受阻',
    CANCELED: '已取消',
    NOT_EXECUTED: '未执行',
  };
  const statusLabel = (value: string) => statusLabels[value] || '结果未记录';
  const sourceLabel = (value: string) =>
    ({ EXTERNAL_SESSION: '外部运行', SUBMISSION: '用例提交', TASK: '托管运行', LEGACY_UNATTRIBUTED: '历史片段' }[
      value
    ] || value);
  const archiveLabel = (value: string) =>
    ({ DONE: '已归档', PENDING: '待归档', PROCESSING: '归档中', FAILED: '归档失败', NOT_READY: '尚未归档' }[value] ||
    '归档状态未记录');
  const recordTime = (value: number) => (value ? new Date(value).toLocaleString() : '时间未记录');
  const records = ref<Value[]>([]);
  const total = ref(0);
  const page = ref(1);
  const cursors = ref<(string | undefined)[]>([undefined]);
  const nextCursor = ref<string>();
  const hasMore = ref(false);
  let listGeneration = 0;
  const loading = ref(false);
  const error = ref('');
  const visible = ref(false);
  const detail = ref<Value>();
  const detailError = ref('');
  const detailLoading = ref(false);
  const saving = ref(false);
  const imageUrl = ref('');
  const status = ref('RUNNING');
  const reason = ref('');
  const creating = ref(false);
  const ownScope = ref('[]');
  const sessions = ref<Value[]>([]);
  const refKeys = ['knowledgeRefs', 'configRefs', 'datasetRefs', 'evidenceRefs'];
  const newRefs = reactive<Record<string, string>>({});
  const singleKnowledgeRef = computed(() => {
    try {
      const refs = JSON.parse(newRefs.knowledgeRefs || '[]');
      return Array.isArray(refs) &&
        refs.length === 1 &&
        refs[0]?.assetId === props.assetId &&
        refs[0]?.versionId === props.versionId
        ? refs[0]
        : undefined;
    } catch {
      return undefined;
    }
  });
  const newBranch = computed({
    get: () => singleKnowledgeRef.value?.branchKey || '',
    set: (branchKey: string) => {
      if (singleKnowledgeRef.value)
        newRefs.knowledgeRefs = JSON.stringify([{ ...singleKnowledgeRef.value, branchKey }], null, 2);
    },
  });

  const inputs = reactive<Record<string, string>>({});
  const fields = [
    { key: 'actualInputs', label: '实际输入（JSON 对象）', example: '{"activityId":"本轮实际值"}' },
    {
      key: 'steps',
      label: '步骤与尝试（JSON 数组）',
      example: '[{"stepKey":"save","attempt":1,"startedAt":1,"endedAt":2,"expectedSnapshot":"预期","result":"PASS"}]',
    },
    { key: 'businessOutputs', label: '实际业务输出（JSON 对象）', example: '{"saved":true}' },
    { key: 'attempts', label: '排障尝试（JSON 数组）', example: '[{"action":"回查","result":"不可达"}]' },
    { key: 'retention', label: '保留策略（JSON 对象）', example: '{"policy":"原执行保留策略"}' },
    { key: 'actualOutcome', label: '实际结论（JSON 字符串或对象）', example: '"保存后回查成功"' },
    { key: 'blockedReason', label: '阻塞原因（JSON 字符串）', example: '"环境不可达"' },
    { key: 'requiredSupport', label: '所需支持（JSON 字符串）', example: '"恢复测试环境"' },
    { key: 'recoverySteps', label: '恢复步骤（JSON 字符串）', example: '"恢复后从回查步骤继续"' },
  ];
  let generation = 0;
  let evidenceSequence = 0;
  let requestId = '';
  let lastBody = '';
  const editable = computed(() => detail.value?.sourceType === 'EXTERNAL_SESSION');
  const pretty = (value: unknown) => JSON.stringify(value ?? {}, null, 2);
  function clearImage() {
    evidenceSequence += 1;
    if (imageUrl.value) URL.revokeObjectURL(imageUrl.value);
    imageUrl.value = '';
  }
  function close() {
    generation++;
    visible.value = false;
    detail.value = undefined;
    creating.value = false;
    sessions.value = [];
    detailLoading.value = false;
    clearImage();
  }
  function createRecord() {
    close();
    creating.value = true;
    visible.value = true;
    detailError.value = '';
    status.value = 'RUNNING';
    requestId = '';
    lastBody = '';
    ownScope.value = '[]';
    detail.value = {
      sourceType: props.sourceType || 'EXTERNAL_SESSION',
      sourceProjectId: props.sourceProjectId,
      sourceId: props.sourceId || '',
      revision: 0,
      supplement: {},
    };
    refKeys.forEach((key) => {
      newRefs[key] = '[]';
    });
    newRefs.knowledgeRefs = props.assetId
      ? pretty([{ assetId: props.assetId, versionId: props.versionId || '', branchKey: props.branchKeys?.[0] || '' }])
      : '[]';
    fields.forEach((field) => {
      inputs[field.key] = ['steps', 'attempts'].includes(field.key) ? '[]' : '{}';
    });
  }
  async function loadSessions() {
    const epoch = generation;
    const sourceProjectId = detail.value?.sourceProjectId;
    try {
      const result = await MSR.get<Value[]>(
        { url: '/external-executors', params: { projectId: sourceProjectId } },
        options
      );
      if (epoch === generation && sourceProjectId === detail.value?.sourceProjectId) sessions.value = result;
    } catch (failure) {
      if (epoch === generation && sourceProjectId === detail.value?.sourceProjectId)
        detailError.value = businessAssetError(failure, '无法读取已有会话。');
    }
  }
  watch(
    () => [newRefs.knowledgeRefs, detail.value?.sourceProjectId],
    () => {
      if (creating.value && detail.value) {
        detail.value.supplement.frozenStepKeys = [];
        inputs.steps = '[]';
      }
    },
    { flush: 'sync' }
  );
  async function loadKnowledge() {
    if (!detail.value) return;
    const epoch = generation;
    const fingerprint = newRefs.knowledgeRefs;
    const { sourceProjectId } = detail.value;
    const isCurrent = () =>
      epoch === generation &&
      fingerprint === newRefs.knowledgeRefs &&
      sourceProjectId === detail.value?.sourceProjectId;
    try {
      const refs = JSON.parse(fingerprint);
      if (!Array.isArray(refs) || !refs.length) throw new Error('references');
      const frozen: string[] = [];
      const templates: Value[] = [];
      // Sequential authorization keeps each fixed reference independently checked before accepting templates.
      // eslint-disable-next-line no-restricted-syntax
      for (const reference of refs) {
        if (!reference.assetId || !reference.versionId || !reference.branchKey) throw new Error('references');
        // eslint-disable-next-line no-await-in-loop
        const result = await MSR.get<Value>(
          {
            url: `/business-assets/knowledge/assets/${encodeURIComponent(reference.assetId)}`,
            params: { sourceProjectId, versionId: reference.versionId },
          },
          options
        );
        if (!isCurrent()) return;
        if (result.versionId && result.versionId !== reference.versionId) throw new Error('version');
        const branch = (result.knowledge?.operations || result.knowledge?.branches || []).find(
          (b: Value) => (b.operationKey || b.branchKey) === reference.branchKey
        );
        if (!branch) throw new Error('branch');
        // eslint-disable-next-line no-restricted-syntax
        for (const step of branch.steps) {
          frozen.push(
            refs.length > 1
              ? JSON.stringify([reference.assetId, reference.versionId, reference.branchKey, step.stepKey])
              : step.stepKey
          );
          templates.push({ ...reference, stepKey: step.stepKey, expectedSnapshot: step.expectedCheckpoint || '' });
        }
      }
      detail.value.supplement.frozenStepKeys = frozen;
      inputs.steps = pretty(templates);
    } catch (failure) {
      if (isCurrent()) detailError.value = businessAssetError(failure, '固定知识版本失败，请检查版本及分支。');
    }
  }
  async function refresh() {
    const listEpoch = ++listGeneration;
    loading.value = true;
    error.value = '';
    try {
      const result = await MSR.get<{
        records: Value[];
        total: number;
        nextCursor?: string;
        hasMore?: boolean;
        totalExact?: boolean;
      }>(
        {
          url: '/reuse-records',
          params: {
            sourceProjectId: props.sourceProjectId,
            assetId: props.assetId || undefined,
            sourceType: props.sourceType,
            sourceId: props.sourceId,
            page: page.value,
            size: 20,
            cursor: cursors.value[page.value - 1],
            status: recordStatus.value || undefined,
            knowledgeUsage: knowledgeUsage.value || undefined,
            keyword: recordKeyword.value || undefined,
          },
        },
        options
      );
      if (listEpoch === listGeneration) {
        records.value = result.records;
        total.value = result.records.length;
        nextCursor.value = result.nextCursor;
        hasMore.value = result.hasMore === true;
      }
    } catch (failure) {
      if (listEpoch === listGeneration)
        error.value = businessAssetError(failure, '记录读取失败，请检查权限或网络后重试。');
    } finally {
      if (listEpoch === listGeneration) loading.value = false;
    }
  }
  function resetPages() {
    cursors.value = [undefined];
    page.value = 1;
    hasMore.value = false;
    nextCursor.value = undefined;
    return refresh();
  }
  function resetFilters() {
    recordStatus.value = '';
    knowledgeUsage.value = '';
    recordKeyword.value = '';
    resetPages();
  }
  function changePage(value: number) {
    if (loading.value || value < 1) return;
    if (value > page.value) {
      if (!hasMore.value || !nextCursor.value) return;
      cursors.value[value - 1] = nextCursor.value;
    }
    page.value = value;
    refresh();
  }
  async function open(id: string) {
    close();
    visible.value = true;
    const epoch = generation;
    detailLoading.value = true;
    detailError.value = '';
    try {
      const result = await MSR.get<Value>(
        { url: `/reuse-records/${encodeURIComponent(id)}`, params: { sourceProjectId: props.sourceProjectId } },
        options
      );
      if (epoch !== generation) return;
      detail.value = result;
      status.value = result.status;
      reason.value = '';
      requestId = '';
      lastBody = '';
      fields.forEach((field) => {
        inputs[field.key] = JSON.stringify(
          result.supplement?.[field.key] ?? (['steps', 'attempts'].includes(field.key) ? [] : {}),
          null,
          2
        );
      });
    } catch (failure) {
      if (epoch === generation) detailError.value = businessAssetError(failure, '事实读取失败或无权限。');
    } finally {
      if (epoch === generation) detailLoading.value = false;
    }
  }
  async function save() {
    if (!detail.value || saving.value) return;
    const epoch = generation;
    detailError.value = '';
    try {
      if (!creating.value && !reason.value.trim()) throw new Error('请填写修订理由');
      const body: Value = {
        ...detail.value.supplement,
        sourceProjectId: detail.value.sourceProjectId,
        sourceType: detail.value.sourceType,
        sourceId: detail.value.sourceId,
        recordId: detail.value.recordId,
        expectedRevision: detail.value.revision,
        revisionReason: reason.value,
        status: status.value,
      };
      refKeys.forEach((key) => {
        body[key] = detail.value?.[key] || [];
      });
      if (creating.value) {
        delete body.recordId;
        delete body.revisionReason;
        refKeys.forEach((key) => {
          body[key] = JSON.parse(newRefs[key]);
        });
        if (!body.knowledgeRefs.length) body.frozenStepKeys = JSON.parse(ownScope.value);
      }
      if (editable.value)
        fields.forEach((field) => {
          body[field.key] = JSON.parse(inputs[field.key]);
        });
      const fingerprint = JSON.stringify(body);
      if (fingerprint !== lastBody) {
        requestId = crypto.randomUUID();
        lastBody = fingerprint;
      }
      body.requestId = requestId;
      saving.value = true;
      const result = await MSR.post<Value>({ url: '/reuse-records', data: body }, options);
      if (epoch === generation) {
        await open(result.recordId);
        await refresh();
      }
    } catch (failure) {
      if (epoch === generation)
        detailError.value = businessAssetError(failure, '保存失败：请检查 JSON、步骤及权限。输入和请求编号已保留。');
    } finally {
      saving.value = false;
    }
  }
  async function checkRequest() {
    if (!requestId) {
      detailError.value = '尚无已提交的请求编号。';
      return;
    }
    const epoch = generation;
    try {
      const result = await MSR.get<Value>(
        {
          url: `/reuse-records/requests/${encodeURIComponent(requestId)}`,
          params: { sourceProjectId: props.sourceProjectId },
        },
        options
      );
      if (epoch === generation) detailError.value = `请求状态：${result.status}，修订：${result.revision ?? '无'}`;
    } catch {
      if (epoch === generation) detailError.value = '请求状态查询失败。';
    }
  }
  async function viewEvidence(id: string) {
    if (!detail.value) return;
    const epoch = generation;
    const { recordId } = detail.value;
    clearImage();
    const sequence = evidenceSequence;
    const active = () => epoch === generation && sequence === evidenceSequence && recordId === detail.value?.recordId;
    try {
      const result = await MSR.get<{ content: string; contentType: string }>(
        {
          url: `/reuse-records/${encodeURIComponent(detail.value.recordId)}/evidence/${encodeURIComponent(id)}`,
          params: { sourceProjectId: props.sourceProjectId },
        },
        options
      );
      if (!active()) return;
      if (!['image/png', 'image/jpeg'].includes(result.contentType)) throw new Error();
      const bytes = Uint8Array.from(atob(result.content), (c) => c.charCodeAt(0));
      imageUrl.value = URL.createObjectURL(new Blob([bytes], { type: result.contentType }));
    } catch {
      if (active()) detailError.value = '证据不可读取、已失效或不是 PNG/JPEG 图片。';
    }
  }
  watch(
    () => [props.assetId, props.sourceProjectId, app.currentOrgId, props.initialRecordId],
    async () => {
      close();
      records.value = [];
      total.value = 0;
      await resetPages();
      if (props.initialRecordId) open(props.initialRecordId);
    },
    { immediate: true }
  );
  watch(() => detail.value?.recordId, clearImage, { flush: 'sync' });
  onBeforeUnmount(() => {
    listGeneration++;
    close();
  });
</script>

<style scoped>
  .execution-records {
    display: flex;
    flex-direction: column;
    gap: 16px;
    min-inline-size: 0;
  }
  .record-toolbar {
    flex-wrap: wrap;
  }
  .record-item,
  .record-content {
    inline-size: 100%;
    min-inline-size: 0;
  }
  .record-heading {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    flex-wrap: wrap;
    gap: 12px;
  }
  .record-heading h3 {
    flex: 1 1 240px;
    margin: 0;
    overflow-wrap: anywhere;
  }
  .record-meta,
  .record-id {
    color: var(--color-text-3);
    overflow-wrap: anywhere;
  }
  pre {
    overflow: auto;
    padding: 12px;
    max-height: 25rem;
    white-space: pre-wrap;
    background: var(--color-fill-1);
    overflow-wrap: anywhere;
  }
</style>
