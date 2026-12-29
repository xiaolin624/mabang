import { expect, test, type Page } from '@playwright/test';

/**
 * T8 浏览器接缝：驱动后端同源托管的构建前端与重新打包的 jar，使用独立内存库从初始状态出发。
 * 覆盖：T7 两批发货后，仓库在深圳仓 / 义乌仓上下文分别实收 48 与 47；仓库上下文过滤只显示该仓待收批次；
 * 分批实收 20 + 28；超批次剩余量被 409 拒绝且无副作用；收货后数量链显示实收 95 / 在途 0 / 未验收 95，
 * 验收合格 0 / 可卖 0 / 残次 0 / 已验收成本 0，预付款仍 ¥1380.00，店铺仍断货；
 * 角色边界（只有仓库可确认）、审计记录仓库/批次/数量/操作人与时间；1920×1080 可用。
 * 所有业务动作通过界面点击/填写完成，不使用 API 替代用户操作。
 */
const MAIN_OFFER = '962583634459';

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
  await expect(page.getByLabel('财务视图 预付款')).toContainText('PREPAY-PO-0001');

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
  await expect(page.getByLabel('采购单独立数量口径').getByLabel('供应商声明发货量 95', { exact: true }))
    .toBeVisible();
  await expect(page.getByLabel('采购单独立数量口径').getByLabel('在途 95', { exact: true })).toBeVisible();
  const boundary = page.getByLabel('发货与收货状态边界');
  await expect(boundary).toContainText('允许后续发货与收货');
  await expect(boundary).toContainText('待收批次');
}

