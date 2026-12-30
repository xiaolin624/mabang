import { defineConfig } from '@playwright/test';

const port = Number(process.env.E2E_T15_PORT ?? 18089);

/**
 * T15 一条完整浏览器主线：使用独立 Java 进程与内存 H2（application-e2e 的确定性 AI 替身），
 * 从初始断货 2 天开始，由真实界面点击/填写走通到采购单关闭与店铺可卖 93，
 * 并验证最终状态的角色可见性以及 1366×768 / 1920×1080 主要页面无横向溢出。
 * 不写入其他 Playwright 套件共用的演示库，保持既有测试的初始状态。
 */
export default defineConfig({
  testDir: './e2e-t15',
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
