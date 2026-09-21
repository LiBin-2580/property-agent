import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './e2e', testMatch: 'p012-mobile-fallback.spec.ts',
  workers: 1, retries: 0, timeout: 60000, reporter: 'list',
  outputDir: 'test-results/p012-fallback',
  use: { baseURL: process.env.P012_WEB_BASE_URL || 'http://localhost',
    actionTimeout: 10000, navigationTimeout: 20000, screenshot: 'only-on-failure', trace: 'off' },
  projects: ['chrome', 'msedge'].flatMap(channel => [375, 390].map(width => ({
    name: `${channel}-${width}`, use: { channel, viewport: { width, height: 844 } },
  }))),
})
