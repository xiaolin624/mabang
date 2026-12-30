import { defineConfig } from '@playwright/test';

const port = Number(process.env.E2E_T9_PORT ?? 18085);

/**
 * T9 浏览器接缝：使用独立的 Java 进程与内存 H2（每个 JVM 进程各自独立），
 * 从「已人工确认货源、无采购单」的初始状态出发验证验收主线：T7 两批发货、T8 两仓实收后，
 * 深圳仓验收 46 合格 + 2 残次（自动生成待处理破损差异 2）、义乌仓验收 47 全部合格；
 * 最终验收合格 93、待上架 93、残次 2、上架可卖 0、已验收成本 ¥1,283.40、预付款仍 ¥1,380.00、店铺仍断货。
 * 不写入 T1–T8/T14 浏览器测试共用的演示库，保持既有测试的初始状态。
 */
export default defineConfig({
  testDir: './e2e-t9',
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
