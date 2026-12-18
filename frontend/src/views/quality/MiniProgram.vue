<template>
  <main class="mini">
    <h1>微信小程序 · 运行证据</h1>
    <p>请先选择小程序对应的实际运行。开发者工具只能验证工程行为，扫码与定位需要分别核对真机证据。</p>
    <a-alert v-if="!canRead" type="warning">请联系项目管理员申请证据读取权限。</a-alert>
    <template v-else>
      <a-space wrap>
        <a-button :disabled="page === 1 || busy" @click="load(page - 1)">上一页</a-button>
        <span>第 {{ page }} 页</span>
        <a-button :disabled="runs.length < 30 || busy" @click="load(page + 1)">下一页</a-button>
        <a-button :loading="busy" @click="load(page, runId)">刷新状态</a-button>
      </a-space>
      <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
      <p v-if="notice" role="status">{{ notice }}</p>
      <a-empty v-if="!busy && !error && !runs.length" description="本页没有可查看的执行尝试" />
      <template v-if="runs.length">
        <a-select
          aria-label="选择执行尝试"
          placeholder="选择任务与执行尝试"
          :model-value="runId || undefined"
          :disabled="busy"
          @change="choose(String($event))"
        >
          <a-option v-for="run in runs" :key="run.executionId" :value="run.executionId">
            {{ run.name }} · 第 {{ run.attempt }} 次 · {{ run.status }} · {{ run.executionId }}
          </a-option>
        </a-select>
        <section v-if="review">
          <h2>本次证据核对</h2>
          <p>真机待补 {{ gaps }} 项。人工确认仅记录操作人声明，平台未认证设备来源，也不会据此判定业务通过。</p>
          <div class="checks">
            <article v-for="item in review.items" :key="item.source">
              <h3>{{ names[item.source] }}</h3>
              <a-tag :color="item.status === 'ATTESTED' ? 'arcoblue' : 'gray'">{{ states[item.status] }}</a-tag>
              <p>{{ descriptions[item.source] }}</p>
              <p v-if="item.assistanceId">协助编号 {{ item.assistanceId }}</p>
              <p v-if="item.status === 'PENDING' && item.expiresAt"
                >有效至 {{ new Date(item.expiresAt).toLocaleString() }}</p
              >
              <a-button
                v-if="item.artifactId && item.status !== 'UNAVAILABLE'"
                :disabled="busy"
                @click="preview(item.artifactId)"
                >查看登记证据</a-button
              >
              <template v-if="canWrite">
                <a-button
                  v-if="item.source !== 'DEVTOOLS' && available(item)"
                  :disabled="busy"
                  @click="prepare(item, 'OPEN')"
                  >发起本人真机协助</a-button
                >
                <a-button
                  v-if="item.status === 'PENDING' || (item.source === 'DEVTOOLS' && available(item))"
                  :disabled="busy || !review.proofs.length"
                  type="primary"
                  @click="prepare(item, 'ATTACH')"
                  >选择并核对证据</a-button
                >
                <a-button v-if="item.status === 'PENDING'" :disabled="busy" @click="prepare(item, 'CANCEL')"
                  >取消协助</a-button
                >
              </template>
            </article>
          </div>
          <a-alert v-if="!canWrite">申请智能执行运行权限后可以发起协助和登记证据。</a-alert>
          <a-alert v-if="!review.proofs.length" type="warning"
            >本次尝试没有可用脱敏图片。请由持有任务租约的执行端通过已有证据上传流程提交，再刷新核对。</a-alert
          >
          <section v-if="draft">
            <h2>{{ names[draft.source] }} · {{ actions[draft.operation] }}</h2>
            <template v-if="draft.operation === 'ATTACH'">
              <a-select
                aria-label="本次执行脱敏图片"
                placeholder="选择本次尝试的脱敏图片"
                :model-value="proofId || undefined"
                @change="preview(String($event))"
              >
                <a-option v-for="proof in review.proofs" :key="proof.id" :value="proof.id">
                  {{ proof.step || '任务级' }} · {{ proof.purpose }} · {{ proof.id }}
                </a-option>
              </a-select>
              <p>同一张图片只能使用一次。请核对工程、步骤与来源，勿提交账号、精确坐标或未经脱敏的二维码。</p>
            </template>
          </section>
          <img v-if="image" :src="image" alt="本次运行的脱敏图片" />
          <div v-if="draft" class="confirm">
            <a-checkbox v-model="confirmed">{{ confirmation }}</a-checkbox>
            <a-space>
              <a-button
                :disabled="busy || !confirmed || (draft.operation === 'ATTACH' && !image)"
                type="primary"
                @click="save"
                >确认{{ actions[draft.operation] }}</a-button
              >
              <a-button :disabled="busy" @click="reset">返回</a-button>
            </a-space>
          </div>
        </section>
      </template>
    </template>
  </main>
