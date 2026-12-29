import path from 'node:path';
import { expect, test, type Page } from '@playwright/test';

/**
 * T15 一条完整浏览器主线（真实前端 + 重新打包的后端 jar，使用 application-e2e 的确定性 AI 替身）：
 * 初始断货 2 天 → 切换采购 → 上传真实主杯图的派生照片 → 人工确认内部 SKU/主货源 962583634459 →
 * 创建 100 个、¥13.80、深圳 50 / 义乌 50 的采购单 → 模拟下单 → 订单拉取 → 两批发货 48/47 →
 * 切换仓库两批实收/验收（46+2、47）/上架 → 切换采购处理破损 2 与未发 5 → 切换财务确认退款到账 ¥96.60 →
 * 采购单自动关闭、店铺可卖 93；并验证最终金额/数量/角色可见性/店铺恢复以及两种演示窗口无横向溢出。
 *
 * 所有业务动作通过可访问名称与可见文字点击/填写完成，不使用 API 替代主线；业务 AI 为确定性替身，
 * 真实模型质量由 scripts/ai-quality-eval.mjs 单独验证。
 */
const DERIVED_QUERY = path.resolve(process.cwd(), '../data/ai-eval/queries/pos-crop.jpg');
const MAIN_OFFER = '962583634459';
const WRITE_ACTION_BUTTONS =
  /模拟下单|订单拉取|确认退款到账|创建采购单|创建未发差异|确认实收|确认验收|确认上架|处理差异/;

async function switchTo(page: Page, roleLabel: string, name: string) {
  await page.getByRole('button', { name: `切换到${roleLabel}视角` }).click();
  await expect(page.locator('.identity-name').filter({ hasText: name }).first()).toBeVisible();
}

async function expectNoHorizontalOverflow(page: Page, context: string) {
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
  expect(overflow, `${context} 出现横向溢出 ${overflow}px`).toBeLessThanOrEqual(0);
}

