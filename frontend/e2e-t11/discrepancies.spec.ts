import { expect, test, type Page } from '@playwright/test';

/**
 * T11 浏览器接缝：驱动后端同源托管的构建前端与重新打包的 jar，使用独立内存库从初始状态出发。
 * 主场景：发货 95、验收 46+2 与 47 后，采购为未发 5 创建 SHORT、把破损 2 与未发 5 都处理为「退款、不补发」；
 * 取消 5 后未发余量 0、可收余量 0，残次 2 仍保留在残次品库存桶，已验收成本 ¥1,283.40、预付款 ¥1,380.00 不变；
 * 财务看到供应商待退 ¥96.60 及明细（未发 5、破损 2）与确认退款到账入口，但未确认到账，采购单仍未关闭；
 * 另覆盖角色/状态/超量错误、已处理不可撤回/重复处理、1920×1080 可用且无横向溢出。
 * 所有业务动作通过界面点击/填写完成，不使用 API 替代用户操作。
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

async function createSku7Order(page: Page, purchaseOrderId: string) {
  await page.goto('/purchase-orders/new');
  await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
  await page.getByLabel('第 1 行货源').selectOption(`SKU-0007::${SKU7_OFFER}`);
  const lineCard = page.getByRole('article', { name: `采购行 #1 表单 SKU-0007 ${SKU7_OFFER}` });
  await expect(lineCard).toBeVisible();
  await lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' }).fill('2');
  await lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' }).fill('2');
  await lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' }).fill('0');
  await page.getByRole('button', { name: '创建采购单' }).click();
  await expect(page).toHaveURL(new RegExp(`/purchase-orders/${purchaseOrderId}$`));
  await expect(page.getByRole('heading', { level: 1, name: `采购单 ${purchaseOrderId}` })).toBeVisible();
}

async function simulatePullAndShipOne(page: Page, purchaseOrderId: string) {
  const platformPanel = page.getByLabel('模拟平台订单与预付款');
  await platformPanel.getByRole('button', { name: '模拟下单' }).click();
  await expect(page.getByRole('status').filter({ hasText: `已在模拟 1688 平台为采购单 ${purchaseOrderId} 模拟下单` }))
    .toBeVisible();
  await platformPanel.getByRole('button', { name: '订单拉取' }).click();
  await expect(page.getByRole('status').filter({ hasText: `已在模拟 1688 平台拉取订单 SIM-1688-${purchaseOrderId}` }))
    .toBeVisible();
  const shipmentPanel = page.getByLabel('模拟供应商分批发货');
  await expect(shipmentPanel.getByLabel('发货目的仓库')).toHaveValue('WH-SZ');
  await shipmentPanel.getByLabel('供应商声明发货量').fill('1');
  await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次' })).toBeVisible();
}

function summaryItem(page: Page, label: string) {
  return page.getByLabel('本仓实收汇总').getByRole('listitem').filter({ hasText: label });
}

test.describe.serial('T11 未发与破损差异：退款不补发', () => {
  test('主场景：未发 5 与破损 2 处理为退款不补发 → 取消 5 → 可收余量 0 / 待退 96.60 / 采购单未关闭 → 财务只读 / 审计', async ({ page }) => {
    await page.goto('/purchase-orders');
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0001', MAIN_OFFER);
    await createMainOrderAndTwoShipments(page);
    await receiveAndAcceptMainOrder(page);

    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();

    const diffPanel = page.getByLabel('未发与破损差异处理');
    const diffSummary = page.getByLabel('差异汇总');
    await expect(diffPanel).toBeVisible();
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('5 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '已取消未发' })).toContainText('0 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '供应商待退' })).toContainText('¥0.00');
    const chain = page.getByLabel('采购单独立数量口径');
    await expect(chain.getByLabel('未发余量 5', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('已取消未发 0', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('残次 2', { exact: true })).toBeVisible();

    const damagedRow = diffPanel.getByRole('row').filter({ hasText: 'DIFF-0001' });
    await expect(damagedRow).toContainText('到货破损 2 个');
    await expect(damagedRow).toContainText('待处理');
    await expect(damagedRow).toContainText('¥27.60');
    await expect(damagedRow).toContainText('来源验收 ACC-0001');

    // 超未发余量创建 SHORT 5+1 被 409 拒绝且无副作用。
    await diffPanel.getByLabel('未发差异数量').fill('6');
    await diffPanel.getByRole('button', { name: '创建未发差异' }).click();
    const overError = diffPanel.getByRole('alert');
    await expect(overError).toBeVisible();
    await expect(overError).toContainText('UNSHIPPED_QUANTITY_EXCEEDED');
    await expect(overError).toContainText('409');
    await expect(overError).toContainText('未发余量 5 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '待处理差异' })).toContainText('1 条');
    await expect(diffPanel.getByRole('row').filter({ hasText: 'DIFF-0002' })).toHaveCount(0);

    // 为未发 5 创建 SHORT：待处理，不立即取消、不立即形成待退。
    await diffPanel.getByLabel('未发差异数量').fill('5');
    await diffPanel.getByRole('button', { name: '创建未发差异' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已创建未发差异 DIFF-0002' })).toBeVisible();
    const shortRow = diffPanel.getByRole('row').filter({ hasText: 'DIFF-0002' });
    await expect(shortRow).toContainText('未发 5 个');
    await expect(shortRow).toContainText('待处理');
    await expect(shortRow).toContainText('¥69.00');
    await expect(shortRow).toContainText('尚未形成供应商待退');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '待处理差异' })).toContainText('2 条');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '已取消未发' })).toContainText('0 个');
    await expect(chain.getByLabel('已取消未发 0', { exact: true })).toBeVisible();
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '供应商待退' })).toContainText('¥0.00');

    // 处理破损 2 为退款、不补发：待退 27.60，残次品仍 2、库存流水不增加、未发 5 仍待处理。
    await damagedRow.getByRole('button', { name: '处理差异 DIFF-0001 为退款、不补发' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已将到货破损差异 DIFF-0001 处理为「退款、不补发」' }))
      .toBeVisible();
    await expect(damagedRow).toContainText('已处理（退款、不补发）');
    await expect(damagedRow).toContainText('已处理（不可撤回）');
    await expect(damagedRow.getByRole('button')).toHaveCount(0);
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '供应商待退' })).toContainText('¥27.60');
    await expect(chain.getByLabel('残次 2', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('已取消未发 0', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('未发余量 5', { exact: true })).toBeVisible();

    // 处理未发 5 为退款、不补发：取消 5，未发余量 0、待退 96.60，其他口径不倒改。
    await shortRow.getByRole('button', { name: '处理差异 DIFF-0002 为退款、不补发' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已将未发差异 DIFF-0002 处理为「退款、不补发」' }))
      .toBeVisible();
    await expect(shortRow).toContainText('已处理（退款、不补发）');
    await expect(shortRow).toContainText('已确认供应商待退 ¥69.00');
    await expect(shortRow).toContainText('已处理（不可撤回）');
    await expect(shortRow.getByRole('button')).toHaveCount(0);
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('0 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '已取消未发' })).toContainText('5 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '待处理差异' })).toContainText('0 条');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '供应商待退' })).toContainText('¥96.60');
    await expect(chain.getByLabel('未发余量 0', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('已取消未发 5', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('仓库实收 95', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('验收合格 93', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('残次 2', { exact: true })).toBeVisible();
    await expect(chain.getByLabel('在途 0', { exact: true })).toBeVisible();
    await expect(page.getByLabel('模拟发货汇总').getByRole('listitem').filter({ hasText: '未发余量' }))
      .toContainText('0 个');
    await expect(page.getByLabel('采购单已验收成本')).toContainText('¥1283.40');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');
    await expect(page.getByRole('button', { name: /撤回/ })).toHaveCount(0);

    // 仓库侧：可收余量 0、残次品仍 2、验收合格仍 93（分仓 46/47），差异处理不新增库存流水。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/warehouse');
    await page.getByRole('group', { name: '当前仓库上下文切换' })
      .getByRole('button', { name: '切换到深圳仓上下文' }).click();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('深圳仓');
    await expect(summaryItem(page, '残次品')).toContainText('2 个');
    await expect(summaryItem(page, '验收合格')).toContainText('46 个');
    await expect(summaryItem(page, '上架可卖库存')).toContainText('0 个');
    const warehouseDiffRow = page.getByLabel('本仓待处理到货破损差异').getByRole('row').filter({ hasText: 'DIFF-0001' });
    await expect(warehouseDiffRow).toContainText('已处理（退款、不补发）');
    await expect(warehouseDiffRow).toContainText('供应商待退 ¥27.60');
    await expect(page.getByLabel('本仓验收库存流水').getByRole('row').filter({ hasText: 'ACC-0001' }))
      .toHaveCount(2);
    const szReceivedRow = page.getByLabel('本仓实收未验收').getByRole('row').filter({ hasText: 'SHIP-0001' });
    await expect(szReceivedRow).toContainText('未验收 0 个');
    await expect(page.getByLabel('本仓待收货批次').getByRole('row').filter({ hasText: 'SHIP-0001' }))
      .toHaveCount(0);

    // 店铺仍断货、可卖 0：未发取消与差异处理不倒改可卖或店铺恢复。
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('断货');
    await expect(page.getByLabel('店铺库存状态')).toContainText('0');
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('暂无恢复事件');

    // 财务：待退 ¥96.60 及明细（未发 5、破损 2），采购单未关闭；确认到账按钮可见但本测试不确认（T12 覆盖确认）。
    await switchTo(page, '财务', '周财务');
    await page.getByRole('link', { name: '财务对账' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(financeRow).toHaveCount(1);
    await expect(financeRow).toContainText('¥96.60');
    await expect(financeRow).toContainText('待退 7 个');
    await expect(financeRow).toContainText('未发 5 个：5 × ¥13.80 = ¥69.00');
    await expect(financeRow).toContainText('到货破损 2 个：2 × ¥13.80 = ¥27.60');
    await expect(financeRow).toContainText('采购单未关闭');
    await expect(financeRow).toContainText('尚未确认退款到账');
    await expect(financeRow).toContainText('待退款到账');
    await expect(financeRow).toContainText('¥1380.00');
    await expect(financeRow).toContainText('¥1283.40');
    await expect(page.getByRole('button', { name: '确认退款到账 PO-0001' })).toBeVisible();
    await expect(page.getByRole('button', { name: '确认退款到账 PO-0001' })).toBeEnabled();

    // 审计：SHORT 创建与两类差异处理都记录采购操作人、角色与来源摘要。
    await switchTo(page, '老板', '王老板');
    await page.getByRole('link', { name: '审计事件' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const shortCreateRows = page.getByRole('row').filter({ hasText: 'SHORT_DISCREPANCY_CREATED' });
    await expect(shortCreateRows).toHaveCount(1);
    await expect(shortCreateRows).toContainText('DIFF-0002');
    await expect(shortCreateRows).toContainText('林采购');
    const processedRows = page.getByRole('row').filter({ hasText: 'DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED' });
    await expect(processedRows).toHaveCount(2);
    await expect(processedRows.filter({ hasText: 'DIFF-0001' })).toContainText('退款、不补发');
    await expect(processedRows.filter({ hasText: 'DIFF-0002' })).toContainText('取消');
    await expect(processedRows.filter({ hasText: 'DIFF-0002' })).toContainText('林采购');

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });

  test('角色/状态/超量/已处理：非采购不可创建或处理（403 提示），发货前被拒绝，已处理不可撤回，重复创建超未发被拒', async ({ page }) => {
    await page.goto('/purchase-orders');
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0007', SKU7_OFFER);
    await createSku7Order(page, 'PO-0002');

    // 发货前：可读但未发差异创建被状态阻止。
    const platformPanel = page.getByLabel('模拟平台订单与预付款');
    await platformPanel.getByRole('button', { name: '模拟下单' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台为采购单 PO-0002 模拟下单' }))
      .toBeVisible();
    await platformPanel.getByRole('button', { name: '订单拉取' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台拉取订单 SIM-1688-PO-0002' }))
      .toBeVisible();
    const diffPanel = page.getByLabel('未发与破损差异处理');
    const diffSummary = page.getByLabel('差异汇总');
    await expect(diffPanel.getByLabel('未发差异状态提示')).toContainText('发货前不能创建未发差异');
    await expect(diffPanel.getByRole('button', { name: '创建未发差异' })).toBeDisabled();
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('2 个');

    // 发货 1 后未发余量 1。
    const shipmentPanel = page.getByLabel('模拟供应商分批发货');
    await shipmentPanel.getByLabel('供应商声明发货量').fill('1');
    await shipmentPanel.getByRole('button', { name: '创建模拟发货批次' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已创建模拟供应商发货批次' })).toBeVisible();
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('1 个');

    // 其他角色：只读提示、创建表单禁用；老板/店铺为只读角色，仓库/财务无权差异写操作。
    for (const identity of [
      { roleLabel: '老板', name: '王老板', readOnly: true },
      { roleLabel: '仓库', name: '吴仓管', readOnly: false },
      { roleLabel: '财务', name: '周财务', readOnly: false },
      { roleLabel: '店铺', name: '苏店长', readOnly: true },
    ]) {
      await switchTo(page, identity.roleLabel, identity.name);
      await page.goto('/purchase-orders/PO-0002');
      const panel = page.getByLabel('未发与破损差异处理');
      const roleNote = panel.getByLabel('差异处理角色提示');
      await expect(roleNote).toBeVisible();
      await expect(roleNote).toContainText('只有采购');
      await expect(roleNote).toContainText(identity.roleLabel);
      await expect(roleNote).toContainText(identity.readOnly ? '只读角色' : '无权执行差异写操作');
      await expect(panel.getByRole('button', { name: '创建未发差异' })).toBeDisabled();
      await expect(panel.getByLabel('未发差异采购行')).toBeDisabled();
      await expect(panel.getByLabel('未发差异数量')).toBeDisabled();
    }

    // 采购：超未发 2 被 409 拒绝；创建 1 成功。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0002');
    const panel = page.getByLabel('未发与破损差异处理');
    await panel.getByLabel('未发差异数量').fill('2');
    await panel.getByRole('button', { name: '创建未发差异' }).click();
    const overError = panel.getByRole('alert');
    await expect(overError).toContainText('UNSHIPPED_QUANTITY_EXCEEDED');
    await expect(overError).toContainText('409');
    await expect(panel.getByRole('row').filter({ hasText: 'DIFF-' })).toHaveCount(0);
    await panel.getByLabel('未发差异数量').fill('1');
    await panel.getByRole('button', { name: '创建未发差异' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已创建未发差异' })).toBeVisible();
    const shortRow = panel.getByRole('row').filter({ hasText: '未发 1 个' });
    await expect(shortRow).toContainText('待处理');

    // 待处理 SHORT 预占 1：未发余量仍为 1（不是已取消），可创建未发差异余量 0，重复创建被界面禁用。
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '待处理预占（PENDING SHORT）' }))
      .toContainText('1 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '可创建未发差异余量（扣除预占）' }))
      .toContainText('0 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('1 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '已取消未发' })).toContainText('0 个');
    await expect(panel.getByRole('button', { name: '创建未发差异' })).toBeDisabled();
    await expect(panel.getByLabel('未发差异状态提示')).toContainText('待处理（PENDING）未发差异预占');
    await expect(panel.getByLabel('未发差异状态提示')).toContainText('不是已取消未发');
    await expect(panel.getByLabel('未发差异上限提示')).toContainText('可创建未发差异余量 0 个');
    const shipmentPanelAfterShort = page.getByLabel('模拟供应商分批发货');
    await expect(shipmentPanelAfterShort.getByLabel('模拟发货汇总')
      .getByRole('listitem').filter({ hasText: '待处理 SHORT 预占（PENDING，尚未取消）' })).toContainText('1 个');
    await expect(shipmentPanelAfterShort.getByLabel('模拟发货汇总')
      .getByRole('listitem').filter({ hasText: '可继续发货余量' })).toContainText('0 个');
    await expect(shipmentPanelAfterShort.getByLabel('发货状态提示'))
      .toContainText('待处理（PENDING）未发差异预占');
    await expect(shipmentPanelAfterShort.getByLabel('发货状态提示')).toContainText('不是已取消未发');
    await expect(shipmentPanelAfterShort.getByRole('button', { name: '创建模拟发货批次' })).toBeDisabled();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('未发余量 1', { exact: true })).toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('已取消未发 0', { exact: true })).toBeVisible();

    // 仓库角色下处理按钮禁用（即使能看到该行）。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/purchase-orders/PO-0002');
    const warehousePanel = page.getByLabel('未发与破损差异处理');
    const warehouseShortRow = warehousePanel.getByRole('row').filter({ hasText: '未发 1 个' });
    await expect(warehouseShortRow.getByRole('button', { name: '处理为退款、不补发' })).toBeDisabled();
    await expect(warehouseShortRow).toContainText('仅采购可处理差异');

    // 采购处理该 SHORT：成功后已处理不可撤回，未发余量 0、已取消未发 1，待退按冻结单价计算。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0002');
    const purchaserPanel = page.getByLabel('未发与破损差异处理');
    const purchaserShortRow = purchaserPanel.getByRole('row').filter({ hasText: 'DIFF-' });
    await expect(purchaserShortRow).toHaveCount(1);
    await expect(purchaserShortRow).toContainText('未发 1 个');
    await purchaserShortRow.getByRole('button', { name: /处理差异 DIFF-\d+ 为退款、不补发/ }).click();
    await expect(page.getByRole('status').filter({ hasText: '已将未发差异' })).toBeVisible();
    await expect(purchaserShortRow).toContainText('已处理（退款、不补发）');
    await expect(purchaserShortRow).toContainText('已处理（不可撤回）');
    await expect(purchaserShortRow.getByRole('button')).toHaveCount(0);
    await expect(page.getByRole('button', { name: /撤回/ })).toHaveCount(0);
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('0 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '已取消未发' })).toContainText('1 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '待处理差异' })).toContainText('0 条');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '待处理预占（PENDING SHORT）' }))
      .toContainText('0 个');
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '可创建未发差异余量（扣除预占）' }))
      .toContainText('0 个');
    await expect(purchaserPanel.getByLabel('未发差异状态提示')).toContainText('未发余量为 0');
    const shipmentPanelAfterProcess = page.getByLabel('模拟供应商分批发货');
    await expect(shipmentPanelAfterProcess.getByLabel('模拟发货汇总')
      .getByRole('listitem').filter({ hasText: '待处理 SHORT 预占（PENDING，尚未取消）' })).toContainText('0 个');
    await expect(shipmentPanelAfterProcess.getByLabel('发货状态提示')).toContainText('未发余量为 0');
    await expect(shipmentPanelAfterProcess.getByRole('button', { name: '创建模拟发货批次' })).toBeDisabled();

    // 取消后未发余量为 0：界面阻止再次创建 SHORT，不产生重复待退/差异。
    const supplierPendingBefore = await diffSummary
      .getByRole('listitem').filter({ hasText: '供应商待退' }).textContent();
    await expect(purchaserPanel.getByRole('button', { name: '创建未发差异' })).toBeDisabled();
    await expect(purchaserPanel.getByLabel('未发差异状态提示')).toContainText('未发余量为 0');
    await expect(purchaserPanel.getByRole('row').filter({ hasText: 'DIFF-' })).toHaveCount(1);
    await expect(diffSummary.getByRole('listitem').filter({ hasText: '供应商待退' }))
      .toHaveText(supplierPendingBefore ?? '');

    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });

  test.describe('T11 1920×1080 视觉基线', () => {
    test.use({ viewport: { width: 1920, height: 1080 } });

    test('宽屏下差异区/未发创建/退款不补发处理/待退汇总完整可用且无横向溢出', async ({ page }) => {
      await page.goto('/purchase-orders');
      await switchTo(page, '采购', '林采购');
      await createSku7Order(page, 'PO-0003');
      await simulatePullAndShipOne(page, 'PO-0003');
      await page.goto('/purchase-orders/PO-0003');
      await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0003' })).toBeVisible();
      const diffPanel = page.getByLabel('未发与破损差异处理');
      await expect(diffPanel).toBeVisible();
      const panelBox = await diffPanel.boundingBox();
      expect(panelBox?.width ?? 0).toBeGreaterThan(800);
      const diffSummary = page.getByLabel('差异汇总');
      await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('1 个');
      await diffPanel.getByLabel('未发差异数量').fill('1');
      await diffPanel.getByRole('button', { name: '创建未发差异' }).click();
      await expect(page.getByRole('status').filter({ hasText: '已创建未发差异' })).toBeVisible();
      const shortRow = diffPanel.getByRole('row').filter({ hasText: 'DIFF-' });
      await expect(shortRow).toHaveCount(1);
      await expect(shortRow).toContainText('未发 1 个');
      await expect(shortRow).toContainText('待处理');
      await shortRow.getByRole('button', { name: /处理差异 DIFF-\d+ 为退款、不补发/ }).click();
      await expect(page.getByRole('status').filter({ hasText: '已将未发差异' })).toBeVisible();
      await expect(shortRow).toContainText('已处理（退款、不补发）');
      await expect(diffSummary.getByRole('listitem').filter({ hasText: '未发余量' })).toContainText('0 个');
      await expect(diffSummary.getByRole('listitem').filter({ hasText: '已取消未发' })).toContainText('1 个');
      await expect(diffSummary.getByRole('listitem').filter({ hasText: '待处理差异' })).toContainText('0 条');
      await expect(page.getByLabel('采购单独立数量口径').getByLabel('已取消未发 1', { exact: true }))
        .toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
        .toBeLessThanOrEqual(0);
    });
  });
});
