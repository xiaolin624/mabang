import { expect, test, type Page } from '@playwright/test';

/**
 * T7 浏览器接缝：驱动后端同源托管的构建前端与重新打包的 jar，使用独立内存库从初始状态出发。
 * 覆盖：已支付采购单（模拟下单 + 订单拉取后视为已支付）由采购创建深圳仓 48、义乌仓 47 两批发货 →
 * 数量链显示供应商声明发货量 95、在途 95、未发 5，仓库实收/验收合格/可卖仍为 0 →
 * 仓配余量（深圳 2 / 义乌 3）与批次模拟物流信息 → 超仓配上限被拒绝且无副作用 →
 * 刷新持久化 → 财务只读查看 → 店铺仍断货 → 审计标注“模拟”→ 未支付时不可发货 → 角色边界 → 1920×1080。
 * 所有动作通过界面点击/填写完成，不使用 API 替代用户操作。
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

async function createMainPurchaseOrder(page: Page) {
  await page.goto('/purchase-orders/new');
  await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
  await page.getByRole('button', { name: '创建采购单' }).click();
  await expect(page).toHaveURL(/\/purchase-orders\/PO-0001$/);
  await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
  const platformPanel = page.getByLabel('模拟平台订单与预付款');
  await platformPanel.getByRole('button', { name: '模拟下单' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台为采购单 PO-0001 模拟下单' }))
    .toBeVisible();
  await page.getByRole('button', { name: '订单拉取' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台拉取订单 SIM-1688-PO-0001' }))
    .toBeVisible();
  await expect(page.getByLabel('采购单摘要')).toContainText('待发货');
  await expect(page.getByLabel('采购单摘要')).toContainText('¥1380.00');
  await expect(page.getByLabel('财务视图 预付款')).toContainText('PREPAY-PO-0001');
}

test.describe('T7 模拟供应商分批发货', () => {
  test('主场景：已支付采购单创建深圳仓 48 / 义乌仓 47 两批 → 声明发货 95 / 在途 95 / 未发 5 → 仓配余量与超量拒绝 → 财务只读与审计', async ({ page }) => {
    await page.goto('/purchase-orders');
    await expect(page.getByRole('heading', { level: 1, name: '采购单' })).toBeVisible();
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0001', MAIN_OFFER);
    await createMainPurchaseOrder(page);

    const shipmentPanel = page.getByLabel('模拟供应商分批发货');
    await expect(shipmentPanel).toBeVisible();
    await expect(shipmentPanel).toContainText('模拟');
    await expect(shipmentPanel).toContainText('不代表真实物流');
    await expect(shipmentPanel.getByLabel('模拟发货批次列表')).toContainText('尚未创建模拟发货批次');
    const chain = page.getByLabel('采购单独立数量口径');
    await expect(chain.getByLabel('供应商声明发货量 0', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('在途 0', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('未发余量 100', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('仓库实收 0', { exact: true })).toBeVisible();
    await expect(shipmentPanel.getByLabel('发货采购行')).toHaveValue('1');
    await expect(shipmentPanel.getByLabel('发货目的仓库')).toHaveValue('WH-SZ');

    // 第一批：深圳仓 48 个，模拟物流由服务端生成并标注“模拟”。
    await shipmentPanel.getByLabel('供应商声明发货量').fill('48');
    await shipmentPanel.getByLabel('模拟物流备注').fill('演示模拟物流备注');
    await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
    const firstStatus = page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次 SHIP-0001' });
    await expect(firstStatus).toBeVisible();
    await expect(firstStatus).toContainText('模拟');
    await expect(firstStatus).toContainText('不代表真实物流');
    await expect(firstStatus).toContainText('深圳仓');
    await expect(firstStatus).toContainText('48');
    await expect(firstStatus).toContainText('不增加库存');
    await expect(firstStatus).toContainText('未发差异');
    await expect(page.getByLabel('采购单摘要')).toContainText('履约中');
    await expect(page.getByLabel('采购单摘要')).toContainText('PERFORMANCE_IN_PROGRESS');
    await expect(chain.getByLabel('下单量 100', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('平台已付量 100', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('供应商声明发货量 48', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('在途 48', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('未发余量 52', { exact: true })).toBeVisible();
    const detailLine = page.getByLabel('采购行 #1 SKU-0001 962583634459');
    const szAllocation = detailLine.getByLabel('深圳仓 50 个', { exact: true });
    await expect(szAllocation).toContainText('已声明发货 48 个');
    await expect(szAllocation).toContainText('仓配余量 2 个');
    const firstRow = shipmentPanel.getByRole('row').filter({ hasText: 'SHIP-0001' });
    await expect(firstRow).toHaveCount(1);
    await expect(firstRow).toContainText('采购行 #1');
    await expect(firstRow).toContainText('SKU-0001');
    await expect(firstRow).toContainText('深圳仓');
    await expect(firstRow).toContainText('48 个');
    await expect(firstRow).toContainText('模拟物流（演示）');
    await expect(firstRow).toContainText('SIM-TRACK-SHIP-0001');
    await expect(firstRow).toContainText('已声明发货（模拟）');
    await expect(firstRow).toContainText('林采购');
    await expect(firstRow).toContainText('模拟平台动作');
    await expect(firstRow).toContainText('演示模拟物流备注');
    await expect(shipmentPanel.getByLabel('模拟发货汇总')).toContainText('供应商声明发货');
    await expect(shipmentPanel.getByLabel('模拟发货汇总')).toContainText('48 个');
    await expect(shipmentPanel.getByLabel('模拟发货汇总')).toContainText('未发余量');
    await expect(shipmentPanel.getByLabel('模拟发货汇总')).toContainText('52 个');
    // 发货不改变预付款、库存或已验收成本：预付款仍为原一笔 ¥1380.00。
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('PREPAY-PO-0001');

    // 第二批：义乌仓 47 个。累计供应商声明发货量 95、在途 95、未发余量 5；实收/合格/可卖仍为 0。
    await shipmentPanel.getByLabel('发货目的仓库').selectOption('WH-YW');
    await shipmentPanel.getByLabel('供应商声明发货量').fill('47');
    await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
    const secondStatus = page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次 SHIP-0002' });
    await expect(secondStatus).toBeVisible();
    await expect(secondStatus).toContainText('义乌仓');
    await expect(chain.getByLabel('供应商声明发货量 95', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('在途 95', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('未发余量 5', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('仓库实收 0', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('验收合格 0', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('上架可卖 0', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('已取消未发 0', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('平台已付量 100', { exact: true })).toBeVisible();
    const ywAllocation = detailLine.getByLabel('义乌仓 50 个', { exact: true });
    await expect(ywAllocation).toContainText('已声明发货 47 个');
    await expect(ywAllocation).toContainText('仓配余量 3 个');
    await expect(szAllocation).toContainText('仓配余量 2 个');
    const secondRow = shipmentPanel.getByRole('row').filter({ hasText: 'SHIP-0002' });
    await expect(secondRow).toHaveCount(1);
    await expect(secondRow).toContainText('义乌仓');
    await expect(secondRow).toContainText('47 个');
    await expect(secondRow).toContainText('SIM-TRACK-SHIP-0002');
    await expect(secondRow).toContainText('模拟');
    await expect(shipmentPanel.getByRole('row').filter({ hasText: 'SHIP-' })).toHaveCount(2);
    await expect(shipmentPanel.getByLabel('模拟发货汇总')).toContainText('95 个');
    await expect(shipmentPanel.getByLabel('模拟发货汇总')).toContainText('5 个');
    await expect(shipmentPanel.getByLabel('模拟发货汇总')).toContainText('2 个');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');

    // 刷新页面后同一采购单状态一致（持久化，不是前端临时状态）。
    await page.reload();
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('履约中');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('供应商声明发货量 95', { exact: true }))
      .toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('在途 95', { exact: true })).toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('未发余量 5', { exact: true })).toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('仓库实收 0', { exact: true })).toBeVisible();
    const reloadedPanel = page.getByLabel('模拟供应商分批发货');
    await expect(reloadedPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toHaveCount(1);
    await expect(reloadedPanel.getByRole('row').filter({ hasText: 'SHIP-0002' })).toHaveCount(1);
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');

    // 超仓配上限：深圳仓只剩 2 个仓配余量，填写 3 个被服务端拒绝（409），无副作用。
    await reloadedPanel.getByLabel('发货目的仓库').selectOption('WH-SZ');
    await reloadedPanel.getByLabel('供应商声明发货量').fill('3');
    await reloadedPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
    const overLimitError = reloadedPanel.getByRole('alert');
    await expect(overLimitError).toBeVisible();
    await expect(overLimitError).toContainText('模拟发货被拒绝');
    await expect(overLimitError).toContainText('WAREHOUSE_ALLOCATION_EXCEEDED');
    await expect(overLimitError).toContainText('深圳仓');
    await expect(overLimitError).toContainText('仓配余量 2');
    await expect(overLimitError).toContainText('未创建发货批次');
    await expect(reloadedPanel.getByRole('row').filter({ hasText: 'SHIP-' })).toHaveCount(2);
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('供应商声明发货量 95', { exact: true }))
      .toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('未发余量 5', { exact: true })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);

    // 财务只读：财务对账页与采购单详情可读预付款、批次与数量链，但不能创建发货。
    await switchTo(page, '财务', '周财务');
    await page.getByRole('link', { name: '财务对账' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(financeRow).toHaveCount(1);
    await expect(financeRow).toContainText('¥1380.00');
    await expect(financeRow).toContainText('PREPAY-PO-0001');
    await expect(financeRow).toContainText('履约中');
    await page.getByRole('link', { name: '查看采购单' }).first().click();
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const financeShipmentPanel = page.getByLabel('模拟供应商分批发货');
    await expect(financeShipmentPanel.getByLabel('模拟发货角色提示')).toContainText('财务');
    await expect(financeShipmentPanel.getByLabel('模拟发货角色提示')).toContainText('无权创建发货');
    await expect(financeShipmentPanel.getByLabel('模拟发货角色提示')).toContainText('不能创建发货');
    await expect(financeShipmentPanel.getByRole('button', { name: '创建模拟发货批次' })).toBeDisabled();
    await expect(financeShipmentPanel.getByLabel('发货目的仓库')).toBeDisabled();
    await expect(financeShipmentPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toHaveCount(1);
    await expect(financeShipmentPanel.getByRole('row').filter({ hasText: 'SHIP-0002' })).toHaveCount(1);
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');

    // 店铺仍断货、可卖库存 0、无恢复事件：发货与在途不进入可卖库存。
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('断货');
    await expect(page.getByLabel('店铺库存状态')).toContainText('0');
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('暂无恢复事件');

    // 审计：两批模拟发货各一条，包含操作人、角色、目的仓、声明发货量、模拟物流与“模拟”来源。
    await page.getByRole('link', { name: '审计事件' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const shipmentRows = page.getByRole('row').filter({ hasText: 'SIMULATED_SUPPLIER_SHIPMENT_DECLARED' });
    await expect(shipmentRows).toHaveCount(2);
    for (const row of await shipmentRows.all()) {
      await expect(row).toContainText('PO-0001');
      await expect(row).toContainText('林采购');
      await expect(row).toContainText('模拟');
      await expect(row).toContainText('SIMULATED_PLATFORM_ACTION');
      await expect(row).toContainText('SIM-TRACK-SHIP-');
    }
    const auditOne = page.getByRole('row').filter({ hasText: 'SHIP-0001' });
    await expect(auditOne).toContainText('深圳仓');
    await expect(auditOne).toContainText('48');
    await expect(page.getByRole('row').filter({ hasText: 'SHIP-0002' })).toContainText('义乌仓');
  });

  test('角色边界与未支付：未支付时不可发货；财务/仓库/老板/店铺只读查看批次且不能创建发货；采购可创建', async ({ page }) => {
    await page.goto('/sourcing?sku=SKU-0007');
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
    await expect(page.getByLabel('采购单摘要')).toContainText('¥42.00');

    const shipmentPanel = page.getByLabel('模拟供应商分批发货');
    const createButton = shipmentPanel.getByRole('button', { name: '创建模拟发货批次' });
    // 未模拟下单（未支付）：采购也不能创建发货，界面说明原因。
    await expect(shipmentPanel.getByLabel('发货状态提示')).toContainText('尚未模拟下单');
    await expect(shipmentPanel.getByLabel('发货状态提示')).toContainText('不能创建模拟发货批次');
    await expect(createButton).toBeDisabled();
    await expect(shipmentPanel.getByLabel('发货采购行')).toBeDisabled();
    await expect(shipmentPanel.getByLabel('发货目的仓库')).toBeDisabled();
    await expect(shipmentPanel.getByLabel('供应商声明发货量')).toBeDisabled();

    // 仅模拟下单（待拉取，未视为已支付）：仍不能发货。
    await page.getByLabel('模拟平台订单与预付款').getByRole('button', { name: '模拟下单' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台为采购单 PO-0002 模拟下单' }))
      .toBeVisible();
    await expect(shipmentPanel.getByLabel('发货状态提示')).toContainText('待拉取');
    await expect(shipmentPanel.getByLabel('发货状态提示')).toContainText('尚未视为已支付');
    await expect(createButton).toBeDisabled();

    // 完成订单拉取（模拟视为已支付）：采购可创建批次。
    await page.getByRole('button', { name: '订单拉取' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台拉取订单 SIM-1688-PO-0002' }))
      .toBeVisible();
    await expect(shipmentPanel.getByLabel('发货状态提示')).toHaveCount(0);
    await shipmentPanel.getByLabel('供应商声明发货量').fill('1');
    await expect(createButton).toBeEnabled();
    await createButton.click();
    await expect(page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次 SHIP-0003' })).toBeVisible();
    await expect(shipmentPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toContainText('深圳仓');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('供应商声明发货量 1', { exact: true }))
      .toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('在途 1', { exact: true })).toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('未发余量 1', { exact: true })).toBeVisible();

    // 财务：只读查看批次与数量链，不能创建发货；财务对账页可读预付款与履约中阶段。
    await switchTo(page, '财务', '周财务');
    const financePanel = page.getByLabel('模拟供应商分批发货');
    await expect(financePanel.getByLabel('模拟发货角色提示')).toContainText('财务');
    await expect(financePanel.getByLabel('模拟发货角色提示')).toContainText('无权创建发货');
    await expect(financePanel.getByRole('button', { name: '创建模拟发货批次' })).toBeDisabled();
    await expect(financePanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(1);
    await expect(financePanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toContainText('模拟');
    await page.getByRole('link', { name: '财务对账' }).click();
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0002' });
    await expect(financeRow).toHaveCount(1);
    await expect(financeRow).toContainText('¥42.00');
    await expect(financeRow).toContainText('PREPAY-PO-0002');
    await expect(financeRow).toContainText('履约中');

    // 仓库可写但非采购：不能创建发货。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/purchase-orders/PO-0002');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0002' })).toBeVisible();
    const warehousePanel = page.getByLabel('模拟供应商分批发货');
    await expect(warehousePanel.getByLabel('模拟发货角色提示')).toContainText('仓库');
    await expect(warehousePanel.getByLabel('模拟发货角色提示')).toContainText('无权创建发货');
    await expect(warehousePanel.getByRole('button', { name: '创建模拟发货批次' })).toBeDisabled();
    await expect(warehousePanel.getByLabel('发货目的仓库')).toBeDisabled();
    await expect(warehousePanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(1);

    // 老板、店铺为只读角色：可查看批次，不能创建发货。
    for (const identity of [
      { roleLabel: '老板', name: '王老板' },
      { roleLabel: '店铺', name: '苏店长' },
    ]) {
      await switchTo(page, identity.roleLabel, identity.name);
      await page.goto('/purchase-orders/PO-0002');
      const panel = page.getByLabel('模拟供应商分批发货');
      await expect(panel.getByLabel('模拟发货角色提示')).toContainText(identity.roleLabel);
      await expect(panel.getByLabel('模拟发货角色提示')).toContainText('只读角色');
      await expect(panel.getByRole('button', { name: '创建模拟发货批次' })).toBeDisabled();
      await expect(panel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(1);
    }

    // 切回采购：可继续创建发货（存在未发余量 1）；店铺仍断货。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0002');
    const purchaserPanel = page.getByLabel('模拟供应商分批发货');
    await expect(purchaserPanel.getByLabel('模拟发货角色提示')).toHaveCount(0);
    await expect(purchaserPanel.getByLabel('发货目的仓库')).toBeEnabled();
    await expect(purchaserPanel.getByLabel('供应商声明发货量')).toBeEnabled();
    await purchaserPanel.getByLabel('供应商声明发货量').fill('1');
    await expect(purchaserPanel.getByRole('button', { name: '创建模拟发货批次' })).toBeEnabled();
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('断货');
    await expect(page.getByLabel('店铺库存状态')).toContainText('0');
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('暂无恢复事件');
  });
});

test.describe('T7 1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('宽屏下采购单详情的模拟供应商分批发货、批次、仓配余量与数量链完整可用且无横向溢出', async ({ page }) => {
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const panel = page.getByLabel('模拟供应商分批发货');
    await expect(panel).toBeVisible();
    await expect(panel.getByLabel('发货采购行')).toBeVisible();
    await expect(panel.getByLabel('发货目的仓库')).toBeVisible();
    await expect(panel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toBeVisible();
    await expect(panel.getByRole('row').filter({ hasText: 'SHIP-0002' })).toBeVisible();
    await expect(panel.getByLabel('模拟发货汇总')).toContainText('95 个');
    await expect(panel).toContainText('SIM-TRACK-SHIP-0001');
    await expect(panel).toContainText('SIM-TRACK-SHIP-0002');
    const panelBox = await panel.boundingBox();
    expect(panelBox?.width ?? 0).toBeGreaterThan(800);
    const chain = page.getByLabel('采购单独立数量口径');
    await expect(chain.getByLabel('供应商声明发货量 95', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('在途 95', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('未发余量 5', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('仓库实收 0', { exact: true })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});
