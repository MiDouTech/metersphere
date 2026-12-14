import vue from '@vitejs/plugin-vue';
import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';

const here = fileURLToPath(new URL('.', import.meta.url));
export default defineConfig({
  root: here,
  plugins: [vue()],
  resolve: {
    alias: [
      { find: '@/api/modules/execution-flow', replacement: `${here}transport.ts` },
      { find: '@/utils/permission', replacement: `${here}permission.ts` },
      { find: '@/utils/businessAssetError', replacement: `${here}error.ts` },
      { find: '@', replacement: fileURLToPath(new URL('../../../src', import.meta.url)) },
    ],
  },
  server: { host: '127.0.0.1', port: 5189, strictPort: true },
});
