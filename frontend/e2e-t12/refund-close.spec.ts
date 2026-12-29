import { expect, test, type Page } from '@playwright/test';

/**
 * T12 浏览器接缝：驱动后端同源托管的构建前端与重新打包的 jar，使用独立内存库从初始状态出发。
 * 主场景：发货 95、两仓实收、验收 46+2 与 47、两仓上架 46/47、未发 5 与破损 2 处理为退款不补发后，
 * 财务看到预付款 ¥1,380.00、已验收成本 ¥1,283.40、供应商待退 ¥96.60 与「确认退款到账」按钮；
 * 财务确认 ¥96.60 到账 → 供应商待退全部到账且全部关闭条件满足 → 采购单自动关闭；
 * 最终已付 100 个、验收合格并上架可卖 93（深圳 46、义乌 47）、残次 2、未发已取消 5、可收余量 0、待上架 0、阶段「已关闭」；
 * 店铺仍只读、在售、可卖 93；关闭后动作禁用、其他角色只读、非财务确认按钮禁用且给出原因。
 * 另覆盖：退款到账但其他关闭条件未满足时采购单保持打开（待上架 1），最后一项上架后由仓库动作触发自动关闭；
 * 1920×1080 可用且无横向溢出。所有业务动作通过界面点击/填写完成，不使用 API 替代用户操作。
 */
const MAIN_OFFER = '962583634459';
const SKU7_OFFER = '867078101893';

async function switchTo(page: Page, roleLabel: string, name: string) {
  await page.getByRole('button', { name: `切换到${roleLabel}视角` }).click();
  await expect(page.locator('.identity-name').filter({ hasText: name }).first()).toBeVisible();
}

async function confirmSourceInSourcing(page: Page, skuCode: string, offerId: string, rank = 1) {
  await page.goto(`/sourcing?sku=${skuCode}`);
  await expect(page.getByLabel('内部 SKU 比较概览')).toContainText(skuCode);
  const card = page.getByRole('article', { name: `供应商货源 #${rank} ${offerId}` });
  await expect(card).toBeVisible();
  await card.getByRole('button', { name: '确认此货源' }).click();
  await expect(page.getByRole('status').filter({ hasText: `已人工确认内部 SKU ${skuCode}` })).toBeVisible();
}

async function createMainOrderAndTwoShipments(page: Page) {
  await page.goto('/purchase-orders/new');
  await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
  await page.getByRole('button', { name: '创建采购单' }).click();
  await expect(page).toHaveURL(/\/purchase-orders\/PO-0001$/);
  await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();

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

async function receiveAndAcceptMainOrder(page: Page) {
  await switchTo(page, '仓库', '吴仓管');
  await page.getByRole('link', { name: '仓库作业' }).click();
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
}

function listingForm(page: Page) {
  return page.getByLabel('本仓待上架批次').getByRole('group', { name: '确认上架' });
}

async function warehouseContext(page: Page, warehouseName: string) {
  const contextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });
  await contextGroup.getByRole('button', { name: `切换到${warehouseName}上下文` }).click();
  await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText(warehouseName);
}

async function listAllMainOrder(page: Page) {
  // 当前在仓库作业页（义乌仓上下文）：切回深圳仓上架 46，再切义乌仓上架 47。
  await warehouseContext(page, '深圳仓');
  const form = listingForm(page);
  await form.getByLabel('本次上架数量').fill('46');
  await form.getByRole('button', { name: '确认上架' }).click();
  const szStatus = page.getByRole('status', { name: '上架结果' });
  await expect(szStatus).toBeVisible();
  await expect(szStatus).toContainText('LST-0001');
  await expect(szStatus).toContainText('本次上架 46 个');

  await warehouseContext(page, '义乌仓');
  await form.getByLabel('本次上架数量').fill('47');
  await form.getByRole('button', { name: '确认上架' }).click();
  await expect(page.getByRole('status', { name: '上架结果' })).toContainText('LST-0002');
  await expect(page.getByRole('status', { name: '上架结果' })).toContainText('本次上架 47 个');
}