</template>

<script setup lang="ts">
  import { computed, onUnmounted, ref, watch } from 'vue';

  import MSR from '@/api/http/index';
  import { downloadAiExecutionArtifact } from '@/api/modules/ai-execution';
  import useAppStore from '@/store/modules/app';
  import { hasAnyPermission } from '@/utils/permission';

  type Source = 'DEVTOOLS' | 'CAMERA' | 'LOCATION';
  type Operation = 'OPEN' | 'ATTACH' | 'CANCEL';
  interface Run {
    executionId: string;
    taskId: string;
    name: string;
    attempt: number;
    status: string;
  }
  interface Item {
    source: Source;
    status: string;
    artifactId?: string;
    assistanceId?: string;
    expiresAt?: number;
  }
  interface Review {
    revision: number;
    items: Item[];
    proofs: { id: string; step: string; purpose: string }[];
  }
  const names = { DEVTOOLS: '开发者工具', CAMERA: '真机摄像头扫码', LOCATION: '真机实际定位' };
  const actions = { OPEN: '发起协助', ATTACH: '登记证据', CANCEL: '取消协助' };
  const descriptions = {
    DEVTOOLS: '工程页面与参数传递可在开发者工具验证。',
    CAMERA: '需现场使用摄像头扫码，相册识别和模拟扫码均不适用。',
    LOCATION: '需本人授权并取得现场定位，禁止使用模拟坐标。',
  };
  const states: Record<string, string> = {
    MISSING: '缺少证据',
    PENDING: '待本人协助',
    ASSIGNED: '其他成员协助中',
    EXPIRED: '协助已过期',
    CANCELLED: '协助已取消',
    ATTESTED: '已有人工确认',
    SIMULATED: '已登记工具结果',
    UNAVAILABLE: '证据失效，请补充',
  };
  const app = useAppStore();
  const project = computed(() => app.currentProjectId);
  const canRead = computed(() => hasAnyPermission(['AI_EVIDENCE:READ']));
  const canWrite = computed(() => hasAnyPermission(['AI_EXECUTION:RUN']));
  const page = ref(1);
  const runId = ref('');
  const runs = ref<Run[]>([]);
  const review = ref<Review>();
  const gaps = computed(
    () => review.value?.items.filter((i) => i.source !== 'DEVTOOLS' && i.status !== 'ATTESTED').length
  );
  const draft = ref<{ source: Source; operation: Operation }>();
  const proofId = ref('');
  const image = ref('');
  const confirmed = ref(false);
  const busy = ref(false);
  const error = ref('');
  const notice = ref('');
  const url = '/ai/mini-program';
  let sequence = 0;
  const confirmation = computed(() => {
    if (draft.value?.operation === 'CANCEL') return '确认取消本次协助，保留执行任务。';
    if (draft.value?.operation === 'OPEN') return '本人已获得设备与测试账号授权，将在 24 小时内核对该运行。';
    if (draft.value?.source === 'DEVTOOLS') return '我已核对这张图片来自本次工程验证，只登记为工具结果。';
    return `本人已获设备和账号授权，已现场完成${
      draft.value?.source === 'CAMERA' ? '摄像头扫码' : '真实定位'
    }，核对此图与实际操作一致，未使用模拟器、相册或模拟位置。`;
  });
  function available(item: Item) {
    return ['MISSING', 'EXPIRED', 'CANCELLED', 'UNAVAILABLE'].includes(item.status);
  }
  function clearImage() {
    if (image.value) URL.revokeObjectURL(image.value);
    image.value = '';
    proofId.value = '';
    confirmed.value = false;
  }
  function reset() {
    clearImage();
    draft.value = undefined;
  }
  function prepare(item: Item, operation: Operation) {
    reset();
    notice.value = '';
    draft.value = { source: item.source, operation };
  }
  async function perform(fn: (id: number) => Promise<void>) {
    const id = ++sequence;
    busy.value = true;
    error.value = '';
    notice.value = '';
    try {
      await fn(id);
    } catch (e: unknown) {
      if (id !== sequence) return;
      const status = (e as { response?: { status?: number } })?.response?.status;
      if (status === 401) error.value = '请重新登录。';
      else if (status === 403) error.value = '请检查当前项目的执行和证据权限。';
      else
        error.value = navigator.onLine
          ? '操作未确认，请刷新核对运行状态、证据有效期及重复使用情况。'
          : '网络不可用，请恢复连接后刷新。';
    } finally {
      if (id === sequence) busy.value = false;
    }
  }
  async function detail(id: number) {
    const result = await MSR.get<Review>({
      url: `${url}/review`,
      params: { projectId: project.value, executionId: runId.value },
    });
    if (id === sequence) review.value = result;
  }
  function load(next: number, selected = '') {
    reset();
    review.value = undefined;
    runId.value = '';
    runs.value = [];
    page.value = next;
    perform(async (id) => {
      if (!project.value || !canRead.value) return;
      const result = await MSR.get<Run[]>({ url: `${url}/runs`, params: { projectId: project.value, page: next } });
      if (id !== sequence) return;
      runs.value = result;
      if (result.some((v) => v.executionId === selected)) {
        runId.value = selected;
        await detail(id);
      }
    });
  }
  function choose(selected: string) {
    reset();
    review.value = undefined;
    runId.value = selected;
    perform(detail);
  }
  function preview(file: string) {
    clearImage();
    if (!review.value?.proofs.some((f) => f.id === file)) return;
    const run = runs.value.find((v) => v.executionId === runId.value);
    if (!run) return;
    proofId.value = file;
    perform(async (id) => {
      const blob = await downloadAiExecutionArtifact(run.taskId, file);
      if (id !== sequence) return;
      if (!(blob instanceof Blob) || !['image/png', 'image/jpeg', 'image/webp'].includes(blob.type)) throw new Error();
      image.value = URL.createObjectURL(blob);
    });
  }
  function save() {
    if (!draft.value || !confirmed.value || !canWrite.value || !review.value || busy.value) return;
    const data = {
      ...draft.value,
      projectId: project.value,
      executionId: runId.value,
      revision: review.value.revision,
      requestId: Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, '0')).join(
        ''
      ),
      confirmed: true,
      artifactId: draft.value.operation === 'ATTACH' ? proofId.value : undefined,
    };
    reset();
    review.value = undefined;
    perform(async (id) => {
      await MSR.post({ url: `${url}/review`, data });
      if (id !== sequence) return;
      await detail(id);
      if (id === sequence) notice.value = '已保存并重新核对证据状态。';
    });
  }
  watch([project, canRead], () => load(1), { immediate: true });
  onUnmounted(() => {
    sequence += 1;
    reset();
  });
</script>

<style scoped>
  .mini {
    margin: auto;
    padding: 24px;
    max-width: 1100px;
    color: var(--color-text-1);
  }
  h1,
  h2,
  h3 {
    margin: 12px 0;
    font-size: 18px;
    font-weight: 600;
  }
  p {
    margin: 12px 0;
    color: var(--color-text-2);
    line-height: 1.7;
    overflow-wrap: anywhere;
  }
  .checks {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
    gap: 16px;
    margin: 16px 0;
  }
  article {
    padding: 18px;
    border: 1px solid var(--color-border-2);
    border-radius: 8px;
    background: var(--color-bg-2);
  }
  img {
    display: block;
    margin: 16px 0;
    max-width: 100%;
    max-height: 460px;
  }
  .confirm {
    display: grid;
    gap: 12px;
  }
  .mini :deep(.arco-select),
  .mini :deep(.arco-alert),
  article :deep(.arco-btn) {
    margin-top: 12px;
  }
</style>
