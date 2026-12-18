import vue from '@vitejs/plugin-vue';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';

const here = path.dirname(fileURLToPath(import.meta.url));
export default defineConfig({
  root: here,
  plugins: [vue()],
  resolve: {
    alias: [
      { find: '@/api/http', replacement: path.join(here, 'http.ts') },
      { find: '@/store/modules/app', replacement: path.join(here, 'scope.ts') },
      { find: '@/utils/permission', replacement: path.join(here, 'permission.ts') },
      { find: '@', replacement: path.resolve(here, '../../src') },
    ],
  },
  server: {
    host: '127.0.0.1',
    port: 18348,
    strictPort: true,
    fs: { allow: [path.resolve(here, '../..')] },
    proxy: { '/backend': { target: 'http://127.0.0.1:18347', rewrite: (p) => p.replace(/^\/backend/, '') } },
  },
});
