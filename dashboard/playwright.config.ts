import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: './tests/e2e',
  timeout: 30_000,
  use: {
    baseURL: process.env.DASHBOARD_URL || 'http://localhost:3000',
    headless: true,
  },
});
