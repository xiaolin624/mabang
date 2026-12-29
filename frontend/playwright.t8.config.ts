import { defineConfig } from '@playwright/test';

const port = Number(process.env.E2E_T8_PORT ?? 18084);

/**
 * T8 浏览器接缝：使用独立的 Java 进程与内存 H2（每个 JVM 进程各自独立），
 * 从「已人工确认货源、无采购单」的初始状态出发验证仓库实收主线：T7 两批发货后
 * 深圳仓 48 / 义乌仓 47 的上下文实收、分批实收、超收拒绝、未验收状态与店铺未恢复。
 * 不写入 T1–T7/T14 浏览器测试共用的演示库，保持既有测试的初始状态。
 */
export default defineConfig({
  testDir: './e2e-t8',
  timeout: 120_000,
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
