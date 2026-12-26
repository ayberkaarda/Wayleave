import { defineConfig, devices } from '@playwright/test';

/** The tests run against a complete stack with sample data. */
export default defineConfig({
  testDir: 'e2e',
  // All tests share the sample tenant, and only one schema can be in force.
  workers: 1,
  forbidOnly: !!process.env['CI'],
  reporter: process.env['CI'] ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: { baseURL: process.env['CONSOLE_URL'] ?? 'http://localhost:8090', trace: 'retain-on-failure' },
  projects: [
    { name: 'desktop', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    { name: 'phone', use: { ...devices['Pixel 7'], viewport: { width: 390, height: 844 } } },
  ],
});
