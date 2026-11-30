<template>
  <a-modal
    :visible="visible"
    title="业务知识迁移对照"
    :footer="false"
    width="90%"
    @cancel="emit('update:visible', false)"
  >
    <a-alert>原始版本保留。请逐项拆分可复用知识与历史事实，校验后再提交。</a-alert>
    <a-alert v-if="error" type="error" role="alert">{{ error }}</a-alert>
    <a-button :loading="busy" :disabled="busy || Boolean(job)" @click="preview">读取迁移预览</a-button>
    <p
      >知识格式：classification 对象、branches 数组；分支包含
      purpose、businessExplanation、preconditions、parameters、steps、expectedOutcome、rules、applicability。参数使用占位符，历史运行数据放入事实片段。</p
    >
    <pre>示例：{{ example }}</pre>
    <section v-for="(item, index) in edits" :key="item.sourceVersionId" class="migration-item">
      <h3>{{ item.legacyTitle || item.assetId }}</h3>
      <div class="migration-comparison">
        <div
          ><h4>原版本（只读）</h4><pre>{{ item.legacyMarkdown }}</pre
          ><p>版本：{{ item.sourceVersionId }}；哈希：{{ item.sourceHash }}</p></div
        >
        <div>
          <a-form-item label="可复用知识 JSON"
            ><a-textarea
              v-model="item.knowledgeText"
              :auto-size="{ minRows: 8 }"
              :disabled="busy || Boolean(job)"
              @input="invalidate"
          /></a-form-item>
          <a-form-item label="事实片段 JSON 数组"
            ><a-textarea
              v-model="item.fragmentsText"
              :auto-size="{ minRows: 4 }"
              :disabled="busy || Boolean(job)"
              @input="invalidate"
          /></a-form-item>
          <a-form-item label="稳定业务数字保留理由 JSON 数组（path、reason）"
            ><a-textarea v-model="item.justificationsText" :disabled="busy || Boolean(job)" @input="invalidate"
          /></a-form-item>
          <pre v-if="validation[index]">{{ validation[index] }}</pre>
        </div>
      </div>
    </section>
    <pre v-if="warnings.length">{{ warnings }}</pre>
    <a-space v-if="edits.length && !job"
      ><a-button :loading="busy" @click="validate">服务端校验</a-button
      ><a-button type="primary" :disabled="!validated || busy" @click="commit">确认拆分并迁移</a-button></a-space
    >
    <section v-if="job"
      ><p>批次状态：{{ job.state }}；修订：{{ job.revision }}</p>
      <ul
        ><li v-for="(item, index) in job.items" :key="index"
          >{{ item.assetId || item.sourceVersionId }}：{{ item.state }}
          {{ item.state === 'FAILED' ? '处理失败，请刷新检查后重试' : '' }}</li
        ></ul
      >
      <a-space
        ><a-button :disabled="busy" @click="refresh">刷新状态</a-button
        ><a-button :disabled="busy || ['DONE', 'COMPLETED'].includes(job.state)" @click="control('PAUSE')"
          >暂停</a-button
        ><a-button :disabled="busy || ['DONE', 'COMPLETED'].includes(job.state)" @click="control('RESUME')"
          >继续下一批 / 重试失败项</a-button
        ></a-space
      >
    </section>
  </a-modal>
</template>

