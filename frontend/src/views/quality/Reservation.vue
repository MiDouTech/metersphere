<template>
  <main class="reservation">
    <h2>业务实例占用</h2>
    <p
      >相同组织、系统、环境、商户、对象类型和业务键的实例共享一个占用名额。这里只登记 MSP
      状态，不会执行发货、核销或退款。</p
    >
    <a-alert v-if="error" type="error">{{ error }}</a-alert>
    <a-alert v-if="notice" type="success">{{ notice }}</a-alert>
    <a-alert v-if="!readable" type="warning">请申请组织测试数据读取权限及项目 AI 执行读取权限。</a-alert>
    <a-spin v-else :loading="busy" class="full">
      <PlanRequirements
        v-if="project && canReserve && canReadCases"
        :key="pickerKey"
        :project-id="project"
        :writable="writable"
        :disabled="busy"
        @reset="beginPlan"
        @choose="chooseAsset"
      />
      <p v-else-if="project">按计划查看数据需求还需项目测试计划和功能用例读取权限。</p>
      <section v-if="writable && canReserve">
        <div class="bar">
          <h3>{{ planMode ? '按计划需求预约' : '普通手工预约' }}</h3>
          <a-button v-if="planMode" :disabled="busy" @click="returnToManual">取消计划选数，返回普通预约</a-button>
        </div>
        <a-alert v-if="source" type="info">
          <div>计划 {{ source.planName }} · {{ source.planId }}</div>
          <div>用例 {{ source.caseName }} · {{ source.caseId }} · 修订 {{ source.caseRevision }}</div>
          <div>数据集 {{ selected?.name }} · {{ source.assetId }} · 版本 {{ source.versionId }}</div>
          <div
            >需求量 {{ source.quantity }} 条。每次手工预约 1
            条，未释放的记录（含已消费、超时或回执不明）均计入需求量。</div
          >
        </a-alert>
        <a-alert v-else-if="planMode">请从上方计划选择有效需求，或明确返回普通预约。</a-alert>
        <details>
          <summary>哪些记录可以预约？</summary>
          <p
            >仅支持当前版本的结构化 JSON 业务记录。sourceObjectId 为业务键，cleanupStatus 为 RETAINED，values 包含
            systemId、environmentId、merchantId、objectType。环境须与数据集适用环境一致，且已在项目中启用测试或预发配置。请先在业务系统核实实例状态及商户。历史文件复制、旧任务快照不会自动申请占用。</p
          >
        </details>
        <div v-if="!planMode" class="bar">
          <a-input-search v-model="keyword" class="search" placeholder="搜索数据集" @search="loadAssets(1)" />
          <a-select v-model="assetId" class="pick" placeholder="选择可复用数据集" @change="loadRecords(1)">
            <a-option v-for="asset in assets" :key="asset.id" :value="asset.id"
              >{{ asset.name }} · 修订 {{ asset.revision }}</a-option
            >
          </a-select>
          <a-pagination :current="assetPage" :total="assetTotal" :page-size="20" simple @change="loadAssets" />
        </div>
        <div v-if="assetId && (!planMode || source)" class="bar">
          <a-select v-model="recordKey" class="pick" placeholder="选择记录">
            <a-option v-for="record in options" :key="record.key" :value="record.key" :disabled="!record.available">{{
              record.label
            }}</a-option>
          </a-select>
          <a-pagination :current="recordPage" :total="recordTotal" :page-size="100" simple @change="loadRecords" />
          <label
            >租期（分钟） <a-input-number v-model="minutes" class="duration" :min="1" :max="120" :precision="0"
          /></label>
          <a-popconfirm
            :key="confirmationKey"
            :content="
              source
                ? '已核实商户、环境与实例可用性，确认按当前计划需求预约 1 条？'
                : '已核实商户、环境及实例可用性，确认普通预约 1 条？'
            "
            @ok="reserve"
          >
            <a-button type="primary" :disabled="!ready">确认预约</a-button>
          </a-popconfirm>
        </div>
        <a-alert v-if="!busy && assetExpired" type="warning"
          >数据集已过期或剩余有效期不足，请缩短租期或重新选数。</a-alert
        >
        <p v-if="!planMode && !busy && !assets.length">暂无符合条件的数据集，请核对搜索条件和复用状态。</p>
        <p v-else-if="assetId && !busy && !options.length">本页没有数据记录。</p>
      </section>
      <p v-else>预约需要项目测试计划读取、AI 执行运行和组织测试数据修改权限。</p>
      <section>
        <div class="bar">
          <h3>本人在当前项目的占用</h3>
          <a-button :disabled="busy" @click="refresh(page)">刷新状态</a-button>
          <a-button :disabled="page === 1 || busy" @click="refresh(page - 1)">上一页</a-button>
          <span>第 {{ page }} 页</span>
          <a-button :disabled="items.length !== 20 || busy" @click="refresh(page + 1)">下一页</a-button>
        </div>
        <p>超时或业务回执不明的实例会继续隔离。请先核实实际结果，再登记已消费或未使用。已消费实例不能重新预约。</p>
        <a-empty v-if="!items.length && !busy" description="本页暂无占用记录" />
        <article v-for="item in items" :key="item.id">
          <div>
            <strong>{{ item.systemId }} · {{ item.objectType }} · {{ item.reference }}</strong>
            <p
              >{{ item.environmentId }} · 商户 {{ item.merchantId }} · 到期
              {{ new Date(item.expiresAt).toLocaleString() }}</p
            >
            <div>{{ purpose(item) }}</div>
            <small>预约 {{ item.id }} · 数据集 {{ item.assetId }} · 版本 {{ item.versionId }}</small>
          </div>
          <div class="bar">
            <a-tag :color="state(item) === 'HELD' ? 'blue' : isIsolated(item) ? 'orange' : 'gray'">{{
              labels[state(item)]
            }}</a-tag>
            <template v-if="writable">
              <a-popconfirm
                v-for="op in actions(item)"
                :key="op"
                :content="confirmations[op]"
                @ok="transition(item, op)"
              >
                <a-button :disabled="busy" size="small">{{ labels[op] }}</a-button>
              </a-popconfirm>
            </template>
          </div>
        </article>
      </section>
    </a-spin>
  </main>
