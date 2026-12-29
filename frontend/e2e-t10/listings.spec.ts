import { expect, test, type Page } from '@playwright/test';

/**
 * T10 浏览器接缝：驱动后端同源托管的构建前端与重新打包的 jar，使用独立内存库从初始状态出发。
 * 主场景：两仓实收、验收后，深圳仓上架 46 → 店铺“断货”变“在售”、可卖 46、首次恢复事件 1 条；
 * 义乌仓上架 47 → 店铺可卖 93、恢复事件仍 1 条；待上架 0、残次 2、已验收成本 ¥1,283.40、预付款 ¥1,380.00。
 * 覆盖超量/残次上架 409 拒绝且无副作用、部分上架、角色与仓库上下文边界、审计与 1920×1080 展示。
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

function summaryItem(page: Page, label: string) {
  return page.getByLabel('本仓实收汇总').getByRole('listitem').filter({ hasText: label });
}

function listingForm(page: Page) {
  return page.getByLabel('本仓待上架批次').getByRole('group', { name: '确认上架' });
}

async function warehouseContext(page: Page, warehouseName: string) {
  const contextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });
  await contextGroup.getByRole('button', { name: `切换到${warehouseName}上下文` }).click();
  await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText(warehouseName);
}

test.describe('T10 上架可卖与店铺恢复', () => {
  test('主场景：深圳仓上架 46 → 店铺在售 46；义乌仓上架 47 → 店铺可卖 93、恢复事件不重复；待上架 0 / 残次 2 / 成本 1283.40 / 预付款 1380.00', async ({ page }) => {
    await page.goto('/purchase-orders');
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0001', MAIN_OFFER);
    await createMainOrderAndTwoShipments(page);

    // 仓库：深圳仓实收 48，验收 46 合格 + 2 残次；义乌仓实收 47，验收 47 全部合格。
    await switchTo(page, '仓库', '吴仓管');
    await page.getByRole('link', { name: '仓库作业' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('深圳仓');

    const receiptForm = page.getByLabel('本仓待收货批次').getByRole('group', { name: '确认仓库实收' });
    await receiptForm.getByLabel('本次实收数量').fill('48');
    await receiptForm.getByRole('button', { name: '确认实收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'RCPT-0001' })).toBeVisible();

    const acceptForm = page.getByLabel('本仓待验收批次').getByRole('group', { name: '录入仓库验收' });
    await acceptForm.getByLabel('本次验收合格数量').fill('46');
    await acceptForm.getByLabel('本次验收残次数量').fill('2');
    await acceptForm.getByRole('button', { name: '确认验收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'ACC-0001' })).toBeVisible();

    await warehouseContext(page, '义乌仓');
    await receiptForm.getByLabel('本次实收数量').fill('47');
    await receiptForm.getByRole('button', { name: '确认实收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'RCPT-0002' })).toBeVisible();
    await acceptForm.getByLabel('本次验收合格数量').fill('47');
    await acceptForm.getByLabel('本次验收残次数量').fill('0');
    await acceptForm.getByRole('button', { name: '确认验收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'ACC-0002' })).toBeVisible();

    // 上架前：店铺断货 2 天、可卖 0、无恢复事件（验收合格/待上架不计入可卖）。
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('断货');
    await expect(page.getByLabel('店铺库存状态')).toContainText('已断货 2 天');
    await expect(page.getByLabel('店铺库存状态')).toContainText('0 个');
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('暂无恢复事件');

    // 仓库切回深圳仓：待上架 46、上架可卖 0、残次 2。
    await switchTo(page, '仓库', '吴仓管');
    await page.getByRole('link', { name: '仓库作业' }).click();
    await warehouseContext(page, '深圳仓');
    await expect(summaryItem(page, '验收合格')).toContainText('46 个');
    await expect(summaryItem(page, '待上架')).toContainText('46 个');
    await expect(summaryItem(page, '上架可卖库存')).toContainText('0 个');
    await expect(summaryItem(page, '残次品')).toContainText('2 个');

    const listingPanel = page.getByLabel('本仓待上架批次');
    const form = listingForm(page);
    await expect(form.getByLabel('待上架批次')).toHaveValue('SHIP-0001');
    await expect(form.getByLabel('本次上架上限提示')).toContainText('待上架 46 个');
    await expect(form.getByLabel('本次上架上限提示')).toContainText('残次 2 个不可上架');

    // 超量上架 47（把 2 个残次当作可上架）被 409 拒绝且无副作用。
    await form.getByLabel('本次上架数量').fill('47');
    await form.getByRole('button', { name: '确认上架' }).click();
    const overError = listingPanel.getByRole('alert');
    await expect(overError).toBeVisible();
    await expect(overError).toContainText('BATCH_LISTING_EXCEEDED');
    await expect(overError).toContainText('409');
    await expect(overError).toContainText('残次 2 个不能上架');
    await expect(overError).toContainText('待上架 46 个');
    await expect(overError).toContainText('未写入上架记录');
    await expect(summaryItem(page, '待上架')).toContainText('46 个');
    await expect(summaryItem(page, '上架可卖库存')).toContainText('0 个');
    await expect(listingPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })
      .getByRole('cell').nth(4)).toContainText('46 个');
    await expect(page.getByLabel('本仓上架记录')).toContainText('暂无上架记录');

    // 深圳仓上架 46：成功，待上架转为同仓可卖库存。
    await form.getByLabel('本次上架数量').fill('46');
    await form.getByRole('button', { name: '确认上架' }).click();
    const szStatus = page.getByRole('status', { name: '上架结果' });
    await expect(szStatus).toBeVisible();
    await expect(szStatus).toContainText('已确认上架');
    await expect(szStatus).toContainText('LST-0001');
    await expect(szStatus).toContainText('SHIP-0001');
    await expect(szStatus).toContainText('深圳仓');
    await expect(szStatus).toContainText('本次上架 46 个');
    await expect(szStatus).toContainText('首次触发店铺库存恢复事件');
    await expect(szStatus).toContainText('可卖 46 个');
    await expect(szStatus).toContainText('店铺由断货变为在售');

    await expect(summaryItem(page, '待上架')).toContainText('0 个');
    await expect(summaryItem(page, '上架可卖库存')).toContainText('46 个');
    await expect(summaryItem(page, '残次品')).toContainText('2 个');
    await expect(summaryItem(page, '已验收成本')).toContainText('¥634.80');
    await expect(summaryItem(page, '残次品')).toContainText('2 个');

    const bucketPanel = page.getByLabel('本仓库存桶（待上架 / 可卖 / 残次）');
    const szBucketRow = bucketPanel.getByRole('row').filter({ hasText: 'SKU-0001' });
    await expect(szBucketRow).toContainText('0 个');
    await expect(szBucketRow).toContainText('46 个');
    await expect(szBucketRow).toContainText('2 个');

    const listingRecords = page.getByLabel('本仓上架记录');
    const szListingRow = listingRecords.getByRole('row').filter({ hasText: 'LST-0001' });
    await expect(szListingRow).toContainText('SHIP-0001');
    await expect(szListingRow).toContainText('深圳仓');
    await expect(szListingRow).toContainText('46 个');
    await expect(szListingRow).toContainText('吴仓管');
    await expect(szListingRow).toContainText('仓库');
    await expect(szListingRow).toContainText('首次恢复');

    const movementPanel = page.getByLabel('本仓验收库存流水');
    await expect(movementPanel.getByRole('row').filter({ hasText: 'GOODS_LISTED_OUT_OF_PENDING' }))
      .toContainText('-46 个');
    await expect(movementPanel.getByRole('row').filter({ hasText: 'GOODS_LISTED_OUT_OF_PENDING' }))
      .toContainText('LST-0001');
    await expect(movementPanel.getByRole('row').filter({ hasText: 'GOODS_LISTED_SELLABLE' }))
      .toContainText('+46 个');
    await expect(movementPanel.getByRole('row').filter({ hasText: 'GOODS_LISTED_SELLABLE' }))
      .toContainText('吴仓管');

    // 店铺：第一批 46 上架后由断货变为在售、可卖 46、断货 0 天、恢复事件 1 条。
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    const storeStatus = page.getByLabel('店铺库存状态');
    await expect(storeStatus).toContainText('在售');
    await expect(storeStatus.getByText('在售', { exact: true })).toBeVisible();
    await expect(storeStatus).toContainText('可卖库存 46 个');
    await expect(storeStatus).toContainText('深圳仓');
    await expect(storeStatus).toContainText('46 个');
    await expect(storeStatus).toContainText('义乌仓');
    await expect(storeStatus).not.toContainText('已断货');
    const storeEvents = page.getByLabel('店铺库存恢复事件');
    await expect(storeEvents.getByRole('article')).toHaveCount(1);
    await expect(storeEvents).toContainText('库存恢复');
    await expect(storeEvents).toContainText('可卖库存 46 个');
    // 店铺页不提供下单、付款、出库等无法执行的按钮。
    await expect(page.getByRole('button', { name: /下单|付款|出库|拣货|发运/ })).toHaveCount(0);

    // 义乌仓上架 47：店铺可卖 93、恢复事件仍 1 条、不重复写入。
    await switchTo(page, '仓库', '吴仓管');
    await page.getByRole('link', { name: '仓库作业' }).click();
    await warehouseContext(page, '义乌仓');
    await expect(summaryItem(page, '验收合格')).toContainText('47 个');
    await expect(summaryItem(page, '待上架')).toContainText('47 个');
    await expect(summaryItem(page, '上架可卖库存')).toContainText('0 个');
    await expect(summaryItem(page, '残次品')).toContainText('0 个');
    const ywForm = listingForm(page);
    await expect(ywForm.getByLabel('待上架批次')).toHaveValue('SHIP-0002');
    await expect(ywForm.getByLabel('本次上架上限提示')).toContainText('待上架 47 个');
    await ywForm.getByLabel('本次上架数量').fill('47');
    await ywForm.getByRole('button', { name: '确认上架' }).click();
    const ywStatus = page.getByRole('status', { name: '上架结果' });
    await expect(ywStatus).toContainText('LST-0002');
    await expect(ywStatus).toContainText('义乌仓');
    await expect(ywStatus).toContainText('本次上架 47 个');
    await expect(ywStatus).toContainText('店铺已在此前恢复，本次不重复写恢复事件');
    await expect(ywStatus).not.toContainText('首次触发店铺库存恢复事件');
    await expect(summaryItem(page, '待上架')).toContainText('0 个');
    await expect(summaryItem(page, '上架可卖库存')).toContainText('47 个');
    await expect(summaryItem(page, '残次品')).toContainText('0 个');
    await expect(page.getByLabel('本仓上架记录').getByRole('row').filter({ hasText: 'LST-0002' }))
      .toContainText('义乌仓');
    await expect(page.getByLabel('本仓上架记录').getByRole('row').filter({ hasText: 'LST-0002' }))
      .toContainText('不重复恢复');

    // 店铺：第二批后显示可卖 93，恢复事件仍只有 1 条（可卖库存 46 个的首次恢复）。
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('在售');
    await expect(page.getByLabel('店铺库存状态')).toContainText('可卖库存 93 个');
    await expect(page.getByLabel('店铺库存状态')).toContainText('深圳仓');
    await expect(page.getByLabel('店铺库存状态')).toContainText('46 个');
    await expect(page.getByLabel('店铺库存状态')).toContainText('93 个');
    await expect(page.getByLabel('店铺库存恢复事件').getByRole('article')).toHaveCount(1);
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('可卖库存 46 个');

    // 采购单详情：数量链接真实上架事实：待上架 0、上架可卖 93、残次 2、验收合格 93；
    // 已验收成本 ¥1,283.40、预付款 ¥1,380.00 不变。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const chain = page.getByLabel('采购单独立数量口径');
    for (const [label, value] of [
      ['下单量', '100'],
      ['仓库实收', '95'],
      ['未验收', '0'],
      ['验收合格', '93'],
      ['待上架', '0'],
      ['上架可卖', '93'],
      ['残次', '2'],
      ['已取消未发', '0'],
      ['已结算', '0'],
    ]) {
      await expect(chain.getByLabel(`${label} ${value}`, { exact: true })).toBeVisible();
    }
    await expect(page.getByLabel('采购单已验收成本')).toContainText('¥1283.40');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');
    const poListings = page.getByLabel('仓库上架记录');
    await expect(poListings.getByRole('row').filter({ hasText: 'LST-0001' })).toContainText('46 个转为同仓可卖库存');
    await expect(poListings.getByRole('row').filter({ hasText: 'LST-0001' })).toContainText('首次恢复');
    await expect(poListings.getByRole('row').filter({ hasText: 'LST-0002' })).toContainText('47 个转为同仓可卖库存');
    await expect(poListings.getByRole('row').filter({ hasText: 'LST-0002' })).toContainText('不重复写入');
    await expect(page.getByLabel('上架角色提示')).toContainText('只有仓库角色');

    // 财务：已验收成本 ¥1283.40、预付款 ¥1380.00 不变，待上架 0 / 上架可卖 93 / 残次 2。
    await switchTo(page, '财务', '周财务');
    await page.getByRole('link', { name: '财务对账' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(financeRow).toHaveCount(1);
    await expect(financeRow).toContainText('¥1380.00');
    await expect(financeRow).toContainText('¥1283.40');
    await expect(financeRow).toContainText('验收合格 93 个');
    await expect(financeRow).toContainText('待上架 0 个 · 残次 2 个 · 上架可卖 93 个');

    // 审计：两次上架各记录仓库、数量、操作人与时间；首次上架关联店铺恢复事件。
    await switchTo(page, '老板', '王老板');
    await page.getByRole('link', { name: '审计事件' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const listingAuditRows = page.getByRole('row').filter({ hasText: 'WAREHOUSE_LISTING_RECORDED' });
    await expect(listingAuditRows).toHaveCount(2);
    const szAudit = listingAuditRows.filter({ hasText: 'LST-0001' });
    await expect(szAudit).toContainText('PO-0001');
    await expect(szAudit).toContainText('深圳仓');
    await expect(szAudit).toContainText('吴仓管');
    await expect(szAudit).toContainText('仓库');
    await expect(szAudit).toContainText('验收合格待上架 46 个转为同仓可卖库存');
    await expect(szAudit).toContainText('首次触发店铺库存恢复事件');
    const ywAudit = listingAuditRows.filter({ hasText: 'LST-0002' });
    await expect(ywAudit).toContainText('义乌仓');
    await expect(ywAudit).toContainText('验收合格待上架 47 个转为同仓可卖库存');
    await expect(ywAudit).toContainText('不重复写店铺恢复事件');

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });

  test('角色边界与部分上架：只有仓库可上架，老板/店铺只读，采购/财务无权；超量 409 无副作用；义乌上下文看不到深圳待上架批次', async ({ page }) => {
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
    await expect(shipmentPanel.getByLabel('发货目的仓库')).toHaveValue('WH-SZ');
    await shipmentPanel.getByLabel('供应商声明发货量').fill('2');
    await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次 SHIP-0003' }))
      .toBeVisible();

    await switchTo(page, '仓库', '吴仓管');
    await page.getByRole('link', { name: '仓库作业' }).click();
    await warehouseContext(page, '深圳仓');
    const receiptForm = page.getByLabel('本仓待收货批次').getByRole('group', { name: '确认仓库实收' });
    await receiptForm.getByLabel('本次实收数量').fill('2');
    await receiptForm.getByRole('button', { name: '确认实收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'RCPT-0003' })).toBeVisible();
    const acceptForm = page.getByLabel('本仓待验收批次').getByRole('group', { name: '录入仓库验收' });
    await expect(acceptForm.getByLabel('待验收批次')).toHaveValue('SHIP-0003');
    await acceptForm.getByLabel('本次验收合格数量').fill('2');
    await acceptForm.getByLabel('本次验收残次数量').fill('0');
    await acceptForm.getByRole('button', { name: '确认验收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'ACC-0003' })).toBeVisible();
    await expect(listingForm(page).getByLabel('待上架批次')).toHaveValue('SHIP-0003');
    await expect(listingForm(page).getByLabel('本次上架上限提示')).toContainText('待上架 2 个');

    // 老板、店铺只读；采购、财务无权上架：角色提示与禁用原因可见，上架表单全部禁用。
    for (const identity of [
      { roleLabel: '老板', name: '王老板', readOnly: true },
      { roleLabel: '采购', name: '林采购', readOnly: false },
      { roleLabel: '财务', name: '周财务', readOnly: false },
      { roleLabel: '店铺', name: '苏店长', readOnly: true },
    ]) {
      await switchTo(page, identity.roleLabel, identity.name);
      await page.goto('/warehouse');
      await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
      const roleNote = page.getByLabel('仓库上架角色提示');
      await expect(roleNote).toBeVisible();
      await expect(roleNote).toContainText('只有仓库角色可以上架');
      await expect(roleNote).toContainText(identity.roleLabel);
      if (identity.readOnly) {
        await expect(roleNote).toContainText('只读角色');
      } else {
        await expect(roleNote).toContainText('无权上架');
        await expect(roleNote).toContainText('不能代替仓库上架');
      }
      const form = listingForm(page);
      await expect(form.getByRole('button', { name: '确认上架' })).toBeDisabled();
      await expect(form.getByLabel('待上架批次')).toBeDisabled();
      await expect(form.getByLabel('本次上架数量')).toBeDisabled();
      await expect(form.getByLabel('本次上架上限提示')).toContainText('只有仓库角色可以上架');
      await expect(page.getByLabel('本仓上架记录')).toBeVisible();
    }

    // 仓库正确深圳仓上下文：部分上架 1 个；义乌仓上下文看不到深圳仓待上架批次。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/warehouse');
    await warehouseContext(page, '深圳仓');
    const form = listingForm(page);
    await form.getByLabel('待上架批次').selectOption('SHIP-0003');
    await expect(form.getByLabel('待上架批次')).toHaveValue('SHIP-0003');
    await expect(form.getByLabel('待上架批次')).toBeEnabled();
    await expect(form.getByLabel('本次上架数量')).toBeEnabled();
    await form.getByLabel('本次上架数量').fill('1');
    await form.getByRole('button', { name: '确认上架' }).click();
    const firstStatus = page.getByRole('status', { name: '上架结果' });
    await expect(firstStatus).toContainText('LST-0003');
    await expect(firstStatus).toContainText('本次上架 1 个');
    await expect(firstStatus).toContainText('不重复写恢复事件');
    await expect(page.getByLabel('本仓上架记录').getByRole('row').filter({ hasText: 'LST-0003' }))
      .toContainText('1 个');
    await expect(form.getByLabel('待上架批次')).toHaveValue('SHIP-0003');
    await expect(form.getByLabel('本次上架上限提示')).toContainText('待上架 1 个');

    // 再尝试上架 2 个超过剩余待上架 1：409 BATCH_LISTING_EXCEEDED，无副作用。
    await form.getByLabel('本次上架数量').fill('2');
    await form.getByRole('button', { name: '确认上架' }).click();
    const overError = page.getByLabel('本仓待上架批次').getByRole('alert');
    await expect(overError).toBeVisible();
    await expect(overError).toContainText('BATCH_LISTING_EXCEEDED');
    await expect(overError).toContainText('409');
    await expect(overError).toContainText('待上架 1 个');
    await expect(overError).toContainText('未写入上架记录');
    await expect(form.getByLabel('本次上架上限提示')).toContainText('待上架 1 个');
    await expect(page.getByLabel('本仓上架记录').getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(1);

    // 切到义乌仓上下文：只显示义乌仓自己的待上架批次（无），看不到深圳仓 SHIP-0003。
    await warehouseContext(page, '义乌仓');
    await expect(page.getByLabel('本仓待上架批次')).toContainText('当前没有待上架批次');
    await expect(page.getByLabel('本仓待上架批次').getByRole('row').filter({ hasText: 'SHIP-0003' }))
      .toHaveCount(0);
    await expect(listingForm(page).getByLabel('待上架批次')).toBeDisabled();
    await expect(listingForm(page).getByLabel('本次上架上限提示')).toContainText('当前仓库没有待上架批次');

    // 回深圳仓上架剩余 1 个：SHIP-0003 待上架归零；主推 SKU 店铺可卖仍 93、恢复事件仍 1 条。
    await warehouseContext(page, '深圳仓');
    await listingForm(page).getByLabel('本次上架数量').fill('1');
    await listingForm(page).getByRole('button', { name: '确认上架' }).click();
    const secondStatus = page.getByRole('status', { name: '上架结果' });
    await expect(secondStatus).toContainText('LST-0004');
    await expect(secondStatus).toContainText('本次上架 1 个');
    await expect(page.getByLabel('本仓待上架批次')).toContainText('当前没有待上架批次');
    await expect(page.getByLabel('本仓上架记录').getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(2);

    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('在售');
    await expect(page.getByLabel('店铺库存状态')).toContainText('可卖库存 93 个');
    await expect(page.getByLabel('店铺库存恢复事件').getByRole('article')).toHaveCount(1);

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});

test.describe('T10 1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('宽屏下待上架/上架入口/上架记录/库存桶/流水与店铺恢复面板完整可用且无横向溢出', async ({ page }) => {
    await page.goto('/purchase-orders');
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/warehouse');
    await warehouseContext(page, '深圳仓');
    const listingPanel = page.getByLabel('本仓待上架批次');
    await expect(listingPanel).toBeVisible();
    const panelBox = await listingPanel.boundingBox();
    expect(panelBox?.width ?? 0).toBeGreaterThan(800);
    await expect(page.getByLabel('本仓上架记录').getByRole('row').filter({ hasText: 'LST-0001' }))
      .toContainText('46 个');
    await expect(page.getByLabel('本仓上架记录').getByRole('row').filter({ hasText: 'LST-0003' }))
      .toContainText('1 个');
    await expect(page.getByLabel('本仓库存桶（待上架 / 可卖 / 残次）').getByRole('row')
      .filter({ hasText: 'SKU-0001' })).toContainText('46 个');
    await expect(page.getByLabel('本仓验收库存流水').getByRole('row')
      .filter({ hasText: 'GOODS_LISTED_SELLABLE' }).filter({ hasText: 'LST-0001' })).toHaveCount(1);
    await expect(page.getByLabel('本仓验收库存流水').getByRole('row')
      .filter({ hasText: 'GOODS_LISTED_OUT_OF_PENDING' }).filter({ hasText: 'LST-0003' })).toHaveCount(1);

    await page.goto('/store');
    await expect(page.getByLabel('店铺库存状态')).toContainText('在售');
    await expect(page.getByLabel('店铺库存状态')).toContainText('可卖库存 93 个');
    await expect(page.getByLabel('店铺库存恢复事件').getByRole('article')).toHaveCount(1);
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});
