<template>
  <a-modal
    :visible="visible"
    title="结构化业务知识"
    width="900px"
    :footer="false"
    @cancel="emit('update:visible', false)"
  >
    <a-alert>仅填写稳定业务规则；秘密使用配置引用，真实运行数据放入复用记录。</a-alert>
    <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
    <a-alert v-if="shapeError" type="error"
      >{{ shapeError }}；草稿结构不完整，原输入保留，请修复文档后重新导入。</a-alert
    >
    <a-form v-else :model="knowledge" layout="vertical">
      <a-form-item label="依据记录（仅授权摘要）"
        ><a-select
          v-model="supportRecordIds"
          multiple
          :options="supports.map((r) => ({ value: r.recordId, label: r.recordId + ' / ' + r.status }))"
      /></a-form-item>
      <a-form-item label="标题"><a-input v-model="title" /></a-form-item>
      <a-form-item label="变更说明"><a-textarea v-model="changeSummary" /></a-form-item>
      <a-form-item v-for="(label, key) in classifications" :key="key" :label="label"
        ><a-input v-model="knowledge.classification[key]"
      /></a-form-item>
      <section v-for="(branch, index) in knowledge.branches" :key="index">
        <h3>分支 {{ index + 1 }}</h3
        ><a-button @click="knowledge.branches.splice(index, 1)">删除分支</a-button>
        <a-form-item v-for="(label, key) in branchFields" :key="key" :label="label"
          ><a-textarea v-model="branch[key]"
        /></a-form-item>
        <a-form-item label="前置条件（每行一项）"
          ><a-textarea
            :model-value="branch.preconditions.join('\n')"
            @update:model-value="branch.preconditions = lines($event)"
        /></a-form-item>
        <a-form-item label="稳定规则（每行一项）"
          ><a-textarea :model-value="branch.rules.join('\n')" @update:model-value="branch.rules = lines($event)"
        /></a-form-item>
        <h4>参数</h4>
        <div v-for="(parameter, p) in branch.parameters" :key="p">
          <a-form-item label="参数键"><a-input v-model="parameter.key" /></a-form-item>
          <a-form-item label="类型"><a-select v-model="parameter.type" :options="types" /></a-form-item>
          <a-form-item label="来源"><a-select v-model="parameter.sourcePolicy" :options="sources" /></a-form-item>
          <a-checkbox v-model="parameter.required">必填</a-checkbox>
          <a-form-item label='约束 JSON 对象，例如 {"min":1,"max":100}'
            ><a-textarea
              :model-value="constraintText(index, p, parameter.constraints)"
              @update:model-value="setConstraints(index, p, $event)"
          /></a-form-item>
          <a-button @click="branch.parameters.splice(p, 1)">删除参数</a-button>
        </div>
        <a-button
          @click="
            branch.parameters.push({ key: '', type: 'STRING', required: true, sourcePolicy: 'USER', constraints: {} })
          "
          >新增参数</a-button
        >
        <h4>步骤</h4>
        <div v-for="(step, s) in branch.steps" :key="s">
          <a-form-item label="步骤键"><a-input v-model="step.stepKey" /></a-form-item>
          <a-form-item label="操作模板"><a-textarea v-model="step.actionTemplate" /></a-form-item>
          <a-form-item label="输入绑定"
            ><a-select
              v-model="step.inputBindings"
              multiple
              :options="branch.parameters.filter((p) => p.key).map((p) => p.key)"
          /></a-form-item>
          <a-form-item label="预期检查点"><a-textarea v-model="step.expectedCheckpoint" /></a-form-item>
          <a-button @click="branch.steps.splice(s, 1)">删除步骤</a-button> </div
        ><a-button @click="branch.steps.push(newStep())">新增步骤</a-button>
      </section>
      <a-button @click="knowledge.branches.push(newBranch())">新增分支</a-button>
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
        ><a-button :loading="busy" @click="run('validate')">校验和预览</a-button
        ><a-button :loading="busy" @click="run('draft')">保存草稿</a-button
        ><a-button :loading="busy" type="primary" @click="run('publish')">发布知识</a-button
        ><a-button :loading="busy" @click="loadDrafts">继续草稿</a-button
        ><a-button v-if="assetId" @click="latest">读取最新对照</a-button></a-space
      >
      <a-list v-if="drafts.length"
        ><a-list-item v-for="draft in drafts" :key="draft.draftId"
          ><a-link @click="resume(draft.draftId)">{{ draft.title }} / {{ draft.revision }}</a-link></a-list-item
        ></a-list
      >
      <pre v-if="comparison">{{ comparison }}</pre>
    </a-form>
  </a-modal>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue';

  import { type BusinessVersion, getBusinessAsset } from '@/api/modules/business-assets';
  import {
    getKnowledgeDraft,
    type Knowledge,
    type KnowledgeDraft,
    type KnowledgeIssue,
    type KnowledgeValidation,
    listKnowledgeDrafts,
    listKnowledgeSupports,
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
  const classifications = {
    platform: '平台',
    module: '模块',
    page: '页面',
    function: '功能',
    testContent: '测试内容',
    clientType: '端类型',
  };
  const branchFields = {
    branchKey: '分支键',
    purpose: '目的',
    businessExplanation: '业务说明',
    expectedOutcome: '预期终态',
    applicability: '适用范围',
  };
  const types = ['STRING', 'INTEGER', 'DECIMAL', 'BOOLEAN', 'DATE', 'ENUM', 'OBJECT', 'ARRAY'];
  const sources = ['USER', 'CASE', 'CONFIG', 'DATASET', 'AUTHORIZED_CHOICE'];
  const newStep = () => ({ stepKey: '', actionTemplate: '', inputBindings: [] as string[], expectedCheckpoint: '' });
  const newBranch = () => ({
    branchKey: '',
    purpose: '',
    businessExplanation: '',
    preconditions: [] as string[],
    parameters: [] as Knowledge['branches'][number]['parameters'],
    steps: [newStep()],
    expectedOutcome: '',
    rules: [] as string[],
    applicability: '',
  });
  const knowledge = ref<Knowledge>({ classification: {}, branches: [newBranch()] });
  const supportRecordIds = ref<string[]>([]);
  const supports = ref<{ recordId: string; status: string }[]>([]);
  const shapeError = computed(() => knowledgeShapeError(knowledge.value));
  const title = ref('');
  const changeSummary = ref('');
  const error = ref('');
  const busy = ref(false);
  const validation = ref<KnowledgeValidation>();
  const reasons = ref<Record<string, string>>({});
  const drafts = ref<KnowledgeDraft[]>([]);
  const comparison = ref('');
  const draftId = ref<string>();
  const revision = ref<number>();
  const base = ref(0);
  const raw = ref<Record<string, string>>({});
  let generation = 0;
  let requestBody = '';
  let requestId = '';
  const lines = (value: string) => value.split('\n').filter((v) => v.trim());
  const constraintText = (b: number, p: number, value: Record<string, unknown>) =>
    raw.value[`${b}:${p}`] ?? JSON.stringify(value);
  function setConstraints(b: number, p: number, value: string) {
    raw.value[`${b}:${p}`] = value;
  }
  function guard() {
    const g = generation;
    const org = app.currentOrgId;
    const project = app.currentProjectId;
    return () => g === generation && org === app.currentOrgId && project === app.currentProjectId;
  }
  async function run(mode: 'validate' | 'draft' | 'publish') {
    if (busy.value) return;
    const active = guard();
    busy.value = true;
    error.value = '';
    try {
      Object.entries(raw.value).forEach(([key, value]) => {
        const [b, p] = key.split(':').map(Number);
        const parsed = JSON.parse(value);
        if (!parsed || Array.isArray(parsed) || typeof parsed !== 'object') throw new Error();
        if (knowledge.value.branches[b]?.parameters[p]) knowledge.value.branches[b].parameters[p].constraints = parsed;
      });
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
        schemaVersion: '2.0' as const,
        supportRecordIds: supportRecordIds.value,
        sourceProjectId: app.currentProjectId,
        assetId: props.assetId,
        baseVersion: base.value,
        knowledge: knowledge.value,
        title: title.value,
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
      const saved = await (mode === 'draft' ? saveKnowledgeDraft : publishKnowledge)({ ...body, requestId });
      if (!active()) return;
      draftId.value = saved.draftId;
      revision.value = saved.revision;
      emit('saved', saved);
      if (mode === 'publish') emit('update:visible', false);
    } catch (e) {
      if (active()) error.value = businessAssetError(e, '操作失败，请检查约束 JSON 或重试；输入已保留。');
    } finally {
      if (active()) busy.value = false;
    }
  }
  async function loadDrafts() {
    const active = guard();
    try {
      const result = await listKnowledgeDrafts(app.currentProjectId, props.assetId);
      if (active()) drafts.value = result;
    } catch (e) {
      if (active()) error.value = businessAssetError(e, '无法读取草稿');
    }
  }
  async function resume(id: string) {
    const active = guard();
    try {
      const d = await getKnowledgeDraft(app.currentProjectId, id);
      if (!active()) return;
      supportRecordIds.value = d.supportRecordIds || [];
      knowledge.value = d.knowledge;
      title.value = d.title;
      changeSummary.value = d.changeSummary;
      draftId.value = d.draftId;
      revision.value = d.revision;
      base.value = d.baseVersion;
      raw.value = {};
      validation.value = d.validation;
    } catch (e) {
      if (active()) error.value = businessAssetError(e, '无法读取草稿');
    }
  }
  async function latest() {
    if (!props.assetId) return;
    const active = guard();
    try {
      const d = await getBusinessAsset(app.currentProjectId, props.assetId, { handleForbiddenLocally: true });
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
      busy.value = false;
      error.value = '';
      validation.value = undefined;
      raw.value = {};
      draftId.value = undefined;
      revision.value = undefined;
      drafts.value = [];
      comparison.value = '';
      reasons.value = {};
      base.value = props.baseVersion;
      const snapshot = (props.imported || props.version?.snapshot) as unknown as {
        knowledge?: Knowledge;
        title?: string;
        supportRecordIds?: string[];
      };
      knowledge.value = snapshot?.knowledge
        ? JSON.parse(JSON.stringify(snapshot.knowledge))
        : { classification: {}, branches: [newBranch()] };
      supportRecordIds.value = snapshot?.supportRecordIds || [];
      supports.value = [];
      if (props.assetId && props.visible) {
        const active = guard();
        listKnowledgeSupports(app.currentProjectId, props.assetId)
          .then((r) => {
            if (active()) supports.value = r.records;
          })
          .catch((e) => {
            if (active()) error.value = businessAssetError(e, '无法加载授权依据摘要');
          });
      }
      title.value = snapshot?.title || '';
      changeSummary.value = props.imported?.changeSummary || '';
    },
    { immediate: true }
  );
</script>