async function createSku7Order(page: Page, purchaseOrderId: string) {
  await page.goto('/purchase-orders/new');
  await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
  await page.getByLabel('第 1 行货源').selectOption(`SKU-0007::${SKU7_OFFER}`);
  const lineCard = page.getByRole('article', { name: `采购行 #1 表单 SKU-0007 ${SKU7_OFFER}` });
  await expect(lineCard).toBeVisible();
  await lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' }).fill('3');
  await lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' }).fill('3');
  await lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' }).fill('0');
  await page.getByRole('button', { name: '创建采购单' }).click();
  await expect(page).toHaveURL(new RegExp(`/purchase-orders/${purchaseOrderId}$`));
  await expect(page.getByRole('heading', { level: 1, name: `采购单 ${purchaseOrderId}` })).toBeVisible();
}

async function simulatePullAndShipTwo(page: Page, purchaseOrderId: string) {
  const platformPanel = page.getByLabel('模拟平台订单与预付款');
  await platformPanel.getByRole('button', { name: '模拟下单' }).click();
  await expect(page.getByRole('status').filter({ hasText: `已在模拟 1688 平台为采购单 ${purchaseOrderId} 模拟下单` }))
    .toBeVisible();
  await platformPanel.getByRole('button', { name: '订单拉取' }).click();
  await expect(page.getByRole('status').filter({ hasText: `已在模拟 1688 平台拉取订单 SIM-1688-${purchaseOrderId}` }))
    .toBeVisible();
  const shipmentPanel = page.getByLabel('模拟供应商分批发货');
  await expect(shipmentPanel.getByLabel('发货目的仓库')).toHaveValue('WH-SZ');
  await shipmentPanel.getByLabel('供应商声明发货量').fill('2');
  await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次' })).toBeVisible();
}

