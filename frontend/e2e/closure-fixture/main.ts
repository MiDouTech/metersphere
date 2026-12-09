import { createApp, h } from 'vue';
import { createRouter, createWebHistory, RouterView } from 'vue-router';
import ArcoVue from '@arco-design/web-vue';

import Records from '../../src/views/execution/reuse-records.vue';
import Runs from '../../src/views/execution/runs.vue';

import '@arco-design/web-vue/dist/arco.css';

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/execution/reuse-records', component: Records },
    { path: '/:pathMatch(.*)*', component: Runs },
  ],
});
createApp({ render: () => h(RouterView) })
  .use(router)
  .use(ArcoVue)
  .mount('#app');
