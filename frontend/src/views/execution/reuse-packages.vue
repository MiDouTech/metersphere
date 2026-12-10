<template>
  <section class="p-4" aria-labelledby="reuse-title">
    <h1 id="reuse-title" class="mb-3 text-lg">测试执行包</h1>
    <p class="mb-3">保存可移植流程及固定版本。候选上传不代表业务验证通过。</p>
    <a-space class="mb-3">
      <a-button :loading="loading" @click="load">刷新</a-button>
      <a-button v-permission="['AI_EXECUTION:RUN']" @click="startCandidate()">新增执行包</a-button>
      <router-link to="/execution/tasks">执行记录</router-link>
    </a-space>
    <a-alert v-if="error" type="error" class="mb-3" role="alert">{{ error }}</a-alert>
    <p v-if="notice" role="status" class="mb-3">{{ notice }}</p>
    <a-form v-if="editing" :model="form" layout="vertical" @submit-success="save">
      <p v-if="editingPackage">为 {{ editingPackage.name }} 创建新版本，基于修订 {{ editingPackage.revision }}。</p>
      <a-form-item field="name" label="名称" :rules="[{ required: true, message: '请填写名称' }]">
        <a-input v-model="form.name" :max-length="255" />
      </a-form-item>
      <a-form-item field="manifest" label="执行清单" :rules="[{ required: true, message: '请填写清单' }]">
        <a-textarea v-model="form.manifest" :auto-size="{ minRows: 8, maxRows: 16 }" />
      </a-form-item>
      <label for="package-zip">执行包 ZIP（最大 10 MiB）</label>
      <input id="package-zip" type="file" accept=".zip,application/zip" class="mb-3 block" @change="selectFile" />
      <a-button html-type="submit" type="primary" :loading="saving">保存并上传候选</a-button>
      <p v-if="saving" role="status">上传进度 {{ uploadPercent }}%</p>
    </a-form>
    <a-table :data="items" :loading="loading" :pagination="false" row-key="id">
      <template #columns>
        <a-table-column title="名称" data-index="name" />
        <a-table-column title="状态" data-index="status" />
        <a-table-column title="版本修订" data-index="revision" />
        <a-table-column title="当前正式版本" data-index="currentVersionId" />
        <a-table-column title="操作"
          ><template #cell="{ record }">
            <a-button @click="openPackage(record)">查看版本</a-button>
          </template></a-table-column
        >
      </template>
      <template #empty><a-empty description="当前项目暂无执行包" /></template>
    </a-table>
    <a-space class="mt-3">
      <a-button :disabled="offset === 0 || loading" @click="page(-100)">上一页</a-button>
      <a-button :disabled="items.length < 100 || loading" @click="page(100)">下一页</a-button>
    </a-space>
    <section v-if="selectedPackage" class="mt-4" aria-labelledby="versions-heading">
      <h2 id="versions-heading">{{ selectedPackage.name }} · 历史版本</h2>
      <a-button v-permission="['AI_EXECUTION:RUN']" @click="startCandidate(selectedPackage)">新增版本</a-button>
      <a-button v-permission="['AI_EXECUTION:PUBLISH']" :loading="governing" @click="setStatus">
        {{ selectedPackage.status === 'ACTIVE' ? '停用执行包' : '启用执行包' }}
      </a-button>
      <label for="validation-session">验证运行编号</label>
      <a-input id="validation-session" v-model="validationSession" :max-length="64" />
      <label for="governance-reason">变更原因（停用、启用、回滚必填）</label>
      <a-input id="governance-reason" v-model="governanceReason" :max-length="500" />
      <a-table :data="versions" :pagination="false" :loading="versionsLoading" row-key="versionId">
        <template #columns>
          <a-table-column title="版本" data-index="versionId" />
          <a-table-column title="状态" data-index="status" />
          <a-table-column title="操作"
            ><template #cell="{ record }">
              <a-button @click="showManifest(record.versionId)">查看清单</a-button>
              <a-button
                :disabled="!record.bundleHash || downloading"
                @click="
                  lastVersion = record.versionId;
                  download();
                "
                >下载</a-button
              >
              <a-button
                v-if="record.status === 'CANDIDATE'"
                v-permission="['AI_EXECUTION:PUBLISH']"
                :loading="governing"
                @click="publish(record.versionId)"
                >发布</a-button
              >
              <a-button
                v-if="record.status === 'PUBLISHED'"
                v-permission="['AI_EXECUTION:PUBLISH']"
                :loading="governing"
                @click="rollback(record.versionId)"
                >回滚到此版本</a-button
              >
            </template></a-table-column
          >
        </template>
      </a-table>
      <a-space>
        <a-button :disabled="versionsOffset === 0 || versionsLoading" @click="versionPage(-100)">较新版本</a-button>
        <a-button :disabled="versions.length < 100 || versionsLoading" @click="versionPage(100)">更早版本</a-button>
      </a-space>
    </section>
    <section v-if="lastVersion" class="mt-4" aria-labelledby="candidate-title">
      <h2 id="candidate-title">已选版本</h2>
      <p>版本 {{ lastVersion }}；发布状态请在版本列表核对。</p>
      <a-button :loading="downloading" @click="download">下载此版本</a-button>
    </section>
    <section v-if="selectedManifest" class="mt-4" aria-labelledby="manifest-heading">
      <h2 id="manifest-heading">固定版本清单</h2>
      <p v-if="selectedManifest.compositionContract"
        >包含组合契约；拼装前须核对输入输出、副作用和恢复方式，固定版本发布不代表整个场景已通过。</p
      >
      <p v-else>此版本未声明组合契约，可按原方式执行单包，不自动推断拼装及恢复能力。</p>
      <p>执行前核对引擎、环境、角色和用例版本。assetRefs 引用现有页面对象或业务流的不可变版本。</p>
      <a-space
        ><router-link to="/setting/extensions/page-object">页面对象管理</router-link
        ><router-link to="/setting/extensions/business-flow">业务流管理</router-link></a-space
      >
      <pre
        tabindex="0"
        role="region"
        aria-label="执行包清单"
      ><code>{{ JSON.stringify(selectedManifest, null, 2) }}</code></pre>
    </section>
  </section>