test.describe.serial('T12 退款到账与采购单关闭', () => {
  test('主场景：财务确认 ¥96.60 到账 → 自动关闭 → 最终对账/店铺/审计/终态禁用', async ({ page }) => {
    await page.goto('/purchase-orders');
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0001', MAIN_OFFER);
    await createMainOrderAndTwoShipments(page);
    await receiveAndAcceptMainOrder(page);
    await listAllMainOrder(page);

    // 采购：创建未发 5 差异，把破损 2 与未发 5 都处理为退款、不补发。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const diffPanel = page.getByLabel('未发与破损差异处理');
    const diffSummary = page.getByLabel('差异汇总');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('5 个');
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

    // 采购单详情 T12 面板：待退 96.60、未关闭、阻塞原因与关闭条件可见、各动作仍可用。
    const closingPanel = page.getByLabel('采购单关闭与最终对账');
    await expect(closingPanel).toBeVisible();
    await expect(page.getByLabel('采购单关闭状态')).toContainText('未关闭');
    const finalReconciliation = page.getByLabel('采购单最终对账');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '已付（预付款，模拟）' }))
      .toContainText('¥1380.00');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '已付（预付款，模拟）' }))
      .toContainText('100 个');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '已验收成本' }))
      .toContainText('¥1283.40');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '供应商待退' }))
      .toContainText('¥96.60');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '已退款到账' }))
      .toContainText('¥0.00');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '可收余量' }))
      .toContainText('0 个');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '待上架' }))
      .toContainText('0 个');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '上架可卖' }))
      .toContainText('93 个');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '残次品' }))
      .toContainText('2 个');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '未发已取消' }))
      .toContainText('5 个');
    const blockingReason = page.getByLabel('采购单关闭阻塞原因');
    await expect(blockingReason).toBeVisible();
    await expect(blockingReason).toContainText('供应商待退全部退款到账');
    const conditions = page.getByLabel('采购单关闭条件');
    await expect(conditions).toContainText('所有采购行可收余量为 0');
    await expect(conditions).toContainText('未发余量全部取消');
    await expect(conditions).toContainText('全部仓库实收量完成验收');
    await expect(conditions).toContainText('全部验收合格量完成上架');
    await expect(conditions).toContainText('✗ 未满足 · 供应商待退全部退款到账');
    // 未关闭前采购仍看到发货/差异动作区；财务确认之前采购单保持打开。
    await expect(page.getByLabel('模拟供应商分批发货').getByRole('button', { name: '创建模拟发货批次' }))
      .toBeDisabled();

    // 非财务角色在财务页：确认按钮禁用且给出角色原因。
    await switchTo(page, '采购', '林采购');
    await page.goto('/finance');
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const purchaserFinanceRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(purchaserFinanceRow).toContainText('¥96.60');
    await expect(purchaserFinanceRow).toContainText('¥1380.00');
    await expect(purchaserFinanceRow).toContainText('¥1283.40');
    await expect(purchaserFinanceRow).toContainText('待退款到账');
    await expect(purchaserFinanceRow).toContainText('采购单未关闭');
    await expect(page.getByRole('button', { name: '确认退款到账 PO-0001' })).toBeDisabled();
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0001')).toContainText('仅财务可确认退款到账');
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0001')).toContainText('采购');

    // 财务：待退 96.60、待退款到账，确认按钮可用；点击确认到账 → 自动关闭。
    await switchTo(page, '财务', '周财务');
    await page.getByRole('link', { name: '财务对账' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(financeRow).toContainText('¥96.60');
    await expect(financeRow).toContainText('待退 7 个');
    await expect(financeRow).toContainText('未发 5 个：5 × ¥13.80 = ¥69.00');
    await expect(financeRow).toContainText('到货破损 2 个：2 × ¥13.80 = ¥27.60');
    await expect(financeRow).toContainText('¥1380.00');
    await expect(financeRow).toContainText('¥1283.40');
    await expect(financeRow).toContainText('待退款到账');
    await expect(financeRow).toContainText('尚未确认退款到账');
    await expect(financeRow).toContainText('采购单未关闭');
    await expect(financeRow).toContainText('待退余额');
    const confirmButton = page.getByRole('button', { name: '确认退款到账 PO-0001' });
    await expect(confirmButton).toBeVisible();
    await expect(confirmButton).toBeEnabled();
    await confirmButton.click();
    const refundStatus = page.getByRole('status', { name: '退款到账结果' });
    await expect(refundStatus).toBeVisible();
    await expect(refundStatus).toContainText('已确认采购单 PO-0001 供应商待退退款到账');
    await expect(refundStatus).toContainText('¥96.60');
    await expect(refundStatus).toContainText('待退余额 ¥0.00');
    await expect(refundStatus).toContainText('采购单已自动关闭');

    // 财务行即时更新：退款已到账、待退余额 0.00、已关闭、按钮禁用并给出终态原因。
    await expect(financeRow).toContainText('退款已到账');
    await expect(financeRow).toContainText('已到账 ¥96.60');
    await expect(financeRow).toContainText('¥0.00');
    await expect(financeRow).toContainText('采购单已关闭');
    await expect(financeRow).toContainText('已关闭');
    await expect(financeRow).toContainText('REFARR-');
    await expect(financeRow).toContainText('周财务');
    await expect(financeRow).toContainText('全部关闭条件已满足');
    await expect(confirmButton).toBeDisabled();
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0001')).toContainText('采购单已关闭');

    // 采购单详情：已关闭、关闭人为触发动作的财务、关闭条件全部满足、关闭后动作禁用。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await expect(page.getByLabel('采购单关闭状态')).toContainText('已关闭');
    await expect(page.getByLabel('采购单已关闭终态提示')).toContainText('采购单已关闭（终态）');
    const closedConditions = page.getByLabel('采购单关闭条件');
    await expect(closedConditions).toContainText('✓ 已满足 · 所有采购行可收余量为 0');
    await expect(closedConditions).toContainText('✓ 已满足 · 未发余量全部取消');
    await expect(closedConditions).toContainText('✓ 已满足 · 全部仓库实收量完成验收');
    await expect(closedConditions).toContainText('✓ 已满足 · 全部验收合格量完成上架');
    await expect(closedConditions).toContainText('✓ 已满足 · 没有待处理差异');
    await expect(closedConditions).toContainText('✓ 已满足 · 供应商待退全部退款到账');
    const refundRecord = page.getByLabel('退款到账记录');
    await expect(refundRecord).toContainText('REFARR-');
    await expect(refundRecord).toContainText('¥96.60');
    await expect(refundRecord).toContainText('周财务');
    await expect(refundRecord).toContainText('财务退款到账动作');
    await expect(page.getByLabel('模拟平台订单与预付款').getByRole('button', { name: '模拟下单' }))
      .toBeDisabled();
    await expect(page.getByLabel('模拟平台订单与预付款').getByRole('button', { name: '订单拉取' }))
      .toBeDisabled();
    await expect(page.getByLabel('模拟供应商分批发货').getByRole('button', { name: '创建模拟发货批次' }))
      .toBeDisabled();
    const closedDiffPanel = page.getByLabel('未发与破损差异处理');
    await expect(closedDiffPanel.getByRole('button', { name: '创建未发差异' })).toBeDisabled();
    await expect(closedDiffPanel.getByLabel('未发差异状态提示')).toContainText('采购单已关闭');

    // 最终对账与数量链：可收余量 0、待上架 0、已结算 7、阶段已关闭、最终金额与数量精确一致。
    const finalSummary = page.getByLabel('采购单最终对账');
    await expect(finalSummary.getByRole('listitem').filter({ hasText: '供应商待退' }))
      .toContainText('¥96.60');
    await expect(finalSummary.getByRole('listitem').filter({ hasText: '已退款到账' }))
      .toContainText('¥96.60');
    await expect(finalSummary.getByRole('listitem').filter({ hasText: '待退余额' }))
      .toContainText('¥0.00');
    await expect(finalSummary.getByRole('listitem').filter({ hasText: '可收余量' }))
      .toContainText('0 个');
    await expect(finalSummary.getByRole('listitem').filter({ hasText: '待上架' }))
      .toContainText('0 个');
    await expect(finalSummary.getByRole('listitem').filter({ hasText: '上架可卖' }))
      .toContainText('93 个');
    const chain = page.getByLabel('采购单独立数量口径');
    await expect(chain.getByLabel('已结算 7', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('已取消未发 5', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('验收合格 93', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('上架可卖 93', { exact: true })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('已关闭');
    await expect(page.getByLabel('采购单摘要')).toContainText('CLOSED');

    // 仓库：已关闭采购单没有待上架/待验收/待收批次，表单禁用。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/warehouse');
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    await warehouseContext(page, '深圳仓');
    await expect(page.getByLabel('本仓待上架批次')).toContainText('当前没有待上架批次');
    await expect(listingForm(page).getByRole('button', { name: '确认上架' })).toBeDisabled();
    await warehouseContext(page, '义乌仓');
    await expect(page.getByLabel('本仓待上架批次')).toContainText('当前没有待上架批次');

    // 店铺仍只读、在售、可卖 93（深圳 46、义乌 47）。
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('在售');
    await expect(page.getByLabel('店铺库存状态')).toContainText('可卖库存 93 个');
    await expect(page.getByLabel('店铺库存状态')).toContainText('深圳仓46 个');
    await expect(page.getByLabel('店铺库存状态')).toContainText('义乌仓47 个');

    // 审计：退款到账一次、自动关闭一次，记录操作人、角色、金额、来源与触发动作。
    await switchTo(page, '老板', '王老板');
    await page.getByRole('link', { name: '审计事件' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const refundAuditRows = page.getByRole('row').filter({ hasText: 'SUPPLIER_REFUND_ARRIVAL_CONFIRMED' });
    await expect(refundAuditRows).toHaveCount(1);
    await expect(refundAuditRows).toContainText('周财务');
    await expect(refundAuditRows).toContainText('96.60');
    await expect(refundAuditRows).toContainText('PO-0001');
    const closedAuditRows = page.getByRole('row').filter({ hasText: 'PURCHASE_ORDER_CLOSED' });
    await expect(closedAuditRows).toHaveCount(1);
    await expect(closedAuditRows).toContainText('自动关闭');
    await expect(closedAuditRows).toContainText('周财务');
    await expect(closedAuditRows).toContainText('PO-0001');
    await expect(closedAuditRows).toContainText('CONFIRM_REFUND_ARRIVAL');

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });

  test('退款到账但待上架未完成时保持打开；最后一项上架由仓库动作触发自动关闭；非财务禁用原因', async ({ page }) => {
    await page.goto('/purchase-orders');
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0007', SKU7_OFFER);
    await createSku7Order(page, 'PO-0002');
    await simulatePullAndShipTwo(page, 'PO-0002');

    // 仓库：深圳仓实收 2，验收 1 合格 + 1 残次（生成待处理破损差异 DIFF-0003），暂不上架。
    await switchTo(page, '仓库', '吴仓管');
    await page.getByRole('link', { name: '仓库作业' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    await warehouseContext(page, '深圳仓');
    const receiptForm = page.getByLabel('本仓待收货批次').getByRole('group', { name: '确认仓库实收' });
    await receiptForm.getByLabel('本次实收数量').fill('2');
    await receiptForm.getByRole('button', { name: '确认实收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'RCPT-0003' })).toBeVisible();
    const acceptForm = page.getByLabel('本仓待验收批次').getByRole('group', { name: '录入仓库验收' });
    await acceptForm.getByLabel('本次验收合格数量').fill('1');
    await acceptForm.getByLabel('本次验收残次数量').fill('1');
    await acceptForm.getByRole('button', { name: '确认验收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'ACC-0003' })).toBeVisible();

    // 财务：差异仍待处理时确认按钮禁用并说明原因（待处理差异）。
    await switchTo(page, '财务', '周财务');
    await page.goto('/finance');
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0002' });
    await expect(financeRow).toContainText('待处理差异');
    await expect(page.getByRole('button', { name: '确认退款到账 PO-0002' })).toBeDisabled();
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0002')).toContainText('待处理差异');
    await expect(financeRow).toContainText('¥0.00');

    // 采购：处理破损 1 与未发 1（取消 1）→ 待退 2 个单价、可收余量 0、未发 0，但待上架 1 未完成。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0002');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0002' })).toBeVisible();
    const diffPanel = page.getByLabel('未发与破损差异处理');
    const damagedRow = diffPanel.getByRole('row').filter({ hasText: 'DIFF-0003' });
    await damagedRow.getByRole('button', { name: '处理差异 DIFF-0003 为退款、不补发' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已将到货破损差异 DIFF-0003 处理为「退款、不补发」' }))
      .toBeVisible();
    await diffPanel.getByLabel('未发差异数量').fill('1');
    await diffPanel.getByRole('button', { name: '创建未发差异' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已创建未发差异 DIFF-0004' })).toBeVisible();
    const shortRow = diffPanel.getByRole('row').filter({ hasText: 'DIFF-0004' });
    await shortRow.getByRole('button', { name: '处理差异 DIFF-0004 为退款、不补发' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已将未发差异 DIFF-0004 处理为「退款、不补发」' }))
      .toBeVisible();
    await expect(page.getByLabel('采购单关闭状态')).toContainText('未关闭');
    await expect(page.getByLabel('采购单关闭阻塞原因')).toContainText('全部验收合格量完成上架');

    // 财务：确认到账成功，但待上架 1 未完成，采购单保持打开；再次确认按钮禁用且提示幂等。
    await switchTo(page, '财务', '周财务');
    await page.goto('/finance');
    const openFinanceRow = page.getByRole('row').filter({ hasText: 'PO-0002' });
    await expect(openFinanceRow).toContainText('待退款到账');
    const confirmButton = page.getByRole('button', { name: '确认退款到账 PO-0002' });
    await expect(confirmButton).toBeEnabled();
    await confirmButton.click();
    const refundStatus = page.getByRole('status', { name: '退款到账结果' });
    await expect(refundStatus).toBeVisible();
    await expect(refundStatus).toContainText('其他关闭条件尚未全部满足，采购单保持打开');
    await expect(refundStatus).toContainText('全部验收合格量完成上架');
    await expect(openFinanceRow).toContainText('退款已到账');
    await expect(openFinanceRow).toContainText('采购单未关闭');
    await expect(openFinanceRow).toContainText('待上架 1 个');
    await expect(confirmButton).toBeDisabled();
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0002')).toContainText('幂等');

    // 仓库：上架待上架 1 个 → 最后一项关闭条件满足，由仓库动作触发自动关闭。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/warehouse');
    await warehouseContext(page, '深圳仓');
    const listForm = listingForm(page);
    await listForm.getByLabel('本次上架数量').fill('1');
    await listForm.getByRole('button', { name: '确认上架' }).click();
    const listingStatus = page.getByRole('status', { name: '上架结果' });
    await expect(listingStatus).toBeVisible();
    await expect(listingStatus).toContainText('已确认上架');
    await expect(listingStatus).toContainText('采购单 PO-0002 已自动关闭');

    // 采购单详情：已关闭，关闭触发人为仓库吴仓管；关闭条件全部满足。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0002');
    await expect(page.getByLabel('采购单关闭状态')).toContainText('已关闭');
    await expect(page.getByLabel('采购单关闭与最终对账')).toContainText('吴仓管（仓库）');
    const conditions = page.getByLabel('采购单关闭条件');
    await expect(conditions).toContainText('✓ 已满足 · 全部验收合格量完成上架');
    await expect(conditions).toContainText('✓ 已满足 · 供应商待退全部退款到账');
    const finalReconciliation = page.getByLabel('采购单最终对账');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '可收余量' }))
      .toContainText('0 个');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '待上架' }))
      .toContainText('0 个');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '上架可卖' }))
      .toContainText('1 个');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '残次品' }))
      .toContainText('1 个');
    await expect(finalReconciliation.getByRole('listitem').filter({ hasText: '未发已取消' }))
      .toContainText('1 个');
    await expect(page.getByLabel('模拟供应商分批发货').getByRole('button', { name: '创建模拟发货批次' }))
      .toBeDisabled();

    // 财务页再次刷新仍显示已关闭终态；非财务角色（仓库）看到确认按钮禁用与角色原因。
    await switchTo(page, '财务', '周财务');
    await page.goto('/finance');
    const closedFinanceRow = page.getByRole('row').filter({ hasText: 'PO-0002' });
    await expect(closedFinanceRow).toContainText('采购单已关闭');
    await expect(closedFinanceRow).toContainText('退款已到账');
    await expect(page.getByRole('button', { name: '确认退款到账 PO-0002' })).toBeDisabled();

    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/finance');
    await expect(page.getByRole('button', { name: '确认退款到账 PO-0002' })).toBeDisabled();
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0002')).toContainText('仅财务可确认退款到账');
    await expect(page.getByLabel('确认退款到账禁用原因 PO-0002')).toContainText('仓库');

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });

  test.describe('T12 1920×1080 视觉基线', () => {
    test.use({ viewport: { width: 1920, height: 1080 } });

    test('宽屏下财务退款到账、关闭状态、最终对账与关闭条件完整可用且无横向溢出', async ({ page }) => {
      await page.goto('/purchase-orders');
      await switchTo(page, '财务', '周财务');
      await page.getByRole('link', { name: '财务对账' }).click();
      await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
      const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
      await expect(financeRow).toContainText('退款已到账');
      await expect(financeRow).toContainText('采购单已关闭');
      await expect(financeRow).toContainText('全部关闭条件已满足');
      await expect(financeRow).toContainText('¥96.60');
      await expect(financeRow).toContainText('¥1380.00');
      await expect(financeRow).toContainText('¥1283.40');
      const confirmButton = page.getByRole('button', { name: '确认退款到账 PO-0001' });
      await expect(confirmButton).toBeDisabled();
      const panelBox = await page.getByLabel('预付款列表').boundingBox();
      expect(panelBox?.width ?? 0).toBeGreaterThan(1200);
      expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
        .toBeLessThanOrEqual(0);

      await page.goto('/purchase-orders/PO-0001');
      await expect(page.getByLabel('采购单关闭与最终对账')).toBeVisible();
      await expect(page.getByLabel('采购单关闭与最终对账')).toContainText('已关闭');
      await expect(page.getByLabel('采购单最终对账')).toContainText('¥96.60');
      await expect(page.getByLabel('采购单最终对账')).toContainText('93 个');
      await expect(page.getByLabel('采购单关闭条件')).toContainText('✓ 已满足 · 供应商待退全部退款到账');
      expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
        .toBeLessThanOrEqual(0);
    });
  });
});
