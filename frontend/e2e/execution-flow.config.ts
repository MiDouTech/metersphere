import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: '.',
  testMatch: 'execution-flow.spec.ts',
  workers: 1,
  retries: 0,
  use: { baseURL: 'http://127.0.0.1:5189', headless: true, channel: 'chrome', screenshot: 'only-on-failure' },
  reporter: 'list',
  webServer: {
    command: 'pnpm exec vite --config e2e/fixtures/execution-flow/vite.config.ts',
    url: 'http://127.0.0.1:5189',
    reuseExistingServer: false,
  },
});