</template>

<script setup lang="ts">
  import { computed, onUnmounted, ref, watch } from 'vue';

  import PlanRequirements, { type PlanChoice } from './PlanRequirements.vue';

  import MSR from '@/api/http/index';
  import type { DataAsset, DataRecord } from '@/api/modules/test-data-assets';
  import { getDataAsset, getDataRecords, listDataAssets } from '@/api/modules/test-data-assets';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';
  import { hasAnyPermission } from '@/utils/permission';

  interface Item {
    id: string;
    assetId: string;
    versionId: string;
    systemId: string;
    environmentId: string;
    merchantId: string;
    objectType: string;
    reference: string;
    state: string;
    revision: number;
    expiresAt: number;
    planId?: string | null;
    caseId?: string | null;
    caseRevision?: number | null;
  }
  function purpose(item: Item) {
    if (item.planId == null && item.caseId == null && item.caseRevision == null) return '普通手工预约';
    return `计划 ${item.planId || '未知'} · 用例 ${item.caseId || '未知'} · 修订 ${item.caseRevision ?? '未知'}`;
  }
  const app = useAppStore();
  const project = computed(() => app.currentProjectId);
  const readable = computed(
    () =>
      hasAnyPermission(['AI_EXECUTION:READ']) && hasAnyPermission(['TEST_DATA_ASSET:READ'], ['ORGANIZATION', 'SYSTEM'])
  );
  const writable = computed(
    () =>
      hasAnyPermission(['AI_EXECUTION:RUN']) &&
      hasAnyPermission(['TEST_DATA_ASSET:READ+UPDATE'], ['ORGANIZATION', 'SYSTEM'])
  );
  const canReserve = computed(() => hasAnyPermission(['PROJECT_TEST_PLAN:READ']));
  const canReadCases = computed(() => hasAnyPermission(['FUNCTIONAL_CASE:READ']));
  const source = ref<PlanChoice>();
  const planMode = ref(false);
  const pickerKey = ref(0);
  const labels: Record<string, string> = {
    HELD: '占用中',
    EXPIRED: '已超时 · 待核实',
    UNKNOWN: '回执不明',
    RELEASED: '已释放',
    CONSUMED: '已消费',
    CONSUME: '登记已消费',
    RELEASE: '未使用，释放',
    VERIFY_USED: '核实已消费',
    VERIFY_UNUSED: '核实未使用',
  };
  const confirmations: Record<string, string> = {
    CONSUME: '确认已实际消费？将永久阻止该实例重复占用。',
    RELEASE: '确认实例没有使用且没有在途操作？',
    UNKNOWN: '将该实例隔离，核实前禁止再次预约。',
    VERIFY_USED: '已核实业务确实发生？该实例将无法再次预约。',
    VERIFY_UNUSED: '已核实业务未发生且没有在途操作？将解除隔离。',
  };
  const url = '/ai/reservations';
  const now = ref(Date.now());
  const timer = window.setInterval(() => {
    now.value = Date.now();
  }, 1000);
  const page = ref(1);
  const items = ref<Item[]>([]);
  const assets = ref<DataAsset[]>([]);
  const records = ref<DataRecord[]>([]);
  const keyword = ref('');
  const assetId = ref('');
  const assetPage = ref(1);
  const assetTotal = ref(0);
  const recordPage = ref(1);
  const recordTotal = ref(0);
  const recordKey = ref('');
  const minutes = ref(15);
  const error = ref('');
  const busy = ref(false);
  const notice = ref('');
  let sequence = 0;
  let lastIntent = '';
  let requestId = '';
  const selected = computed(() => assets.value.find((asset) => asset.id === assetId.value));
  const options = computed(() =>
    records.value.map((record) => {
      const value = record.content as {
        sourceObjectId?: string;
        cleanupStatus?: string;
        validUntil?: string;
        availability?: string;
        verificationStatus?: string;
        values?: Record<string, string>;
      };
      const fields = value?.values;
      const available =
        !record.used &&
        value?.cleanupStatus === 'RETAINED' &&
        (!value.availability || value.availability === 'REUSABLE') &&
        value.verificationStatus !== 'FAILED' &&
        (!value.validUntil || Date.parse(value.validUntil) >= now.value + minutes.value * 60000) &&
        !!value.sourceObjectId &&
        !!fields?.systemId &&
        !!fields.environmentId &&
        !!fields.merchantId &&
        !!fields.objectType;
      const label = available
        ? `${fields?.systemId} · ${fields?.environmentId} · 商户 ${fields?.merchantId} · ${
            fields?.objectType
          } · 尾号 ${String(value.sourceObjectId).slice(-4)}`
        : '已使用、有效期不足或实例字段不完整';
      return { key: record.recordKey, label: `第 ${record.recordIndex + 1} 条 · ${label}`, available };
    })
  );
  const assetExpired = computed(() => {
    const expiry = selected.value?.reuse?.validUntil;
    return !!expiry && !(Date.parse(expiry) >= now.value + minutes.value * 60000);
  });
  const ready = computed(() => {
    if (
      busy.value ||
      !readable.value ||
      !writable.value ||
      !canReserve.value ||
      !project.value ||
      !Number.isInteger(minutes.value) ||
      minutes.value < 1 ||
      minutes.value > 120 ||
      !selected.value?.currentVersionId ||
      selected.value.admissionStatus !== 'REUSABLE' ||
      !options.value.some((row) => row.key === recordKey.value && row.available)
    )
      return false;
    if (assetExpired.value) return false;
    const context = source.value;
    if (!planMode.value) return !context;
    return (
      !!context &&
      canReadCases.value &&
      context.projectId === project.value &&
      context.assetId === assetId.value &&
      context.versionId === selected.value.currentVersionId &&
      !!context.planId &&
      !!context.caseId &&
      Number.isSafeInteger(context.caseRevision) &&
      context.caseRevision > 0 &&
      context.quantity > 0
    );
  });
  const confirmationKey = computed(() =>
    JSON.stringify([pickerKey.value, source.value, assetId.value, recordKey.value, minutes.value])
  );
  function state(item: Item) {
    return item.state === 'HELD' && now.value >= item.expiresAt ? 'EXPIRED' : item.state;
  }
  function isIsolated(item: Item) {
    return ['UNKNOWN', 'EXPIRED'].includes(state(item));
  }
  function actions(item: Item) {
    if (state(item) === 'HELD') return ['CONSUME', 'RELEASE', 'UNKNOWN'];
    return isIsolated(item) ? ['VERIFY_USED', 'VERIFY_UNUSED'] : [];
  }
  async function run(work: (id: string, token: number) => Promise<void>) {
    const token = ++sequence;
    error.value = '';
    notice.value = '';
    busy.value = true;
    try {
      if (!project.value) error.value = '请先选择项目';
      else if (readable.value) await work(project.value, token);
    } catch (e) {
      if (token === sequence)
        error.value = businessAssetError(e, '请求失败，请检查网络和权限。写入结果不明时请先刷新本人占用。');
    } finally {
      if (token === sequence) busy.value = false;
    }
  }
  async function list(id: string, token: number, n: number) {
    const result = await MSR.get<Item[]>({ url, params: { projectId: id, page: n } });
    if (token === sequence) {
      items.value = result;
      page.value = n;
    }
  }
  function refresh(n: number) {
    run((id, token) => list(id, token, n));
  }
  function resetRecords() {
    recordKey.value = '';
    records.value = [];
    recordPage.value = 1;
    recordTotal.value = 0;
  }
  async function search(token: number, n: number) {
    assetId.value = '';
    assets.value = [];
    assetTotal.value = 0;
    resetRecords();
    const data = await listDataAssets({ admissionStatus: 'REUSABLE', keyword: keyword.value, page: n, pageSize: 20 });
    if (token === sequence) {
      assets.value = data.items;
      assetTotal.value = data.total;
      assetPage.value = n;
    }
  }
  function loadAssets(n: number) {
    if (planMode.value || busy.value) return;
    run((id, token) => search(token, n));
  }
  function beginPlan() {
    if (busy.value || !writable.value || !canReserve.value || !canReadCases.value) return;
    planMode.value = true;
    source.value = undefined;
    assetId.value = '';
    assets.value = [];
    resetRecords();
    notice.value = '';
    error.value = '';
  }
  function returnToManual() {
    if (busy.value || !planMode.value) return;
    pickerKey.value++;
    planMode.value = false;
    source.value = undefined;
    keyword.value = '';
    loadAssets(1);
  }
  function chooseAsset(choice: PlanChoice) {
    if (
      busy.value ||
      !planMode.value ||
      !writable.value ||
      !canReserve.value ||
      !canReadCases.value ||
      choice.projectId !== project.value
    )
      return;
    const { assetId: id, versionId: version } = choice;
    run(async (projectId, token) => {
      resetRecords();
      assetId.value = '';
      assets.value = [];
      keyword.value = '';
      assetPage.value = 1;
      assetTotal.value = 0;
      const asset = await getDataAsset(id);
      if (token !== sequence) return;
      if (asset.currentVersionId !== version || asset.admissionStatus !== 'REUSABLE' || asset.id !== id) {
        error.value = '数据集版本或复用资格已变化，请刷新计划需求。';
        return;
      }
      const result = await getDataRecords(id, version, 1);
      if (token !== sequence) return;
      if (result.versionId !== version) {
        error.value = '记录版本已变化，请刷新计划需求。';
        return;
      }
      source.value = { ...choice };
      assets.value = [asset];
      assetTotal.value = 1;
      assetId.value = id;
      records.value = result.items;
      recordTotal.value = result.total;
      notice.value = '已切换至计划需求，请核实并手工选择一条记录。';
    });
  }
  function loadRecords(n: number) {
    resetRecords();
    const asset = selected.value;
    if (!asset?.currentVersionId) return;
    const version = asset.currentVersionId;
    run(async (id, token) => {
      const result = await getDataRecords(asset.id, version, n);
      if (token !== sequence) return;
      if (result.versionId !== version) {
        error.value = '数据版本已变更，请刷新';
        return;
      }
      records.value = result.items;
      recordTotal.value = result.total;
      recordPage.value = n;
    });
  }
  function submit(payload: Record<string, unknown>) {
    if (busy.value || !writable.value) return;
    run(async (id, token) => {
      const intent = JSON.stringify([id, payload]);
      if (intent !== lastIntent) {
        requestId = Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-');
        lastIntent = intent;
      }
      const result = await MSR.post<Item>({ url, data: { projectId: id, requestId, confirmed: true, ...payload } });
      if (token !== sequence) return;
      recordKey.value = '';
      if (
        payload.operation === 'RESERVE' &&
        ((result.planId ?? null) !== (payload.planId ?? null) ||
          (result.caseId ?? null) !== (payload.caseId ?? null) ||
          (result.caseRevision ?? null) !== (payload.caseRevision ?? null))
      ) {
        error.value = '预约回执中的计划用途与提交内容不一致，请核对占用历史，不要重复提交。';
      } else {
        lastIntent = '';
        notice.value = `预约 ${result.id} · ${labels[result.state]}`;
      }
      await list(id, token, 1);
    });
  }
  function reserve() {
    now.value = Date.now();
    if (!ready.value || !selected.value) return;
    const context = source.value;
    submit({
      operation: 'RESERVE',
      ...(context ? { planId: context.planId, caseId: context.caseId, caseRevision: context.caseRevision } : {}),
      assetId: assetId.value,
      versionId: selected.value.currentVersionId,
      page: recordPage.value,
      recordKey: recordKey.value,
      minutes: minutes.value,
      revision: 0,
    });
  }
  function transition(item: Item, operation: string) {
    submit({ reservationId: item.id, operation, revision: item.revision });
  }
  watch(
    [project, () => app.currentOrgId, readable, writable, canReserve, canReadCases],
    () => {
      pickerKey.value++;
      source.value = undefined;
      items.value = [];
      page.value = 1;
      assets.value = [];
      keyword.value = '';
      assetId.value = '';
      resetRecords();
      lastIntent = '';
      run(async (id, token) => {
        await list(id, token, 1);
        if (token === sequence && writable.value && canReserve.value && !planMode.value) await search(token, 1);
      });
    },
    { immediate: true }
  );
  onUnmounted(() => {
    sequence += 1;
    window.clearInterval(timer);
  });
</script>

<style scoped>
  .reservation {
    overflow: auto;
    padding: 24px;
    height: 100%;
    color: var(--color-text-1);
  }
  .full {
    width: 100%;
  }
  section {
    margin-top: 16px;
    padding: 20px;
    border-radius: 8px;
    background: var(--color-bg-2);
  }
  .bar,
  article {
    display: flex;
    gap: 12px;
    flex-wrap: wrap;
    align-items: center;
  }
  .bar {
    margin: 12px 0;
  }
  article {
    justify-content: space-between;
    padding: 16px 0;
    border-top: 1px solid var(--color-border-2);
    overflow-wrap: anywhere;
  }
  .search {
    width: 220px;
  }
  .pick {
    width: min(100%, 460px);
  }
  .duration {
    width: 100px;
  }
  summary {
    cursor: pointer;
    color: rgb(var(--primary-6));
  }
  small {
    color: var(--color-text-3);
  }
</style>
