import vue from '@vitejs/plugin-vue';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';

const here = path.dirname(fileURLToPath(import.meta.url));
const original = path.resolve(here, '../lifecycle-fixture');
export default defineConfig({
  root: here,
  plugins: [vue()],
  resolve: {
    alias: [
      { find: '@/api/http', replacement: path.join(original, 'http.ts') },
      { find: '@/store/modules/app', replacement: path.join(original, 'scope.ts') },
      { find: '@/utils/permission', replacement: path.join(original, 'permission.ts') },
      { find: '@', replacement: path.resolve(here, '../../src') },
    ],
  },
  server: {
    host: '127.0.0.1',
    port: 18358,
    strictPort: true,
    fs: { allow: [path.resolve(here, '../..')] },
    proxy: { '/backend': { target: 'http://127.0.0.1:18357', rewrite: (p) => p.replace(/^\/backend/, '') } },
  },
});
