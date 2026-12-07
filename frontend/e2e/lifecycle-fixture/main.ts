import { createApp } from 'vue';
import { createRouter, createWebHistory } from 'vue-router';
import ArcoVue from '@arco-design/web-vue';

import Runs from '../../src/views/execution/runs.vue';

import '@arco-design/web-vue/dist/arco.css';

const router = createRouter({ history: createWebHistory(), routes: [{ path: '/:pathMatch(.*)*', component: Runs }] });
createApp(Runs).use(router).use(ArcoVue).mount('#app');