</template>

<script setup lang="ts">
  import { reactive, ref, watch } from 'vue';

  import type { ExecutionPackage } from '@/api/modules/execution-reuse';
  import {
    appendPackageChunk,
    completePackageUpload,
    getPackageVersion,
    listPackages,
    listPackageVersions,
    preparePackageUpload,
    publishPackage,
    readPackageChunk,
    rollbackPackage,
    savePackageCandidate,
    updatePackageStatus,
  } from '@/api/modules/execution-reuse';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';

  const app = useAppStore();
  const items = ref<ExecutionPackage[]>([]);
  const loading = ref(false);
  const saving = ref(false);
  const downloading = ref(false);
  const editing = ref(false);
  const offset = ref(0);
  const error = ref('');
  const notice = ref('');
  const lastVersion = ref('');
  const uploadPercent = ref(0);
  const selectedPackage = ref<ExecutionPackage>();
  const selectedManifest = ref<Record<string, unknown>>();
  const editingPackage = ref<ExecutionPackage>();
  const versionsOffset = ref(0);
  const versions = ref<{ versionId: string; status: string; bundleHash: string | null }[]>([]);
  const versionsLoading = ref(false);
  const governing = ref(false);
  const validationSession = ref('');
  const governanceReason = ref('');
  let file: File | undefined;
  let loadSequence = 0;
  const form = reactive({
    name: '',
    manifest: JSON.stringify(
      {
        schemaVersion: 'execution-package.v1',
        engine: 'PLAYWRIGHT',
        engineVersion: '',
        entrypoint: 'tests/activity.ts',
        caseHash: '',
        environmentRef: '',
        role: '',
      },
      null,
      2
    ),
  });
  const hash = async (bytes: Uint8Array) =>
    Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', bytes)))
      .map((v) => v.toString(16).padStart(2, '0'))
      .join('');
  const base64 = (bytes: Uint8Array) => btoa(Array.from(bytes, (v) => String.fromCharCode(v)).join(''));
  async function requestFor(projectId: string, operation: string, input: Record<string, unknown>, fresh = false) {
    // Store identifiers only; neither credentials nor file content enter browser storage.
    const fingerprint = await hash(new TextEncoder().encode(JSON.stringify(input)));
    const key = `msp-reuse-request:${projectId}:${operation}:${fingerprint}`;
    const prior = sessionStorage.getItem(key);
    if (prior && !fresh) return prior;
    const requestId = crypto.randomUUID();
    sessionStorage.setItem(key, requestId);
    return requestId;
  }

  async function load() {
    const sequence = ++loadSequence;
    const projectId = app.currentProjectId;
    if (!projectId) {
      items.value = [];
      return;
    }
    loading.value = true;
    error.value = '';
    try {
      const result = await listPackages(projectId, offset.value);
      if (sequence === loadSequence) items.value = result;
    } catch (failure) {
      if (sequence === loadSequence)
        error.value = businessAssetError(failure, '无法读取执行包，请检查项目权限或稍后重试。');
    } finally {
      if (sequence === loadSequence) loading.value = false;
    }
  }
  function page(delta: number) {
    offset.value += delta;
    load();
  }
  function selectFile(event: Event) {
    file = (event.target as HTMLInputElement).files?.[0];
  }
  function startCandidate(item?: ExecutionPackage) {
    editingPackage.value = item ? { ...item } : undefined;
    form.name = item?.name || '';
    editing.value = true;
  }
  async function openPackage(item: ExecutionPackage, keepOffset = false) {
    if (!keepOffset) versionsOffset.value = 0;
    selectedPackage.value = item;
    versions.value = [];
    versionsLoading.value = true;
    const projectId = app.currentProjectId;
    try {
      const result = await listPackageVersions(projectId, item.id, versionsOffset.value);
      if (projectId === app.currentProjectId && selectedPackage.value?.id === item.id) versions.value = result;
    } catch (failure) {
      error.value = businessAssetError(failure, '无法读取历史版本。');
    } finally {
      versionsLoading.value = false;
    }
  }
  function versionPage(delta: number) {
    if (!selectedPackage.value) return;
    versionsOffset.value += delta;
    openPackage(selectedPackage.value, true);
  }
  async function showManifest(versionId: string) {
    const projectId = app.currentProjectId;
    try {
      const version = await getPackageVersion(projectId, versionId);
      if (projectId === app.currentProjectId) selectedManifest.value = version.manifest;
    } catch (failure) {
      error.value = businessAssetError(failure, '无法读取版本清单。');
    }
  }
  async function govern(operation: 'publish' | 'rollback' | 'status', versionId?: string) {
    if (governing.value || !selectedPackage.value) return;
    error.value = '';
    if (operation === 'publish' ? !validationSession.value.trim() : !governanceReason.value.trim()) {
      error.value = operation === 'publish' ? '请填写已通过的验证运行编号。' : '请填写变更原因。';
      return;
    }
    governing.value = true;
    const item = selectedPackage.value;
    try {
      const args = {
        projectId: app.currentProjectId,
        versionId,
        expectedRevision: item.revision,
        requestId: crypto.randomUUID(),
      };
      if (operation === 'publish')
        await publishPackage({ ...args, validationSessionId: validationSession.value.trim() });
      else if (operation === 'rollback') await rollbackPackage({ ...args, reason: governanceReason.value.trim() });
      else
        await updatePackageStatus({
          ...args,
          packageId: item.id,
          status: item.status === 'ACTIVE' ? 'DEPRECATED' : 'ACTIVE',
          reason: governanceReason.value.trim(),
        });
      notice.value = '变更已保存。';
      await load();
      const refreshed = items.value.find((entry) => entry.id === item.id);
      if (refreshed) await openPackage(refreshed);
    } catch (failure) {
      error.value = businessAssetError(failure, '变更未确认成功，请刷新版本并核对权限、验证运行和变更条件。');
    } finally {
      governing.value = false;
    }
  }
  const publish = (versionId: string) => govern('publish', versionId);
  const rollback = (versionId: string) => govern('rollback', versionId);
  const setStatus = () => govern('status');
  async function save() {
    if (saving.value) return;
    const projectId = app.currentProjectId;
    error.value = '';
    if (!projectId || !file || file.size === 0 || file.size > 10485760) {
      error.value = '请选择项目及不超过 10 MiB 的 ZIP 文件。';
      return;
    }
    let manifest: Record<string, unknown>;
    try {
      manifest = JSON.parse(form.manifest);
    } catch {
      error.value = '执行清单格式无效。';
      return;
    }
    saving.value = true;
    uploadPercent.value = 0;
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      const bundleHash = await hash(bytes);
      const candidateInput = {
        projectId,
        name: form.name,
        manifest,
        ...(editingPackage.value
          ? { packageId: editingPackage.value.id, expectedRevision: editingPackage.value.revision }
          : {}),
      };
      const candidate = await savePackageCandidate({
        ...candidateInput,
        requestId: await requestFor(projectId, 'candidate', { ...candidateInput, bundleHash }),
      });
      lastVersion.value = candidate.versionId;
      const uploadInput = {
        projectId,
        versionId: candidate.versionId,
        size: bytes.length,
        sha256: bundleHash,
        requestId: await requestFor(projectId, 'upload', { versionId: candidate.versionId, bundleHash }),
      };
      let upload = await preparePackageUpload(uploadInput);
      if (upload.expireTime <= Date.now()) {
        uploadInput.requestId = await requestFor(
          projectId,
          'upload',
          { versionId: candidate.versionId, bundleHash },
          true
        );
        upload = await preparePackageUpload(uploadInput);
      }
      for (let position = 0; position < bytes.length; position += upload.chunkSize) {
        const chunk = bytes.slice(position, position + upload.chunkSize);
        // Chunks must commit in offset order; each response determines safe continuation.
        // eslint-disable-next-line no-await-in-loop
        const chunkHash = await hash(chunk);
        // eslint-disable-next-line no-await-in-loop
        const chunkRequestId = await requestFor(projectId, 'chunk', { uploadId: upload.uploadId, position, chunkHash });
        // eslint-disable-next-line no-await-in-loop
        await appendPackageChunk({
          projectId,
          uploadId: upload.uploadId,
          offset: position,
          sha256: chunkHash,
          base64: base64(chunk),
          requestId: chunkRequestId,
        });
        uploadPercent.value = Math.round(((position + chunk.length) / bytes.length) * 100);
      }
      await completePackageUpload({
        projectId,
        uploadId: upload.uploadId,
        requestId: await requestFor(projectId, 'complete', { uploadId: upload.uploadId }),
      });
      notice.value = '候选文件已保存；上传成功不代表测试通过或已经发布。';
      editing.value = false;
      await load();
      const refreshed = items.value.find((item) => item.id === candidate.packageId);
      if (refreshed) await openPackage(refreshed);
    } catch (failure) {
      error.value = businessAssetError(
        failure,
        '保存或上传未确认成功。请保留候选版本信息，检查执行清单、权限和网络后恢复。'
      );
    } finally {
      saving.value = false;
    }
  }
  async function download() {
    downloading.value = true;
    const projectId = app.currentProjectId;
    try {
      const parts: Uint8Array[] = [];
      let position = 0;
      let expectedHash = '';
      for (;;) {
        // The server supplies the next offset and reauthorizes each bounded read.
        // eslint-disable-next-line no-await-in-loop
        const part = await readPackageChunk(projectId, lastVersion.value, position);
        expectedHash = expectedHash || part.sha256;
        if (expectedHash !== part.sha256 || (part.nextOffset <= position && !part.eof))
          throw new Error('Invalid transfer');
        parts.push(Uint8Array.from(atob(part.base64), (v) => v.charCodeAt(0)));
        position = part.nextOffset;
        if (part.eof) break;
      }
      const bytes = new Uint8Array(await new Blob(parts).arrayBuffer());
      if ((await hash(bytes)) !== expectedHash) throw new Error('Hash mismatch');
      const url = URL.createObjectURL(new Blob([bytes], { type: 'application/zip' }));
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = `${lastVersion.value}.zip`;
      anchor.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (failure) {
      error.value = businessAssetError(failure, '下载或文件校验失败，请检查权限及网络。');
    } finally {
      downloading.value = false;
    }
  }
  watch(
    () => app.currentProjectId,
    () => {
      offset.value = 0;
      lastVersion.value = '';
      selectedPackage.value = undefined;
      selectedManifest.value = undefined;
      editingPackage.value = undefined;
      editing.value = false;
      versions.value = [];
      load();
    },
    { immediate: true }
  );
</script>
