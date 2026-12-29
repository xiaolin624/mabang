import { defineConfig } from '@playwright/test';

const port = Number(process.env.E2E_T15_HISTORY_PORT ?? 18091);

/**
 * T15 补足 T14 浏览器缺口：独立 Java 进程与内存 H2，先从界面创建 PO-0001 并改确认将被停用的货源，
 * 再通过受控运维入口导入刷新快照；随后由浏览器直接验证历史采购单冻结值不变、已停用货源不可用于新采购。
 */
export default defineConfig({
  testDir: './e2e-t15-history',
  timeout: 180_000,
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
