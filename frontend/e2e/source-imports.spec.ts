import { expect, test } from '@playwright/test';

/**
 * T14 浏览器只读记录测试（T1–T4 主套件共享的初始演示库）：
 * 只读来源/导入记录页展示基线快照版本、导入时间、货源总数与变更摘要；不提供任何导入/上传动作。
 */
test.describe('T14 来源与导入记录（只读）', () => {
  test('只读页展示基线快照、导入时间、货源总数与变更摘要，且不暴露导入动作', async ({ page }) => {
    await page.goto('/sources');

    await expect(page.getByRole('heading', { level: 1, name: '来源与导入记录' })).toBeVisible();
    await expect(page.getByRole('link', { name: '来源与导入' })).toBeVisible();
    await expect(page.getByText('只读页面 · 导入是独立的演示/运维能力')).toBeVisible();
    await expect(page.getByText(/不新增第六个业务角色/).first()).toBeVisible();

    // 基线种子导入记录：快照版本、导入时间、快照内/目录货源总数与变更摘要。
    const baselineRow = page.getByRole('row').filter({ hasText: '1688-public-seo-2026-12-29' });
    await expect(baselineRow).toBeVisible();
    await expect(baselineRow).toContainText('当前快照');
    await expect(baselineRow).toContainText('20');
    await expect(baselineRow).toContainText('快照内 120 条');
    await expect(baselineRow).toContainText('导入后目录共 120 条');
    await expect(baselineRow).toContainText('新增 120');
    await expect(baselineRow).toContainText('更新 0');
    await expect(baselineRow).toContainText('停用 0');
    await expect(baselineRow).toContainText('未变 0');
    await expect(baselineRow).toContainText('演示种子导入');
    await expect(baselineRow).toContainText('data/snapshots/1688-offers.json');
    await expect(baselineRow.getByText(/2026-12-29/).first()).toBeVisible();

    // 只读：页面没有导入/上传/修改动作，也没有文件选择控件。
    await expect(page.getByRole('button', { name: /导入|上传|刷新快照/ })).toHaveCount(0);
    await expect(page.locator('input[type=file]')).toHaveCount(0);

    // 当前快照与来源证据仍然展示基线原始采集页与 SHA-256。
    await page.getByRole('heading', { name: '当前快照与来源证据' }).scrollIntoViewIfNeeded();
    await expect(page.getByText('data/raw/1688/chanpin-B1A3CEF1B1AD.html').first()).toBeVisible();
    await expect(page.getByText('ac55415c694e7bc7dc245649ff110ed3e26a2325b7fa53bf4beab6f23f0aa8d9').first())
      .toBeVisible();

    // 切换店铺只读视角：仍可查看同一份只读记录，仍无导入动作。
    await page.getByRole('button', { name: '切换到店铺视角' }).click();
    await expect(page.getByText('苏店长')).toBeVisible();
    await expect(page.getByRole('heading', { level: 1, name: '来源与导入记录' })).toBeVisible();
    await expect(page.getByRole('row').filter({ hasText: '1688-public-seo-2026-12-29' })).toBeVisible();
    await expect(page.getByRole('button', { name: /导入|上传|刷新快照/ })).toHaveCount(0);

    // 1366×768 与 1920×1080 均不出现横向溢出。
    for (const viewport of [{ width: 1366, height: 768 }, { width: 1920, height: 1080 }]) {
      await page.setViewportSize(viewport);
      const overflow = await page.evaluate(
        () => document.documentElement.scrollWidth - window.innerWidth,
      );
      expect(overflow, `viewport ${viewport.width}x${viewport.height}`).toBeLessThanOrEqual(0);
    }
  });
});
