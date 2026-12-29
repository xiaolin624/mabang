import path from 'node:path';
import { expect, test } from '@playwright/test';

/**
 * T2 浏览器接缝：后端使用 application-e2e 的确定性 AI 替身（固定图片向量），
 * 驱动后端同源托管的构建前端，通过真实角色切换、文件选择与可见文字走通以图找货。
 * 真实模型质量不在此断言，由单独的 HTTP 质量评测脚本运行并产出报告。
 */
const MAIN_IMAGE = path.resolve(
  process.cwd(),
  '../backend/src/main/resources/static/images/1688/962583634459.jpg',
);
const OTHER_IMAGE = path.resolve(
  process.cwd(),
  '../backend/src/main/resources/static/images/1688/1102741032048.jpg',
);

test.describe('T2 本地 AI 以图找货', () => {
  test('采购上传主杯子照片：识别状态、Top-5 候选、相似证据与人工确认边界', async ({ page }) => {
    await page.goto('/ai-search');
    await expect(page.getByRole('heading', { level: 1, name: '以图找货' })).toBeVisible();
    await expect(page.getByText('AI 建议').first()).toBeVisible();

    // 默认身份老板只读：不能上传，页面明确说明原因。
    await expect(page.locator('.identity-name').filter({ hasText: '王老板' }).first()).toBeVisible();
    await expect(page.getByText('当前身份不能上传图片检索')).toBeVisible();
    await expect(page.getByText(/仅采购角色可以上传图片检索/).first()).toBeVisible();
    await expect(page.locator('input[type="file"]')).toBeDisabled();
    await expect(page.getByText('等待上传图片')).toBeVisible();

    // 切换到采购：上传入口启用。
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.locator('.identity-name').filter({ hasText: '林采购' }).first()).toBeVisible();
    await expect(page.locator('input[type="file"]')).toBeEnabled();

    // 延迟接口响应，确保测试能观察到“上传与识别中”的进行中状态（不替换后端结果）。
    await page.route('**/api/ai/image-search', async (route) => {
      await new Promise((resolve) => setTimeout(resolve, 600));
      await route.continue();
    });

    await page.locator('input[type="file"]').setInputFiles(MAIN_IMAGE);
    await expect(page.getByText('上传与识别中…')).toBeVisible();
    await expect(page.getByText('识别完成')).toBeVisible({ timeout: 20_000 });

    // 整体可靠性明确标记为 AI 候选，要求人工确认。
    await expect(page.getByText('已可靠匹配', { exact: true }).first()).toBeVisible();
    await expect(page.getByText(/最高候选余弦相似分 .* ≥ 阈值 0\.90/)).toBeVisible();
    await expect(page.getByText(/仅为 AI 候选，仍需人工核对确认/)).toBeVisible();

    // 最多 Top-5：本次返回 5 个 SKU 与 5 个货源候选（确定性替身索引 119 条货源）。
    const skuCards = page.getByRole('article', { name: /^内部 SKU 候选 #/ });
    const offerCards = page.getByRole('article', { name: /^1688 货源候选 #/ });
    expect(await skuCards.count()).toBeGreaterThanOrEqual(1);
    expect(await skuCards.count()).toBeLessThanOrEqual(5);
    expect(await offerCards.count()).toBeGreaterThanOrEqual(1);
    expect(await offerCards.count()).toBeLessThanOrEqual(5);

    // 主内部 SKU 候选：名称、分数、可靠性、最佳命中货源、成员 pHash 证据与数据来源。
    const topSku = page.getByRole('article', { name: '内部 SKU 候选 #1 SKU-0001' });
    await expect(topSku).toBeVisible();
    await expect(topSku).toContainText('SKU-0001');
    await expect(topSku).toContainText('客户定制款 316 不锈钢卡通吸管保温杯');
    await expect(topSku).toContainText('主推 SKU');
    await expect(topSku.getByText('内部目录主数据')).toBeVisible();
    await expect(topSku.getByText('AI 建议')).toBeVisible();
    await expect(topSku.getByText('已可靠匹配', { exact: true }).first()).toBeVisible();
    await expect(topSku).toContainText('1.0000');
    await expect(topSku).toContainText('最佳命中货源');
    await expect(topSku).toContainText('962583634459');
    await expect(topSku).toContainText('pHash');
    await expect(topSku).toContainText('距离 0');
    await expect(topSku).toContainText('近重复');
    await expect(topSku.getByRole('link', { name: '962583634459' }).first())
      .toHaveAttribute('href', '/catalog/offers/962583634459');

    // 主货源候选：真实标题、来源链接、本地图片、价格、起订量、供应商、来源标识与证据。
    const topOffer = page.getByRole('article', { name: '1688 货源候选 #1 962583634459' });
    await expect(topOffer).toBeVisible();
    await expect(topOffer).toContainText('962583634459');
    await expect(topOffer).toContainText('13.80');
    await expect(topOffer).toContainText('50个起订');
    await expect(topOffer).toContainText('永康市璟航工贸有限公司');
    await expect(topOffer.getByText('真实 1688 快照')).toBeVisible();
    await expect(topOffer.getByText('AI 建议')).toBeVisible();
    await expect(topOffer.getByText('已可靠匹配', { exact: true })).toBeVisible();
    await expect(topOffer).toContainText('列表展示价 · 未在详情页复核');
    await expect(topOffer).toContainText('快照 1688-public-seo-2026-12-29');
    await expect(topOffer).toContainText('pHash');
    await expect(topOffer).toContainText('近重复');
    const external = topOffer.getByRole('link', { name: /1688 原始链接/ });
    await expect(external).toHaveAttribute('href', 'https://detail.1688.com/offer/962583634459.html');
    await expect(external).toHaveAttribute('target', '_blank');
    await topOffer.scrollIntoViewIfNeeded();
    const offerImage = topOffer.locator('img[src*="/images/1688/962583634459.jpg"]').first();
    await expect(offerImage).toBeVisible();
    await expect.poll(async () => offerImage.evaluate((el) => (el as HTMLImageElement).naturalWidth))
      .toBeGreaterThan(100);

    // 人工确认提示：没有自动确认/建档/采购单按钮，确认与建档留给 T3。
    await expect(page.getByText('仅候选，不自动采用')).toBeVisible();
    await expect(page.getByText(/确认内部 SKU、绑定货源与建档动作由 T3/).first()).toBeVisible();
    await expect(page.getByRole('button', { name: /确认建档|确认货源|创建内部 SKU|生成采购单/ })).toHaveCount(0);
    await expect(page.getByRole('link', { name: /候选不足？到商品与货源人工浏览/ })).toBeVisible();

    // 模型/索引状态：确定性替身明确标识，索引 119/120，缺失图片 1043822428588 明确跳过。
    await expect(page.getByText(/确定性.*替身/).first()).toBeVisible();
    await expect(page.getByText(/已索引 119 \/ 120 条真实货源/)).toBeVisible();
    await expect(page.getByText('1043822428588').first()).toBeVisible();
    await expect(page.getByText('IMAGE_NOT_CACHED').first()).toBeVisible();
    await expect(page.getByText(/未使用替代图，明确不参与索引/).first()).toBeVisible();
    await expect(page.getByText('阈值 / Top-K').first()).toBeVisible();
    await expect(page.getByText(/余弦相似分 ≥ 0\.90 才标记为已可靠匹配/).first()).toBeVisible();

    // 1366×768 下无横向溢出。
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });

  test('未可靠匹配：其他有效图片低于阈值时明确显示未可靠匹配，不冒充确定 SKU', async ({ page }) => {
    await page.goto('/ai-search');
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.locator('input[type="file"]')).toBeEnabled();

    await page.locator('input[type="file"]').setInputFiles(OTHER_IMAGE);
    await expect(page.getByText('识别完成')).toBeVisible({ timeout: 20_000 });

    await expect(page.getByText('未可靠匹配', { exact: true }).first()).toBeVisible();
    await expect(page.getByText('已可靠匹配', { exact: true })).toHaveCount(0);
    await expect(page.getByText(/所有候选余弦相似分均低于阈值 0\.90/)).toBeVisible();
    await expect(page.getByText(/不能视为确定 SKU/).first()).toBeVisible();

    // 原始候选仍展示供人工核对，但每一个候选都标记为未可靠匹配。
    const topSku = page.getByRole('article').filter({ hasText: '内部 SKU 候选' }).or(
      page.getByRole('article', { name: /^内部 SKU 候选 #/ }),
    ).first();
    await expect(topSku).toContainText('未可靠匹配');
    await expect(topSku.getByText('已可靠匹配', { exact: true })).toHaveCount(0);
    const firstOffer = page.getByRole('article', { name: /^1688 货源候选 #/ }).first();
    await expect(firstOffer).toContainText('未可靠匹配');
    await expect(firstOffer.getByText('已可靠匹配', { exact: true })).toHaveCount(0);
    await expect(page.getByText(/候选不足？到商品与货源人工浏览/).first()).toBeVisible();
  });

  test('角色边界：非采购身份不能上传，切换角色后清空上一次检索结果', async ({ page }) => {
    await page.goto('/ai-search');
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.locator('input[type="file"]')).toBeEnabled();

    await page.locator('input[type="file"]').setInputFiles(MAIN_IMAGE);
    await expect(page.getByText('识别完成')).toBeVisible({ timeout: 20_000 });
    await expect(page.getByRole('article', { name: '内部 SKU 候选 #1 SKU-0001' })).toBeVisible();

    const others = [
      { role: '仓库', name: '吴仓管' },
      { role: '财务', name: '周财务' },
      { role: '店铺', name: '苏店长' },
      { role: '老板', name: '王老板' },
    ];
    for (const identity of others) {
      await page.getByRole('button', { name: `切换到${identity.role}视角` }).click();
      await expect(page.locator('.identity-name').filter({ hasText: identity.name }).first()).toBeVisible();
      await expect(page.getByText('当前身份不能上传图片检索')).toBeVisible();
      await expect(page.getByText(new RegExp(`当前演示身份「${identity.name}（${identity.role}）`))
        .first()).toBeVisible();
      await expect(page.locator('input[type="file"]')).toBeDisabled();
      await expect(page.getByRole('article', { name: '内部 SKU 候选 #1 SKU-0001' })).toHaveCount(0);
      await expect(page.getByText('等待上传图片')).toBeVisible();
    }
  });

  test('错误提示：非法图片与过大图片有明确中文错误，且不返回任何候选', async ({ page }) => {
    await page.goto('/ai-search');
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.locator('input[type="file"]')).toBeEnabled();

    // 文本冒充 JPEG：服务端按文件内容识别失败。
    await page.locator('input[type="file"]').setInputFiles({
      name: 'fake.jpg',
      mimeType: 'image/jpeg',
      buffer: Buffer.from('这不是一张图片', 'utf8'),
    });
    await expect(page.getByText('识别失败')).toBeVisible({ timeout: 20_000 });
    await expect(page.getByText('检索失败，未返回任何候选')).toBeVisible();
    await expect(page.getByText(/无法识别该图片/)).toBeVisible();
    await expect(page.getByText(/错误代码：INVALID_IMAGE/)).toBeVisible();
    await expect(page.getByRole('article', { name: /^内部 SKU 候选 #/ })).toHaveCount(0);
    await expect(page.getByRole('article', { name: /^1688 货源候选 #/ })).toHaveCount(0);

    // 超过 10 MB 上限：返回 IMAGE_TOO_LARGE，不返回候选。
    await page.locator('input[type="file"]').setInputFiles({
      name: 'huge.jpg',
      mimeType: 'image/jpeg',
      buffer: Buffer.alloc(11 * 1024 * 1024, 0),
    });
    await expect(page.getByText('识别失败')).toBeVisible({ timeout: 20_000 });
    await expect(page.getByText(/错误代码：IMAGE_TOO_LARGE/)).toBeVisible();
    await expect(page.getByText(/大小上限/)).toBeVisible();
    await expect(page.getByRole('article', { name: /^内部 SKU 候选 #/ })).toHaveCount(0);
    await expect(page.getByRole('article', { name: /^1688 货源候选 #/ })).toHaveCount(0);
  });
});

test.describe('T2 1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('宽屏下以图找货页与候选证据完整可用且无横向溢出', async ({ page }) => {
    await page.goto('/ai-search');
    await expect(page.getByRole('heading', { level: 1, name: '以图找货' })).toBeVisible();
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.locator('input[type="file"]')).toBeEnabled();
    await page.locator('input[type="file"]').setInputFiles(MAIN_IMAGE);
    await expect(page.getByText('识别完成')).toBeVisible({ timeout: 20_000 });
    await expect(page.getByRole('article', { name: '内部 SKU 候选 #1 SKU-0001' })).toBeVisible();
    await expect(page.getByRole('article', { name: '1688 货源候选 #1 962583634459' })).toBeVisible();

    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });
});
