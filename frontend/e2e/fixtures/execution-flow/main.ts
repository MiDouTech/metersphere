import { createApp, h, ref } from 'vue';

import Summary from '../../../src/views/execution/components/ExecutionFlowSummary.vue';

createApp({
  setup() {
    const session = ref('s1');
    const active = ref(true);
    return () =>
      h('main', [
        h('h1', '执行流程组件隔离测试（非部署验收）'),
        h(
          'button',
          {
            onClick: () => {
              session.value = session.value === 's1' ? 's2' : 's1';
            },
          },
          '切换会话'
        ),
        h(
          'button',
          {
            onClick: () => {
              active.value = !active.value;
            },
          },
          '打开或关闭摘要'
        ),
        h(Summary, { projectId: 'p', sessionId: session.value, active: active.value }),
      ]);
  },
}).mount('#app');
