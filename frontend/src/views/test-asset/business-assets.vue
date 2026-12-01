<template>
  <TestAssetPage class="asset-page-bounded">
    <div class="asset-heading"><h2>业务资产</h2><p>沉淀业务理解，按系统、模块与业务流程组织资产。</p></div>
    <a-alert v-if="error" type="error" class="mb-4" role="alert"
      >{{ error }} <a-link @click="load">重试</a-link></a-alert
    >
    <div class="asset-toolbar">
      <div class="asset-actions">
        <a-button v-if="canWrite" type="primary" @click="createKnowledge">新建业务理解</a-button>
        <a-button v-if="canWrite" @click="businessFile?.click()">上传文档</a-button><AssetImportGuide kind="business" />
        <input
          v-if="canWrite"
          ref="businessFile"
          class="asset-file-input"
          type="file"
          accept=".md,.json"
          aria-label="上传 Markdown 或 JSON 文档"
          @change="upload"
        />
        <a-button :loading="loading" @click="load">刷新</a-button>
      </div>
      <form class="asset-search" aria-label="查询业务资产" @submit.prevent="load">
        <a-checkbox v-model="archived" @change="load">查看已归档</a-checkbox>
        <a-input-search v-model="keyword" allow-clear placeholder="搜索业务名称" aria-label="业务名称" @search="load" />
      </form>
    </div>
    <div class="asset-statistics" role="status"
      ><span
        ><strong>{{ rows.length }}</strong
        >份业务文档</span
      ><span
        ><strong>{{ branchCount }}</strong
        >个操作分支</span
      ></div
    >
    <div class="business-layout">
      <aside class="asset-panel business-tree" aria-label="业务分类">
        <h3>业务分类</h3>
        <a-button long :type="category ? 'text' : 'secondary'" @click="category = ''"
          >全部业务（{{ rows.length }}）</a-button
        >
        <a-tree :data="tree" @select="selectCategory" />
      </aside>
      <section class="asset-panel business-list">
        <AssetTable
          table-key="business-assets-1"
          :scroll="{ x: 1100 }"
          :data="filtered"
          :loading="loading"
          row-key="id"
        >
          <template #empty
            ><a-empty :description="error ? '业务资产加载失败，请重试' : '暂无业务资产，可新建或由 AI 探索后上传'"
          /></template>
          <template #columns>
            <a-table-column title="业务理解"
              ><template #cell="{ record }"
                ><a-button type="text" @click="open(record)">{{ record.title }}</a-button>
                <a-tag v-if="record.restricted">历史私有</a-tag></template
              ></a-table-column
            >
            <a-table-column title="系统" data-index="systemKey" />
            <a-table-column title="模块" data-index="moduleKey" />
            <a-table-column title="流程" data-index="flowKey" />
            <a-table-column title="操作分支" data-index="branchCount" />
            <a-table-column title="近期可见记录（最近100候选，非全量）" data-index="reuseRecordCount" />
            <a-table-column title="近期验证（最近100候选）"
              ><template #cell="{ record }">{{
                record.recentVerification?.latestStatus || '暂无验证'
              }}</template></a-table-column
            >
            <a-table-column title="当前版本"
              ><template #cell="{ record }"
                ><a-tag>V{{ record.versionNo }}</a-tag></template
              ></a-table-column
            >
            <a-table-column title="状态"
              ><template #cell="{ record }"
                ><a-tag :color="record.status === 'CURRENT' ? 'green' : 'gray'">{{
                  statusLabel(record.status)
                }}</a-tag></template
              ></a-table-column
            >
            <a-table-column title="操作" :width="260" fixed="right"
              ><template #cell="{ record }">
                <a-space>
                  <a-link @click="open(record)">查看</a-link>
                  <a-link v-if="canWrite && !archived" @click="editKnowledge(record)">编辑与归类</a-link>
                  <a-link @click="versions(record)">资产版本</a-link>
                  <a-dropdown v-if="canWrite">
                    <a-button size="small" aria-label="更多操作">更多 <icon-down /></a-button>
                    <template #content>
                      <a-doption v-if="!archived" @click="prepareMerge(record)">合并</a-doption>
                      <a-doption @click="archive(record)">{{ archived ? '恢复' : '归档' }}</a-doption>
                    </template>
                  </a-dropdown>
                </a-space>
              </template></a-table-column
            >
          </template>
        </AssetTable>
      </section>
    </div>
    <a-drawer v-model:visible="detailVisible" title="业务理解" :width="800" unmount-on-close>
      <a-spin v-if="detailLoading" />
      <a-alert v-if="detailError" type="error">{{ detailError }}</a-alert>
      <template v-if="detail">
        <a-alert v-if="detail.restricted"
          >此文档沿用历史创建者可见范围。如需项目共享，可合并到项目公共业务文档，原版本保留。</a-alert
        >
        <h3>{{ current?.snapshot.title }}</h3>
        <a-tabs v-model:active-key="detailTab">
          <a-tab-pane key="understanding" title="业务知识">
            <template v-if="legacySnapshot">
              <a-alert>历史格式文档可直接查看；迁移为结构化知识是可选操作。</a-alert>
              <pre class="whitespace-pre-wrap break-words">{{ legacySnapshot.document.content }}</pre>
              <h4>操作分支</h4>
              <section v-for="branch in legacySnapshot.branches" :key="branch.branchKey">
                <h5>{{ branch.title }}</h5>
                <p>{{ branch.understandingStatus }}</p>
                <a-button v-for="id in branch.evidenceRefs" :key="id" @click="openEvidence(id)"
                  >查看证据 {{ id }}</a-button
                >
              </section>
              <a-empty v-if="!legacySnapshot.branches.length" description="此版本暂无操作分支" />
            </template>
            <a-alert v-else-if="!knowledgeSnapshot?.knowledge" type="warning"
              >此版本暂无可展示内容，请刷新后重试。</a-alert
            >
            <pre v-else class="whitespace-pre-wrap break-words">{{
              knowledgeSnapshot.renderedMarkdown || JSON.stringify(knowledgeSnapshot.knowledge, null, 2)
            }}</pre>
            <a-button v-if="canWrite && legacySnapshot" @click="migrationVisible = true">迁移旧版本</a-button>
          </a-tab-pane>
          <a-tab-pane key="reuse" title="复用记录">
            <BusinessReuseRecords
              :asset-id="detail.id"
              :initial-record-id="basisRecordId"
              :version-id="current?.id"
              :source-project-id="app.currentProjectId"
              @version="openReferencedVersion"
            />
          </a-tab-pane>
          <a-tab-pane key="basis" title="版本与依据">
            <p>知识版本 {{ current?.versionNo }} / {{ current?.id }}</p>
            <a-button v-for="id in knowledgeSnapshot?.supportRecordIds || []" :key="id" @click="openBasisRecord(id)"
              >依据记录 {{ id }}（进入授权复用记录查看）</a-button
            >
            <a-empty v-if="!knowledgeSnapshot?.supportRecordIds?.length" description="此知识版本未关联依据记录" />
          </a-tab-pane>
          <a-tab-pane key="history" title="来源与变更"
            ><a-list>
              <a-list-item v-for="item in detail.audit" :key="`${item.createTime}-${item.versionId}`"
                >{{ item.actorId }} · {{ item.eventType }} · {{ item.reason }}</a-list-item
              >
            </a-list></a-tab-pane
          >
          <a-tab-pane key="relations" title="关联追溯"
            ><a-list
              ><a-empty
                v-if="!detail.relations.length"
                description="当前知识视图无可见项目关联；关联详情需项目授权"
              /><a-list-item v-for="item in detail.relations" :key="`${item.sourceId}-${item.targetId}`"
                >{{ item.sourceId }} → {{ item.targetId }} · {{ item.relationType }}</a-list-item
              ></a-list
            ></a-tab-pane
          >
        </a-tabs>
      </template>
    </a-drawer>
    <BusinessKnowledgeEditor
      v-model:visible="knowledgeVisible"
      :asset-id="knowledgeAssetId"
      :version="knowledgeVersion"
      :base-version="knowledgeBase"
      :imported="importedKnowledge"
      @saved="load"
    />
    <KnowledgeMigration
      v-model:visible="migrationVisible"
      :asset-id="detail?.id"
      :source-project-id="app.currentProjectId"
      @completed="migrationCompleted"
    />
    <BusinessEvidencePreview
      v-model:visible="evidenceVisible"
      :asset-id="detail?.id || ''"
      :version-id="current?.id || ''"
      :evidence-id="selectedEvidence"
    />
    <a-drawer v-model:visible="editorVisible" title="维护业务理解" :width="800" :footer="false" unmount-on-close>
      <form aria-label="业务理解编辑" @submit.prevent="save">
        <fieldset :disabled="saving" class="editor-fields"
          ><legend>业务理解内容</legend>
          <p>保存仅创建隔离草稿，不会修改当前生效版本；可在资产版本中查看草稿并按需迁移。</p>
          <p v-if="saveError" role="alert">{{ saveError }}</p>
          <details v-if="comparisonContent"
            ><summary>当前生效业务理解（合并对照）</summary
            ><pre class="whitespace-pre-wrap break-words">{{ comparisonContent }}</pre>
          </details>
          <template v-if="mergeSource">
            <label for="merge-target">合并到已有业务资产</label>
            <select id="merge-target" v-model="mergeTarget" required @change="loadMergeTarget"
              ><option value="">请选择</option
              ><option v-for="item in rows.filter((r) => r.id !== mergeSource?.id)" :key="item.id" :value="item.id">{{
                item.title
              }}</option></select
            >
            <p>核对合并后的完整文档和分支再保存；仅保存隔离草稿，不归档源文档；请迁移后发布知识。</p>
          </template>
          <label for="business-title">业务标题（必填）</label>
          <input id="business-title" v-model="form.title" name="title" required maxlength="255" />
          <label for="business-system">系统名称</label
          ><input id="business-system" v-model="form.scope.systemKey" name="system" maxlength="128" />
          <label for="business-module">模块名称</label
          ><input id="business-module" v-model="form.scope.moduleKey" name="module" maxlength="128" />
          <label for="business-flow">业务流程名称</label
          ><input id="business-flow" v-model="form.scope.flowKey" name="flow" maxlength="128" />
          <label for="business-pages">页面名称（每行一个）</label
          ><textarea id="business-pages" v-model="pages" name="pages" rows="3" />
          <p>同一页面或流程的操作放在同一文档；范围不明确时保留为待归类。</p>
          <label for="business-content">业务理解 Markdown（必填）</label>
          <textarea
            id="business-content"
            v-model="form.document.content"
            name="content"
            rows="16"
            required
            maxlength="500000"
          />
          <fieldset
            ><legend>操作分支</legend>
            <div v-for="(branch, index) in form.branches" :key="index" class="mb-3">
              <label :for="`branch-title-${index}`">分支说明</label
              ><input
                :id="`branch-title-${index}`"
                v-model="branch.title"
                :name="`branch-title-${index}`"
                required
                maxlength="255"
              />
              <label :for="`branch-state-${index}`">理解依据</label
              ><select
                :id="`branch-state-${index}`"
                v-model="branch.understandingStatus"
                :name="`branch-state-${index}`"
                ><option value="OBSERVED">已观察</option
                ><option value="INFERRED">推断</option
                ><option value="UNCONFIRMED">待确认</option></select
              >
              <a-button type="text" status="danger" :disabled="saving" @click="form.branches.splice(index, 1)"
                >移除此分支</a-button
              >
            </div>
            <a-button type="outline" :disabled="saving" @click="addBranch">增加操作分支</a-button>
          </fieldset>
          <label for="business-change">本次变化（必填）</label
          ><textarea id="business-change" v-model="form.changeSummary" name="change" required maxlength="1000" />
          <div class="business-editor-footer"
            ><a-button :disabled="saving" @click="editorVisible = false">取消</a-button
            ><a-button type="primary" html-type="submit" :loading="saving">保存隔离草稿</a-button></div
          >
        </fieldset>
      </form>
    </a-drawer>
  </TestAssetPage>
