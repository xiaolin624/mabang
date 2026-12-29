import { defineConfig } from '@playwright/test';

const port = Number(process.env.E2E_T11_PORT ?? 18086);

/**
 * T11 浏览器接缝：使用独立 Java 进程与内存 H2（每个 JVM 进程各自独立），
 * 从「已人工确认货源、无采购单」的初始状态出发验证未发（SHORT）与到货破损（DAMAGED）差异：
 * 采购只能对未发余量创建 SHORT；两类差异都只能处理为「退款、不补发」；取消 5 后数量链/可收余量/补货真实变化；
 * 财务看到供应商待退 ¥96.60 及明细与确认到账入口但未确认，采购单仍未关闭；角色/状态/超量/重复/撤回错误可见。
 * 不写入 T1–T9/T14 浏览器测试共用的演示库，保持既有测试的初始状态。
 */
export default defineConfig({
  testDir: './e2e-t11',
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