<script setup lang="ts">
  import { ref, watch } from 'vue';

  import MSR from '@/api/http';
  import useAppStore from '@/store/modules/app';
  import useUserStore from '@/store/modules/user';
  import businessAssetError from '@/utils/businessAssetError';

  const app = useAppStore();
  const user = useUserStore();
  let generation = 0;
  const props = defineProps<{ visible: boolean; assetId?: string; sourceProjectId: string }>();
  const emit = defineEmits<{ (event: 'update:visible', value: boolean): void; (event: 'completed'): void }>();
  interface Edit {
    assetId: string;
    sourceVersionId: string;
    sourceHash: string;
    legacyTitle: string;
    legacyMarkdown: string;
    knowledgeText: string;
    fragmentsText: string;
    justificationsText: string;
  }
  interface Job {
    id: string;
    revision: number;
    state: string;
    items: { assetId?: string; sourceVersionId?: string; state: string }[];
  }
  const options = { handleForbiddenLocally: true, ignoreCancelToken: true };
  const base = '/business-assets/knowledge/migrations';
  const busy = ref(false);
  const error = ref('');
  const validated = ref(false);
  const edits = ref<Edit[]>([]);
  const validation = ref<unknown[]>([]);
  const warnings = ref<unknown[]>([]);
  const job = ref<Job>();
  const previewId = ref('');
  const revision = ref(0);
  const requestId = ref('');
  const controlKey = ref('');
  const controlRequest = ref('');
  const example = JSON.stringify(
    {
      classification: {},
      branches: [
        {
          branchKey: 'query',
          purpose: '查询业务结果',
          businessExplanation: '按条件核验结果',
          preconditions: [],
          parameters: [],
          steps: [],
          expectedOutcome: '符合业务规则',
          rules: [],
          applicability: '适用条件',
        },
      ],
    },
    null,
    2
  );
  function invalidate() {
    validated.value = false;
    requestId.value = '';
  }
  async function run(action: (active: () => boolean) => Promise<void>) {
    if (busy.value || !props.visible) return;
    const context = {
      generation,
      org: app.currentOrgId,
      project: props.sourceProjectId,
      asset: props.assetId,
      actor: user.id,
    };
    const active = () =>
      props.visible &&
      context.generation === generation &&
      context.org === app.currentOrgId &&
      context.actor === user.id &&
      context.project === props.sourceProjectId &&
      context.asset === props.assetId;
    busy.value = true;
    error.value = '';
    try {
      await action(active);
    } catch (reason) {
      if (active())
        error.value = businessAssetError(reason, '迁移失败，请检查权限、版本冲突或网络后重试；当前输入已保留。');
    } finally {
      if (active()) busy.value = false;
    }
  }
  function payload() {
    return edits.value.map((item) => {
      const knowledge = JSON.parse(item.knowledgeText);
      const fragments = JSON.parse(item.fragmentsText);
      const stableRuleJustifications = JSON.parse(item.justificationsText);
      if (
        !knowledge ||
        typeof knowledge !== 'object' ||
        Array.isArray(knowledge) ||
        !Array.isArray(fragments) ||
        !Array.isArray(stableRuleJustifications)
      )
        throw new Error('invalid');
      return {
        sourceVersionId: item.sourceVersionId,
        sourceHash: item.sourceHash,
        knowledge,
        fragments,
        stableRuleJustifications,
      };
    });
  }
  async function preview() {
    await run(async (active) => {
      const result = await MSR.post(
        {
          url: `${base}/preview`,
          data: { sourceProjectId: props.sourceProjectId, assetIds: props.assetId ? [props.assetId] : undefined },
        },
        options
      );
      if (!active()) return;
      previewId.value = result.previewId;
      revision.value = result.revision;
      warnings.value = result.warnings || [];
      edits.value = result.items.map((item: Edit & { suggestedKnowledge: unknown; fragments: unknown }) => ({
        ...item,
        knowledgeText: JSON.stringify(item.suggestedKnowledge, null, 2),
        fragmentsText: JSON.stringify(item.fragments || [], null, 2),
        justificationsText: '[]',
      }));
      invalidate();
      validation.value = [];
    });
  }
  async function validate() {
    await run(async (active) => {
      validated.value = false;
      const items = payload();
      const results = await Promise.all(
        items.map((item) =>
          MSR.post(
            {
              url: '/business-assets/knowledge/validate',
              data: { knowledge: item.knowledge, stableRuleJustifications: item.stableRuleJustifications },
            },
            options
          )
        )
      );
      if (!active()) return;
      validation.value = results;
      validated.value = results.length > 0 && results.every((item) => item.valid === true);
    });
  }
  function pointerKey() {
    return user.id
      ? `msp:knowledge-migration:${JSON.stringify([
          user.id,
          app.currentOrgId,
          props.sourceProjectId,
          props.assetId || '',
        ])}`
      : '';
  }
  function storePointer(id?: string) {
    try {
      const key = pointerKey();
      if (!key) return;
      if (id) sessionStorage.setItem(key, id);
      else sessionStorage.removeItem(key);
    } catch {
      /* Session storage is optional. */
    }
  }
  function accept(result: Job, active: () => boolean) {
    if (!active()) return;
    job.value = result;
    storePointer(['DONE', 'COMPLETED'].includes(result.state) ? undefined : result.id);
    if (result.state === 'DONE' || result.state === 'COMPLETED') emit('completed');
  }
  async function recover() {
    let id: string | null = null;
    try {
      const key = pointerKey();
      if (key) id = sessionStorage.getItem(key);
    } catch {
      return;
    }
    if (!id || !props.visible) return;
    await run(async (active) => {
      try {
        const result = await MSR.get<Job>(
          { url: `${base}/${encodeURIComponent(id as string)}`, params: { sourceProjectId: props.sourceProjectId } },
          options
        );
        accept(result, active);
      } catch (reason) {
        if (active()) storePointer();
        throw reason;
      }
    });
  }
  async function commit() {
    if (!validated.value) return;
    await run(async (active) => {
      requestId.value ||= crypto.randomUUID();
      accept(
        await MSR.post(
          {
            url: `${base}/commit`,
            data: {
              sourceProjectId: props.sourceProjectId,
              previewId: previewId.value,
              expectedRevision: revision.value,
              requestId: requestId.value,
              items: payload(),
            },
          },
          options
        ),
        active
      );
    });
  }
  async function refresh() {
    await run(async (active) => {
      if (job.value)
        accept(
          await MSR.get(
            { url: `${base}/${encodeURIComponent(job.value.id)}`, params: { sourceProjectId: props.sourceProjectId } },
            options
          ),
          active
        );
    });
  }
  async function control(action: 'PAUSE' | 'RESUME') {
    await run(async (active) => {
      if (!job.value) return;
      const key = `${job.value.id}:${job.value.revision}:${action}`;
      if (key !== controlKey.value) {
        controlKey.value = key;
        controlRequest.value = crypto.randomUUID();
      }
      accept(
        await MSR.post(
          {
            url: `${base}/${encodeURIComponent(job.value.id)}/control`,
            data: {
              sourceProjectId: props.sourceProjectId,
              action,
              expectedRevision: job.value.revision,
              requestId: controlRequest.value,
            },
          },
          options
        ),
        active
      );
    });
  }
  watch(
    () => [props.sourceProjectId, props.assetId, props.visible, app.currentOrgId, user.id],
    () => {
      generation += 1;
      busy.value = false;
      previewId.value = '';
      revision.value = 0;
      validation.value = [];
      warnings.value = [];
      controlKey.value = '';
      controlRequest.value = '';
      edits.value = [];
      job.value = undefined;
      invalidate();
      error.value = '';
      if (props.visible) recover();
    },
    { flush: 'sync', immediate: true }
  );
</script>

<style scoped>
  .migration-comparison {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 16px;
  }
  pre {
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
  .migration-item {
    margin-block: 16px;
  }
  @media (width <= 700px) {
    .migration-comparison {
      grid-template-columns: 1fr;
    }
  }
</style>