</template>

<script setup lang="ts">
  import { computed, ref, watch } from 'vue';
  import { useRoute, useRouter } from 'vue-router';
  import { Message } from '@arco-design/web-vue';

  import BusinessReuseRecords from './BusinessReuseRecords.vue';
  import AssetImportGuide from './components/AssetImportGuide.vue';
  import BusinessEvidencePreview from './components/BusinessEvidencePreview.vue';
  import BusinessKnowledgeEditor from './components/BusinessKnowledgeEditor.vue';
  import KnowledgeMigration from './components/KnowledgeMigration.vue';
  import TestAssetPage from './components/TestAssetPage.vue';

  import MSR from '@/api/http/index';
  import type { BusinessDetail, BusinessRow, BusinessSubmission, BusinessVersion } from '@/api/modules/business-assets';
  import {
    archiveBusinessAsset,
    getBusinessAsset,
    listBusinessAssets,
    submitBusinessAsset,
  } from '@/api/modules/business-assets';
  import useAppStore from '@/store/modules/app';
  import { type KnowledgeImport, readBusinessImport } from '@/utils/assetImportTemplates';
  import businessAssetError from '@/utils/businessAssetError';
  import { businessAssetTree, matchesBusinessCategory } from '@/utils/businessAssetTree';
  import { hasAnyPermission } from '@/utils/permission';

  import AssetTable from './components/AssetTable';

  const businessFile = ref<HTMLInputElement>();
  const globalScope = '';
  const app = useAppStore();
  const router = useRouter();
  const route = useRoute();
  const comparisonContent = ref('');
  const evidenceVisible = ref(false);
  const selectedEvidence = ref('');

  const rows = ref<BusinessRow[]>([]);
  const keyword = ref('');
  const archived = ref(false);
  const category = ref('');
  const loading = ref(false);
  const saving = ref(false);
  const error = ref('');
  const saveError = ref('');
  const detail = ref<BusinessDetail>();
  const detailVisible = ref(false);
  const detailLoading = ref(false);
  const detailError = ref('');
  let detailGeneration = 0;
  let editorRequest = 0;
  const editorVisible = ref(false);
  const pages = ref('');
  const mergeSource = ref<BusinessRow>();
  const mergeTarget = ref('');
  const canWrite = computed(() => hasAnyPermission(['BUSINESS_ASSET:WRITE'], ['ORGANIZATION', 'SYSTEM']));
  const empty = (): BusinessSubmission => ({
    projectId: globalScope,
    schemaVersion: '1.0',
    operation: 'CREATE',
    baseVersion: 0,
    idempotencyKey: crypto.randomUUID(),
    scope: { systemKey: '', moduleKey: '', pageKeys: [], flowKey: '' },
    title: '',
    document: {
      format: 'markdown',
      content: '## 业务目标\n\n## 前置条件\n\n## 操作与业务规则\n\n## 关联流程\n\n## 待确认内容\n',
    },
    branches: [],
    changeSummary: '',
  });
  const form = ref<BusinessSubmission>(empty());
  let lastSubmittedContent = '';
  const current = computed(
    () => detail.value?.versions.find((v) => v.id === detail.value?.currentVersionId) || detail.value?.versions[0]
  );
  const branchCount = computed(() => rows.value.reduce((sum, row) => sum + row.branchCount, 0));
  const filtered = computed(() => rows.value.filter((row) => matchesBusinessCategory(row, category.value)));
  const tree = computed(() => businessAssetTree(rows.value));
  function selectCategory(keys: (string | number)[]) {
    category.value = String(keys[0] || '');
  }
  function statusLabel(status: string) {
    return (
      ({ CURRENT: '当前生效', CONFLICT: '待合并', UNCLASSIFIED: '待归类', HISTORY: '历史' } as Record<string, string>)[
        status
      ] || status
    );
  }
  let generation = 0;
  async function load() {
    const run = ++generation;
    error.value = '';
    loading.value = true;
    try {
      const value = await listBusinessAssets(globalScope, keyword.value, archived.value);
      if (run === generation) rows.value = value;
    } catch (failure) {
      if (run === generation) error.value = businessAssetError(failure, '业务资产加载失败，请检查权限或网络后重试。');
    } finally {
      if (run === generation) loading.value = false;
    }
  }
  const detailTab = ref('understanding');
  const basisRecordId = ref<string>();
  function openBasisRecord(id: string) {
    basisRecordId.value = id;
    detailTab.value = 'reuse';
  }
  const importedKnowledge = ref<KnowledgeImport>();
  const knowledgeVisible = ref(false);
  const migrationVisible = ref(false);
  const knowledgeAssetId = ref<string>();
  const knowledgeVersion = ref<BusinessVersion>();
  const knowledgeBase = ref(0);
  const knowledgeSnapshot = computed(
    () =>
      current.value?.snapshot as unknown as {
        knowledge?: unknown;
        renderedMarkdown?: string;
        supportRecordIds?: string[];
      }
  );
  const legacySnapshot = computed(() => {
    const snapshot = current.value?.snapshot;
    return snapshot?.schemaVersion === '1.0' && snapshot.document && Array.isArray(snapshot.branches)
      ? snapshot
      : undefined;
  });
  function openEvidence(id: string) {
    selectedEvidence.value = id;
    evidenceVisible.value = true;
  }
  function createKnowledge() {
    importedKnowledge.value = undefined;
    knowledgeAssetId.value = undefined;
    knowledgeVersion.value = undefined;
    knowledgeBase.value = 0;
    knowledgeVisible.value = true;
  }
  async function openReferencedVersion(reference: { assetId: string; versionId: string }) {
    const run = ++detailGeneration;
    const org = app.currentOrgId;
    detail.value = undefined;
    detailVisible.value = true;
    detailLoading.value = true;
    detailError.value = '';
    try {
      const value = await getBusinessAsset(globalScope, reference.assetId, { handleForbiddenLocally: true });
      if (run !== detailGeneration || org !== app.currentOrgId) return;
      if (!value.versions.some((v) => v.id === reference.versionId)) throw new Error('version');
      detail.value = { ...value, currentVersionId: reference.versionId };
    } catch (e) {
      if (run === detailGeneration && org === app.currentOrgId)
        detailError.value = businessAssetError(e, '引用版本不可访问');
    } finally {
      if (run === detailGeneration) detailLoading.value = false;
    }
  }
  function openLegacyEditor(assetId: string, version: BusinessVersion, baseVersion: number) {
    mergeSource.value = undefined;
    comparisonContent.value = '';
    form.value = {
      ...JSON.parse(JSON.stringify(version.snapshot)),
      projectId: globalScope,
      operation: 'UPDATE',
      assetId,
      baseVersion,
      idempotencyKey: crypto.randomUUID(),
      changeSummary: '',
      source: undefined,
    };
    pages.value = form.value.scope.pageKeys.join('\n');
    saveError.value = '';
    knowledgeVisible.value = false;
    editorVisible.value = true;
  }
  async function editKnowledge(row: BusinessRow) {
    importedKnowledge.value = undefined;
    const run = ++editorRequest;
    const org = app.currentOrgId;
    try {
      const value = await getBusinessAsset(globalScope, row.id, { handleForbiddenLocally: true });
      if (run !== editorRequest || org !== app.currentOrgId) return;
      knowledgeAssetId.value = row.id;
      knowledgeVersion.value = value.versions.find((v) => v.id === value.currentVersionId) || value.versions[0];
      if (knowledgeVersion.value?.snapshot.schemaVersion === '1.0' && knowledgeVersion.value.snapshot.document) {
        openLegacyEditor(row.id, knowledgeVersion.value, knowledgeVersion.value.versionNo);
        return;
      }
      knowledgeBase.value = knowledgeVersion.value?.versionNo || 0;
      knowledgeVisible.value = true;
    } catch (e) {
      error.value = businessAssetError(e, '无法读取知识，请重试。');
    }
  }
  function create() {
    ++editorRequest;
    comparisonContent.value = '';
    mergeSource.value = undefined;
    mergeTarget.value = '';
    form.value = empty();
    pages.value = '';
    saveError.value = '';
    editorVisible.value = true;
  }
  async function open(row: BusinessRow) {
    const run = ++detailGeneration;
    const org = app.currentOrgId;
    const project = app.currentProjectId;
    detail.value = undefined;
    detailError.value = '';
    detailVisible.value = true;
    detailLoading.value = true;
    try {
      const value = await getBusinessAsset(project, row.id, { handleForbiddenLocally: true });
      if (run === detailGeneration && org === app.currentOrgId && project === app.currentProjectId)
        detail.value = value;
    } catch (failure) {
      if (run === detailGeneration && org === app.currentOrgId && project === app.currentProjectId)
        detailError.value = businessAssetError(failure, '无法读取业务理解，请刷新后重试。');
    } finally {
      if (run === detailGeneration) detailLoading.value = false;
    }
  }
  async function migrationCompleted() {
    await load();
    if (detail.value) await open({ id: detail.value.id } as BusinessRow);
  }
  async function edit(row: BusinessRow) {
    const run = ++editorRequest;
    const project = app.currentOrgId;
    mergeSource.value = undefined;
    comparisonContent.value = '';
    try {
      const value = await getBusinessAsset(globalScope, row.id);
      if (run !== editorRequest || project !== app.currentOrgId) return;
      const version = value.versions.find((v) => v.id === value.currentVersionId) || value.versions[0];
      form.value = {
        ...JSON.parse(JSON.stringify(version.snapshot)),
        projectId: globalScope,
        operation: 'UPDATE',
        assetId: row.id,
        baseVersion: value.versions.find((v) => v.id === value.currentVersionId)?.versionNo || 0,
        idempotencyKey: crypto.randomUUID(),
        changeSummary: '',
        source: undefined,
      };
      pages.value = form.value.scope.pageKeys.join('\n');
      saveError.value = '';
      editorVisible.value = true;
    } catch (failure) {
      error.value = businessAssetError(failure, '无法读取编辑内容，请重试。');
    }
  }
  async function editSelectedVersion() {
    importedKnowledge.value = undefined;
    const run = ++editorRequest;
    const assetId = String(route.query.assetId || '');
    const versionId = String(route.query.versionId || '');
    if (!assetId || !versionId || !canWrite.value) return;
    const project = app.currentOrgId;
    try {
      const value = await getBusinessAsset(globalScope, assetId);
      if (project !== app.currentOrgId || run !== editorRequest) return;
      const candidate = value.versions.find((v) => v.id === versionId);
      const active = value.versions.find((v) => v.id === value.currentVersionId);
      if (!candidate) throw new Error('version');
      if (candidate.snapshot.schemaVersion === '1.0' && candidate.snapshot.document) {
        openLegacyEditor(assetId, candidate, active?.versionNo || 0);
        return;
      }
      knowledgeAssetId.value = assetId;
      knowledgeVersion.value = candidate;
      knowledgeBase.value = active?.versionNo || 0;
      knowledgeVisible.value = true;
    } catch (failure) {
      error.value = businessAssetError(failure, '待整理版本不可访问，请刷新资产版本后重试。');
    }
  }
  function addBranch() {
    form.value.branches.push({
      branchKey: crypto.randomUUID(),
      title: '',
      understandingStatus: 'UNCONFIRMED',
      evidenceRefs: [],
    });
  }
  function prepareMerge(row: BusinessRow) {
    create();
    mergeSource.value = row;
  }
  async function loadMergeTarget() {
    const project = app.currentOrgId;
    const source = mergeSource.value;
    const target = rows.value.find((r) => r.id === mergeTarget.value);
    if (!source || !target) return;
    try {
      const sourceDetail = await getBusinessAsset(globalScope, source.id);
      const sourceVersion =
        sourceDetail.versions.find((v) => v.id === sourceDetail.currentVersionId) || sourceDetail.versions[0];
      await edit(target);
      if (project !== app.currentOrgId || form.value.assetId !== target.id) return;
      mergeSource.value = source;
      form.value.document.content += `\n\n## 合并业务理解：${sourceVersion.snapshot.title}\n\n${sourceVersion.snapshot.document.content}`;
      form.value.branches.push(
        ...sourceVersion.snapshot.branches.map((branch) => ({
          ...branch,
          branchKey: `${source.id.slice(0, 8)}-${branch.branchKey}`.slice(0, 128),
        }))
      );
      form.value.changeSummary = `合并业务资产 ${source.title}`;
    } catch (failure) {
      saveError.value = businessAssetError(failure, '无法读取合并源，请重新选择。');
    }
  }
  async function save() {
    if (saving.value) return;
    saving.value = true;
    saveError.value = '';
    form.value.scope.pageKeys = pages.value
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean);
    const fingerprint = JSON.stringify({ ...form.value, idempotencyKey: '' });
    if (lastSubmittedContent && fingerprint !== lastSubmittedContent) form.value.idempotencyKey = crypto.randomUUID();
    lastSubmittedContent = fingerprint;
    const submission = JSON.parse(JSON.stringify(form.value)) as BusinessSubmission;
    const project = app.currentOrgId;
    try {
      await (mergeSource.value
        ? await MSR.post<{ status: string }>({
            url: `/business-assets/${mergeSource.value.id}/merge`,
            data: { sourceRevision: mergeSource.value.revision, target: submission },
          })
        : await submitBusinessAsset(submission));
      if (project !== app.currentOrgId || submission.idempotencyKey !== form.value.idempotencyKey) return;
      Message.success('历史格式已保存为隔离草稿，当前生效版本未改变');
      editorVisible.value = false;
      await load();
    } catch (failure) {
      if (project === app.currentOrgId && submission.idempotencyKey === form.value.idempotencyKey)
        saveError.value = businessAssetError(failure, '保存失败，请检查权限、字段和网络后重试；原输入已保留。');
    } finally {
      saving.value = false;
    }
  }
  async function upload(event: Event) {
    const project = app.currentOrgId;
    const editorKey = form.value.idempotencyKey;
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    if (!file) return;
    try {
      if (file.size > 1500000) throw new Error('size');
      const content = await file.text();
      if (project !== app.currentOrgId || editorKey !== form.value.idempotencyKey) return;
      const result = readBusinessImport(file.name, content);
      if (!result.ok) {
        error.value = result.message;
        return;
      }
      if (result.value.schemaVersion === '2.0') {
        createKnowledge();
        importedKnowledge.value = result.value;
        knowledgeAssetId.value = result.value.assetId;
        knowledgeBase.value = result.value.baseVersion;
        return;
      }
      importedKnowledge.value = undefined;
      create();
      form.value = { ...result.value, projectId: globalScope, idempotencyKey: crypto.randomUUID(), source: undefined };
      pages.value = result.value.scope.pageKeys.join('\n');
    } catch (failure) {
      error.value = businessAssetError(failure, '文件读取失败，请上传 1.5 MB 以内的 Markdown 或符合协议的 JSON。');
    } finally {
      input.value = '';
    }
  }
  function versions(row: BusinessRow) {
    router.push({ path: '/test-assets/versions', query: { businessAssetId: row.id } });
  }
  async function archive(row: BusinessRow) {
    try {
      await archiveBusinessAsset(
        row.id,
        globalScope,
        !archived.value,
        row.revision,
        archived.value ? '人工恢复业务资产' : '人工归档业务资产'
      );
      await load();
    } catch (failure) {
      error.value = businessAssetError(failure, '状态修改失败，资产可能已变化，请刷新后重试。');
    }
  }
  watch(
    () => app.currentOrgId,
    () => {
      rows.value = [];
      ++editorRequest;
      ++detailGeneration;
      form.value = empty();
      detail.value = undefined;
      selectedEvidence.value = '';
      evidenceVisible.value = false;
      detailVisible.value = false;
      knowledgeVisible.value = false;
      migrationVisible.value = false;
      editorVisible.value = false;
      category.value = '';
      load();
    },
    { immediate: true }
  );
  watch(
    () => app.currentProjectId,
    () => {
      detailGeneration += 1;
      detail.value = undefined;
      detailVisible.value = false;
      detailLoading.value = false;
    }
  );
  watch([() => app.currentOrgId, () => route.query.assetId, () => route.query.versionId], editSelectedVersion, {
    immediate: true,
  });
