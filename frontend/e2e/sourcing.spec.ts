import path from 'node:path';
import { expect, test } from '@playwright/test';

/**
 * T3 浏览器接缝：驱动后端同源托管的构建前端，覆盖同一内部 SKU 下的真实 1688 供应商比较、
 * 缺失值标识、内部模拟指标、定制证据、可配置权重的确定性推荐、采购人工确认、
 * 多货源绑定与从真实货源创建内部 SKU。所有动作通过界面点击完成，不使用 API 绕过用户操作。
 */
const OTHER_IMAGE = path.resolve(
  process.cwd(),
  '../backend/src/main/resources/static/images/1688/1102741032048.jpg',
);

const MAIN_OFFER_ID = '962583634459';
const MISSING_YEARS_OFFER_ID = '1080236710938';
const MISSING_MOQ_OFFER_ID = '985478552803';

test.describe('T3 供应商比较、选择与内部 SKU 建档', () => {
  test('供应商比较：四个真实货源、缺失值、内部模拟指标、定制证据、AI 推荐理由与绝不自动选中', async ({ page }) => {
    await page.goto('/sourcing');
    await expect(page.getByRole('heading', { level: 1, name: '供应商比较' })).toBeVisible();
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('SKU-0001');
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('关联 4 个真实 1688 货源');

    // 默认身份老板只读：不能确认/绑定，页面明确说明原因。
    await expect(page.getByText('只有采购可以确认货源、绑定货源或从真实货源创建内部 SKU').first())
      .toBeVisible();
    await expect(page.getByRole('button', { name: '确认此货源' }).first()).toBeDisabled();

    // 系统优先推荐主货源，但绝不自动选中；初始没有人工确认。
    const reco = page.getByLabel('AI 推荐排序（仅建议）');
    await expect(reco).toBeVisible();
    await expect(reco).toContainText('系统优先推荐');
    await expect(reco).toContainText(MAIN_OFFER_ID);
    await expect(reco).toContainText('绝不自动选中');
    await expect(reco).toContainText('推荐自动选中：否');
    await expect(reco).toContainText('尚未人工确认');
    await expect(page.getByLabel('当前已确认货源')).toContainText('尚未人工确认货源');
    await expect(page.getByLabel('当前已确认货源')).toContainText('绝不自动选中');

    const cards = page.getByRole('article', { name: /^供应商货源 #/ });
    await expect(cards).toHaveCount(4);

    // 主货源 962583634459：真实字段、来源链接/证据、定制证据、内部模拟指标与逐项推荐理由。
    const mainCard = page.getByRole('article', { name: `供应商货源 #1 ${MAIN_OFFER_ID}` });
    await expect(mainCard).toBeVisible();
    await expect(mainCard).toContainText('推荐排序 #1');
    await expect(mainCard).toContainText('系统推荐（仅建议）');
    await expect(mainCard).toContainText('标题明确含“定制”');
    await expect(mainCard).toContainText('13.80');
    await expect(mainCard).toContainText('50个起订');
    await expect(mainCard).toContainText('永康市璟航工贸有限公司');
    await expect(mainCard).toContainText('平台年限：10 年');
    await expect(mainCard).toContainText('真实 1688 快照');
    await expect(mainCard).toContainText('内部模拟数据');
    await expect(mainCard).toContainText('交期（内部模拟）');
    await expect(mainCard).toContainText('7 天');
    await expect(mainCard).toContainText('历史合格率（内部模拟）');
    await expect(mainCard).toContainText('98.00%');
    await expect(mainCard).toContainText('AI 建议');
    await expect(mainCard).toContainText('95.73');
    await expect(mainCard).toContainText('数据完整度 100.00%');
    await expect(mainCard).toContainText('推荐理由（逐项、可解释）');
    await expect(mainCard).toContainText('单价');
    await expect(mainCard).toContainText('交期');
    await expect(mainCard).toContainText('历史合格率');
    await expect(mainCard).toContainText('平台年限');
    await expect(mainCard).toContainText('综合推荐得分');
    await expect(mainCard).toContainText('推荐因子与公式（逐项可解释）');
    await expect(mainCard).toContainText('越低越好');
    await expect(mainCard).toContainText('不是 1688 平台字段');
    await expect(mainCard).toContainText('来源数据');
    await expect(mainCard).toContainText('1688-public-seo-2026-12-29');
    await expect(mainCard).toContainText('data/raw/1688/chanpin-B1A3CEF1B1AD.html');
    const mainExternal = mainCard.getByRole('link', { name: /1688 原始链接/ });
    await expect(mainExternal).toHaveAttribute('href', 'https://detail.1688.com/offer/962583634459.html');
    await expect(mainExternal).toHaveAttribute('target', '_blank');
    const mainImage = mainCard.locator('img[src*="/images/1688/962583634459.jpg"]').first();
    await expect(mainImage).toBeVisible();
    await expect.poll(async () => mainImage.evaluate((el) => (el as HTMLImageElement).naturalWidth))
      .toBeGreaterThan(100);
    await expect(mainCard.getByRole('button', { name: '确认此货源' })).toBeDisabled();

    // 缺失平台年限的货源：真实字段显示“未提供”，不按 0 分补值，数据完整度下降。
    const missingYears = page.getByRole('article', { name: `供应商货源 #2 ${MISSING_YEARS_OFFER_ID}` });
    await expect(missingYears).toBeVisible();
    await expect(missingYears).toContainText('12.50');
    await expect(missingYears).toContainText('2个起订');
    await expect(missingYears).toContainText('平台年限：未提供');
    await expect(missingYears).toContainText('数据完整度 80.00%');
    await expect(missingYears).toContainText('平台列表未展示');
    await expect(missingYears).toContainText('不按 0 分补值');
    await expect(missingYears).toContainText('未提供 · 不按 0 分补值 · 权重重新分配');
    await expect(missingYears).toContainText('未证实');
    await expect(missingYears).not.toContainText('标题明确含“定制”');
    await expect(missingYears).toContainText('真实 1688 快照');
    await expect(missingYears).toContainText('内部模拟数据');
    await expect(missingYears).toContainText('AI 建议');

    // 另外两个货源 1055156460227、1091495901844 的定制能力同样必须为未证实。
    for (const offerId of ['1055156460227', '1091495901844']) {
      const card = page.getByRole('article', { name: new RegExp(`^供应商货源 #\\d+ ${offerId}$`) });
      await expect(card).toBeVisible();
      await expect(card).toContainText('未证实');
      await expect(card).toContainText('标题未出现“定制”字样');
      await expect(card).not.toContainText('标题明确含“定制”');
    }

    // 缺失起订量的真实货源（以 SKU 编码进入）：显示“平台列表未展示 / 未提供”，不能视为满足。
    const missingOfferSku = await page.evaluate(async () => {
      const response = await fetch('/api/catalog/offers/985478552803', {
        headers: { 'X-Demo-Operator': 'op-owner', Accept: 'application/json' },
      });
      const body = await response.json();
      return body.offer.skuCode as string;
    });
    expect(missingOfferSku).toBeTruthy();
    await page.getByLabel('内部 SKU 编码').fill(missingOfferSku);
    await page.getByRole('button', { name: '加载比较' }).click();
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText(missingOfferSku);
    const missingMoqCard = page.getByRole('article', { name: new RegExp(`供应商货源 #\\d+ ${MISSING_MOQ_OFFER_ID}`) });
    await expect(missingMoqCard).toBeVisible();
    await expect(missingMoqCard).toContainText('未提供');
    await expect(missingMoqCard).toContainText('平台列表未展示');
    await expect(missingMoqCard).toContainText('起订量未提供，无法判断');
    await expect(missingMoqCard).toContainText('不能视为满足');
    await expect(missingMoqCard).toContainText('显式确认');

    // 1366×768 无横向溢出。
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });

  test('采购人工确认：可在任意货源间自由选择、系统不自动选中、审计可见且刷新后保持', async ({ page }) => {
    await page.goto('/sourcing');
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.locator('.identity-name').filter({ hasText: '林采购' }).first()).toBeVisible();
    const mainCard = page.getByRole('article', { name: `供应商货源 #1 ${MAIN_OFFER_ID}` });
    const otherCard = page.getByRole('article', { name: `供应商货源 #2 ${MISSING_YEARS_OFFER_ID}` });
    await expect(mainCard.getByRole('button', { name: '确认此货源' })).toBeEnabled();
    await expect(otherCard.getByRole('button', { name: '确认此货源' })).toBeEnabled();

    // 确认主货源：成功提示、当前已确认面板、按钮变为当前已确认。
    await mainCard.getByRole('button', { name: '确认此货源' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已人工确认内部 SKU SKU-0001' })).toBeVisible();
    const confirmedPanel = page.getByLabel('当前已确认货源');
    await expect(confirmedPanel).toContainText('当前已确认');
    await expect(confirmedPanel).toContainText(MAIN_OFFER_ID);
    await expect(confirmedPanel).toContainText('永康市璟航工贸有限公司');
    await expect(confirmedPanel).toContainText('林采购');
    await expect(confirmedPanel).toContainText('采购人工确认');
    await expect(confirmedPanel).toContainText('不创建采购单');
    await expect(mainCard.getByRole('button', { name: '当前已确认' })).toBeDisabled();
    const reco = page.getByLabel('AI 推荐排序（仅建议）');
    await expect(reco).toContainText(MAIN_OFFER_ID);
    await expect(reco).toContainText('推荐自动选中：否');

    // 采购可自由改选其他货源：推荐仍是 962583634459，但当前确认变为 1080236710938。
    await otherCard.getByRole('button', { name: '确认此货源' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已人工确认内部 SKU SKU-0001' })).toBeVisible();
    await expect(confirmedPanel).toContainText(MISSING_YEARS_OFFER_ID);
    await expect(confirmedPanel).toContainText('12.50');
    await expect(confirmedPanel).toContainText('林采购');
    await expect(reco).toContainText(MAIN_OFFER_ID);
    await expect(reco).toContainText('推荐自动选中：否');

    // 再改回主货源，作为主场景当前确认；历史确认审计保留。
    await expect(mainCard.getByRole('button', { name: '确认此货源' })).toBeEnabled();
    await mainCard.getByRole('button', { name: '确认此货源' }).click();
    await expect(confirmedPanel).toContainText(MAIN_OFFER_ID);
    await expect(mainCard.getByRole('button', { name: '当前已确认' })).toBeDisabled();

    // 刷新/重新进入页面后确认仍保持。
    await page.goto('/sourcing');
    await expect(page.getByLabel('当前已确认货源')).toContainText(MAIN_OFFER_ID);
    await expect(page.getByLabel('当前已确认货源')).toContainText('林采购');

    // 确认动作进入审计：操作人、对象、货源与来源可见。
    await page.goto('/audit');
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const auditRow = page.getByRole('row').filter({ hasText: '采购人工确认货源' }).first();
    await expect(auditRow).toBeVisible();
    await expect(auditRow).toContainText('SOURCE_CONFIRMED');
    await expect(auditRow).toContainText('SKU-0001');
    await expect(auditRow).toContainText('林采购');
    await expect(auditRow).toContainText('PURCHASER_DECISION');
    await expect(auditRow).toContainText(MAIN_OFFER_ID);
  });

  test('采购数量与推荐权重：起订量评估、价格权重覆盖改变推荐排序、恢复默认配置', async ({ page }) => {
    await page.goto('/sourcing');
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    const heading = page.getByRole('heading', { level: 1, name: '供应商比较' });
    const mainCard = page.getByRole('article', { name: `供应商货源 #1 ${MAIN_OFFER_ID}` });
    await expect(mainCard).toBeVisible();

    // 数量 20 不满足主货源 50 个起订；其他 2 个起订货源仍满足。
    const quantityInput = page.getByRole('spinbutton', { name: '采购数量' });
    await quantityInput.fill('20');
    await heading.click();
    await expect(mainCard).toContainText('不满足起订量');
    await expect(mainCard).toContainText('采购数量 20 < 起订量 50');
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('请求采购数量：20 个');

    // 数量 100 满足全部主场景货源起订量。
    await quantityInput.fill('100');
    await heading.click();
    await expect(mainCard).toContainText('满足起订量');
    await expect(mainCard).toContainText('采购数量 100 ≥ 起订量 50');

    // 权重可配置：只保留价格权重时，最便宜的 1080236710938 排第 1。
    await page.getByLabel('单价权重').fill('100');
    await page.getByLabel('交期权重').fill('0');
    await page.getByLabel('质量权重').fill('0');
    await page.getByLabel('平台年限权重').fill('0');
    await page.getByRole('button', { name: '应用权重' }).click();
    await expect(page.getByRole('article', { name: `供应商货源 #1 ${MISSING_YEARS_OFFER_ID}` })).toBeVisible();
    await expect(page.getByText(/当前权重来源：请求覆盖（仅本次）/).first()).toBeVisible();
    await expect(page.getByLabel('AI 推荐排序（仅建议）')).toContainText(MISSING_YEARS_OFFER_ID);
    await expect(page.getByLabel('AI 推荐排序（仅建议）')).toContainText('推荐自动选中：否');
    await expect(page.getByRole('article', { name: `供应商货源 #4 ${MAIN_OFFER_ID}` })).toBeVisible();

    // 恢复默认权重：主货源重新排第 1；默认权重与说明来自服务端。
    await page.getByRole('button', { name: /恢复默认权重/ }).click();
    await expect(page.getByRole('article', { name: `供应商货源 #1 ${MAIN_OFFER_ID}` })).toBeVisible();
    await expect(page.getByText(/当前权重来源：服务端默认配置/).first()).toBeVisible();
    await expect(page.getByText(/默认权重：单价 40 \/ 交期 25 \/ 质量 25 \/ 平台年限 10/).first()).toBeVisible();
    await expect(page.getByRole('article', { name: `供应商货源 #1 ${MAIN_OFFER_ID}` })).toContainText('95.73');

    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });

  test('多货源绑定：同一内部 SKU 绑定第二个真实货源，重复绑定有明确错误', async ({ page }) => {
    await page.goto('/sourcing?sku=SKU-0002');
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('SKU-0002');
    const cards = page.getByRole('article', { name: /^供应商货源 #/ });
    await expect(cards).toHaveCount(1);

    const bindInput = page.getByLabel('要绑定的 1688 货源 ID');
    await bindInput.fill('1055156460227');
    await page.getByRole('button', { name: /绑定到当前 SKU/ }).click();
    await expect(page.getByRole('status').filter({ hasText: '已绑定真实 1688 货源 1055156460227' })).toBeVisible();
    await expect(cards).toHaveCount(2);
    const addedCard = page.getByRole('article', { name: /^供应商货源 #\d+ 1055156460227$/ });
    await expect(addedCard).toBeVisible();
    await expect(addedCard).toContainText('13.00');
    await expect(addedCard).toContainText('2个起订');
    await expect(addedCard).toContainText('永康市正曜工贸有限公司');
    await expect(addedCard).toContainText('未证实');
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('关联 2 个真实 1688 货源');

    // 重复绑定同一货源：页面显示服务端明确错误代码与中文原因，关系数量不变。
    await bindInput.fill('1055156460227');
    await page.getByRole('button', { name: /绑定到当前 SKU/ }).click();
    const bindError = page.getByRole('alert').filter({ hasText: 'DUPLICATE_BINDING' });
    await expect(bindError).toBeVisible();
    await expect(bindError).toContainText('不能重复绑定');
    await expect(cards).toHaveCount(2);

    // 绑定动作进入审计。
    await page.goto('/audit');
    const auditRow = page.getByRole('row').filter({ hasText: '绑定真实 1688 货源' }).first();
    await expect(auditRow).toBeVisible();
    await expect(auditRow).toContainText('OFFER_BOUND_TO_SKU');
    await expect(auditRow).toContainText('SKU-0002');
    await expect(auditRow).toContainText('1055156460227');
  });

  test('未可靠匹配时从真实 1688 货源人工创建内部 SKU：保留标题、链接、图片、价格、起订量与供应商', async ({ page }) => {
    await page.goto('/ai-search');
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.locator('input[type="file"]')).toBeEnabled();
    await page.locator('input[type="file"]').setInputFiles(OTHER_IMAGE);
    await expect(page.getByText('识别完成')).toBeVisible({ timeout: 20_000 });
    await expect(page.getByText('未可靠匹配', { exact: true }).first()).toBeVisible();
    await expect(page.getByText(/未可靠匹配：不可视为确定内部 SKU/).first()).toBeVisible();

    const firstOffer = page.getByRole('article', { name: /^1688 货源候选 #1 / });
    await expect(firstOffer).toBeVisible();
    const offerLabel = await firstOffer.getAttribute('aria-label');
    const offerId = (offerLabel ?? '').split(' ').pop() ?? '';
    expect(offerId).toMatch(/^\d+$/);
    const offerTitle = (await firstOffer.locator('.ai-card-title a').innerText()).trim();
    const sourceHref = await firstOffer.getByRole('link', { name: /1688 原始链接/ }).getAttribute('href');
    expect(sourceHref).toBeTruthy();

    // 入口由采购人工点击；此时尚未创建任何内部 SKU。
    const createButton = firstOffer.getByRole('button', { name: /从此真实货源创建新的内部 SKU/ });
    await expect(createButton).toBeEnabled();
    await createButton.click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await expect(dialog.getByText('人工建档，不由 AI 自动完成')).toBeVisible();
    const modalOffer = dialog.getByLabel(new RegExp(`待建档真实货源 ${offerId}`));
    await expect(modalOffer).toContainText(offerTitle);
    await expect(modalOffer).toContainText(offerId);
    await expect(modalOffer.getByRole('link', { name: /1688 原始链接/ })).toHaveAttribute('href', sourceHref ?? '');
    await expect(modalOffer.locator('img').first()).toBeVisible();
    const priceText = (await modalOffer.locator('.create-sku-facts strong').nth(0).innerText()).trim();
    const moqText = (await modalOffer.locator('.create-sku-facts strong').nth(1).innerText()).trim();
    const supplierName = (await modalOffer.locator('.offer-supplier span:not(.anticon):not(.meta-sep)').first().innerText()).trim();
    expect(priceText.length).toBeGreaterThan(0);
    expect(moqText.length).toBeGreaterThan(0);
    expect(supplierName.length).toBeGreaterThan(0);
    // 弹窗仍保持表单状态，必须由采购点击“确认创建内部 SKU”才提交。
    await expect(modalOffer).toBeVisible();

    await dialog.getByRole('button', { name: /确认创建内部 SKU/ }).click();
    await expect(dialog.locator('.ant-alert-message').filter({ hasText: '已创建内部 SKU' }).first())
      .toBeVisible({ timeout: 15_000 });
    await dialog.getByRole('button', { name: '完成' }).click();
    await expect(page.getByText(/已人工创建内部 SKU SKU-/)).toBeVisible();
    await page.getByRole('link', { name: /查看新内部 SKU/ }).first().click();

    // 新内部 SKU 详情保留真实货源标题、来源链接、图片、价格、起订量与供应商。
    await expect(page.getByRole('heading', { level: 1 }).filter({ hasText: offerTitle })).toBeVisible();
    const offerCard = page.getByRole('article', { name: `货源 ${offerId}` });
    await expect(offerCard).toBeVisible();
    await expect(offerCard).toContainText(offerTitle);
    await expect(offerCard).toContainText('真实 1688 快照');
    await expect(offerCard).toContainText(supplierName);
    await expect(offerCard.getByRole('link', { name: /1688 原始链接/ })).toHaveAttribute('href', sourceHref ?? '');
    const detailImage = offerCard.locator(`img[src*="/images/1688/${offerId}.jpg"]`).first();
    await expect(detailImage).toBeVisible();
    if (priceText.startsWith('¥')) {
      const priceDigits = priceText.replace(/[^\d.]/g, '');
      await expect(offerCard).toContainText(priceDigits);
    } else {
      await expect(offerCard).toContainText('—');
    }
    if (moqText.includes('未提供')) {
      await expect(offerCard).toContainText('平台列表未展示');
    } else {
      await expect(offerCard).toContainText(moqText);
    }
    await expect(offerCard).toContainText('主货源');

    // 建档动作进入审计。
    await page.goto('/audit');
    const auditRow = page.getByRole('row').filter({ hasText: '从真实货源创建内部 SKU' }).first();
    await expect(auditRow).toBeVisible();
    await expect(auditRow).toContainText('INTERNAL_SKU_CREATED_FROM_OFFER');
    await expect(auditRow).toContainText(offerId);
    await expect(auditRow).toContainText('林采购');
  });

  test('目录入口：货源详情可从真实货源人工创建内部 SKU，SKU 详情可进入供应商比较', async ({ page }) => {
    await page.goto(`/catalog/offers/${MISSING_MOQ_OFFER_ID}`);
    await expect(page.getByRole('heading', { level: 1 })).toContainText('跨境温显双层不锈钢直身保温杯');
    // 默认老板只读：建档入口禁用并说明原因。
    const createButton = page.getByRole('button', { name: /从此真实货源创建新的内部 SKU/ });
    await expect(createButton).toBeDisabled();
    await expect(page.getByText('只有采购可以从此货源创建内部 SKU').first()).toBeVisible();
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(createButton).toBeEnabled();
    await createButton.click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await expect(dialog.getByText('人工建档，不由 AI 自动完成')).toBeVisible();
    await expect(dialog.getByLabel(new RegExp(`待建档真实货源 ${MISSING_MOQ_OFFER_ID}`)))
      .toContainText('未提供');
    await dialog.getByRole('button', { name: '取消' }).click();
    await expect(dialog).not.toBeVisible();

    // 目录 SKU 详情进入供应商比较。
    await page.goto('/catalog/skus/SKU-0001');
    const compareLink = page.getByRole('link', { name: /供应商比较与确认货源/ });
    await expect(compareLink).toHaveAttribute('href', '/sourcing?sku=SKU-0001');
    await compareLink.click();
    await expect(page.getByRole('heading', { level: 1, name: '供应商比较' })).toBeVisible();
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('SKU-0001');
  });
});

test.describe('T3 1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('宽屏下供应商比较页完整可用且无横向溢出', async ({ page }) => {
    await page.goto('/sourcing');
    await expect(page.getByRole('heading', { level: 1, name: '供应商比较' })).toBeVisible();
    await expect(page.getByLabel('AI 推荐排序（仅建议）')).toContainText('系统优先推荐');
    await expect(page.getByRole('article', { name: `供应商货源 #1 ${MAIN_OFFER_ID}` })).toBeVisible();
    await expect(page.getByRole('article', { name: `供应商货源 #2 ${MISSING_YEARS_OFFER_ID}` })).toBeVisible();
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });
});
