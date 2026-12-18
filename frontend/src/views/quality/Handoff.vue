<template>
  <section class="handoff" aria-labelledby="handoff-title">
    <header>
      <div>
        <h1 id="handoff-title">交接给本机 Codex</h1>
        <p>选择本人通过 MSP MCP 创建的任务。打开 Codex 后请核对指令并亲自发送，领取成功前任务仍在等待。</p>
      </div>
      <a-button :loading="busy" @click="refresh">刷新状态</a-button>
    </header>
    <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
    <p v-if="notice" role="status">{{ notice }}</p>
    <a-empty
      v-if="!busy && !error && !items.length"
      description="当前项目暂无本人的待领取任务或交接记录。请在已连接 MSP MCP 的 Codex 中创建个人任务。"
    />
    <div v-else-if="items.length" class="workspace">
      <aside>
        <p>最近更新的任务 · 最多 100 条</p>
        <button
          v-for="item in items"
          :key="item.taskId"
          type="button"
          :aria-pressed="active?.taskId === item.taskId"
          @click="select(item)"
        >
          <strong>{{ item.name || item.taskId }}</strong>
          <span>{{ label(item) }}</span>
        </button>
      </aside>
      <article v-if="active">
        <a-tag color="arcoblue">{{ label(active) }}</a-tag>
        <h2>{{ active.name }}</h2>
        <p>任务 {{ active.taskId }} · 修订 {{ active.version }} · 执行状态 {{ active.status }}</p>
        <p>所需能力 {{ active.capabilities || '[]' }}</p>
        <template v-if="canRun && available">
          <template v-if="promptText">
            <p>引用有效至 {{ new Date(active.expiresAt).toLocaleString() }}，只可领取一次。</p>
            <a-textarea :model-value="promptText" readonly :auto-size="{ minRows: 4 }" aria-label="交接指令" />
            <a-space wrap>
              <a-button type="primary" :disabled="busy" @click="launch">打开 Codex</a-button>
              <a-button :disabled="busy" @click="copy">复制指令</a-button>
            </a-space>
            <p>没有打开客户端时，可复制上方指令并粘贴到已连接 MSP MCP 的 Codex 对话中。</p>
          </template>
          <a-space wrap>
            <a-button :type="promptText ? 'secondary' : 'primary'" :disabled="busy" @click="change('issue')">
              {{ active.reference ? '重新生成并作废旧引用' : '生成 10 分钟交接指令' }}
            </a-button>
            <a-button v-if="promptText" status="danger" :disabled="busy" @click="change('cancel')">取消交接</a-button>
          </a-space>
          <p>取消交接仅作废引用，原任务仍可通过对话领取。</p>
        </template>
        <p v-else-if="!canRun">请联系项目管理员申请智能执行运行权限。</p>
      </article>
    </div>
  </section>
</template>

