<template>
  <main class="flex min-h-screen flex-col items-center justify-center gap-4" role="alert">
    <h2>{{ messages[contextIssue.status] || '项目信息加载失败，请重试' }}</h2>
    <small v-if="contextIssue.trace">错误编号 {{ contextIssue.trace }}</small>
    <a-button v-if="contextIssue.path" type="primary" @click="router.replace(contextIssue.path)">重试</a-button>
    <a-button @click="router.replace('/workstation/home')">返回工作台</a-button>
  </main>
</template>

<script setup lang="ts">
  import { useRouter } from 'vue-router';

  import { contextIssue } from '@/router/guard/projectContext';

  const router = useRouter();
  const messages: Record<string, string> = {
    PROJECT_ACCESS_DENIED: '暂无项目访问权限，或项目已不可用',
    PROJECT_UNAVAILABLE: '项目已不可用',
    INVALID_PROJECT_CONTEXT: '分享链接无效，请检查组织和项目',
    MODULE_DISABLED: '当前项目未启用该功能',
    PERMISSION_CONTEXT_MISMATCH: '项目信息已变化，请重试',
  };
</script>
