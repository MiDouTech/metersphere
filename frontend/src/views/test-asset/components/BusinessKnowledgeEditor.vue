<template>
  <a-modal
    :visible="visible"
    title="结构化业务知识"
    width="900px"
    :footer="false"
    @cancel="emit('update:visible', false)"
  >
    <a-alert>记录可复用的业务规则和操作方法。请用配置引用代替密钥，真实运行数据保存在复用记录中。</a-alert>
    <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
    <a-alert v-if="restoring" role="status">正在恢复草稿，请稍候。</a-alert>
    <a-alert v-if="shapeError" type="error"
      >{{ shapeError }}；草稿结构不完整，原输入保留，请修复文档后重新导入。</a-alert
    >
    <a-form v-else :model="knowledge" :disabled="restoring || busy" layout="vertical">
      <pre v-if="legacyOriginal" aria-label="保留的旧版原文">{{ legacyOriginal }}</pre>
      <a-alert v-if="legacyOriginal">旧版原文已保留供对照，请人工填写新版章节后发布。</a-alert>
      <a-form-item label="标题"><a-input v-model="knowledge.title" /></a-form-item>
      <details
        ><summary>系统、模块与流程分类（可选）</summary>
        <a-form-item
          v-for="(label, key) in { systemKey: '系统', moduleKey: '模块', flowKey: '流程' }"
          :key="key"
          :label="label"
          ><a-input :model-value="String(scope?.[key] ?? '')" @update:model-value="updateScope(key, $event)"
        /></a-form-item>
      </details>
      <a-form-item label="页面导航（每行一个页面）"
        ><a-textarea
          :model-value="Array.isArray(scope?.pageKeys) ? scope.pageKeys.join('\n') : ''"
          @update:model-value="updateScope('pageKeys', $event)"
      /></a-form-item>
      <a-form-item label="变更说明"><a-textarea v-model="changeSummary" /></a-form-item>
      <a-form-item v-for="(label, key) in documentFields" :key="key" :label="label"
        ><a-textarea v-model="knowledge[key]"
      /></a-form-item>
      <a-form-item label="数据知识 · 前置条件（每行一项）"
        ><a-textarea
          :model-value="knowledge.preconditions.join('\n')"
          @update:model-value="knowledge.preconditions = lines($event)"
      /></a-form-item>
      <section v-for="(operation, index) in knowledge.operations" :key="operation.operationKey">
        <h3>操作方法 {{ index + 1 }}</h3>
        <details
          ><summary>操作标识</summary
          ><a-form-item label="操作标识"><a-input v-model="operation.operationKey" /></a-form-item
        ></details>
        <a-form-item label="操作标题"><a-input v-model="operation.title" /></a-form-item>
        <a-form-item label="操作说明"><a-textarea v-model="operation.description" /></a-form-item>
        <div v-for="(step, i) in operation.steps" :key="step.stepKey">
          <details
            ><summary>步骤标识</summary><a-form-item label="步骤标识"><a-input v-model="step.stepKey" /></a-form-item
          ></details>
          <a-form-item label="步骤标题"><a-input v-model="step.title" /></a-form-item>
          <a-form-item label="步骤内容"><a-textarea v-model="step.content" /></a-form-item>
          <a-form-item label="验证方法 · 检查点（可选）"><a-textarea v-model="step.expectedCheckpoint" /></a-form-item>
          <a-button @click="operation.steps.splice(i, 1)">删除步骤</a-button>
        </div>
        <a-button @click="operation.steps.push(newStep())">新增步骤</a-button>
        <a-button @click="knowledge.operations.splice(index, 1)">删除操作</a-button>
      </section>
      <a-button @click="knowledge.operations.push(newOperation())">新增操作</a-button>
      <h3>关联流程</h3>
      <div v-for="(relation, i) in knowledge.relatedProcesses" :key="i">
        <a-form-item label="关联业务知识"
          ><a-select v-model="relation.assetId" :options="relatedOptions" allow-search
        /></a-form-item>
        <a-form-item label="版本 ID（可选）"><a-input v-model="relation.versionId" /></a-form-item>
        <a-form-item label="关联说明"><a-textarea v-model="relation.description" /></a-form-item>
        <a-button @click="knowledge.relatedProcesses.splice(i, 1)">删除关联</a-button>
      </div>
      <a-button @click="knowledge.relatedProcesses.push({ assetId: '' })">新增关联</a-button>
      <a-form-item
        label="业务规则与异常经验（每行一项）"
        extra="异常经验请以【异常经验】开头，例如【异常经验】库存不足时应保留原购物车。"
        ><a-textarea
          :model-value="knowledge.businessRules.join('\n')"
          @update:model-value="knowledge.businessRules = lines($event)"
      /></a-form-item>
      <div v-if="validation" aria-live="polite">
        <p v-for="issue in validation.errors" :key="issue.path + issue.code"
          >{{ issue.path }}：{{ issue.message }} {{ issue.suggestion }}</p
        >
        <a-form-item
          v-for="warning in validation.warnings"
          :key="warning.path"
          :label="warning.path + '：' + warning.message"
          ><a-textarea v-model="reasons[warning.path]" placeholder="逐项说明为何属于稳定规则"
        /></a-form-item>
        <pre>{{ validation.renderedMarkdown }}</pre>
      </div>
      <a-space
        ><a-button :loading="busy" :disabled="restoring" @click="run('validate')">校验和预览</a-button
        ><a-button :loading="busy" :disabled="restoring" @click="run('draft')">保存草稿</a-button
        ><a-button :loading="busy" type="primary" @click="run('publish')">发布知识</a-button
        ><a-button :loading="busy" :disabled="restoring" @click="loadDrafts">继续草稿</a-button
        ><a-button v-if="targetAssetId" @click="latest">读取最新对照</a-button></a-space
      >
      <a-list v-if="drafts.length"
        ><a-list-item v-for="draft in drafts" :key="draft.draftId"
          ><a-link :disabled="busy" @click="resume(draft.draftId)"
            >{{ draft.title }} / {{ draft.revision }}</a-link
          ></a-list-item
        ></a-list
      >
      <details v-if="comparison"
        ><summary>最新版本详情</summary><pre>{{ comparison }}</pre>
      </details>
    </a-form>
  </a-modal>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue';

  import {
    type BusinessSnapshot,
    type BusinessVersion,
    getBusinessAsset,
    listBusinessAssets,
  } from '@/api/modules/business-assets';
  import {
    getKnowledgeDraft,
    type KnowledgeDocument,
    type KnowledgeDraft,
    type KnowledgeDraftSummary,
    type KnowledgeIssue,
    type KnowledgeValidation,
    listKnowledgeDrafts,
    publishKnowledge,
    saveKnowledgeDraft,
    validateKnowledge,
  } from '@/api/modules/business-knowledge';
  import useAppStore from '@/store/modules/app';
  import { type KnowledgeImport, knowledgeShapeError } from '@/utils/assetImportTemplates';
  import businessAssetError from '@/utils/businessAssetError';

  const props = defineProps<{
    visible: boolean;
    assetId?: string;
    version?: BusinessVersion;
    baseVersion: number;
    imported?: KnowledgeImport;
  }>();
  const emit = defineEmits(['update:visible', 'saved']);
  const app = useAppStore();
  const documentFields = { process: '流程', businessScope: '业务范围', businessGoal: '业务目标' };
  const newStep = () => ({ stepKey: `step_${crypto.randomUUID()}`, title: '', content: '', expectedCheckpoint: '' });
  const newOperation = () => ({
    operationKey: `op_${crypto.randomUUID()}`,
    title: '',
    description: '',
    steps: [newStep()],
  });
  const blank = (): KnowledgeDocument => ({
    title: '',
    process: '',
    businessScope: '',
    businessGoal: '',
    preconditions: [],
    operations: [newOperation()],
    relatedProcesses: [],
    businessRules: [],
  });
  const knowledge = ref<KnowledgeDocument>(blank());
  const legacyOriginal = ref('');
  const relatedOptions = ref<{ value: string; label: string }[]>([]);
  const scope = ref<Record<string, unknown>>();
  const shapeError = computed(() => knowledgeShapeError(knowledge.value));
  function restore(snapshot: BusinessSnapshot | KnowledgeImport | KnowledgeDraft | undefined) {
    if (snapshot?.scope !== undefined) scope.value = JSON.parse(JSON.stringify(snapshot.scope));
    const document = snapshot?.knowledge && 'operations' in snapshot.knowledge ? snapshot.knowledge : undefined;
    legacyOriginal.value = snapshot && !document ? JSON.stringify(snapshot, null, 2) : '';
    knowledge.value = document ? JSON.parse(JSON.stringify(document)) : blank();
  }
  const changeSummary = ref('');
  const error = ref('');
  const busy = ref(false);
  const validation = ref<KnowledgeValidation>();
  const reasons = ref<Record<string, string>>({});
  const drafts = ref<KnowledgeDraftSummary[]>([]);
  const comparison = ref('');
  const draftId = ref<string>();
  const revision = ref<number>();
  const base = ref(0);
  const targetAssetId = ref<string>();
  let generation = 0;
  let resumeSequence = 0;
  const restoring = ref(false);
  let requestBody = '';
  let requestId = '';
  const lines = (value: string) => value.split('\n').filter((v) => v.trim());
  function updateScope(key: 'systemKey' | 'moduleKey' | 'flowKey' | 'pageKeys', value: string) {
    scope.value = { ...scope.value, [key]: key === 'pageKeys' ? lines(value) : value };
  }
  function guard() {
    const g = generation;
    const org = app.currentOrgId;
    const project = app.currentProjectId;
    return () => g === generation && org === app.currentOrgId && project === app.currentProjectId;
  }
  async function run(mode: 'validate' | 'draft' | 'publish') {
    if (busy.value || restoring.value) return;
    const active = guard();
    busy.value = true;
    error.value = '';
    try {
      if (mode === 'publish' && knowledge.value.businessRules.some((item) => item.trim() === '【异常经验】')) {
        error.value = '请填写异常经验的具体内容，或删除空白条目。';
        return;
      }
      const result = await validateKnowledge(knowledge.value);
      if (!active()) return;
      validation.value = result;
      if (mode === 'validate') return;
      if (
        mode === 'publish' &&
        (!result.valid || result.warnings.some((w: KnowledgeIssue) => !reasons.value[w.path]?.trim()))
      ) {
        error.value = '请修正校验错误并逐项填写稳定规则说明';
        return;
      }
      const body = {
        schemaVersion: '3.0' as const,
        scope: scope.value,
        sourceProjectId: app.currentProjectId,
        assetId: targetAssetId.value,
        baseVersion: base.value,
        knowledge: knowledge.value,
        title: knowledge.value.title,
        changeSummary: changeSummary.value,
        draftId: draftId.value,
        expectedRevision: revision.value,
        ...(mode === 'publish'
          ? {
              stableRuleJustifications: result.warnings.map((w: KnowledgeIssue) => ({
                path: w.path,
                reason: reasons.value[w.path],
              })),
            }
          : {}),
      };
      const serialized = JSON.stringify({ mode, ...body });
      if (serialized !== requestBody) {
        requestBody = serialized;
        requestId = crypto.randomUUID();
      }
      if (mode === 'draft') {
        const saved = await saveKnowledgeDraft({ ...body, requestId });
        if (!active()) return;
        draftId.value = saved.draftId;
        revision.value = saved.revision;
        validation.value = saved.validation;
        emit('saved', saved);
      } else {
        const published = await publishKnowledge({ ...body, requestId });
        if (!active()) return;
        emit('saved', published);
        emit('update:visible', false);
      }
    } catch (e) {
      if (active()) error.value = businessAssetError(e, '操作失败，请检查约束 JSON 或重试；输入已保留。');
    } finally {
      if (active()) busy.value = false;
    }
  }
  async function loadDrafts() {
    if (restoring.value) return;
    const active = guard();
    try {
      const result = await listKnowledgeDrafts(app.currentProjectId, targetAssetId.value);
      if (active()) drafts.value = result;
    } catch (e) {
      if (active()) error.value = businessAssetError(e, '无法读取草稿');
    }
  }
  async function resume(id: string) {
    if (busy.value) return;
    const sequence = ++resumeSequence;
    generation += 1;
    restoring.value = true;
    const contextActive = guard();
    const active = () => contextActive() && sequence === resumeSequence;
    try {
      const d = await getKnowledgeDraft(app.currentProjectId, id);
      if (!active()) return;
      restore(d);
      changeSummary.value = d.changeSummary ?? '';
      targetAssetId.value = d.assetId;
      draftId.value = d.draftId;
      revision.value = d.revision;
      base.value = d.baseVersion ?? props.baseVersion ?? 0;
      validation.value = d.validation;
    } catch (e) {
      if (active()) error.value = businessAssetError(e, '无法读取草稿');
    } finally {
      if (active()) restoring.value = false;
    }
  }
  async function latest() {
    if (restoring.value) return;
    if (!targetAssetId.value) return;
    const active = guard();
    try {
      const d = await getBusinessAsset(app.currentProjectId, targetAssetId.value, { handleForbiddenLocally: true });
      if (active()) comparison.value = JSON.stringify(d, null, 2);
    } catch (e) {
      if (active()) error.value = businessAssetError(e, '无法读取最新版本');
    }
  }
  watch(
    [
      () => props.visible,
      () => props.assetId,
      () => props.version,
      () => props.imported,
      () => app.currentOrgId,
      () => app.currentProjectId,
    ],
    () => {
      generation += 1;
      resumeSequence += 1;
      restoring.value = false;
      scope.value = undefined;
      busy.value = false;
      error.value = '';
      validation.value = undefined;
      draftId.value = undefined;
      revision.value = undefined;
      drafts.value = [];
      comparison.value = '';
      reasons.value = {};
      base.value = props.baseVersion;
      targetAssetId.value = props.assetId;
      restore(props.imported || props.version?.snapshot);
      relatedOptions.value = [];
      if (props.visible) {
        const active = guard();
        listBusinessAssets(app.currentProjectId)
          .then((rows) => {
            if (active()) relatedOptions.value = rows.map((row) => ({ value: row.id, label: row.title }));
          })
          .catch((e) => {
            if (active()) error.value = businessAssetError(e, '无法加载关联流程');
          });
      }
      changeSummary.value = props.imported?.changeSummary || '';
    },
    { immediate: true }
  );
</script>
