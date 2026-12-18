<template>
  <section class="evidence">
    <h2>执行证据分析</h2>
    <p>仅上传脱敏的 UTF-8 文件。CSV 每份不超过 2 MB、5 万条记录。分析只作预览，正式登记需要单独确认。</p>
    <a-alert v-if="!canRun" type="warning">请先选择有执行权限的项目。</a-alert>
    <template v-else>
      <a-radio-group v-model="kind" type="button" :disabled="posting">
        <a-radio value="COMPARE">导出一致性</a-radio>
        <a-radio value="JTL">JMeter 采样</a-radio>
        <a-radio value="APIFOX">Apifox 执行摘要</a-radio>
      </a-radio-group>
      <div :key="key" class="files">
        <template v-if="kind === 'COMPARE'">
          <p>使用同一筛选范围和时点的文件。按编号原文比对，保留前导零，基准编号必须唯一。</p>
          <label
            >编号列名
            <a-input v-model="column" :disabled="posting" placeholder="输入两个文件共用的列名" @input="invalidate"
          /></label>
          <label>基准快照 <input type="file" :disabled="posting" accept=".csv" @change="choose($event, true)" /></label>
        </template>
        <p v-else-if="kind === 'APIFOX'"
          >仅限本项目 msp apifox run 输出的脱敏 JSON 摘要，最大 64 KB。请勿上传原始请求或响应。</p
        >
        <p v-else>选择稳态时段的 CSV 格式 JTL，需包含采样开始时间 timeStamp、耗时 elapsed 和成功标志 success。</p>
        <label
          >{{ kind === 'COMPARE' ? '实际导出' : '样本文件' }}
          <input
            type="file"
            :disabled="posting"
            :accept="kind === 'APIFOX' ? '.json' : '.csv,.jtl'"
            @change="choose($event, false)"
        /></label>
      </div>
      <a-button
        type="primary"
        :disabled="posting || !actual || (kind === 'COMPARE' && (!reference || !column.trim()))"
        :loading="busy"
        @click="analyze"
        >分析文件</a-button
      >
      <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
      <article v-if="result && 'expected' in result">
        <h3>{{ result.missing || result.extra || result.duplicateRows ? '文件存在差异' : '编号集合一致' }}</h3>
        <p>基准 {{ result.expected }} 行 · 实际 {{ result.actual }} 行。各类最多展示 20 个编号。</p>
        <p>遗漏 {{ result.missing }} 个 {{ result.missingSample.join('、') }}</p>
        <p>额外 {{ result.extra }} 个 {{ result.extraSample.join('、') }}</p>
        <p>重复 {{ result.duplicateRows }} 行 {{ result.duplicateSample.join('、') }}</p>
      </article>
      <article v-else-if="result && 'scenarioId' in result">
        <h3>场景 {{ result.scenarioId }} · 环境 {{ result.environmentId }}</h3>
        <p>快照摘要 {{ result.snapshotSha256 }}</p>
        <p
          >节点 {{ result.nodeFailure ? '异常' : '未报告异常' }} · 记录 {{ result.incomplete ? '不完整' : '齐全' }} ·
          报告失败记录 {{ result.failures }}</p
        >
        <p
          >请求记录 {{ result.requests }} · HTTP 异常 {{ result.httpErrors }} · 业务码不符 {{ result.mismatches }} ·
          业务码未知 {{ result.unknown }}</p
        >
        <p>断言 {{ result.assertions }} · 断言失败 {{ result.assertionFailures }}</p>
        <a-alert v-if="!result.assertions" type="warning">没有断言，不作断言通过判定。</a-alert>
        <small>本地摘要来源未经平台签名验证，仅供排查。</small>
      </article>
      <article v-else-if="result">
        <h3>样本总数 {{ result.count }} · 采样跨度 {{ result.durationMs }} ms</h3>
        <p>P95 {{ result.p95Ms }} ms · P99 {{ result.p99Ms }} ms</p>
        <p
          >样本速率 {{ result.samplesPerSecond.toFixed(2) }} 次/秒 · 失败 {{ result.errors }} 次 · 错误率
          {{ ((result.errors * 100) / result.count).toFixed(2) }}%</p
        >
        <p>统计包含失败样本。样本速率不能直接当作业务 TPS，需结合脚本和采样时间判定。</p>
        <template v-if="result.timings">
          <h3>耗时线索</h3>
          <p v-if="!result.timings.gcPauseMs && !result.timings.sqlDurationMs">
            文件没有 JVM 停顿或 SQL 耗时记录。仅凭请求变慢，无法确认 GC 停顿或慢查询。
          </p>
          <div class="timings">
            <template v-for="metric in timingMetrics" :key="metric.field">
              <div v-if="result.timings[metric.field]">
                <strong>{{ metric.label }}</strong>
                <p>P95 {{ result.timings[metric.field]?.p95Ms }} ms · {{ result.timings[metric.field]?.count }} 条</p>
                <small
                  >最长 {{ result.timings[metric.field]?.maxMs }} ms · 第
                  {{ result.timings[metric.field]?.record }} 条</small
                >
              </div>
            </template>
          </div>
          <details>
            <summary>查看最慢的 {{ result.slowest.length }} 条采样</summary>
            <div v-for="sample in result.slowest" :key="sample.record">
              第 {{ sample.record }} 条 · {{ sample.elapsed }} ms · {{ sample.success ? '成功' : '失败' }}
              <template v-for="metric in timingMetrics" :key="metric.field">
                <span v-if="sample[metric.field] != null"> · {{ metric.label }} {{ sample[metric.field] }} ms</span>
              </template>
            </div>
            <small
              >序号从表头后第一条记录开始。各耗时可能重叠，不能相加。GC 和 SQL 仅统计文件自带的
              gcPauseMs、sqlDurationMs，不能据此确认因果或定位具体 SQL。</small
            >
          </details>
        </template>
      </article>
      <EvidenceRegistration
        v-if="canRegister && kind === 'COMPARE'"
        :key="key"
        :input="input"
        :different="different"
        @posting="posting = $event"
      />
    </template>
  </section>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';

  import EvidenceRegistration from './EvidenceRegistration.vue';

  import MSR from '@/api/http';
  import useAppStore from '@/store/modules/app';
  import businessAssetError from '@/utils/businessAssetError';
  import { hasAnyPermission } from '@/utils/permission';

  const timingMetrics = [
    { field: 'Connect', label: '连接' },
    { field: 'Latency', label: '首字节等待' },
    { field: 'gcPauseMs', label: 'JVM GC 停顿' },
    { field: 'sqlDurationMs', label: 'SQL 耗时' },
  ] as const;
  type TimingKey = (typeof timingMetrics)[number]['field'];
  type Result =
    | {
        scenarioId: string;
        environmentId: string;
        snapshotSha256: string;
        requests: number;
        httpErrors: number;
        mismatches: number;
        unknown: number;
        assertions: number;
        assertionFailures: number;
        failures: number;
        nodeFailure: boolean;
        incomplete: boolean;
      }
    | {
        expected: number;
        actual: number;
        missing: number;
        extra: number;
        duplicateRows: number;
        missingSample: string[];
        extraSample: string[];
        duplicateSample: string[];
      }
    | {
        count: number;
        errors: number;
        durationMs: number;
        p95Ms: number;
        p99Ms: number;
        samplesPerSecond: number;
        timings: Partial<Record<TimingKey, { count: number; p95Ms: number; maxMs: number; record: number }>>;
        slowest: Array<{ record: number; elapsed: number; success: boolean } & Partial<Record<TimingKey, number>>>;
      };
  const app = useAppStore();
  const kind = ref('COMPARE');
  const column = ref('');
  const actual = ref<File>();
  const reference = ref<File>();
  const result = ref<Result>();
  const posting = ref(false);
  const input = ref<{ projectId: string; kind: string; column: string; actual: string; reference: string }>();
  const canRegister = computed(() =>
    ['AI_EXECUTION:READ', 'PROJECT_TEST_PLAN:READ', 'PROJECT_TEST_PLAN:READ+EXECUTE', 'FUNCTIONAL_CASE:READ'].every(
      (p) => hasAnyPermission([p])
    )
  );
  const different = computed(
    () =>
      !!result.value &&
      'expected' in result.value &&
      Boolean(result.value.missing || result.value.extra || result.value.duplicateRows)
  );
  const error = ref('');
  const busy = ref(false);
  const canRun = computed(() => Boolean(app.currentProjectId) && hasAnyPermission(['AI_EXECUTION:RUN']));
  const key = computed(() => JSON.stringify([kind.value, app.currentProjectId, app.currentOrgId, canRun.value]));
  let request = 0;
  function invalidate() {
    request++;
    result.value = undefined;
    input.value = undefined;
    error.value = '';
    busy.value = false;
  }
  watch(
    key,
    () => {
      invalidate();
      posting.value = false;
      actual.value = undefined;
      reference.value = undefined;
      column.value = '';
    },
    { flush: 'sync' }
  );
  onBeforeUnmount(invalidate);
  function choose(e: Event, base: boolean) {
    invalidate();
    const file = (e.target as HTMLInputElement).files?.[0];
    if (base) reference.value = file;
    else actual.value = file;
  }
  async function read(file: File) {
    if (!file.size || file.size > 2000000) throw new RangeError();
    const text = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer());
    if (kind.value !== 'APIFOX') return text;
    if (file.size > 65536) throw new RangeError();
    const allowed = new Set([
      'projectId',
      'scenarioId',
      'environmentId',
      'snapshotSha256',
      'cliSha256',
      'approvalHash',
      'reportSha256',
      'stats',
      'steps',
      'assertions',
      'requests',
      'failed',
      'total',
      'pending',
      'httpStatus',
      'businessCode',
      'failureCount',
      'incomplete',
      'nodeFailure',
      'engineError',
      'exitCode',
    ]);
    const parsed = JSON.parse(text, function validate(field, value) {
      if (field && !Array.isArray(this) && !allowed.has(field)) throw new RangeError();
      return value;
    });
    if (parsed?.projectId !== app.currentProjectId) throw new RangeError();
    return text;
  }
  async function analyze() {
    if (!actual.value || !canRun.value || busy.value) return;
    invalidate();
    const ticket = request;
    busy.value = true;
    let reading = true;
    try {
      const [current, base] = await Promise.all([
        read(actual.value),
        reference.value ? read(reference.value) : undefined,
      ]);
      if (request !== ticket) return;
      reading = false;
      const payload = {
        projectId: app.currentProjectId,
        kind: kind.value,
        column: column.value,
        actual: current,
        reference: base,
      };
      const data = await MSR.post<Result>({
        url: '/ai/quality/evidence',
        data: payload,
      });
      if (ticket === request) {
        result.value = data;
        if (payload.kind === 'COMPARE' && base && 'expected' in data) input.value = { ...payload, reference: base };
      }
    } catch (e) {
      if (ticket === request)
        error.value = reading
          ? '请检查文件格式、项目、编码、大小与读取权限。'
          : businessAssetError(e, '分析未完成，请检查网络、权限与文件格式。');
    } finally {
      if (ticket === request) busy.value = false;
    }
  }
</script>

<style scoped>
  .evidence {
    padding: 24px;
    line-height: 1.75;
    color: var(--color-text-1);
  }
  .files,
  article {
    margin: 18px 0;
    padding: 18px;
    border-radius: 10px;
    background: var(--color-bg-2);
    overflow-wrap: anywhere;
  }
  .timings {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
    gap: 12px;
    margin-block: 12px;
  }
  .timings > div {
    padding: 12px;
    border-radius: 8px;
    background: var(--color-fill-1);
  }
  summary {
    cursor: pointer;
    color: rgb(var(--primary-6));
  }
  label {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 12px;
    margin-block: 14px;
  }
  label > * {
    max-width: min(100%, 360px);
  }
</style>
