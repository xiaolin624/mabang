import { defineConfig } from '@playwright/test';

const port = Number(process.env.E2E_T12_PORT ?? 18087);

/**
 * T12 浏览器接缝：使用独立 Java 进程与内存 H2，从初始状态出发验证退款到账与采购单关闭：
 * 主场景：两仓实收/验收/上架、未发 5 与破损 2 处理为退款不补发后，财务看到预付款 ¥1,380.00、
 * 已验收成本 ¥1,283.40、供应商待退 ¥96.60 与确认退款到账按钮；财务确认 ¥96.60 到账后采购单自动关闭，
 * 最终已付 100、验收合格并上架可卖 93（深圳 46、义乌 47）、残次 2、未发已取消 5、可收余量 0、待上架 0、阶段「已关闭」；
 * 店铺仍在售可卖 93；关闭后写入动作禁用、其他角色只读、审计记录退款到账与自动关闭。
 * 另覆盖：退款到账但待上架未完成时采购单保持打开，最后一项上架由仓库动作触发自动关闭；1920×1080 可用且无横向溢出。
 * 不写入 T1–T11/T14 浏览器测试共用的演示库，保持既有测试的初始状态。
 */
export default defineConfig({
  testDir: './e2e-t12',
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