test.describe('T8 仓库实收与收货边界', () => {
  test('主场景：上下文切换只显示本仓待收批次 → 深圳仓分批实收 20+28 / 义乌仓实收 47 → 超收拒绝 → 实收 95 / 在途 0 / 未验收 95 → 店铺仍断货、财务成本 0、审计', async ({ page }) => {
    await page.goto('/purchase-orders');
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0001', MAIN_OFFER);
    await createMainOrderAndTwoShipments(page);

    // 切到仓库：进入仓库作业页，默认深圳仓上下文；只有仓库角色可以确认实收。
    await switchTo(page, '仓库', '吴仓管');
    await page.getByRole('link', { name: '仓库作业' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toContainText('仓库作业');
    const contextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });
    await expect(contextGroup.getByRole('button', { name: '切换到深圳仓上下文' }))
      .toHaveAttribute('aria-pressed', 'true');
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('深圳仓');
    await expect(page.getByLabel('仓库实收角色提示')).toHaveCount(0);

    const summary = page.getByLabel('本仓实收汇总');
    const summaryItem = (label: string) => summary.getByRole('listitem').filter({ hasText: label });
    await expect(summaryItem('待收批次')).toContainText('1 个');
    await expect(summaryItem('待收数量')).toContainText('48 个');
    await expect(summaryItem('已实收未验收')).toContainText('0 个');
    await expect(summaryItem('验收合格')).toContainText('0 个');
    await expect(summaryItem('上架可卖库存')).toContainText('0 个');
    await expect(summaryItem('残次品')).toContainText('0 个');
    await expect(summaryItem('已验收成本')).toContainText('¥0.00');

    // 当前仓库上下文只返回发往该仓的待收批次：深圳仓只见 SHIP-0001，不见义乌仓 SHIP-0002。
    const pendingPanel = page.getByLabel('本仓待收货批次');
    await expect(pendingPanel).toContainText('深圳仓');
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toHaveCount(1);
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0002' })).toHaveCount(0);
    const szPendingRow = pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0001' });
    await expect(szPendingRow).toContainText('采购行 #1');
    await expect(szPendingRow).toContainText('SKU-0001');
    await expect(szPendingRow).toContainText('模拟物流（演示）');
    await expect(szPendingRow).toContainText('SIM-TRACK-SHIP-0001');
    await expect(szPendingRow).toContainText('48 个');
    await expect(szPendingRow).toContainText('待实收');

    const form = pendingPanel.getByRole('group', { name: '确认仓库实收' });
    await expect(form.getByLabel('待收批次')).toHaveValue('SHIP-0001');
    await expect(form.getByLabel('待收批次')).toContainText('批次剩余 48 个');
    await expect(form.getByLabel('待收批次')).toContainText('采购行可收余量 100 个');
    await expect(form.getByLabel('本次实收上限提示')).toContainText('最多可收 48 个');

    // 分批实收：先实收 20，剩余 28 继续留在在途，状态为部分实收（未验收）。
    await form.getByLabel('本次实收数量').fill('20');
    await form.getByRole('button', { name: '确认实收' }).click();
    const firstStatus = page.getByRole('status').filter({ hasText: '已确认仓库实收' });
    await expect(firstStatus).toBeVisible();
    await expect(firstStatus).toContainText('RCPT-0001');
    await expect(firstStatus).toContainText('SHIP-0001');
    await expect(firstStatus).toContainText('深圳仓');
    await expect(firstStatus).toContainText('20 个');
    await expect(firstStatus).toContainText('未验收');
    await expect(firstStatus).toContainText('未增加可卖库存、已验收成本、预付款或退款');
    await expect(summaryItem('待收数量')).toContainText('28 个');
    await expect(summaryItem('已实收未验收')).toContainText('20 个');
    await expect(summaryItem('待收批次')).toContainText('1 个');
    const partialRow = pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0001' });
    await expect(partialRow).toContainText('20 个 / 28 个');
    await expect(partialRow).toContainText('已实收未验收 20 个');
    await expect(partialRow).toContainText('部分实收（未验收）');
    await expect(partialRow).toContainText('采购行 #1');
    const receivedPanel = page.getByLabel('本仓实收未验收');
    await expect(receivedPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toContainText('20 个');
    await expect(receivedPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toContainText('未验收 20 个');
    const recordsPanel = page.getByLabel('本仓实收记录');
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0001' })).toContainText('20 个');
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0001' })).toContainText('吴仓管');
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0001' })).toContainText('深圳仓');

    // 超批次剩余量：请求 29 > 批次剩余 28，被服务端 409 拒绝且无副作用。
    await form.getByLabel('本次实收数量').fill('29');
    await form.getByRole('button', { name: '确认实收' }).click();
    const overBatchError = pendingPanel.getByRole('alert');
    await expect(overBatchError).toBeVisible();
    await expect(overBatchError).toContainText('BATCH_RECEIPT_EXCEEDED');
    await expect(overBatchError).toContainText('409');
    await expect(overBatchError).toContainText('深圳仓');
    await expect(overBatchError).toContainText('批次剩余 28');
    await expect(overBatchError).toContainText('请求 29');
    await expect(overBatchError).toContainText('未写入实收记录');
    await expect(overBatchError).toContainText('未增加库存、已验收成本、预付款或退款');
    await expect(summaryItem('已实收未验收')).toContainText('20 个');
    await expect(summaryItem('待收数量')).toContainText('28 个');
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toContainText('20 个 / 28 个');

    // 在批次剩余量内继续实收 28：深圳仓 48 全部实收，待收为 0，已实收未验收 48。
    await form.getByLabel('本次实收数量').fill('28');
    await form.getByRole('button', { name: '确认实收' }).click();
    const secondStatus = page.getByRole('status').filter({ hasText: 'RCPT-0002' });
    await expect(secondStatus).toBeVisible();
    await expect(secondStatus).toContainText('已确认仓库实收');
    await expect(secondStatus).toContainText('深圳仓');
    await expect(summaryItem('待收批次')).toContainText('0 个');
    await expect(summaryItem('待收数量')).toContainText('0 个');
    await expect(summaryItem('已实收未验收')).toContainText('48 个');
    await expect(summaryItem('验收合格')).toContainText('0 个');
    await expect(summaryItem('上架可卖库存')).toContainText('0 个');
    await expect(summaryItem('残次品')).toContainText('0 个');
    await expect(summaryItem('已验收成本')).toContainText('¥0.00');
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toHaveCount(0);
    await expect(pendingPanel.getByLabel('仓库实收状态提示')).toBeVisible();
    await expect(pendingPanel.getByLabel('仓库实收状态提示')).toContainText('当前没有待收货批次');
    const szReceivedRow = receivedPanel.getByRole('row').filter({ hasText: 'SHIP-0001' });
    await expect(szReceivedRow).toContainText('48 个');
    await expect(szReceivedRow).toContainText('未验收 48 个');
    await expect(szReceivedRow).toContainText('已全部实收（未验收）');
    await expect(szReceivedRow).toContainText('0 个 / 0 个 / 0 个');
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0001' })).toContainText('20 个');
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0002' })).toContainText('28 个');
    await expect(recordsPanel).toContainText('不写库存、成本、预付款或退款');

    // 切换仓库上下文到义乌仓：只显示义乌仓的 SHIP-0002，不再出现深圳仓已实收批次。
    await contextGroup.getByRole('button', { name: '切换到义乌仓上下文' }).click();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('义乌仓');
    await expect(contextGroup.getByRole('button', { name: '切换到义乌仓上下文' }))
      .toHaveAttribute('aria-pressed', 'true');
    await expect(summaryItem('待收批次')).toContainText('1 个');
    await expect(summaryItem('待收数量')).toContainText('47 个');
    await expect(summaryItem('已实收未验收')).toContainText('0 个');
    await expect(pendingPanel).toContainText('义乌仓');
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0002' })).toHaveCount(1);
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toHaveCount(0);
    await expect(receivedPanel).toContainText('义乌仓尚未发生仓库实收');
    await expect(receivedPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toHaveCount(0);

    // 义乌仓实收 47：两仓合计实收 95、在途 0、未验收 95。
    const yiwuPendingRow = pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0002' });
    await expect(yiwuPendingRow).toContainText('模拟物流（演示）');
    await expect(yiwuPendingRow).toContainText('SIM-TRACK-SHIP-0002');
    await expect(yiwuPendingRow).toContainText('47 个');
    await form.getByLabel('本次实收数量').fill('47');
    await form.getByRole('button', { name: '确认实收' }).click();
    const thirdStatus = page.getByRole('status').filter({ hasText: 'RCPT-0003' });
    await expect(thirdStatus).toBeVisible();
    await expect(thirdStatus).toContainText('义乌仓');
    await expect(summaryItem('待收批次')).toContainText('0 个');
    await expect(summaryItem('待收数量')).toContainText('0 个');
    await expect(summaryItem('已实收未验收')).toContainText('47 个');
    await expect(summaryItem('已验收成本')).toContainText('¥0.00');
    const ywReceivedRow = receivedPanel.getByRole('row').filter({ hasText: 'SHIP-0002' });
    await expect(ywReceivedRow).toContainText('47 个');
    await expect(ywReceivedRow).toContainText('未验收 47 个');
    await expect(ywReceivedRow).toContainText('已全部实收（未验收）');
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0003' })).toContainText('义乌仓');
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0003' })).toContainText('47 个');

    // 采购单数量链：实收 95 / 在途 0 / 未验收 95；验收合格 0、可卖 0、残次 0；预付款仍 ¥1380.00。
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const chain = page.getByLabel('采购单独立数量口径');
    for (const [label, value] of [
      ['下单量', '100'],
      ['平台已付量', '100'],
      ['供应商声明发货量', '95'],
      ['在途', '0'],
      ['未发余量', '5'],
      ['仓库实收', '95'],
      ['未验收', '95'],
      ['验收合格', '0'],
      ['上架可卖', '0'],
      ['残次', '0'],
      ['已取消未发', '0'],
      ['已结算', '0'],
    ]) {
      await expect(chain.getByLabel(`${label} ${value}`, { exact: true })).toBeVisible();
    }
    await expect(page.getByLabel('采购单摘要')).toContainText('履约中');
    await expect(page.getByLabel('采购单摘要')).toContainText('PERFORMANCE_IN_PROGRESS');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('PREPAY-PO-0001');
    const settledBoundary = page.getByLabel('发货与收货状态边界');
    await expect(settledBoundary).toContainText('允许后续发货，暂不可收货');
    await expect(settledBoundary).toContainText('没有尚未收完的发货批次');
    const shipmentPanel = page.getByLabel('模拟供应商分批发货');
    await expect(shipmentPanel.getByLabel('模拟发货汇总')).toContainText('95 个');
    await expect(shipmentPanel.getByLabel('模拟发货汇总')).toContainText('未验收');
    const shippedSzRow = shipmentPanel.getByRole('row').filter({ hasText: 'SHIP-0001' });
    await expect(shippedSzRow).toContainText('48 个');
    await expect(shippedSzRow).toContainText('未验收 48 个');
    await expect(shippedSzRow).toContainText('已全部实收（未验收）');
    const shippedYwRow = shipmentPanel.getByRole('row').filter({ hasText: 'SHIP-0002' });
    await expect(shippedYwRow).toContainText('47 个');
    await expect(shippedYwRow).toContainText('未验收 47 个');

    // 收货不使店铺恢复：仍断货、可卖库存 0、无恢复事件。
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('断货');
    await expect(page.getByLabel('店铺库存状态')).toContainText('0');
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('暂无恢复事件');

    // 财务只读：预付款仍 ¥1380.00，已验收成本仍 ¥0.00，实收未验收 95。
    await switchTo(page, '财务', '周财务');
    await page.getByRole('link', { name: '财务对账' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(financeRow).toHaveCount(1);
    await expect(financeRow).toContainText('¥1380.00');
    await expect(financeRow).toContainText('¥0.00');
    await expect(financeRow).toContainText('PREPAY-PO-0001');
    await expect(financeRow).toContainText('已实收未验收 95 个');
    await expect(financeRow).toContainText('履约中');
    await expect(page.getByLabel('财务视图只读提示')).toContainText('财务');

    // 审计：三笔实收分别记录深圳仓 SHIP-0001 的 20、28 与义乌仓 SHIP-0002 的 47，含操作人、时间与来源。
    await switchTo(page, '老板', '王老板');
    await page.getByRole('link', { name: '审计事件' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const receiptAuditRows = page.getByRole('row').filter({ hasText: 'WAREHOUSE_RECEIPT_CONFIRMED' });
    await expect(receiptAuditRows).toHaveCount(3);
    const szAuditRows = receiptAuditRows.filter({ hasText: 'SHIP-0001' });
    await expect(szAuditRows).toHaveCount(2);
    for (const row of await szAuditRows.all()) {
      await expect(row).toContainText('PO-0001');
      await expect(row).toContainText('深圳仓');
      await expect(row).toContainText('吴仓管');
      await expect(row).toContainText('仓库');
      await expect(row).toContainText('WAREHOUSE_ACTION');
    }
    await expect(receiptAuditRows.filter({ hasText: 'RCPT-0001' })).toContainText('20');
    await expect(receiptAuditRows.filter({ hasText: 'RCPT-0002' })).toContainText('28');
    const ywAuditRows = receiptAuditRows.filter({ hasText: 'SHIP-0002' });
    await expect(ywAuditRows).toHaveCount(1);
    await expect(ywAuditRows).toContainText('义乌仓');
    await expect(ywAuditRows).toContainText('47');
    await expect(ywAuditRows).toContainText('RCPT-0003');
    await expect(ywAuditRows).toContainText('吴仓管');
    await expect(ywAuditRows).toContainText('WAREHOUSE_ACTION');

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });

  test('角色边界与仓库上下文：老板/店铺只读，采购/财务不能代替收货；仓库正确上下文才可实收；义乌仓上下文看不到深圳仓批次', async ({ page }) => {
    await page.goto('/purchase-orders');
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0007', '867078101893');
    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    await page.getByLabel('第 1 行货源').selectOption('SKU-0007::867078101893');
    const lineCard = page.getByRole('article', { name: '采购行 #1 表单 SKU-0007 867078101893' });
    await expect(lineCard).toBeVisible();
    await lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' }).fill('2');
    await lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' }).fill('2');
    await lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' }).fill('0');
    await page.getByRole('button', { name: '创建采购单' }).click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0002$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0002' })).toBeVisible();

    await page.getByLabel('模拟平台订单与预付款').getByRole('button', { name: '模拟下单' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台为采购单 PO-0002 模拟下单' }))
      .toBeVisible();
    await page.getByLabel('模拟平台订单与预付款').getByRole('button', { name: '订单拉取' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台拉取订单 SIM-1688-PO-0002' }))
      .toBeVisible();
    const shipmentPanel = page.getByLabel('模拟供应商分批发货');
    await shipmentPanel.getByLabel('供应商声明发货量').fill('1');
    await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次 SHIP-0003' }))
      .toBeVisible();
    await expect(shipmentPanel.getByLabel('发货目的仓库')).toHaveValue('WH-SZ');

    // 仓库上下文：深圳仓可见发往深圳仓的 SHIP-0003；切到义乌仓后深圳仓批次不可见。
    await switchTo(page, '仓库', '吴仓管');
    await page.getByRole('link', { name: '仓库作业' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    const contextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('深圳仓');
    const pendingPanel = page.getByLabel('本仓待收货批次');
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(1);
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toContainText('1 个');
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toHaveCount(0);
    await contextGroup.getByRole('button', { name: '切换到义乌仓上下文' }).click();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('义乌仓');
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(0);
    await expect(pendingPanel.getByLabel('仓库实收状态提示')).toBeVisible();
    await expect(pendingPanel).toContainText('当前仓库暂无待收货批次');
    await contextGroup.getByRole('button', { name: '切换到深圳仓上下文' }).click();
    await expect(pendingPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(1);

    // 老板、店铺只读；采购、财务不能代替收货：角色提示与禁用原因可见，表单全部禁用。
    for (const identity of [
      { roleLabel: '老板', name: '王老板', readOnly: true },
      { roleLabel: '采购', name: '林采购', readOnly: false },
      { roleLabel: '财务', name: '周财务', readOnly: false },
      { roleLabel: '店铺', name: '苏店长', readOnly: true },
    ]) {
      await switchTo(page, identity.roleLabel, identity.name);
      await page.goto('/warehouse');
      await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
      const roleNote = page.getByLabel('仓库实收角色提示');
      await expect(roleNote).toBeVisible();
      await expect(roleNote).toContainText('只有仓库角色可以确认实收');
      await expect(roleNote).toContainText(identity.roleLabel);
      if (identity.readOnly) {
        await expect(roleNote).toContainText('只读角色');
      } else {
        await expect(roleNote).toContainText('无权确认实收');
        await expect(roleNote).toContainText('不能代替收货');
      }
      const roleForm = page.getByRole('group', { name: '确认仓库实收' });
      await expect(roleForm.getByRole('button', { name: '确认实收' })).toBeDisabled();
      await expect(roleForm.getByLabel('待收批次')).toBeDisabled();
      await expect(roleForm.getByLabel('本次实收数量')).toBeDisabled();
      await expect(page.getByLabel('本仓实收汇总').getByRole('listitem').filter({ hasText: '待收数量' }))
        .toContainText('1 个');
    }

    // 只有仓库角色可以确认实收；在正确深圳仓上下文实收 1 个后 SHIP-0003 进入已实收未验收。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/warehouse');
    await expect(page.getByLabel('仓库实收角色提示')).toHaveCount(0);
    const form = page.getByLabel('本仓待收货批次').getByRole('group', { name: '确认仓库实收' });
    await expect(form.getByLabel('待收批次')).toBeEnabled();
    await expect(form.getByLabel('本次实收数量')).toBeEnabled();
    await form.getByLabel('本次实收数量').fill('1');
    const confirmButton = form.getByRole('button', { name: '确认实收' });
    await expect(confirmButton).toBeEnabled();
    await confirmButton.click();
    const status = page.getByRole('status').filter({ hasText: 'RCPT-0004' });
    await expect(status).toBeVisible();
    await expect(status).toContainText('SHIP-0003');
    await expect(status).toContainText('深圳仓');
    await expect(status).toContainText('未验收');
    const receivedPanel = page.getByLabel('本仓实收未验收');
    const receivedRow = receivedPanel.getByRole('row').filter({ hasText: 'SHIP-0003' });
    await expect(receivedRow).toHaveCount(1);
    await expect(receivedRow).toContainText('1 个');
    await expect(receivedRow).toContainText('未验收 1 个');
    await expect(receivedRow).toContainText('已全部实收（未验收）');
    await expect(page.getByLabel('本仓实收记录').getByRole('row').filter({ hasText: 'RCPT-0004' }))
      .toContainText('吴仓管');
    await expect(page.getByLabel('本仓实收汇总').getByRole('listitem').filter({ hasText: '已验收成本' }))
      .toContainText('¥0.00');

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});

test.describe('T8 1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('宽屏下仓库上下文、本仓待收/实收未验收/实收记录与数量链状态完整可用且无横向溢出', async ({ page }) => {
    await page.goto('/warehouse');
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    const contextPanel = page.getByLabel('仓库上下文', { exact: true });
    await expect(contextPanel).toBeVisible();
    const panelBox = await contextPanel.boundingBox();
    expect(panelBox?.width ?? 0).toBeGreaterThan(800);
    const contextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });
    await expect(contextGroup.getByRole('button', { name: '切换到深圳仓上下文' })).toBeVisible();
    await expect(contextGroup.getByRole('button', { name: '切换到义乌仓上下文' })).toBeVisible();
    const summary = page.getByLabel('本仓实收汇总');
    await expect(summary).toBeVisible();
    await expect(summary.getByRole('listitem').filter({ hasText: '已验收成本' })).toContainText('¥0.00');
    await expect(summary.getByRole('listitem').filter({ hasText: '待收批次' })).toContainText('0 个');
    const receivedPanel = page.getByLabel('本仓实收未验收');
    await expect(receivedPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toContainText('48 个');
    await expect(receivedPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toContainText('1 个');
    const recordsPanel = page.getByLabel('本仓实收记录');
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0001' })).toBeVisible();
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0002' })).toBeVisible();
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0004' })).toBeVisible();
    await contextGroup.getByRole('button', { name: '切换到义乌仓上下文' }).click();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('义乌仓');
    await expect(receivedPanel.getByRole('row').filter({ hasText: 'SHIP-0002' })).toContainText('47 个');
    await expect(recordsPanel.getByRole('row').filter({ hasText: 'RCPT-0003' })).toBeVisible();
    await expect(summary.getByRole('listitem').filter({ hasText: '已实收未验收' })).toContainText('47 个');
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});