async function confirmMainSourceInSourcing(page: Page) {
  await page.goto('/sourcing?sku=SKU-0001');
  await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('SKU-0001');
  const card = page.getByRole('article', { name: `供应商货源 #1 ${MAIN_OFFER}` });
  await expect(card).toBeVisible();
  await expect(card).toContainText('13.80');
  await card.getByRole('button', { name: '确认此货源' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已人工确认内部 SKU SKU-0001' })).toBeVisible();
}

async function simulatePullAndShipTwoBatches(page: Page) {
  const platformPanel = page.getByLabel('模拟平台订单与预付款');
  await platformPanel.getByRole('button', { name: '模拟下单' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台为采购单 PO-0001 模拟下单' }))
    .toBeVisible();
  await platformPanel.getByRole('button', { name: '订单拉取' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台拉取订单 SIM-1688-PO-0001' }))
    .toBeVisible();
  const shipmentPanel = page.getByLabel('模拟供应商分批发货');
  await expect(shipmentPanel).toBeVisible();
  await expect(shipmentPanel.getByLabel('发货目的仓库')).toHaveValue('WH-SZ');
  await shipmentPanel.getByLabel('供应商声明发货量').fill('48');
  await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次 SHIP-0001' }))
    .toBeVisible();
  await shipmentPanel.getByLabel('发货目的仓库').selectOption('WH-YW');
  await shipmentPanel.getByLabel('供应商声明发货量').fill('47');
  await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次 SHIP-0002' }))
    .toBeVisible();
}

async function receiveAcceptAndListBothWarehouses(page: Page) {
  await page.goto('/warehouse');
  await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
  await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('深圳仓');
  const receiptPanel = page.getByLabel('本仓待收货批次');
  const receiptForm = receiptPanel.getByRole('group', { name: '确认仓库实收' });
  await receiptForm.getByLabel('本次实收数量').fill('48');
  await receiptForm.getByRole('button', { name: '确认实收' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'RCPT-0001' })).toBeVisible();

  const acceptPanel = page.getByLabel('本仓待验收批次');
  const acceptForm = acceptPanel.getByRole('group', { name: '录入仓库验收' });
  await expect(acceptPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toContainText('待验收');
  await acceptForm.getByLabel('本次验收合格数量').fill('46');
  await acceptForm.getByLabel('本次验收残次数量').fill('2');
  await acceptForm.getByRole('button', { name: '确认验收' }).click();
  const szStatus = page.getByRole('status').filter({ hasText: '已确认验收' });
  await expect(szStatus).toBeVisible();
  await expect(szStatus).toContainText('本次验收合格 46 个、残次 2 个');
  await expect(szStatus).toContainText('待处理到货破损差异 DIFF-0001');

  const contextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });
  await contextGroup.getByRole('button', { name: '切换到义乌仓上下文' }).click();
  await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('义乌仓');
  await receiptForm.getByLabel('本次实收数量').fill('47');
  await receiptForm.getByRole('button', { name: '确认实收' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'RCPT-0002' })).toBeVisible();
  await acceptForm.getByLabel('本次验收合格数量').fill('47');
  await acceptForm.getByLabel('本次验收残次数量').fill('0');
  await acceptForm.getByRole('button', { name: '确认验收' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'ACC-0002' })).toBeVisible();

  // 切换仓库分别上架：深圳仓 46、义乌仓 47。
  const listForm = page.getByLabel('本仓待上架批次').getByRole('group', { name: '确认上架' });
  await contextGroup.getByRole('button', { name: '切换到深圳仓上下文' }).click();
  await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('深圳仓');
  await listForm.getByLabel('本次上架数量').fill('46');
  await listForm.getByRole('button', { name: '确认上架' }).click();
  const szListStatus = page.getByRole('status', { name: '上架结果' });
  await expect(szListStatus).toContainText('LST-0001');
  await expect(szListStatus).toContainText('本次上架 46 个');
  await expect(szListStatus).toContainText('首次触发店铺库存恢复事件');

  await contextGroup.getByRole('button', { name: '切换到义乌仓上下文' }).click();
  await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('义乌仓');
  await listForm.getByLabel('本次上架数量').fill('47');
  await listForm.getByRole('button', { name: '确认上架' }).click();
  const ywListStatus = page.getByRole('status', { name: '上架结果' });
  await expect(ywListStatus).toContainText('LST-0002');
  await expect(ywListStatus).toContainText('本次上架 47 个');
  await expect(ywListStatus).toContainText('店铺已在此前恢复，本次不重复写恢复事件');
}

test.describe.serial('T15 离线演示整线验收', () => {
  test('主线（上）：初始断货 2 天 → 上传真实杯子派生照片 → 确认主货源 → 创建采购单 → 模拟下单/拉取 → 两批发货', async ({ page }) => {
    // 初始：店铺断货 2 天、可卖 0、无恢复事件；默认老板只读。
    await page.goto('/store');
    await expect(page.getByRole('heading', { level: 1, name: '店铺库存' })).toBeVisible();
    const initialStatus = page.getByLabel('店铺库存状态');
    await expect(initialStatus).toContainText('断货');
    await expect(initialStatus).toContainText('已断货 2 天');
    await expect(initialStatus).toContainText('可卖库存（全仓合计）0 个');
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('暂无恢复事件');
    await expect(page.locator('.identity-name').filter({ hasText: '王老板' }).first()).toBeVisible();
    await expectNoHorizontalOverflow(page, '初始店铺页 1366×768');

    // 切换采购，上传真实杯子派生照片（中心 70% 裁剪），AI 只给候选，必须人工确认。
    await switchTo(page, '采购', '林采购');
    await page.goto('/ai-search');
    await expect(page.getByRole('heading', { level: 1, name: '以图找货' })).toBeVisible();
    await expect(page.getByText('本地模型可用')).toBeVisible();
    await expect(page.locator('input[type="file"]')).toBeEnabled();
    await page.locator('input[type="file"]').setInputFiles(DERIVED_QUERY);
    await expect(page.getByText('识别完成')).toBeVisible({ timeout: 20_000 });
    await expect(page.getByRole('article', { name: '内部 SKU 候选 #1 SKU-0001' })).toBeVisible();
    await expect(page.getByRole('article', { name: '1688 货源候选 #1 962583634459' })).toBeVisible();
    await expect(page.getByText(/仅为 AI 候选，仍需人工核对确认/)).toBeVisible();
    await expect(page.getByText('确定性测试替身').first()).toBeVisible();
    await expectNoHorizontalOverflow(page, '以图找货页 1366×768');

    // 在供应商比较页人工确认内部 SKU-0001 的主货源 962583634459。
    await confirmMainSourceInSourcing(page);

    // 创建采购单：默认 100 个、¥13.80、深圳 50 / 义乌 50。
    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    const lineCard = page.getByRole('article', { name: '采购行 #1 表单 SKU-0001 962583634459' });
    await expect(lineCard).toBeVisible();
    await expect(lineCard.getByLabel('第 1 行货源')).toHaveValue(`SKU-0001::${MAIN_OFFER}`);
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' })).toHaveValue('100');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' })).toHaveValue('50');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' })).toHaveValue('50');
    await expect(lineCard).toContainText('¥13.80');
    await expect(lineCard.getByRole('status')).toContainText('已分配 100 / 下单量 100');
    await page.getByRole('button', { name: '创建采购单' }).click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0001$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await expect(page.getByRole('status').filter({ hasText: '已创建采购单 PO-0001' })).toBeVisible();
    const createdSummary = page.getByLabel('采购单摘要');
    await expect(createdSummary).toContainText('供应商（冻结）');
    await expect(createdSummary).toContainText('永康市璟航工贸有限公司');
    await expect(createdSummary).toContainText('待模拟下单');
    await expect(createdSummary).toContainText('¥1380.00');
    const createdChain = page.getByLabel('采购单独立数量口径');
    await expect(createdChain.getByLabel('下单量 100', { exact: true })).toBeVisible();
    await expect(createdChain.getByLabel('未发余量 100', { exact: true })).toBeVisible();
    await expect(createdChain.getByLabel('平台已付量 0', { exact: true })).toBeVisible();
    const detailLine = page.getByLabel('采购行与冻结货源');
    await expect(detailLine).toContainText('962583634459');
    await expect(detailLine).toContainText('¥13.80');

    // 模拟下单 → 订单拉取（预付款 ¥1,380.00）→ 两批模拟发货 48 / 47。
    await simulatePullAndShipTwoBatches(page);
    const shippedChain = page.getByLabel('采购单独立数量口径');
    await expect(shippedChain.getByLabel('平台已付量 100', { exact: true })).toBeVisible();
    await expect(shippedChain.getByLabel('供应商声明发货量 95', { exact: true })).toBeVisible();
    await expect(shippedChain.getByLabel('在途 95', { exact: true })).toBeVisible();
    await expect(shippedChain.getByLabel('未发余量 5', { exact: true })).toBeVisible();
    await expect(shippedChain.getByLabel('仓库实收 0', { exact: true })).toBeVisible();
    await expect(shippedChain.getByLabel('上架可卖 0', { exact: true })).toBeVisible();
    await expectNoHorizontalOverflow(page, '发货后的采购单详情 1366×768');
  });

  test('主线（下）：两批实收/验收/上架 → 采购处理破损 2 与未发 5 → 财务确认退款 ¥96.60 → 自动关闭与最终对账', async ({ page }) => {
    await page.goto('/warehouse');
    await switchTo(page, '仓库', '吴仓管');
    await receiveAcceptAndListBothWarehouses(page);

    // 采购：创建未发 5 差异，把破损 2 与未发 5 都处理为「退款、不补发」。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const diffPanel = page.getByLabel('未发与破损差异处理');
    const diffSummary = page.getByLabel('差异汇总');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('5 个');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('残次 2', { exact: true })).toBeVisible();
    await diffPanel.getByLabel('未发差异数量').fill('5');
    await diffPanel.getByRole('button', { name: '创建未发差异' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已创建未发差异 DIFF-0002' })).toBeVisible();
    const damagedRow = diffPanel.getByRole('row').filter({ hasText: 'DIFF-0001' });
    await damagedRow.getByRole('button', { name: '处理差异 DIFF-0001 为退款、不补发' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已将到货破损差异 DIFF-0001 处理为「退款、不补发」' }))
      .toBeVisible();
    const shortRow = diffPanel.getByRole('row').filter({ hasText: 'DIFF-0002' });
    await shortRow.getByRole('button', { name: '处理差异 DIFF-0002 为退款、不补发' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已将未发差异 DIFF-0002 处理为「退款、不补发」' }))
      .toBeVisible();
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '供应商待退' })).toContainText('¥96.60');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '已取消未发' })).toContainText('5 个');

    // 非财务角色：财务页确认按钮禁用并说明原因；采购单仍未关闭。
    await page.goto('/finance');
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const purchaserFinanceRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(purchaserFinanceRow).toContainText('¥1380.00');
    await expect(purchaserFinanceRow).toContainText('¥1283.40');
    await expect(purchaserFinanceRow).toContainText('¥96.60');
    await expect(purchaserFinanceRow).toContainText('待退款到账');
    await expect(purchaserFinanceRow).toContainText('采购单未关闭');
    await expect(page.getByRole('button', { name: '确认退款到账 PO-0001' })).toBeDisabled();
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0001')).toContainText('仅财务可确认退款到账');
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0001')).toContainText('采购');

    // 财务：确认 ¥96.60 退款到账 → 全部关闭条件满足 → 采购单自动关闭。
    await switchTo(page, '财务', '周财务');
    await page.goto('/finance');
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(financeRow).toContainText('¥96.60');
    await expect(financeRow).toContainText('待退 7 个');
    await expect(financeRow).toContainText('未发 5 个：5 × ¥13.80 = ¥69.00');
    await expect(financeRow).toContainText('到货破损 2 个：2 × ¥13.80 = ¥27.60');
    const confirmButton = page.getByRole('button', { name: '确认退款到账 PO-0001' });
    await expect(confirmButton).toBeEnabled();
    await confirmButton.click();
    const refundStatus = page.getByRole('status', { name: '退款到账结果' });
    await expect(refundStatus).toContainText('已确认采购单 PO-0001 供应商待退退款到账');
    await expect(refundStatus).toContainText('¥96.60');
    await expect(refundStatus).toContainText('待退余额 ¥0.00');
    await expect(refundStatus).toContainText('采购单已自动关闭');
    await expect(financeRow).toContainText('退款已到账');
    await expect(financeRow).toContainText('已到账 ¥96.60');
    await expect(financeRow).toContainText('采购单已关闭');
    await expect(financeRow).toContainText('全部关闭条件已满足');
    await expect(confirmButton).toBeDisabled();
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0001')).toContainText('采购单已关闭');
    await expectNoHorizontalOverflow(page, '退款到账后的财务对账页 1366×768');

    // 采购单详情终态：最终金额、数量、阶段与关闭条件全部精确一致。
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByLabel('采购单关闭状态')).toContainText('已关闭');
    await expect(page.getByLabel('采购单已关闭终态提示')).toContainText('采购单已关闭（终态）');
    const finalSummary = page.getByLabel('采购单最终对账');
    const summaryItem = (label: string) => finalSummary.getByRole('listitem').filter({ hasText: label });
    await expect(summaryItem('已付（预付款，模拟）')).toContainText('¥1380.00');
    await expect(summaryItem('已付（预付款，模拟）')).toContainText('100 个');
    await expect(summaryItem('已验收成本')).toContainText('¥1283.40');
    await expect(summaryItem('供应商待退')).toContainText('¥96.60');
    await expect(summaryItem('已退款到账')).toContainText('¥96.60');
    await expect(summaryItem('待退余额')).toContainText('¥0.00');
    await expect(summaryItem('可收余量')).toContainText('0 个');
    await expect(summaryItem('待上架')).toContainText('0 个');
    await expect(summaryItem('上架可卖')).toContainText('93 个');
    await expect(summaryItem('残次品')).toContainText('2 个');
    await expect(summaryItem('未发已取消')).toContainText('5 个');
    const finalChain = page.getByLabel('采购单独立数量口径');
    await expect(finalChain.getByLabel('上架可卖 93', { exact: true })).toBeVisible();
    await expect(finalChain.getByLabel('残次 2', { exact: true })).toBeVisible();
    await expect(finalChain.getByLabel('已取消未发 5', { exact: true })).toBeVisible();
    await expect(finalChain.getByLabel('已结算 7', { exact: true })).toBeVisible();
    await expect(finalChain.getByLabel('验收合格 93', { exact: true })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('已关闭');
    await expect(page.getByLabel('采购单摘要')).toContainText('CLOSED');
    const closedConditions = page.getByLabel('采购单关闭条件');
    await expect(closedConditions).toContainText('✓ 已满足 · 所有采购行可收余量为 0');
    await expect(closedConditions).toContainText('✓ 已满足 · 未发余量全部取消');
    await expect(closedConditions).toContainText('✓ 已满足 · 全部仓库实收量完成验收');
    await expect(closedConditions).toContainText('✓ 已满足 · 全部验收合格量完成上架');
    await expect(closedConditions).toContainText('✓ 已满足 · 没有待处理差异');
    await expect(closedConditions).toContainText('✓ 已满足 · 供应商待退全部退款到账');
    await expect(page.getByLabel('退款到账记录')).toContainText('REFARR-');
    await expect(page.getByLabel('退款到账记录')).toContainText('¥96.60');
    await expect(page.getByLabel('模拟平台订单与预付款').getByRole('button', { name: '模拟下单' })).toBeDisabled();
    await expect(page.getByLabel('模拟平台订单与预付款').getByRole('button', { name: '订单拉取' })).toBeDisabled();
    await expect(page.getByLabel('模拟供应商分批发货').getByRole('button', { name: '创建模拟发货批次' })).toBeDisabled();
    await expect(page.getByLabel('未发与破损差异处理').getByRole('button', { name: '创建未发差异' })).toBeDisabled();
    await expectNoHorizontalOverflow(page, '终态采购单详情 1366×768');

    // 老板总览：已关闭 1 张、待退款/待处理差异归零、店铺在售可卖 93。
    await switchTo(page, '老板', '王老板');
    await page.goto('/overview');
    await expect(page.getByRole('heading', { level: 1, name: '老板总览' })).toBeVisible();
    const stagePanel = page.getByLabel('采购单阶段摘要', { exact: true });
    await expect(stagePanel).toContainText('已关闭 1 张');
    await expect(stagePanel.getByRole('link', { name: /^阶段 已关闭 / })).toContainText('1 张');
    await expect(page.getByLabel('店铺缺货摘要', { exact: true })).toContainText('在售');
    await expect(page.getByLabel('店铺缺货摘要', { exact: true })).toContainText('可卖库存 93 个');
    await expect(page.getByLabel('待处理差异摘要', { exact: true })).toContainText('0 条');
    await expect(page.getByLabel('待退款摘要', { exact: true })).toContainText('待退余额 ¥0.00');
    await expect(page.getByLabel('待退款摘要', { exact: true })).toContainText('已到账 ¥96.60');
    await expectNoHorizontalOverflow(page, '关闭后的老板总览 1366×768');

    // 店铺恢复：在售、可卖 93（深圳 46 / 义乌 47）、仅 1 条首次恢复事件（可卖 46）。
    await switchTo(page, '店铺', '苏店长');
    await page.goto('/store');
    const storeStatus = page.getByLabel('店铺库存状态');
    await expect(storeStatus).toContainText('在售');
    await expect(storeStatus).toContainText('可卖库存 93 个');
    await expect(storeStatus).toContainText('深圳仓46 个');
    await expect(storeStatus).toContainText('义乌仓47 个');
    const recovery = page.getByLabel('店铺库存恢复事件');
    await expect(recovery.getByRole('article')).toHaveCount(1);
    await expect(recovery).toContainText('库存恢复');
    await expect(recovery).toContainText('可卖库存 46 个');
    await expect(page.getByRole('button', { name: WRITE_ACTION_BUTTONS, disabled: false })).toHaveCount(0);
    await expectNoHorizontalOverflow(page, '恢复后的店铺页 1366×768');
  });

  test('关闭后的五角色可见性与角色边界', async ({ page }) => {
    const identities = [
      { role: '老板', name: '王老板' },
      { role: '店铺', name: '苏店长' },
      { role: '采购', name: '林采购' },
      { role: '仓库', name: '吴仓管' },
      { role: '财务', name: '周财务' },
    ];
    for (const identity of identities) {
      await page.goto('/overview');
      await switchTo(page, identity.role, identity.name);
      await page.goto('/purchase-orders/PO-0001');
      await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
      await expect(page.getByLabel('采购单关闭状态')).toContainText('已关闭');
      const finalSummary = page.getByLabel('采购单最终对账');
      const summaryItem = (label: string) => finalSummary.getByRole('listitem').filter({ hasText: label });
      await expect(summaryItem('已付（预付款，模拟）')).toContainText('¥1380.00');
      await expect(summaryItem('已验收成本')).toContainText('¥1283.40');
      await expect(summaryItem('已退款到账')).toContainText('¥96.60');
      await expect(summaryItem('上架可卖')).toContainText('93 个');
      await expect(summaryItem('残次品')).toContainText('2 个');
      await expect(summaryItem('未发已取消')).toContainText('5 个');
      await expect(page.getByLabel('采购单独立数量口径').getByLabel('已取消未发 5', { exact: true })).toBeVisible();
      await expect(page.getByLabel('采购单独立数量口径').getByLabel('上架可卖 93', { exact: true })).toBeVisible();
      await expect(page.getByRole('button', { name: WRITE_ACTION_BUTTONS, disabled: false })).toHaveCount(0);

      if (identity.role === '财务') {
        await page.goto('/finance');
        const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
        await expect(financeRow).toContainText('采购单已关闭');
        await expect(financeRow).toContainText('退款已到账');
        await expect(financeRow).toContainText('¥96.60');
        await expect(financeRow).toContainText('¥1380.00');
        await expect(financeRow).toContainText('¥1283.40');
        await expect(page.getByRole('button', { name: '确认退款到账 PO-0001' })).toBeDisabled();
        await expect(page.getByLabel('确认退款到账禁用原因 PO-0001')).toContainText('采购单已关闭');
      }
      if (identity.role === '仓库') {
        await page.goto('/warehouse');
        await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
        await expect(page.getByLabel('本仓待上架批次')).toContainText('当前没有待上架批次');
        await expect(page.getByLabel('本仓待上架批次').getByRole('button', { name: '确认上架' })).toBeDisabled();
      }
      if (identity.role === '老板') {
        await page.goto('/overview');
        await expect(page.getByLabel('采购单阶段摘要', { exact: true })).toContainText('已关闭 1 张');
        await expect(page.getByLabel('店铺缺货摘要', { exact: true })).toContainText('可卖库存 93 个');
      }
      if (identity.role === '店铺') {
        await page.goto('/store');
        await expect(page.getByLabel('店铺库存状态')).toContainText('在售');
        await expect(page.getByLabel('店铺库存状态')).toContainText('可卖库存 93 个');
        await expect(page.getByLabel('店铺库存恢复事件').getByRole('article')).toHaveCount(1);
      }
    }
  });

  const MAIN_PAGES: { path: string; heading: string }[] = [
    { path: '/overview', heading: '老板总览' },
    { path: '/timeline', heading: '统一时间线' },
    { path: '/catalog', heading: '真实货源目录' },
    { path: '/catalog/skus/SKU-0001', heading: '客户定制款 316 不锈钢卡通吸管保温杯' },
    { path: '/catalog/offers/962583634459', heading: '316不锈钢浮球吸管保温杯' },
    { path: '/sources', heading: '来源与导入记录' },
    { path: '/sourcing', heading: '供应商比较' },
    { path: '/ai-search', heading: '以图找货' },
    { path: '/store', heading: '店铺库存' },
    { path: '/replenishment', heading: '补货建议' },
    { path: '/purchase-orders', heading: '采购单' },
    { path: '/purchase-orders/new', heading: '创建采购单' },
    { path: '/purchase-orders/PO-0001', heading: '采购单 PO-0001' },
    { path: '/finance', heading: '财务对账' },
    { path: '/warehouse', heading: '仓库作业' },
    { path: '/audit', heading: '审计事件' },
  ];

  async function expectAllMainPagesUsableAtCurrentViewport(page: Page, label: string) {
    await page.goto('/overview');
    await switchTo(page, '老板', '王老板');
    for (const route of MAIN_PAGES) {
      await page.goto(route.path);
      await expect(page.locator('h1').first()).toContainText(route.heading);
      await page.waitForLoadState('networkidle');
      await expectNoHorizontalOverflow(page, `${label} ${route.path}`);
    }
  }

  test.describe('T15 1366×768 主要页面', () => {
    test.use({ viewport: { width: 1366, height: 768 } });
    test('最终状态下 16 个主要页面均可用且无横向溢出', async ({ page }) => {
      await expectAllMainPagesUsableAtCurrentViewport(page, '1366×768');
    });
  });

  test.describe('T15 1920×1080 主要页面', () => {
    test.use({ viewport: { width: 1920, height: 1080 } });
    test('宽屏下 16 个主要页面均可用且无横向溢出', async ({ page }) => {
      await expectAllMainPagesUsableAtCurrentViewport(page, '1920×1080');
      await page.goto('/overview');
      await expect(page.getByLabel('采购单阶段摘要', { exact: true })).toBeVisible();
      const stageBox = await page.getByLabel('采购单阶段摘要', { exact: true }).boundingBox();
      expect(stageBox?.width ?? 0).toBeGreaterThan(1200);
    });
  });
});
