import path from 'node:path';
import { expect, test, type Locator, type Page } from '@playwright/test';

/**
 * T13 浏览器接缝：驱动后端同源托管的构建前端与重新打包的 jar，使用独立内存库从初始缺货状态出发。
 * 覆盖：老板总览真实数值随主线逐阶段变化（断货 → 在途 → 待处理差异 → 上架在售 → 待退款 → 关闭）、
 * 每个摘要下钻到具体 SKU/采购单/差异/批次/店铺/时间线、采购单详情与全局统一时间线使用同一组 20 条审计事件、
 * 每个事件展示操作人/角色/时间/对象/关键数量/金额依据与来源、跨角色一致、角色/对象过滤、刷新保持、
 * 只读角色与无写操作按钮，以及 1920×1080 视觉基线。
 * 所有业务动作通过界面点击/填写完成，不使用 API 替代用户操作。
 */
const MAIN_OFFER = '962583634459';
const MAIN_IMAGE = path.resolve(
  process.cwd(),
  '../backend/src/main/resources/static/images/1688/962583634459.jpg',
);

const EXPECTED_ACTIONS: Record<string, number> = {
  AI_IMAGE_SEARCH: 1,
  SOURCE_CONFIRMED: 1,
  PURCHASE_ORDER_CREATED: 1,
  SIMULATED_PLATFORM_ORDER_PLACED: 1,
  SIMULATED_PLATFORM_ORDER_PULLED: 1,
  SIMULATED_SUPPLIER_SHIPMENT_DECLARED: 2,
  WAREHOUSE_RECEIPT_CONFIRMED: 2,
  WAREHOUSE_ACCEPTANCE_RECORDED: 2,
  DAMAGED_DISCREPANCY_CREATED: 1,
  WAREHOUSE_LISTING_RECORDED: 2,
  STORE_INVENTORY_RECOVERED: 1,
  SHORT_DISCREPANCY_CREATED: 1,
  DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED: 2,
  SUPPLIER_REFUND_ARRIVAL_CONFIRMED: 1,
  PURCHASE_ORDER_CLOSED: 1,
};

const WRITE_ACTION_BUTTONS =
  /模拟下单|订单拉取|确认退款到账|创建采购单|创建未发差异|确认实收|确认验收|确认上架|处理差异/;

async function expectTimelineActions(scope: Locator, counts: Record<string, number>) {
  for (const [action, count] of Object.entries(counts)) {
    await expect(scope.getByLabel(new RegExp(`${action}$`))).toHaveCount(count);
  }
}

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

async function createMainOrder(page: Page) {
  await page.goto('/purchase-orders/new');
  await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
  await page.getByRole('button', { name: '创建采购单' }).click();
  await expect(page).toHaveURL(/\/purchase-orders\/PO-0001$/);
  await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
}

