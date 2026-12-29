import { defineConfig } from '@playwright/test';

const port = Number(process.env.E2E_T13_PORT ?? 18088);

/**
 * T13 浏览器接缝：使用独立 Java 进程与内存 H2，从初始缺货状态出发走完整主线，
 * 验证老板总览真实数值随主线变化、摘要下钻、采购单详情与全局统一时间线使用同一组审计事件、
 * 跨角色一致、角色/对象过滤、刷新保持与 1920×1080 视觉基线。
 * 不写入其他 Playwright 套件共用的演示库，保持既有测试的初始状态。
 */
export default defineConfig({
  testDir: './e2e-t13',
  timeout: 240_000,
  expect: { timeout: 15_000 },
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
