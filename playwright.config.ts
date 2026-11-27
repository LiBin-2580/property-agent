import { defineConfig, devices } from '@playwright/test';

const isolated = process.env.PLAYWRIGHT_ISOLATED === '1';
const isolatedPort = process.env.PLAYWRIGHT_ISOLATED_PORT || '4179';
const baseURL = process.env.PLAYWRIGHT_BASE_URL
  || (isolated ? `http://127.0.0.1:${isolatedPort}` : 'http://localhost:5173');

export default defineConfig({
  testDir: './e2e',
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 2 : 0,
  workers: process.env.CI ? 1 : undefined,
  outputDir: 'temp/e2e/results',
  reporter: [['html', { outputFolder: 'temp/e2e/report' }]],
  timeout: 60000,
  use: {
    baseURL,
    trace: 'on-first-retry',
    screenshot: 'only-on-failure',
    actionTimeout: 10000,
    navigationTimeout: 30000,
  },
  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'] },
    },
  ],
  webServer: isolated
    ? {
        command: `npm run preview -w @property-agent/web -- --host 127.0.0.1 --port ${isolatedPort} --strictPort`,
        url: baseURL,
        reuseExistingServer: false,
      }
    : {
        command: 'npm run dev:web',
        url: baseURL,
        reuseExistingServer: !process.env.CI,
      },
});