async function simulatePullAndTwoShipments(page: Page) {
  const platformPanel = page.getByLabel('模拟平台订单与预付款');
  await platformPanel.getByRole('button', { name: '模拟下单' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台为采购单 PO-0001 模拟下单' }))
    .toBeVisible();
  await platformPanel.getByRole('button', { name: '订单拉取' }).click();
  await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台拉取订单 SIM-1688-PO-0001' }))
    .toBeVisible();
  const shipmentPanel = page.getByLabel('模拟供应商分批发货');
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

test.describe.serial('T13 老板总览、下钻与统一时间线', () => {
  test('主场景（上）：初始总览/只读/下钻 → 以图找货 → 货源确认 → 采购单 → 模拟下单/拉取/两批发货 → 在途下钻', async ({ page }) => {
    await page.goto('/overview');
    await expect(page.getByRole('heading', { level: 1, name: '老板总览' })).toBeVisible();

    // 初始：断货 2 天、可卖 0、在途 0、无差异、无待退、0 张采购单、0 条时间线；七阶段桶可下钻。
    const storeCard = page.getByLabel('店铺缺货摘要', { exact: true });
    await expect(storeCard).toContainText('断货');
    await expect(storeCard).toContainText('已断货 2 天');
    await expect(storeCard).toContainText('可卖库存 0 个');
    await expect(storeCard).toContainText('缺货 1 个 SKU');
    const transitCard = page.getByLabel('在途摘要', { exact: true });
    await expect(transitCard).toContainText('在途 0 个');
    await expect(transitCard).toContainText('当前没有在途库存');
    const diffCard = page.getByLabel('待处理差异摘要', { exact: true });
    await expect(diffCard).toContainText('0 条 · 0 个');
    await expect(diffCard).toContainText('¥0.00');
    const refundCard = page.getByLabel('待退款摘要', { exact: true });
    await expect(refundCard).toContainText('待退余额 ¥0.00');
    const stagePanel = page.getByLabel('采购单阶段摘要', { exact: true });
    await expect(stagePanel).toContainText('0 张采购单');
    await expect(stagePanel.getByRole('link', { name: /^阶段 / })).toHaveCount(7);
    await expect(page.getByLabel('统一时间线摘要', { exact: true })).toContainText('0 条审计事件');

    // 只读：老板总览没有任何流程动作按钮。
    await expect(page.getByRole('button', { name: WRITE_ACTION_BUTTONS })).toHaveCount(0);

    // 下钻到店铺与内部 SKU。
    await storeCard.getByRole('link', { name: '查看店铺' }).click();
    await expect(page).toHaveURL(/\/store$/);
    await expect(page.getByRole('heading', { level: 1, name: '店铺库存' })).toBeVisible();
    await expect(page.getByLabel('店铺库存状态')).toContainText('断货');
    await page.getByRole('link', { name: '老板总览' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '老板总览' })).toBeVisible();
    await page.getByLabel('店铺缺货摘要', { exact: true }).getByRole('link', { name: '查看 SKU' }).click();
    await expect(page).toHaveURL(/\/catalog\/skus\/SKU-0001$/);
    await expect(page.getByRole('heading', { level: 1, name: '客户定制款 316 不锈钢卡通吸管保温杯' })).toBeVisible();

    // 采购：以图找货上传主杯子照片 → 人工确认货源（AI 只给候选，不自动采用）。
    await switchTo(page, '采购', '林采购');
    await page.goto('/ai-search');
    await expect(page.getByRole('heading', { level: 1, name: '以图找货' })).toBeVisible();
    // 等待本地模型/索引状态返回，确保页面已就绪（状态未返回时上传会被忽略）。
    await expect(page.getByText('本地模型可用')).toBeVisible();
    await expect(page.locator('input[type="file"]')).toBeEnabled();
    await page.locator('input[type="file"]').setInputFiles(MAIN_IMAGE);
    await expect(page.getByText('识别完成')).toBeVisible({ timeout: 20_000 });
    await expect(page.getByRole('article', { name: '内部 SKU 候选 #1 SKU-0001' })).toBeVisible();
    await expect(page.getByText(/仅为 AI 候选，仍需人工核对确认/)).toBeVisible();
    await confirmSourceInSourcing(page, 'SKU-0001', MAIN_OFFER);

    // 创建采购单：默认主场景 100 个、深圳 50 / 义乌 50。
    await createMainOrder(page);

    // 总览随主线变化：阶段待模拟下单、金额 ¥1,380.00、数量 100；店铺仍断货，无在途/差异/待退。
    await page.goto('/overview');
    const createdStagePanel = page.getByLabel('采购单阶段摘要', { exact: true });
    await expect(createdStagePanel).toContainText('1 张采购单');
    await expect(createdStagePanel).toContainText('未关闭 1 张');
    await expect(createdStagePanel).toContainText('已关闭 0 张');
    await expect(createdStagePanel).toContainText('¥1380.00');
    const simulatedBucket = createdStagePanel.getByRole('link', { name: /^阶段 待模拟下单 / });
    await expect(simulatedBucket).toContainText('1 张');
    await expect(simulatedBucket).toContainText('100 个');
    const orderCard = page.getByRole('listitem', { name: /^采购单 PO-0001 / });
    await expect(orderCard).toContainText('待模拟下单');
    await expect(orderCard).toContainText('¥1380.00');
    await expect(orderCard).toContainText('下单 100 个');
    await expect(orderCard).toContainText('在途 0 个');
    await expect(page.getByLabel('店铺缺货摘要', { exact: true })).toContainText('断货');
    await expect(page.getByLabel('在途摘要', { exact: true })).toContainText('在途 0 个');
    await expect(page.getByLabel('待处理差异摘要', { exact: true })).toContainText('0 条');
    await expect(page.getByLabel('待退款摘要', { exact: true })).toContainText('待退余额 ¥0.00');

    // 下钻到采购单详情：模拟下单、订单拉取与两批模拟发货 48 / 47。
    await orderCard.getByRole('link', { name: '查看采购单详情' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await simulatePullAndTwoShipments(page);

    // 总览：在途 95（两个批次），阶段履约中；店铺仍断货。
    await page.goto('/overview');
    const afterShipTransit = page.getByLabel('在途摘要', { exact: true });
    await expect(afterShipTransit).toContainText('在途 95 个');
    await expect(afterShipTransit).toContainText('2 个批次');
    await expect(afterShipTransit).toContainText('SHIP-0001');
    await expect(afterShipTransit).toContainText('SHIP-0002');
    await expect(afterShipTransit).toContainText('95个在途');
    await expect(page.getByLabel('采购单阶段摘要', { exact: true })
      .getByRole('link', { name: /^阶段 履约中 / })).toContainText('1 张');
    await expect(page.getByLabel('店铺缺货摘要', { exact: true })).toContainText('断货');

    // 下钻到具体批次：采购单详情并定位 SHIP-0001。
    const batchLinks = afterShipTransit.getByRole('link', { name: '下钻到批次' });
    await expect(batchLinks).toHaveCount(2);
    await batchLinks.first().click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0001#batch-SHIP-0001$/);
    await expect(page.getByRole('row').filter({ hasText: 'SHIP-0001' }).first()).toBeVisible();
  });

  test('主场景（下）：两批实收/验收/上架 → 差异/退款到账/关闭，总览逐阶段变化与阶段下钻', async ({ page }) => {
    await page.goto('/overview');
    await expect(page.getByRole('heading', { level: 1, name: '老板总览' })).toBeVisible();
    // 仓库：深圳仓实收 48、验收 46 合格 + 2 残次；义乌仓实收 47、验收 47 合格。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/warehouse');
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
    const szAcceptStatus = page.getByRole('status').filter({ hasText: '已确认验收' });
    await expect(szAcceptStatus).toBeVisible();
    await expect(szAcceptStatus).toContainText('待处理到货破损差异 DIFF-0001');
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

    // 总览：在途归零，待处理差异 1 条 2 个 ¥27.60；尚未上架，店铺仍断货可卖 0。
    await page.goto('/overview');
    const afterAcceptDiff = page.getByLabel('待处理差异摘要', { exact: true });
    await expect(afterAcceptDiff).toContainText('1 条 · 2 个');
    await expect(afterAcceptDiff).toContainText('¥27.60');
    await expect(afterAcceptDiff).toContainText('DIFF-0001');
    await expect(afterAcceptDiff).toContainText('到货破损 2 个');
    await expect(afterAcceptDiff).toContainText('13.80');
    await expect(page.getByLabel('在途摘要', { exact: true })).toContainText('在途 0 个');
    await expect(page.getByLabel('店铺缺货摘要', { exact: true })).toContainText('断货');
    await expect(page.getByLabel('店铺缺货摘要', { exact: true })).toContainText('可卖库存 0 个');
    await expect(page.getByLabel('采购单阶段摘要', { exact: true })
      .getByRole('link', { name: /^阶段 待处理差异 / })).toContainText('1 张');

    // 下钻到具体差异：采购单详情并定位 DIFF-0001。
    await afterAcceptDiff.getByRole('link', { name: '下钻到差异' }).first().click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0001#discrepancy-DIFF-0001$/);
    await expect(page.getByRole('row').filter({ hasText: 'DIFF-0001' }).first()).toBeVisible();

    // 仓库：深圳仓上架 46、义乌仓上架 47 → 全仓可卖 93，店铺恢复在售；破损差异仍待处理。
    await page.goto('/warehouse');
    await expect(page.getByRole('heading', { level: 1, name: '仓库作业' })).toBeVisible();
    const warehouseContextGroup = page.getByRole('group', { name: '当前仓库上下文切换' });
    await warehouseContextGroup.getByRole('button', { name: '切换到深圳仓上下文' }).click();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('深圳仓');
    const listForm = page.getByLabel('本仓待上架批次').getByRole('group', { name: '确认上架' });
    await listForm.getByLabel('本次上架数量').fill('46');
    await listForm.getByRole('button', { name: '确认上架' }).click();
    await expect(page.getByRole('status', { name: '上架结果' })).toContainText('LST-0001');
    await warehouseContextGroup.getByRole('button', { name: '切换到义乌仓上下文' }).click();
    await expect(page.getByLabel('当前仓库上下文', { exact: true })).toContainText('义乌仓');
    await listForm.getByLabel('本次上架数量').fill('47');
    await listForm.getByRole('button', { name: '确认上架' }).click();
    await expect(page.getByRole('status', { name: '上架结果' })).toContainText('LST-0002');

    await page.goto('/overview');
    const storeOnSale = page.getByLabel('店铺缺货摘要', { exact: true });
    await expect(storeOnSale).toContainText('在售');
    await expect(storeOnSale).toContainText('可卖库存 93 个');
    await expect(storeOnSale).toContainText('缺货 0 个 SKU');
    await expect(storeOnSale).toContainText('在售 SKU1 个');
    await expect(page.getByLabel('待处理差异摘要', { exact: true })).toContainText('1 条 · 2 个');
    await expect(page.getByLabel('待处理差异摘要', { exact: true })).toContainText('¥27.60');

    // 采购：创建未发差异 5，并把破损 2 与未发 5 都处理为「退款、不补发」。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const discrepancyPanel = page.getByLabel('未发与破损差异处理');
    await discrepancyPanel.getByLabel('未发差异数量').fill('5');
    await discrepancyPanel.getByRole('button', { name: '创建未发差异' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已创建未发差异 DIFF-0002' })).toBeVisible();
    await discrepancyPanel.getByRole('row').filter({ hasText: 'DIFF-0001' })
      .getByRole('button', { name: '处理差异 DIFF-0001 为退款、不补发' }).click();
    await expect(page.getByRole('status')
      .filter({ hasText: '已将到货破损差异 DIFF-0001 处理为「退款、不补发」' })).toBeVisible();
    await discrepancyPanel.getByRole('row').filter({ hasText: 'DIFF-0002' })
      .getByRole('button', { name: '处理差异 DIFF-0002 为退款、不补发' }).click();
    await expect(page.getByRole('status')
      .filter({ hasText: '已将未发差异 DIFF-0002 处理为「退款、不补发」' })).toBeVisible();

    await page.goto('/overview');
    await expect(page.getByLabel('待处理差异摘要', { exact: true })).toContainText('0 条 · 0 个');
    const afterProcessRefund = page.getByLabel('待退款摘要', { exact: true });
    await expect(afterProcessRefund).toContainText('待退余额 ¥96.60');
    await expect(afterProcessRefund).toContainText('7 个待退款');
    await expect(afterProcessRefund).toContainText('涉及 1 张采购单');
    await expect(afterProcessRefund).toContainText('已处理差异 ¥96.60');
    await expect(page.getByLabel('采购单阶段摘要', { exact: true })
      .getByRole('link', { name: /^阶段 待退款到账 / })).toContainText('1 张');

    // 财务：确认 ¥96.60 退款到账 → 自动关闭；总览待退款归零、阶段已关闭、店铺在售 93。
    await switchTo(page, '财务', '周财务');
    await page.goto('/finance');
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const confirmButton = page.getByRole('button', { name: '确认退款到账 PO-0001' });
    await expect(confirmButton).toBeEnabled();
    await confirmButton.click();
    await expect(page.getByRole('status', { name: '退款到账结果' }))
      .toContainText('已确认采购单 PO-0001 供应商待退退款到账');

    await page.goto('/overview');
    const afterCloseRefund = page.getByLabel('待退款摘要', { exact: true });
    await expect(afterCloseRefund).toContainText('待退余额 ¥0.00');
    await expect(afterCloseRefund).toContainText('0 个待退款');
    await expect(afterCloseRefund).toContainText('涉及 0 张采购单');
    await expect(afterCloseRefund).toContainText('已到账 ¥96.60');
    await expect(page.getByLabel('待处理差异摘要', { exact: true })).toContainText('0 条');
    await expect(page.getByLabel('店铺缺货摘要', { exact: true })).toContainText('在售');
    await expect(page.getByLabel('店铺缺货摘要', { exact: true })).toContainText('可卖库存 93 个');
    const afterCloseStage = page.getByLabel('采购单阶段摘要', { exact: true });
    await expect(afterCloseStage).toContainText('1 张采购单');
    await expect(afterCloseStage).toContainText('已关闭 1 张');
    const closedBucket = afterCloseStage.getByRole('link', { name: /^阶段 已关闭 / });
    await expect(closedBucket).toContainText('1 张');
    await expect(closedBucket).toContainText('¥1380.00');
    const closedOrderCard = page.getByRole('listitem', { name: '采购单 PO-0001 已关闭' });
    await expect(closedOrderCard).toContainText('¥1380.00');
    await expect(closedOrderCard).toContainText('已退款到账 ¥96.60');

    // 阶段摘要下钻：阶段列表真实按 CLOSED 过滤，并显示当前筛选与清除入口。
    await closedBucket.click();
    await expect(page).toHaveURL(/\/purchase-orders\?stage=CLOSED$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单' })).toBeVisible();
    await expect(page.getByLabel('当前阶段筛选')).toContainText('阶段筛选：CLOSED');
    await expect(page.getByRole('row').filter({ hasText: 'PO-0001' }).first()).toBeVisible();
    await page.getByRole('button', { name: '清除阶段筛选' }).click();
    await expect(page.getByLabel('当前阶段筛选')).toHaveCount(0);
    await expect(page.getByRole('row').filter({ hasText: 'PO-0001' }).first()).toBeVisible();
  });

  test('统一时间线：采购单详情与全局同一组 20 条事件、审计字段完整、跨角色一致、过滤与刷新保持', async ({ page }) => {
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await switchTo(page, '老板', '王老板');
    const timelineSection = page.getByLabel('统一时间线', { exact: true });
    await expect(timelineSection).toContainText('20 条审计事件');
    await expectTimelineActions(timelineSection, EXPECTED_ACTIONS);

    // 采购单创建事件：操作人/角色/时间/对象/关键数量/金额依据/来源全部可见。
    const creationEvent = timelineSection.getByLabel(/PURCHASE_ORDER_CREATED$/);
    await expect(creationEvent).toContainText('林采购');
    await expect(creationEvent).toContainText('采购');
    await expect(creationEvent).toContainText('创建采购单');
    await expect(creationEvent).toContainText('对象');
    await expect(creationEvent).toContainText('采购单 PO-0001');
    await expect(creationEvent).toContainText('下单合计');
    await expect(creationEvent).toContainText('100');
    await expect(creationEvent).toContainText('¥1380.00');
    await expect(creationEvent).toContainText('冻结单价');
    await expect(creationEvent).toContainText('962583634459');
    await expect(creationEvent).toContainText('1688-public-seo-2026-12-29');
    await expect(creationEvent).toContainText('金额依据');

    // 以图找货及候选来源：AI 建议标识、候选数量、候选货源真实链接与列表展示价，人工确认前不自动采用。
    const aiEvent = timelineSection.getByLabel(/AI_IMAGE_SEARCH$/);
    await expect(aiEvent).toContainText('林采购');
    await expect(aiEvent).toContainText('AI 建议');
    await expect(aiEvent).toContainText('候选内部 SKU');
    await expect(aiEvent).toContainText('候选 1688 货源');
    await expect(aiEvent).toContainText('¥13.80');
    await expect(aiEvent).toContainText('列表展示价');
    await expect(aiEvent).toContainText('不自动采用');
    await expect(aiEvent.locator('a[href="https://detail.1688.com/offer/962583634459.html"]').first())
      .toBeVisible();

    // 货源确认：人工确认、货源标题/链接/供应商/列表价。
    const confirmedEvent = timelineSection.getByLabel(/SOURCE_CONFIRMED$/);
    await expect(confirmedEvent).toContainText('林采购');
    await expect(confirmedEvent).toContainText('采购人工确认货源');
    await expect(confirmedEvent).toContainText('永康市璟航工贸有限公司');
    await expect(confirmedEvent).toContainText('¥13.80');
    await expect(confirmedEvent).toContainText('所选货源');

    // 模拟平台动作：模拟下单/订单拉取/两批模拟发货（模拟标识、金额、数量、预付款编号）。
    await expect(timelineSection.getByLabel(/SIMULATED_PLATFORM_ORDER_PLACED$/))
      .toContainText('¥1380.00');
    const pulledEvent = timelineSection.getByLabel(/SIMULATED_PLATFORM_ORDER_PULLED$/);
    await expect(pulledEvent).toContainText('平台已付数量');
    await expect(pulledEvent).toContainText('100');
    await expect(pulledEvent).toContainText('¥1380.00');
    await expect(pulledEvent).toContainText('PREPAY-PO-0001');
    await expect(pulledEvent).toContainText('模拟');
    const shipmentEvents = timelineSection.getByLabel(/SIMULATED_SUPPLIER_SHIPMENT_DECLARED$/);
    await expect(shipmentEvents.first()).toContainText('48');
    await expect(shipmentEvents.first()).toContainText('未发余量');
    await expect(shipmentEvents.first()).toContainText('52');
    await expect(shipmentEvents.first()).toContainText('模拟物流');

    // 两批实收、验收、上架与店铺恢复：操作人、角色、数量、成本增量、金额依据与来源。
    const receiptEvents = timelineSection.getByLabel(/WAREHOUSE_RECEIPT_CONFIRMED$/);
    await expect(receiptEvents.first()).toContainText('吴仓管');
    await expect(receiptEvents.first()).toContainText('仓库');
    await expect(receiptEvents.first()).toContainText('本次实收');
    await expect(receiptEvents.first()).toContainText('48');
    await expect(receiptEvents.first()).toContainText('已实收未验收');
    const acceptanceEvent = timelineSection.getByLabel(/WAREHOUSE_ACCEPTANCE_RECORDED$/).first();
    await expect(acceptanceEvent).toContainText('验收合格');
    await expect(acceptanceEvent).toContainText('46');
    await expect(acceptanceEvent).toContainText('残次');
    await expect(acceptanceEvent).toContainText('2');
    await expect(acceptanceEvent).toContainText('¥634.80');
    await expect(acceptanceEvent).toContainText('金额依据');
    await expect(acceptanceEvent).toContainText('验收合格量');
    const listingEvents = timelineSection.getByLabel(/WAREHOUSE_LISTING_RECORDED$/);
    await expect(listingEvents.first()).toContainText('本次上架');
    await expect(listingEvents.first()).toContainText('46');
    await expect(listingEvents.first()).toContainText('全仓可卖');
    const recoveredEvent = timelineSection.getByLabel(/STORE_INVENTORY_RECOVERED$/);
    await expect(recoveredEvent).toContainText('吴仓管');
    await expect(recoveredEvent).toContainText('仓库');
    await expect(recoveredEvent).toContainText('恢复前可卖');
    await expect(recoveredEvent).toContainText('恢复后可卖');
    await expect(recoveredEvent).toContainText('46');
    await expect(recoveredEvent).toContainText('断货 → 在售');
    await expect(recoveredEvent).toContainText('店铺库存恢复');

    // 差异创建/处理、供应商待退、退款到账、采购单关闭。
    const damagedEvent = timelineSection.getByLabel(/DAMAGED_DISCREPANCY_CREATED$/);
    await expect(damagedEvent).toContainText('DIFF-0001');
    await expect(damagedEvent).toContainText('到货破损差异');
    await expect(damagedEvent).toContainText('差异数量');
    await expect(damagedEvent).toContainText('¥27.60');
    const shortEvent = timelineSection.getByLabel(/SHORT_DISCREPANCY_CREATED$/);
    await expect(shortEvent).toContainText('DIFF-0002');
    await expect(shortEvent).toContainText('未发差异数量');
    await expect(shortEvent).toContainText('¥69.00');
    const processedEvents = timelineSection.getByLabel(/DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED$/);
    await expect(processedEvents.first()).toContainText('退款、不补发');
    await expect(processedEvents.first()).toContainText('¥27.60');
    const arrivalEvent = timelineSection.getByLabel(/SUPPLIER_REFUND_ARRIVAL_CONFIRMED$/);
    await expect(arrivalEvent).toContainText('周财务');
    await expect(arrivalEvent).toContainText('财务');
    await expect(arrivalEvent).toContainText('退款数量');
    await expect(arrivalEvent).toContainText('7');
    await expect(arrivalEvent).toContainText('¥96.60');
    await expect(arrivalEvent).toContainText('模拟');
    const closedEvent = timelineSection.getByLabel(/PURCHASE_ORDER_CLOSED$/);
    await expect(closedEvent).toContainText('周财务');
    await expect(closedEvent).toContainText('自动关闭');
    await expect(closedEvent).toContainText('下单合计');
    await expect(closedEvent).toContainText('关闭条件');
    await expect(closedEvent).toContainText('6/6');
    await expect(closedEvent).toContainText('¥1380.00');
    await expect(closedEvent).toContainText('CONFIRM_REFUND_ARRIVAL');

    // 展开原始审计明细：关闭事件记录触发动作等可追溯字段。
    await closedEvent.getByText(/展开审计明细/).click();
    await expect(closedEvent.locator('pre')).toContainText('"triggerAction": "CONFIRM_REFUND_ARRIVAL"');

    // 刷新后状态与时间线保持。
    await page.reload();
    await expect(page.getByLabel('统一时间线', { exact: true })).toContainText('20 条审计事件');
    await expect(page.getByLabel(/PURCHASE_ORDER_CLOSED$/)).toContainText('6/6');

    // 跨角色一致：采购、仓库、财务、老板、店铺看到同一组 20 条事实与时间线，且没有任何写操作按钮。
    const identities = [
      { role: '老板', name: '王老板' },
      { role: '店铺', name: '苏店长' },
      { role: '采购', name: '林采购' },
      { role: '仓库', name: '吴仓管' },
      { role: '财务', name: '周财务' },
    ];
    for (const identity of identities) {
      await switchTo(page, identity.role, identity.name);
      const roleTimeline = page.getByLabel('统一时间线', { exact: true });
      await expect(roleTimeline).toContainText('20 条审计事件');
      await expect(roleTimeline.getByLabel(/PURCHASE_ORDER_CREATED$/)).toContainText('林采购');
      await expect(roleTimeline.getByLabel(/SUPPLIER_REFUND_ARRIVAL_CONFIRMED$/)).toContainText('周财务');
      await expect(roleTimeline.getByLabel(/PURCHASE_ORDER_CLOSED$/)).toContainText('6/6');
      await expect(roleTimeline.getByLabel(/AI_IMAGE_SEARCH$/)).toContainText('不自动采用');
      // 时间线区块本身不提供任何流程动作按钮；采购单详情其他区块的按钮按角色/关闭状态禁用并说明原因。
      await expect(roleTimeline.getByRole('button')).toHaveCount(0);
    }

    // 全局统一时间线：同一组 20 条事件；角色/对象过滤可下钻且不产生新事实，清除后恢复全部核心事实。
    await page.goto('/timeline');
    await expect(page.getByRole('heading', { level: 1, name: '统一时间线' })).toBeVisible();
    const filterPanel = page.getByLabel('统一时间线筛选', { exact: true });
    const eventList = page.getByLabel('时间线事件列表', { exact: true });
    await expect(filterPanel).toContainText('20 条');
    await expectTimelineActions(eventList, EXPECTED_ACTIONS);
    await expect(page.getByRole('button', { name: WRITE_ACTION_BUTTONS })).toHaveCount(0);

    await page.getByLabel('按角色过滤').first().click();
    await page.getByText('仓库（WAREHOUSE）', { exact: true }).first().click();
    await page.getByRole('button', { name: '应用筛选' }).click();
    await expect(page).toHaveURL(/role=WAREHOUSE/);
    await expect(filterPanel).toContainText('8 条');
    await expect(eventList.getByLabel(/WAREHOUSE_RECEIPT_CONFIRMED$/)).toHaveCount(2);
    await expect(eventList.getByLabel(/STORE_INVENTORY_RECOVERED$/)).toHaveCount(1);
    await expect(eventList.getByLabel(/PURCHASE_ORDER_CLOSED$/)).toHaveCount(0);
    await expect(eventList.getByText('吴仓管').first()).toBeVisible();

    await page.getByRole('button', { name: '清除筛选' }).click();
    await expect(filterPanel).toContainText('20 条');
    await expect(eventList.getByLabel(/PURCHASE_ORDER_CLOSED$/)).toHaveCount(1);

    await page.getByLabel('按对象类型过滤').first().click();
    await page.getByText('差异事项（DISCREPANCY_ITEM）', { exact: true }).first().click();
    await page.getByRole('button', { name: '应用筛选' }).click();
    await expect(page).toHaveURL(/objectType=DISCREPANCY_ITEM/);
    await expect(filterPanel).toContainText('4 条');
    await expect(eventList.getByLabel(/DAMAGED_DISCREPANCY_CREATED$/)).toHaveCount(1);
    await expect(eventList.getByLabel(/SHORT_DISCREPANCY_CREATED$/)).toHaveCount(1);
    await expect(eventList.getByLabel(/PURCHASE_ORDER_CLOSED$/)).toHaveCount(0);

    await page.getByRole('button', { name: '清除筛选' }).click();
    await expect(filterPanel).toContainText('20 条');

    await page.getByLabel('按采购单过滤').fill('PO-0001');
    await page.getByRole('button', { name: '应用筛选' }).click();
    await expect(page).toHaveURL(/purchaseOrderId=PO-0001/);
    await expect(filterPanel).toContainText('20 条');
    await expect(eventList.getByLabel(/AI_IMAGE_SEARCH$/)).toHaveCount(1);
    await expect(eventList.getByLabel(/SOURCE_CONFIRMED$/)).toHaveCount(1);
    await expect(page.getByRole('link', { name: '查看采购单 PO-0001' })).toBeVisible();
    await page.reload();
    await expect(page.getByLabel('统一时间线筛选', { exact: true })).toContainText('20 条');
    await expect(page.getByLabel(/PURCHASE_ORDER_CLOSED$/)).toContainText('6/6');
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });

  test.describe('T13 1920×1080 视觉基线', () => {
    test.use({ viewport: { width: 1920, height: 1080 } });

    test('宽屏下老板总览、采购单时间线与全局时间线完整可用且无横向溢出', async ({ page }) => {
      await page.goto('/overview');
      await expect(page.getByRole('heading', { level: 1, name: '老板总览' })).toBeVisible();
      await expect(page.getByLabel('采购单阶段摘要', { exact: true })).toContainText('1 张采购单');
      const panelBox = await page.getByLabel('采购单阶段摘要', { exact: true }).boundingBox();
      expect(panelBox?.width ?? 0).toBeGreaterThan(1200);
      expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
        .toBeLessThanOrEqual(0);

      await page.goto('/purchase-orders/PO-0001#purchase-order-timeline');
      const timelineSection = page.getByLabel('统一时间线', { exact: true });
      await expect(timelineSection).toContainText('20 条审计事件');
      await expect(timelineSection.getByLabel(/PURCHASE_ORDER_CLOSED$/)).toContainText('6/6');
      expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
        .toBeLessThanOrEqual(0);

      await page.goto('/timeline');
      await expect(page.getByRole('heading', { level: 1, name: '统一时间线' })).toBeVisible();
      await expect(page.getByLabel('统一时间线筛选', { exact: true })).toContainText('20 条');
      expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
        .toBeLessThanOrEqual(0);
    });
  });
});