</script>

<style scoped>
  .asset-page-bounded {
    overflow-x: auto;
    min-width: 0;
    max-width: 100%;
  }
  :deep(.arco-card-body) {
    min-width: 0;
    max-width: 100%;
  }
  :deep(.arco-space) {
    max-width: 100%;
    flex-wrap: wrap;
  }
  :deep(.arco-table) {
    max-width: 100%;
  }
  .business-layout {
    display: grid;
    grid-template-columns: 240px minmax(0, 1fr);
    gap: 20px;
  }
  .business-tree {
    overflow: auto;
  }
  .business-tree h3 {
    margin-block: 0 16px;
    font-size: 14px;
  }
  .business-list {
    min-inline-size: 0;
  }
  @media (max-width: 900px) {
    .business-layout {
      grid-template-columns: minmax(0, 1fr);
    }
  }
  .editor-fields label {
    display: block;
    margin-block: 1rem 0.25rem;
  }
  .editor-fields {
    padding: 0;
    border: 0;
  }
  .editor-fields input,
  .editor-fields textarea,
  .editor-fields select {
    padding: 0.5rem;
    width: 100%;
    max-width: 100%;
    border: 1px solid var(--color-border-3);
    border-radius: 4px;
    color: var(--color-text-1);
    background: var(--color-fill-2);
    transition: border-color 0.15s;
    font: inherit;
  }
  .editor-fields input:focus-visible,
  .editor-fields textarea:focus-visible,
  .editor-fields select:focus-visible {
    border-color: rgb(var(--primary-6));
    outline: 2px solid rgb(var(--primary-2));
  }
  .editor-fields > fieldset {
    padding: 16px;
    margin-block: 20px;
    border: 1px solid var(--color-border-2);
    border-radius: 6px;
  }
  .business-editor-footer {
    display: flex;
    justify-content: flex-end;
    gap: 12px;
    padding-block-start: 20px;
    margin-block-start: 20px;
    border-block-start: 1px solid var(--color-border-2);
  }
</style>
