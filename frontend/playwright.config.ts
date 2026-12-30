import { defineConfig } from '@playwright/test';

const port = Number(process.env.E2E_PORT ?? 18080);

/**
 * T1 浏览器接缝：驱动由后端同源托管的前端构建产物，后端使用真实 Spring 上下文、
 * 同一套迁移和内存 H2（application-e2e）。不 mock 接口、不绕过界面点击。
 */
export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  expect: { timeout: 10_000 },
  fullyParallel: false,
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL: `http://127.0.0.1:${port}`,
    viewport: { width: 1366, height: 768 },
    channel: process.env.PLAYWRIGHT_CHANNEL || 'chrome',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    locale: 'zh-CN',
  },
  webServer: {
    command: 'java -jar ../backend/target/mabang-backend.jar --spring.profiles.active=e2e',
    url: `http://127.0.0.1:${port}/api/health`,
    env: { ...(process.env as Record<string, string>), SERVER_PORT: String(port) },
    reuseExistingServer: false,
    timeout: 120_000,
  },
});
