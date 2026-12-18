<template>
  <section class="registration">
    <div class="row">
      <h3>计划执行登记</h3>
      <a-button type="text" :disabled="busy" @click="toggleHistory">{{
        historyOpen ? '收起登记记录' : '我的登记记录'
      }}</a-button>
      <a-button v-if="input && !opened && !receipt" type="outline" :disabled="busy" @click="open"
        >登记到测试计划</a-button
      >
      <a-button type="text" :disabled="busy" @click="lookup = !lookup">{{
        lookup ? '收起查询' : '按请求号查回执'
      }}</a-button>
    </div>
    <section v-if="historyOpen" class="receipts" aria-label="我的登记记录" :aria-busy="busy">
      <div class="row">
        <strong>本项目的正式登记</strong>
        <a-button size="small" :disabled="busy" @click="loadHistory(1)">刷新记录</a-button>
        <a-button size="small" :disabled="busy || historyPage === 1" @click="loadHistory(historyPage - 1)"
          >上一页</a-button
        >
        <span>第 {{ historyPage }} 页</span>
        <a-button size="small" :disabled="busy || records.length < 20" @click="loadHistory(historyPage + 1)"
          >下一页</a-button
        >
      </div>
      <p>这里保留每次登记时的结果。后来重测或其他计划同步的结果请以计划实时统计为准。</p>
      <a-spin :loading="busy">
        <a-empty v-if="!busy && !historyError && !records.length" description="本页没有登记记录" />
        <a-alert v-if="historyError" type="error">{{ historyError }}</a-alert>
        <details v-for="record in records" :key="record.requestId">
          <summary>
            <a-tag :color="record.result === 'SUCCESS' ? 'green' : 'red'">{{ label(record.result) }}</a-tag>
            {{ new Date(record.createdAt).toLocaleString() }} · 用例 {{ record.caseId }} · 计划 {{ record.planId }}
          </summary>
          <p
            >预期 {{ record.expectation === 'EQUAL' ? '编号一致且无重复' : '应能检出差异' }} · 遗漏
            {{ record.missing }} · 额外 {{ record.extra }} · 重复 {{ record.duplicateRows }}</p
          >
          <p>请求号 {{ record.requestId }}</p>
        </details>
      </a-spin>
    </section>
    <div v-if="lookup" class="row">
      <a-input v-model="query" :disabled="busy" placeholder="本人的登记请求号" :max-length="64" />
      <a-button :loading="busy" :disabled="!query.trim()" @click="find">查询回执</a-button>
    </div>
    <p v-if="found"
      >查询结果 · 计划 {{ found.planId }} · 用例 {{ found.caseId }} · {{ label(found.result) }} ·
      {{ new Date(found.createdAt).toLocaleString() }}</p
    >
    <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
    <a-spin v-if="opened && input && !receipt" :loading="busy">
      <div class="row">
        <strong>测试计划</strong>
        <a-select
          :model-value="plan?.id"
          placeholder="选择当前项目的计划"
          :disabled="locked"
          @change="selectPlan(String($event))"
        >
          <a-option v-for="item in plans" :key="item.id" :value="item.id">{{ item.name }} · {{ item.id }}</a-option>
        </a-select>
        <a-button :disabled="locked || planPage === 1" @click="loadPlans(planPage - 1)">上一页</a-button>
        <a-button :disabled="locked || plans.length < 30" @click="loadPlans(planPage + 1)">下一页</a-button>
      </div>
      <a-empty v-if="!plans.length && !busy && !error" description="本页没有可选计划" />
      <div v-if="plan" class="row">
        <strong>功能用例</strong>
        <a-select
          :model-value="selected?.id"
          placeholder="选择需要核对的用例"
          :disabled="locked"
          @change="selectCase(String($event))"
        >
          <a-option v-for="item in cases" :key="item.id" :value="item.id">{{ item.name }} · {{ item.caseId }}</a-option>
        </a-select>
        <a-button :disabled="locked || casePage === 1" @click="loadCases(casePage - 1)">上一页</a-button>
        <a-button :disabled="locked || cases.length < 30" @click="loadCases(casePage + 1)">下一页</a-button>
      </div>
      <a-empty v-if="plan && !cases.length && !busy && !error" description="本页没有可登记的功能用例" />
      <template v-if="selected && plan">
        <div class="row">
          <strong>用例预期</strong>
          <a-radio-group :model-value="expectation" :disabled="locked" @change="setRule(String($event))">
            <a-radio value="EQUAL">编号一致且无重复</a-radio>
            <a-radio value="DIFFERENT">应能检出差异</a-radio>
          </a-radio-group>
        </div>
        <p v-if="expectation === 'DIFFERENT'"
          >仅适用于验证能否发现任意遗漏、额外或重复编号的用例，不校验指定编号及数量。</p
        >
        <template v-if="expectation">
          <p
            >计划「{{ plan.name }}」 · 用例「{{ selected.name }}」 · 当前 {{ label(selected.result) }} → 预计登记
            <b>{{ label(predicted) }}</b></p
          >
          <a-checkbox v-model="confirmed" :disabled="locked"
            >已核对用例预期、文件范围和时间，确认正式执行并同步用例库及所有未归档计划中的同一用例</a-checkbox
          >
        </template>
      </template>
      <div class="row">
        <a-button type="primary" :loading="busy" :disabled="!confirmed || !selected || !expectation" @click="commit">{{
          pending ? '按原请求重试' : '确认登记'
        }}</a-button>
        <a-button v-if="pending" :disabled="busy" @click="findPending">核实本次结果</a-button>
        <a-button v-else :disabled="busy" @click="open">刷新清单</a-button>
        <a-button v-if="!pending" :disabled="busy" @click="opened = false">取消</a-button>
      </div>
      <p v-if="pending">请求号 {{ pending }}。结果不明时请先核实，请勿另建请求重复登记。</p>
    </a-spin>
    <a-alert v-if="receipt" type="success" role="status">
      登记成功 · {{ selected?.name }} · {{ label(receipt.result) }} · {{ new Date(receipt.createdAt).toLocaleString() }}
      <p
        >遗漏 {{ receipt.missing }} · 额外 {{ receipt.extra }} · 重复 {{ receipt.duplicateRows }} · 请求号
        {{ receipt.requestId }}</p
      >
      <router-link
        :to="{
          path: '/quality/overview',
          query: {
            pId: app.currentProjectId,
            orgId: app.currentOrgId,
            qualityPlanId: receipt.planId,
            qualityPlanPage: String(planPage),
          },
        }"
        >查看计划统计</router-link
      >
    </a-alert>
  </section>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';

  import MSR from '@/api/http';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';

  interface Plan {
    id: string;
    name: string;
  }
  interface Item extends Plan {
    caseId: string;
    revision: string;
    result: string | null;
  }
  interface Receipt {
    requestId: string;
    planId: string;
    caseId: string;
    result: string;
    createdAt: number;
    missing: number;
    extra: number;
    duplicateRows: number;
    expectation: string;
  }
  const props = defineProps<{
    input?: { projectId: string; kind: string; column: string; actual: string; reference: string };
    different: boolean;
  }>();
  const emit = defineEmits<{ (event: 'posting', value: boolean): void }>();
  const app = useAppStore();
  const base = '/ai/quality/evidence';
  const opts = { handleForbiddenLocally: true, ignoreCancelToken: true };
  const opened = ref(false);
  const lookup = ref(false);
  const query = ref('');
  const found = ref<Receipt>();
  const receipt = ref<Receipt>();
  const pending = ref('');
  const busy = ref(false);
  const error = ref('');
  const locked = computed(() => busy.value || !!pending.value);
  const records = ref<Receipt[]>([]);
  const historyOpen = ref(false);
  const historyPage = ref(1);
  const historyError = ref('');
  const plans = ref<Plan[]>([]);
  const plan = ref<Plan>();
  const planPage = ref(1);
  const cases = ref<Item[]>([]);
  const selected = ref<Item>();
  const casePage = ref(1);
  const expectation = ref('');
  const confirmed = ref(false);
  const predicted = computed(() => (props.different === (expectation.value === 'DIFFERENT') ? 'SUCCESS' : 'ERROR'));
  let epoch = 0;
  function closeHistory() {
    historyOpen.value = false;
    records.value = [];
    historyError.value = '';
    historyPage.value = 1;
  }
  async function loadHistory(n: number) {
    if (busy.value || !app.currentProjectId || !historyOpen.value || n < 1) return;
    const ticket = ++epoch;
    busy.value = true;
    historyError.value = '';
    records.value = [];
    try {
      const data = await MSR.get<Receipt[]>(
        { url: `${base}/receipts`, params: { projectId: app.currentProjectId, page: n } },
        opts
      );
      if (ticket !== epoch) return;
      records.value = data;
      historyPage.value = n;
    } catch (e) {
      if (ticket === epoch) historyError.value = businessAssetError(e, '登记记录读取失败，请检查权限和网络后刷新。');
    } finally {
      if (ticket === epoch) busy.value = false;
    }
  }
  function toggleHistory() {
    if (busy.value) return;
    if (historyOpen.value) return closeHistory();
    historyOpen.value = true;
    return loadHistory(1);
  }
  function label(value: string | null) {
    return (
      ({ SUCCESS: '通过', ERROR: '失败', BLOCKED: '受阻', SKIP: '跳过', PENDING: '未执行' } as Record<string, string>)[
        value || 'PENDING'
      ] || '未判定'
    );
  }
  function setRule(rule: string) {
    if (locked.value) return;
    confirmed.value = false;
    expectation.value = rule;
  }
  function selectCase(id: string) {
    if (locked.value) return;
    selected.value = cases.value.find((item) => item.id === id);
    setRule('');
  }
  async function load(page: number, target?: Plan) {
    if (locked.value || !props.input || props.input.projectId !== app.currentProjectId) return;
    const { projectId } = props.input;
    const ticket = ++epoch;
    selectCase('');
    cases.value = [];
    if (!target) {
      plans.value = [];
      plan.value = undefined;
    }
    busy.value = true;
    error.value = '';
    try {
      if (target) {
        const data = await MSR.get<Item[]>(
          { url: `${base}/cases`, params: { projectId, planId: target.id, page } },
          opts
        );
        if (ticket === epoch) {
          cases.value = data;
          casePage.value = page;
        }
      } else {
        const data = await MSR.get<Plan[]>({ url: '/ai/quality/plans', params: { projectId, page } }, opts);
        if (ticket === epoch) {
          plans.value = data;
          planPage.value = page;
        }
      }
    } catch (e) {
      if (ticket === epoch) error.value = businessAssetError(e, '清单读取失败，请检查项目权限或网络。');
    } finally {
      if (ticket === epoch) busy.value = false;
    }
  }
  function loadPlans(n: number) {
    return load(n);
  }
  function loadCases(n: number) {
    return load(n, plan.value);
  }
  function selectPlan(id: string) {
    if (locked.value) return;
    plan.value = plans.value.find((p) => p.id === id);
    return loadCases(1);
  }
  function open() {
    if (locked.value || !props.input) return;
    opened.value = true;
    return loadPlans(1);
  }
  function matches(data: Receipt, id: string) {
    return (
      data.requestId === id &&
      data.caseId === selected.value?.caseId &&
      data.planId === plan.value?.id &&
      data.expectation === expectation.value
    );
  }
  async function find() {
    const requestId = query.value.trim();
    if (busy.value) return;
    found.value = undefined;
    if (!/^[a-zA-Z0-9_.:-]{1,64}$/.test(requestId)) {
      error.value = '请填写有效的登记请求号。';
      return;
    }
    const ticket = ++epoch;
    busy.value = true;
    error.value = '';
    try {
      const data = await MSR.get<Receipt>(
        { url: `${base}/receipt`, params: { projectId: app.currentProjectId, requestId } },
        opts
      );
      if (ticket !== epoch) return;
      if (data.requestId !== requestId) throw Error();
      if (pending.value === requestId && matches(data, requestId)) {
        receipt.value = data;
        pending.value = '';
      } else found.value = data;
    } catch (e) {
      if (ticket === epoch) error.value = businessAssetError(e, '暂未查到回执，请核对请求号、权限和网络。');
    } finally {
      if (ticket === epoch) busy.value = false;
    }
  }
  function findPending() {
    query.value = pending.value;
    return find();
  }
  async function commit() {
    if (
      busy.value ||
      receipt.value ||
      !opened.value ||
      !confirmed.value ||
      !selected.value ||
      !plan.value ||
      !props.input ||
      props.input.projectId !== app.currentProjectId ||
      !['DIFFERENT', 'EQUAL'].includes(expectation.value)
    )
      return;
    const ticket = ++epoch;
    busy.value = true;
    emit('posting', true);
    closeHistory();
    error.value = '';
    try {
      if (!pending.value)
        pending.value = Array.from(crypto.getRandomValues(new Uint8Array(16)), (v) =>
          v.toString(16).padStart(2, '0')
        ).join('');
      const { id, caseId, revision } = selected.value;
      const data = await MSR.post<Receipt>(
        {
          url: `${base}/commit`,
          data: {
            input: props.input,
            planId: plan.value.id,
            id,
            caseId,
            revision,
            requestId: pending.value,
            confirmed: true,
            mode: 'FORMAL',
            expectation: expectation.value,
          },
        },
        opts
      );
      if (ticket !== epoch) return;
      if (!matches(data, pending.value)) throw Error();
      receipt.value = data;
      pending.value = '';
    } catch (e) {
      if (ticket === epoch) {
        const status = (e as { status?: number })?.status;
        if (status && [400, 403, 409, 422].includes(status)) {
          pending.value = '';
          confirmed.value = false;
        }
        error.value = businessAssetError(e, '登记结果待核实，请先查询回执，网络恢复后可用原请求重试。');
      }
    } finally {
      if (ticket === epoch) {
        busy.value = false;
        emit('posting', false);
      }
    }
  }
  watch(
    query,
    () => {
      found.value = undefined;
    },
    { flush: 'sync' }
  );
  watch(
    [() => props.input, () => app.currentProjectId, () => app.currentOrgId],
    () => {
      epoch++;
      closeHistory();
      opened.value = false;
      confirmed.value = false;
      busy.value = false;
      error.value = '';
      if (pending.value) {
        query.value = pending.value;
        lookup.value = true;
      }
      pending.value = '';
      receipt.value = undefined;
      found.value = undefined;
    },
    { flush: 'sync' }
  );
  onBeforeUnmount(() => {
    epoch++;
    emit('posting', false);
  });
</script>

<style scoped>
  .registration {
    margin-top: 16px;
    padding: 18px;
    border-radius: 10px;
    background: var(--color-bg-2);
    overflow-wrap: anywhere;
  }
  .row {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    align-items: center;
    margin-block: 10px;
  }
  .receipts {
    padding: 12px 16px;
    border-radius: 8px;
    background: var(--color-fill-1);
  }
  .receipts details {
    padding: 10px 0;
    border-top: 1px solid var(--color-border-2);
  }
  .receipts summary {
    cursor: pointer;
    line-height: 1.8;
  }
  .receipts p {
    color: var(--color-text-2);
  }
  .row :deep(.arco-select),
  .row :deep(.arco-input-wrapper) {
    width: min(440px, 100%);
  }
  h3 {
    margin: 0;
  }
</style>
