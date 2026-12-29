import { defineConfig } from '@playwright/test';

const port = Number(process.env.E2E_T10_PORT ?? 18110);

/**
 * T10 浏览器接缝：使用独立 Java 进程与内存 H2，从“已人工确认货源、无采购单”的初始状态出发验证上架主线：
 * T7 两批发货、T8 两仓实收、T9 验收（深圳 46 合格 + 2 残次、义乌 47 全部合格）后，
 * 深圳仓上架 46 → 店铺由断货变为在售、可卖 46、首次恢复事件 1 条；
 * 义乌仓上架 47 → 店铺可卖 93、恢复事件仍 1 条；待上架归零、残次 2、已验收成本 ¥1,283.40、预付款 ¥1,380.00。
 * 覆盖超量/残次上架被 409 拒绝且无副作用、角色与仓库上下文边界、部分上架与审计。
 * 不写入 T1–T9/T14 浏览器测试共用的演示库，保持既有测试的初始状态。
 */
export default defineConfig({
  testDir: './e2e-t10',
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
