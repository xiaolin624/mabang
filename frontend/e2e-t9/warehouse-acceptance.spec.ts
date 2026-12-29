import { expect, test, type Page } from '@playwright/test';

/**
 * T9 浏览器接缝：驱动后端同源托管的构建前端与重新打包的 jar，使用独立内存库从初始状态出发。
 * 覆盖：T7 两批发货、T8 两仓实收后，深圳仓验收 46 合格 + 2 残次（自动生成待处理到货破损差异 2），
 * 义乌仓验收 47 全部合格；验收合格进入对应仓库待上架库存桶、残次进入残次品库存桶；
 * 最终验收合格 93 / 待上架 93 / 残次 2 / 上架可卖 0 / 已验收成本 ¥1,283.40 / 预付款仍 ¥1,380.00 / 店铺仍断货；
 * 超量验收被 409 拒绝且无副作用；只有仓库可按当前仓库上下文验收；审计记录仓库/批次/合格/残次/操作人/时间；
 * 1920×1080 可用且无横向溢出。所有业务动作通过界面点击/填写完成，不使用 API 替代用户操作。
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

test.describe('T9 验收、残次与已验收成本', () => {
  test('主场景：深圳仓验收 46+2 → 自动破损差异 2 → 义乌仓超量拒绝后验收 47 → 最终合格 93 / 待上架 93 / 残次 2 / 可卖 0 / 已验收成本 1283.40 / 预付款不变 / 店铺仍断货 / 审计', async ({ page }) => {
    await page.goto('/purchase-orders');
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0001', MAIN_OFFER);
    await createMainOrderAndTwoShipments(page);

    // 仓库：深圳仓先实收 48，再验收 46 合格 + 2 残次。
    await switchTo(page, '仓库', '吴仓管');
    await page.getByRole('link', { name: '仓库作业' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('深圳仓');
    const contextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });

    const receiptPanel = page.getByLabel('本仓待收货批次');
    const receiptForm = receiptPanel.getByRole('group', { name: '确认仓库实收' });
    await receiptForm.getByLabel('本次实收数量').fill('48');
    await receiptForm.getByRole('button', { name: '确认实收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'RCPT-0001' })).toBeVisible();
    await expect(summaryItem(page, '已实收未验收')).toContainText('48 个');

    const acceptPanel = page.getByLabel('本仓待验收批次');
    const acceptForm = acceptPanel.getByRole('group', { name: '录入仓库验收' });
    await expect(acceptPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toContainText('待验收');
    await expect(acceptPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toContainText('48 个');
    await expect(acceptForm.getByLabel('待验收批次')).toHaveValue('SHIP-0001');
    await expect(acceptForm.getByLabel('本次验收上限提示')).toContainText('待验收 48 个');
    await acceptForm.getByLabel('本次验收合格数量').fill('46');
    await acceptForm.getByLabel('本次验收残次数量').fill('2');
    await acceptForm.getByRole('button', { name: '确认验收' }).click();
    const szStatus = page.getByRole('status').filter({ hasText: '已确认验收' });
    await expect(szStatus).toBeVisible();
    await expect(szStatus).toContainText('ACC-0001');
    await expect(szStatus).toContainText('SHIP-0001');
    await expect(szStatus).toContainText('深圳仓');
    await expect(szStatus).toContainText('本次验收合格 46 个、残次 2 个');
    await expect(szStatus).toContainText('待处理到货破损差异 DIFF-0001');
    await expect(szStatus).toContainText('增加 ¥634.80');
    await expect(szStatus).toContainText('不写可卖库存');

    // 深圳仓：待验收 0、验收合格 46、待上架 46、残次 2、已验收成本 ¥634.80、可卖仍 0。
    await expect(summaryItem(page, '已实收未验收')).toContainText('0 个');
    await expect(summaryItem(page, '验收合格')).toContainText('46 个');
    await expect(summaryItem(page, '待上架')).toContainText('46 个');
    await expect(summaryItem(page, '上架可卖库存')).toContainText('0 个');
    await expect(summaryItem(page, '残次品')).toContainText('2 个');
    await expect(summaryItem(page, '已验收成本')).toContainText('¥634.80');

    const acceptanceRecords = page.getByLabel('本仓验收记录');
    const szAcceptanceRow = acceptanceRecords.getByRole('row').filter({ hasText: 'ACC-0001' });
    await expect(szAcceptanceRow).toContainText('深圳仓');
    await expect(szAcceptanceRow).toContainText('合格 46 个 · 残次 2 个');
    await expect(szAcceptanceRow).toContainText('吴仓管');
    await expect(szAcceptanceRow).toContainText('仓库');

    const discrepancyPanel = page.getByLabel('本仓待处理到货破损差异');
    const discrepancyRow = discrepancyPanel.getByRole('row').filter({ hasText: 'DIFF-0001' });
    await expect(discrepancyRow).toContainText('到货破损 2 个');
    await expect(discrepancyRow).toContainText('待处理');
    await expect(discrepancyRow).toContainText('来源验收 ACC-0001');
    await expect(discrepancyRow).toContainText('¥27.60');
    await expect(discrepancyPanel).toContainText('不退款、不取消、不补发');

    const bucketPanel = page.getByLabel('本仓库存桶（待上架 / 可卖 / 残次）');
    const szBucketRow = bucketPanel.getByRole('row').filter({ hasText: 'SKU-0001' });
    await expect(szBucketRow).toContainText('46 个');
    await expect(szBucketRow).toContainText('2 个');
    await expect(szBucketRow).toContainText('0 个');

    const movementPanel = page.getByLabel('本仓验收库存流水');
    await expect(movementPanel.getByRole('row').filter({ hasText: 'GOODS_ACCEPTED_QUALIFIED' }))
      .toContainText('+46 个');
    await expect(movementPanel.getByRole('row').filter({ hasText: 'GOODS_ACCEPTED_DEFECTIVE' }))
      .toContainText('+2 个');
    await expect(movementPanel.getByRole('row').filter({ hasText: 'GOODS_ACCEPTED_QUALIFIED' }))
      .toContainText('ACC-0001');

    // 切到义乌仓：只显示发往义乌仓的批次；实收 47 后先尝试超量验收 48 被 409 拒绝且无副作用。
    await contextGroup.getByRole('button', { name: '切换到义乌仓上下文' }).click();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('义乌仓');
    await expect(receiptPanel.getByRole('row').filter({ hasText: 'SHIP-0002' })).toHaveCount(1);
    await expect(receiptPanel.getByRole('row').filter({ hasText: 'SHIP-0001' })).toHaveCount(0);
    await receiptForm.getByLabel('本次实收数量').fill('47');
    await receiptForm.getByRole('button', { name: '确认实收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'RCPT-0002' })).toBeVisible();
    await expect(acceptForm.getByLabel('待验收批次')).toHaveValue('SHIP-0002');
    await expect(acceptForm.getByLabel('本次验收上限提示')).toContainText('待验收 47 个');

    await acceptForm.getByLabel('本次验收合格数量').fill('48');
    await acceptForm.getByLabel('本次验收残次数量').fill('0');
    await acceptForm.getByRole('button', { name: '确认验收' }).click();
    const overError = acceptPanel.getByRole('alert');
    await expect(overError).toBeVisible();
    await expect(overError).toContainText('BATCH_ACCEPTANCE_EXCEEDED');
    await expect(overError).toContainText('409');
    await expect(overError).toContainText('待验收 47 个');
    await expect(overError).toContainText('未写入验收记录');
    await expect(summaryItem(page, '已实收未验收')).toContainText('47 个');
    await expect(summaryItem(page, '验收合格')).toContainText('0 个');
    await expect(summaryItem(page, '待上架')).toContainText('0 个');
    await expect(summaryItem(page, '残次品')).toContainText('0 个');
    await expect(summaryItem(page, '已验收成本')).toContainText('¥0.00');

    // 义乌仓验收 47 全部合格：待验收 0、验收合格 47、待上架 47、残次 0、可卖仍 0、成本 ¥648.60。
    await acceptForm.getByLabel('本次验收合格数量').fill('47');
    await acceptForm.getByLabel('本次验收残次数量').fill('0');
    await acceptForm.getByRole('button', { name: '确认验收' }).click();
    const ywStatus = page.getByRole('status').filter({ hasText: 'ACC-0002' });
    await expect(ywStatus).toBeVisible();
    await expect(ywStatus).toContainText('义乌仓');
    await expect(ywStatus).toContainText('本次验收合格 47 个、残次 0 个');
    await expect(ywStatus).not.toContainText('自动生成待处理到货破损差异');
    await expect(summaryItem(page, '已实收未验收')).toContainText('0 个');
    await expect(summaryItem(page, '验收合格')).toContainText('47 个');
    await expect(summaryItem(page, '待上架')).toContainText('47 个');
    await expect(summaryItem(page, '上架可卖库存')).toContainText('0 个');
    await expect(summaryItem(page, '残次品')).toContainText('0 个');
    await expect(summaryItem(page, '已验收成本')).toContainText('¥648.60');
    await expect(discrepancyPanel.getByRole('row').filter({ hasText: 'DIFF-' })).toHaveCount(0);

    // 采购单详情：独立数量链反映真实验收事实，已验收成本 93 × 13.80 = ¥1,283.40，预付款仍 ¥1,380.00。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const chain = page.getByLabel('采购单独立数量口径');
    for (const [label, value] of [
      ['下单量', '100'],
      ['仓库实收', '95'],
      ['未验收', '0'],
      ['验收合格', '93'],
      ['待上架', '93'],
      ['上架可卖', '0'],
      ['残次', '2'],
      ['已取消未发', '0'],
      ['已结算', '0'],
    ]) {
      await expect(chain.getByLabel(`${label} ${value}`, { exact: true })).toBeVisible();
    }
    await expect(page.getByLabel('采购单已验收成本')).toContainText('¥1283.40');
    const poAcceptancePanel = page.getByLabel('仓库验收与已验收成本');
    await expect(poAcceptancePanel.getByRole('row', { name: /ACC-0001 已验收/ }))
      .toContainText('合格 46 个 · 残次 2 个');
    await expect(poAcceptancePanel.getByRole('row', { name: /ACC-0002 已验收/ }))
      .toContainText('合格 47 个 · 残次 0 个');
    await expect(poAcceptancePanel.getByRole('row').filter({ hasText: 'DIFF-0001' }))
      .toContainText('到货破损 2 个');
    await expect(poAcceptancePanel.getByRole('row').filter({ hasText: 'DIFF-0001' }))
      .toContainText('待处理');
    await expect(poAcceptancePanel).toContainText('93 × ¥13.80 = ¥1283.40');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');
    await expect(page.getByLabel('验收角色提示')).toContainText('只有仓库角色');

    // 验收不触发店铺恢复：店铺仍断货、可卖库存 0、无恢复事件。
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('断货');
    await expect(page.getByLabel('店铺库存状态')).toContainText('0');
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('暂无恢复事件');

    // 财务只读：已验收成本 ¥1283.40，预付款仍 ¥1380.00，展示合格 93 / 待上架 93 / 残次 2。
    await switchTo(page, '财务', '周财务');
    await page.getByRole('link', { name: '财务对账' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(financeRow).toHaveCount(1);
    await expect(financeRow).toContainText('¥1380.00');
    await expect(financeRow).toContainText('¥1283.40');
    await expect(financeRow).toContainText('验收合格 93 个');
    await expect(financeRow).toContainText('待上架 93 个 · 残次 2 个');
    await expect(financeRow).toContainText('93 × ¥13.80 = ¥1283.40');
    await expect(financeRow).toContainText('PREPAY-PO-0001');

    // 审计：两次验收分别记录仓库、批次、合格/残次、操作人与时间；破损差异自动创建也有记录。
    await switchTo(page, '老板', '王老板');
    await page.getByRole('link', { name: '审计事件' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const acceptanceAuditRows = page.getByRole('row').filter({ hasText: 'WAREHOUSE_ACCEPTANCE_RECORDED' });
    await expect(acceptanceAuditRows).toHaveCount(2);
    const szAuditRow = acceptanceAuditRows.filter({ hasText: 'SHIP-0001' });
    await expect(szAuditRow).toContainText('PO-0001');
    await expect(szAuditRow).toContainText('深圳仓');
    await expect(szAuditRow).toContainText('吴仓管');
    await expect(szAuditRow).toContainText('仓库');
    await expect(szAuditRow).toContainText('本次验收合格 46 个、残次 2 个');
    const ywAuditRow = acceptanceAuditRows.filter({ hasText: 'SHIP-0002' });
    await expect(ywAuditRow).toContainText('义乌仓');
    await expect(ywAuditRow).toContainText('本次验收合格 47 个、残次 0 个');
    const discrepancyAuditRows = page.getByRole('row').filter({ hasText: 'DAMAGED_DISCREPANCY_CREATED' });
    await expect(discrepancyAuditRows).toHaveCount(1);
    await expect(discrepancyAuditRows).toContainText('DIFF-0001');
    await expect(discrepancyAuditRows).toContainText('深圳仓');

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });

  test('角色边界与仓库上下文：只有仓库可录入验收，老板/店铺只读，采购/财务无权；义乌仓上下文看不到深圳仓待验收批次', async ({ page }) => {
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
    await shipmentPanel.getByLabel('供应商声明发货量').fill('1');
    await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次 SHIP-0003' }))
      .toBeVisible();

    await switchTo(page, '仓库', '吴仓管');
    await page.getByRole('link', { name: '仓库作业' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('深圳仓');
    const receiptPanel = page.getByLabel('本仓待收货批次');
    const receiptForm = receiptPanel.getByRole('group', { name: '确认仓库实收' });
    await expect(receiptPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(1);
    await receiptForm.getByLabel('本次实收数量').fill('1');
    await receiptForm.getByRole('button', { name: '确认实收' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'RCPT-0003' })).toBeVisible();
    const acceptPanel = page.getByLabel('本仓待验收批次');
    const acceptForm = acceptPanel.getByRole('group', { name: '录入仓库验收' });
    await expect(acceptForm.getByLabel('待验收批次')).toHaveValue('SHIP-0003');
    await expect(acceptPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toContainText('待验收');
    await expect(page.getByRole('note', { name: '仓库验收角色提示' })).toHaveCount(0);

    // 老板、店铺只读；采购、财务无权录入验收：角色提示与禁用原因可见，表单全部禁用。
    for (const identity of [
      { roleLabel: '老板', name: '王老板', readOnly: true },
      { roleLabel: '采购', name: '林采购', readOnly: false },
      { roleLabel: '财务', name: '周财务', readOnly: false },
      { roleLabel: '店铺', name: '苏店长', readOnly: true },
    ]) {
      await switchTo(page, identity.roleLabel, identity.name);
      await page.goto('/warehouse');
      await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
      const roleNote = page.getByLabel('仓库验收角色提示');
      await expect(roleNote).toBeVisible();
      await expect(roleNote).toContainText('只有仓库角色可以录入验收');
      await expect(roleNote).toContainText(identity.roleLabel);
      if (identity.readOnly) {
        await expect(roleNote).toContainText('只读角色');
      } else {
        await expect(roleNote).toContainText('无权录入验收');
        await expect(roleNote).toContainText('不能代替仓库验收');
      }
      const form = page.getByLabel('本仓待验收批次').getByRole('group', { name: '录入仓库验收' });
      await expect(form.getByRole('button', { name: '确认验收' })).toBeDisabled();
      await expect(form.getByLabel('待验收批次')).toBeDisabled();
      await expect(form.getByLabel('本次验收合格数量')).toBeDisabled();
      await expect(form.getByLabel('本次验收残次数量')).toBeDisabled();
      await expect(form.getByLabel('本次验收上限提示')).toContainText('只有仓库角色可以录入验收');
    }

    // 仓库在正确深圳仓上下文：待验收批次可见、表单可用；切到义乌仓后不再看到深圳仓待验收批次。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/warehouse');
    await expect(page.getByLabel('仓库验收角色提示')).toHaveCount(0);
    const form = page.getByLabel('本仓待验收批次').getByRole('group', { name: '录入仓库验收' });
    await expect(form.getByLabel('待验收批次')).toHaveValue('SHIP-0003');
    await expect(form.getByLabel('待验收批次')).toBeEnabled();
    await expect(form.getByLabel('本次验收合格数量')).toBeEnabled();
    await expect(form.getByLabel('本次验收残次数量')).toBeEnabled();
    const contextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });
    await contextGroup.getByRole('button', { name: '切换到义乌仓上下文' }).click();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('义乌仓');
    await expect(acceptPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(0);
    await expect(acceptPanel.getByLabel('仓库验收状态提示')).toBeVisible();
    await expect(acceptPanel.getByLabel('仓库验收状态提示')).toContainText('当前没有待验收批次');
    await contextGroup.getByRole('button', { name: '切换到深圳仓上下文' }).click();
    await expect(acceptPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(1);

    // 仓库在正确上下文验收 1 个合格：成功创建 ACC-0003，待上架 +1，不产生残次差异。
    await form.getByLabel('本次验收合格数量').fill('1');
    await form.getByLabel('本次验收残次数量').fill('0');
    await form.getByRole('button', { name: '确认验收' }).click();
    const status = page.getByRole('status').filter({ hasText: 'ACC-0003' });
    await expect(status).toBeVisible();
    await expect(status).toContainText('SHIP-0003');
    await expect(status).toContainText('深圳仓');
    await expect(status).toContainText('本次验收合格 1 个、残次 0 个');
    await expect(status).not.toContainText('自动生成待处理到货破损差异');
    await expect(acceptPanel.getByRole('row').filter({ hasText: 'SHIP-0003' })).toHaveCount(0);

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});

test.describe('T9 1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('宽屏下验收/待上架/残次/破损差异/库存桶/流水面板完整可用且无横向溢出', async ({ page }) => {
    await page.goto('/warehouse');
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/warehouse');
    const acceptancePanel = page.getByLabel('本仓待验收批次');
    await expect(acceptancePanel).toBeVisible();
    const panelBox = await acceptancePanel.boundingBox();
    expect(panelBox?.width ?? 0).toBeGreaterThan(800);
    const summary = page.getByLabel('本仓实收汇总');
    await expect(summary).toBeVisible();
    await expect(summary.getByRole('listitem').filter({ hasText: '待上架' })).toContainText('47 个');
    await expect(page.getByLabel('本仓验收记录').getByRole('row').filter({ hasText: 'ACC-0001' }))
      .toContainText('合格 46 个 · 残次 2 个');
    await expect(page.getByLabel('本仓验收记录').getByRole('row').filter({ hasText: 'ACC-0003' }))
      .toContainText('合格 1 个 · 残次 0 个');
    await expect(page.getByLabel('本仓待处理到货破损差异').getByRole('row').filter({ hasText: 'DIFF-0001' }))
      .toContainText('到货破损 2 个');
    await expect(page.getByLabel('本仓库存桶（待上架 / 可卖 / 残次）').getByRole('row')
      .filter({ hasText: 'SKU-0001' })).toContainText('46 个');
    await expect(page.getByLabel('本仓验收库存流水').getByRole('row').filter({ hasText: 'ACC-0001' }))
      .toHaveCount(2);
    const contextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });
    await contextGroup.getByRole('button', { name: '切换到义乌仓上下文' }).click();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('义乌仓');
    await expect(page.getByLabel('本仓验收记录').getByRole('row').filter({ hasText: 'ACC-0002' }))
      .toContainText('合格 47 个 · 残次 0 个');
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});
