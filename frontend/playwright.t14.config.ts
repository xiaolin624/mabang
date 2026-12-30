import { defineConfig } from '@playwright/test';

// T14 曾默认使用 18083（与 T7 相同）。虽然依次运行不会同时占用，但为避免人工并行启动冲突，
// 这里改用未占用的 18114；仍可用 E2E_T14_PORT 覆盖。
const port = Number(process.env.E2E_T14_PORT ?? 18114);

/**
 * T14 浏览器只读记录测试：使用独立的 Java 进程与内存 H2，避免一次真实快照刷新写入
 * 影响 T1–T4 主套件依赖的 120 条基线目录。导入本身由独立的受控运维入口（X-Ops-Token）
 * 在测试准备阶段执行；浏览器只访问只读来源/导入记录页与只读目录页，不点击任何导入动作。
 */
export default defineConfig({
  testDir: './e2e-t14',
  timeout: 90_000,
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