<script setup lang="ts">
  import { computed, onUnmounted, ref, watch } from 'vue';

  import MSR from '@/api/http/index';
  import useAppStore from '@/store/modules/app';
  import { hasAnyPermission } from '@/utils/permission';

  interface Item {
    taskId: string;
    name: string;
    version: number;
    status: string;
    reference?: string;
    state?: string;
    expiresAt: number;
    capabilities?: string;
  }
  const app = useAppStore();
  const url = '/ai/execution/handoff';
  const items = ref<Item[]>([]);
  const selected = ref('');
  const busy = ref(false);
  const notice = ref('');
  const error = ref('');
  const now = ref(Date.now());
  const canRun = computed(() => hasAnyPermission(['AI_EXECUTION:RUN']));
  const active = computed(() => items.value.find((row) => row.taskId === selected.value) || items.value[0]);
  const available = computed(
    () => active.value?.status === 'QUEUED' && !['CLOSED', 'CLAIMED'].includes(active.value.state || '')
  );
  const promptText = computed(() => {
    const row = active.value;
    if (!row || row.state !== 'PENDING' || !row.reference || row.expiresAt <= now.value) return '';
    return `请通过 MSP MCP 调用 metersphere.handoff.claim，reference 为 ${row.reference}，capabilities 仅提供本机实际具备的能力。核对领取结果与任务范围，按租约协议执行并回传。领取失败时停止并说明原因，不要重复创建任务。`;
  });
  function label(row: Item) {
    const labels: Record<string, string> = {
      EXPIRED: '已过期',
      CANCELLED: '已取消交接',
      CLAIMED: '已领取',
      CLOSED: '已离开待领取队列',
      STALE: '任务已变更',
    };
    if (row.state === 'PENDING') return row.expiresAt > now.value ? '待领取' : '已过期';
    return labels[row.state || ''] || '待生成指令';
  }
  function select(item: Item) {
    selected.value = item.taskId;
    notice.value = '';
  }
  function requestId() {
    // The clipboard may be unavailable on HTTP intranets. getRandomValues still works there.
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] % 16) + 64;
    bytes[8] = (bytes[8] % 64) + 128;
    const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('');
    return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
  }
  let sequence = 0;
  async function refresh(action?: 'issue' | 'cancel' | Event) {
    const projectId = app.currentProjectId;
    const id = ++sequence;
    const item = active.value;
    busy.value = true;
    error.value = '';
    notice.value = '';
    try {
      if (!projectId) {
        error.value = '请先选择项目。';
        return;
      }
      if (action === 'issue' || action === 'cancel') {
        const data =
          action === 'issue'
            ? {
                projectId,
                taskId: item.taskId,
                version: item.version,
                previous: item.reference,
                requestId: requestId(),
              }
            : { projectId, reference: item.reference };
        await MSR.post({ url: `${url}/${action}`, data });
        if (sequence !== id) return;
        notice.value = action === 'issue' ? '新指令已生成，请核对后发送。' : '交接已取消。';
      }
      const result = await MSR.get<Item[]>({ url, params: { projectId } });
      if (sequence === id) items.value = result;
    } catch (e: unknown) {
      if (sequence !== id) return;
      items.value = [];
      const status = (e as { response?: { status?: number } })?.response?.status;
      if (status === 401) error.value = '请重新登录。';
      else if (status === 403) error.value = '请联系管理员确认当前项目的智能执行权限。';
      else
        error.value = navigator.onLine ? '交接状态无法确认，请刷新核对任务及权限。' : '网络不可用，请恢复连接后刷新。';
    } finally {
      if (sequence === id) busy.value = false;
    }
  }
  function checkOnReturn() {
    if (!busy.value && active.value?.state === 'PENDING') refresh();
  }
  window.addEventListener('focus', checkOnReturn);
  function change(action: 'issue' | 'cancel') {
    if (canRun.value && available.value && !busy.value) refresh(action);
  }
  function launch() {
    if (promptText.value) window.location.href = `codex://new?prompt=${encodeURIComponent(promptText.value)}`;
  }
  async function copy() {
    try {
      await navigator.clipboard.writeText(promptText.value);
      notice.value = '已复制，请在 Codex 中核对并发送。';
    } catch {
      notice.value = '浏览器无法复制，请手动选择上方指令复制。';
    }
  }
  watch(
    () => app.currentProjectId,
    () => {
      items.value = [];
      selected.value = '';
      refresh();
    },
    { immediate: true }
  );
  const timer = window.setInterval(() => {
    now.value = Date.now();
  }, 1000);
  onUnmounted(() => {
    sequence += 1;
    window.removeEventListener('focus', checkOnReturn);
    window.clearInterval(timer);
  });
</script>

<style scoped>
  .handoff {
    margin: auto;
    padding: 24px;
    max-width: 1120px;
    color: var(--color-text-1);
  }
  header {
    display: flex;
    justify-content: space-between;
    gap: 16px;
  }
  h1,
  h2 {
    margin: 8px 0;
    font-size: 20px;
    font-weight: 600;
  }
  p {
    margin: 12px 0;
    color: var(--color-text-2);
    line-height: 1.7;
  }
  .workspace {
    display: grid;
    grid-template-columns: 30% 1fr;
    gap: 16px;
    margin-top: 16px;
  }
  article,
  aside {
    padding: 20px;
    min-width: 0;
    border-radius: 8px;
    background: var(--color-bg-2);
    overflow-wrap: anywhere;
  }
  aside {
    overflow: auto;
    max-height: 62vh;
  }
  aside button {
    display: grid;
    padding: 12px;
    width: 100%;
    border: 0;
    border-radius: 6px;
    text-align: left;
    color: inherit;
    background: transparent;
    gap: 6px;
    cursor: pointer;
  }
  aside button[aria-pressed='true'] {
    color: rgb(var(--primary-6));
    background: var(--color-primary-light-1);
  }
  article :deep(.arco-space) {
    margin-top: 16px;
  }
  @media (max-width: 760px) {
    .workspace {
      grid-template-columns: 1fr;
    }
    aside {
      max-height: 220px;
    }
  }
</style>
