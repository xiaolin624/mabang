import { expect, test, type Page } from '@playwright/test';

/**
 * T6 浏览器接缝：驱动后端同源托管的构建前端与重新打包的 jar，使用独立内存库从初始状态出发。
 * 覆盖：采购确认货源并创建采购单 → 模拟下单（生成待拉取的模拟平台订单，无预付款）→
 * 订单拉取（模拟视为已支付，只生成一笔预付款 ¥1,380.00，平台已付 100，阶段待发货）→
 * 重复拉取幂等（不生成第二笔预付款、不新增审计）→ 刷新持久化 → 财务对账页/详情读取预付款 →
 * 财务、仓库、老板、店铺不能执行模拟下单或订单拉取 → 审计标注“模拟”与金额 → 店铺仍断货。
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

test.describe('T6 模拟下单、订单拉取与预付款', () => {
  test('主场景：模拟下单生成待拉取平台订单且无预付款→订单拉取模拟视为已支付并只生成一笔 ¥1380.00 预付款→重复拉取幂等→财务可见→审计', async ({ page }) => {
    // 初始：老板只读；采购确认主货源后创建主场景采购单 PO-0001（100 个 / 深圳 50 / 义乌 50）。
    await page.goto('/purchase-orders');
    await expect(page.getByRole('heading', { level: 1, name: '采购单' })).toBeVisible();
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0001', MAIN_OFFER);
    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    await page.getByRole('button', { name: '创建采购单' }).click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0001$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('待模拟下单');
    await expect(page.getByLabel('采购单摘要')).toContainText('¥1380.00');

    const platformPanel = page.getByLabel('模拟平台订单与预付款');
    await expect(platformPanel).toBeVisible();
    const simulateButton = platformPanel.getByRole('button', { name: '模拟下单' });
    const pullButton = platformPanel.getByRole('button', { name: '订单拉取' });
    // 尚未模拟下单：没有平台订单、没有预付款、平台已付 0，不能发货或收货。
    await expect(platformPanel).toContainText('尚未模拟下单');
    await expect(platformPanel.getByLabel('财务视图 预付款')).toContainText('尚未生成预付款');
    await expect(platformPanel.getByLabel('财务视图 预付款')).toContainText('未拉取订单不视为已支付');
    await expect(simulateButton).toBeEnabled();
    await expect(pullButton).toBeDisabled();
    const chain = page.getByLabel('采购单独立数量口径');
    await expect(chain.getByLabel('平台已付量 0', { exact: true })).toBeVisible();
    const boundary = page.getByLabel('发货与收货状态边界');
    await expect(boundary).toContainText('不可发货或收货');
    await expect(boundary).toContainText('尚未模拟下单');

    // 点击“模拟下单”：生成一条待拉取平台订单，不生成预付款、不视为已支付。
    await simulateButton.click();
    const simulateStatus = page.getByRole('status').filter({ hasText: '已在模拟 1688 平台为采购单 PO-0001 模拟下单' });
    await expect(simulateStatus).toBeVisible();
    await expect(simulateStatus).toContainText('不代表真实交易');
    await expect(simulateStatus).toContainText('未生成预付款');
    await expect(page.getByLabel('采购单摘要')).toContainText('待拉取订单');
    await expect(page.getByLabel('采购单摘要')).toContainText('PENDING_ORDER_PULL');
    const platformCard = page.getByLabel('模拟平台订单', { exact: true });
    await expect(platformCard).toBeVisible();
    await expect(platformCard).toContainText('SIM-1688-PO-0001');
    await expect(platformCard.getByLabel('平台订单状态')).toContainText('待拉取');
    await expect(platformCard).toContainText('模拟平台动作');
    await expect(platformCard).toContainText('¥1380.00');
    await expect(platformCard).toContainText('0 / 100 个');
    await expect(platformCard).toContainText('尚未拉取');
    await expect(platformCard).toContainText('待拉取：不视为已支付，不生成预付款');
    await expect(platformPanel.getByLabel('财务视图 预付款')).toContainText('尚未生成预付款');
    await expect(chain.getByLabel('平台已付量 0', { exact: true })).toBeVisible();
    await expect(simulateButton).toBeDisabled();
    await expect(pullButton).toBeEnabled();
    await expect(boundary).toContainText('不可发货或收货');
    await expect(boundary).toContainText('待拉取');
    // 重复模拟下单在界面被禁用（服务端同样拒绝 409）。
    await expect(page.getByText('模拟下单每张采购单仅可执行一次（重复会被拒绝）')).toBeVisible();

    // 刷新页面后仍为待拉取、无预付款（持久化，不是前端临时状态）。
    await page.reload();
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('待拉取订单');
    const reloadedPlatformCard = page.getByLabel('模拟平台订单', { exact: true });
    await expect(reloadedPlatformCard).toContainText('SIM-1688-PO-0001');
    await expect(reloadedPlatformCard.getByLabel('平台订单状态')).toContainText('待拉取');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('尚未生成预付款');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('平台已付量 0', { exact: true }))
      .toBeVisible();

    // 点击“订单拉取”：模拟平台订单视为已支付，平台已付 100，同一事务生成且只生成一笔预付款 ¥1380.00，阶段待发货。
    await page.getByRole('button', { name: '订单拉取' }).click();
    const pullStatus = page.getByRole('status').filter({ hasText: '已在模拟 1688 平台拉取订单 SIM-1688-PO-0001' });
    await expect(pullStatus).toBeVisible();
    await expect(pullStatus).toContainText('不代表真实交易或真实付款');
    await expect(pullStatus).toContainText('预付款 PREPAY-PO-0001 ¥1380.00');
    await expect(pullStatus).toContainText('待发货');
    await expect(page.getByLabel('采购单摘要')).toContainText('待发货');
    await expect(page.getByLabel('采购单摘要')).toContainText('PENDING_SHIPMENT');
    const paidPlatformCard = page.getByLabel('模拟平台订单', { exact: true });
    await expect(paidPlatformCard.getByLabel('平台订单状态')).toContainText('已支付（模拟）');
    await expect(paidPlatformCard).toContainText('100 / 100 个');
    await expect(paidPlatformCard).toContainText('订单已拉取，平台订单视为已支付（模拟）');
    await expect(paidPlatformCard).not.toContainText('尚未拉取');
    await expect(paidPlatformCard).toContainText('林采购');
    const prepaymentPanel = page.getByLabel('财务视图 预付款');
    await expect(prepaymentPanel).toContainText('¥1380.00');
    await expect(prepaymentPanel.getByLabel('预付款金额')).toContainText('¥1380.00');
    await expect(prepaymentPanel).toContainText('PREPAY-PO-0001');
    await expect(prepaymentPanel).toContainText('100 个');
    await expect(prepaymentPanel).toContainText('已记录（模拟）');
    await expect(prepaymentPanel).toContainText('模拟平台动作');
    await expect(prepaymentPanel).toContainText('不代表真实付款');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('平台已付量 100', { exact: true }))
      .toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('仓库实收 0', { exact: true }))
      .toBeVisible();
    await expect(boundary).toContainText('允许后续发货');
    await expect(boundary).toContainText('已拉取');
    await expect(boundary).toContainText('T7');

    // 重复订单拉取（模拟重复点击）：界面仍允许采购再次拉取以验证幂等；不生成第二笔预付款或新增审计。
    await expect(page.getByRole('button', { name: '订单拉取' })).toBeEnabled();
    await page.getByRole('button', { name: '订单拉取' }).click();
    const repeatStatus = page.getByRole('status').filter({ hasText: '本次未重复生成预付款' });
    await expect(repeatStatus).toBeVisible();
    await expect(repeatStatus).toContainText('模拟');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('PREPAY-PO-0001');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('平台已付量 100', { exact: true }))
      .toBeVisible();

    // 审计：模拟下单与订单拉取均记录操作人、角色、时间、金额、平台订单号与“模拟”来源；重复拉取没有新增审计行。
    await page.getByRole('link', { name: '审计事件' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const placedRow = page.getByRole('row').filter({ hasText: 'SIMULATED_PLATFORM_ORDER_PLACED' });
    await expect(placedRow).toHaveCount(1);
    await expect(placedRow).toContainText('模拟下单');
    await expect(placedRow).toContainText('PO-0001');
    await expect(placedRow).toContainText('林采购');
    await expect(placedRow).toContainText('1380.00');
    await expect(placedRow).toContainText('SIMULATED_PLATFORM_ACTION');
    const pulledRow = page.getByRole('row').filter({ hasText: 'SIMULATED_PLATFORM_ORDER_PULLED' });
    await expect(pulledRow).toHaveCount(1);
    await expect(pulledRow).toContainText('订单拉取');
    await expect(pulledRow).toContainText('PO-0001');
    await expect(pulledRow).toContainText('林采购');
    await expect(pulledRow).toContainText('1380.00');
    await expect(pulledRow).toContainText('PREPAY-PO-0001');
    await expect(pulledRow).toContainText('SIMULATED_PLATFORM_ACTION');

    // 财务角色：财务对账页可读取预付款 ¥1380.00 与平台已付 100；财务不能执行模拟下单或订单拉取。
    await switchTo(page, '财务', '周财务');
    await page.getByRole('link', { name: '财务对账' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    await expect(page.getByLabel('财务视图只读提示')).toContainText('财务不能执行模拟下单或订单拉取');
    await expect(page.getByRole('button', { name: '模拟下单' })).toHaveCount(0);
    await expect(page.getByRole('button', { name: '订单拉取' })).toHaveCount(0);
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(financeRow).toHaveCount(1);
    await expect(financeRow).toContainText('永康市璟航工贸有限公司');
    await expect(financeRow).toContainText('¥1380.00');
    await expect(financeRow).toContainText('PREPAY-PO-0001');
    await expect(financeRow).toContainText('100 / 100 个');
    await expect(financeRow).toContainText('已支付（模拟）');
    await expect(financeRow).toContainText('待发货');
    await expect(financeRow).toContainText('已记录（模拟）');
    await expect(financeRow).toContainText('模拟平台动作');
    await page.getByRole('link', { name: '查看采购单' }).first().click();
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥1380.00');
    await expect(page.getByLabel('模拟平台动作角色提示')).toContainText('财务');
    await expect(page.getByLabel('模拟平台动作角色提示')).toContainText('不能执行模拟下单或订单拉取');
    await expect(page.getByRole('button', { name: '模拟下单' })).toBeDisabled();
    await expect(page.getByRole('button', { name: '订单拉取' })).toBeDisabled();

    // 财务视图不改变库存：店铺仍断货、可卖库存 0、无恢复事件。
    await switchTo(page, '店铺', '苏店长');
    await page.getByRole('link', { name: '店铺库存' }).click();
    await expect(page.getByLabel('店铺库存状态')).toContainText('断货');
    await expect(page.getByLabel('店铺库存状态')).toContainText('0');
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('暂无恢复事件');

    // 1366×768 无横向溢出。
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });

  test('角色边界：只有采购可执行模拟下单与订单拉取；财务/仓库/老板/店铺在详情页看到禁用控件与原因，财务仍可读取预付款', async ({ page }) => {
    // T5 起点：采购确认 SKU-0007 货源 867078101893 并创建 PO-0002（2 个 × ¥21.00 = ¥42.00）。
    await page.goto('/sourcing?sku=SKU-0007');
    await switchTo(page, '采购', '林采购');
    await confirmSourceInSourcing(page, 'SKU-0007', '867078101893');
    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    await page.getByLabel('第 1 行货源').selectOption('SKU-0007::867078101893');
    const lineCard = page.getByRole('article', { name: '采购行 #1 表单 SKU-0007 867078101893' });
    await expect(lineCard).toBeVisible();
    await lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' }).fill('2');
    await lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' }).fill('1');
    await lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' }).fill('1');
    await page.getByRole('button', { name: '创建采购单' }).click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0002$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0002' })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('¥42.00');
    await expect(page.getByLabel('采购单摘要')).toContainText('待模拟下单');

    // 未模拟下单时：采购可模拟下单；其他角色按钮禁用并说明只有采购可以执行。
    await switchTo(page, '财务', '周财务');
    await expect(page.getByRole('button', { name: '模拟下单' })).toBeDisabled();
    await expect(page.getByRole('button', { name: '订单拉取' })).toBeDisabled();
    await expect(page.getByLabel('模拟平台动作角色提示')).toContainText('财务');
    await expect(page.getByLabel('模拟平台动作角色提示')).toContainText('不能执行模拟下单或订单拉取');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('尚未生成预付款');

    // 财务对账页看不到未拉取订单的预付款，也未显示已付数量。
    await page.getByRole('link', { name: '财务对账' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const pendingFinanceRow = page.getByRole('row').filter({ hasText: 'PO-0002' });
    await expect(pendingFinanceRow).toHaveCount(1);
    await expect(pendingFinanceRow).toContainText('尚未模拟下单');
    await expect(pendingFinanceRow).toContainText('0 / 2 个');
    await expect(pendingFinanceRow).toContainText('尚未生成');
    await expect(pendingFinanceRow).not.toContainText('PREPAY-PO-0002');

    // 采购执行模拟下单与订单拉取：财务仍被拒绝写入（按钮禁用）。
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.locator('.identity-name').filter({ hasText: '林采购' }).first()).toBeVisible();
    await page.goto('/purchase-orders/PO-0002');
    await page.getByRole('button', { name: '模拟下单' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台为采购单 PO-0002 模拟下单' }))
      .toBeVisible();
    await expect(page.getByLabel('模拟平台订单', { exact: true })).toContainText('SIM-1688-PO-0002');
    await expect(page.getByLabel('模拟平台订单', { exact: true }).getByLabel('平台订单状态')).toContainText('待拉取');
    await page.getByRole('button', { name: '订单拉取' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已在模拟 1688 平台拉取订单 SIM-1688-PO-0002' }))
      .toBeVisible();
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥42.00');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('PREPAY-PO-0002');
    await expect(page.getByLabel('财务视图 预付款')).toContainText('2 个');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('平台已付量 2', { exact: true }))
      .toBeVisible();

    // 老板、店铺为只读角色：按钮禁用并说明只读。
    for (const identity of [
      { roleLabel: '老板', name: '王老板' },
      { roleLabel: '店铺', name: '苏店长' },
    ]) {
      await switchTo(page, identity.roleLabel, identity.name);
      await page.goto('/purchase-orders/PO-0002');
      await expect(page.getByLabel('模拟平台动作角色提示')).toContainText(identity.roleLabel);
      await expect(page.getByLabel('模拟平台动作角色提示')).toContainText('只读');
      await expect(page.getByRole('button', { name: '模拟下单' })).toBeDisabled();
      await expect(page.getByRole('button', { name: '订单拉取' })).toBeDisabled();
      await expect(page.getByLabel('财务视图 预付款')).toContainText('¥42.00');
    }

    // 仓库可写但非采购：按钮禁用并说明无权执行模拟平台写操作。
    await switchTo(page, '仓库', '吴仓管');
    await page.goto('/purchase-orders/PO-0002');
    await expect(page.getByLabel('模拟平台动作角色提示')).toContainText('仓库');
    await expect(page.getByLabel('模拟平台动作角色提示')).toContainText('无权执行模拟平台写操作');
    await expect(page.getByRole('button', { name: '模拟下单' })).toBeDisabled();
    await expect(page.getByRole('button', { name: '订单拉取' })).toBeDisabled();
    await expect(page.getByLabel('财务视图 预付款')).toContainText('¥42.00');

    // 财务对账页可读 ¥42.00 预付款与平台已付 2；财务不能执行模拟平台动作。
    await switchTo(page, '财务', '周财务');
    await page.getByRole('link', { name: '财务对账' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0002' });
    await expect(financeRow).toContainText('¥42.00');
    await expect(financeRow).toContainText('PREPAY-PO-0002');
    await expect(financeRow).toContainText('2 / 2 个');
    await expect(financeRow).toContainText('已记录（模拟）');
    await expect(page.getByRole('button', { name: '模拟下单' })).toHaveCount(0);
    await expect(page.getByRole('button', { name: '订单拉取' })).toHaveCount(0);
  });
});

test.describe('T6 1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('宽屏下采购单详情的模拟平台订单/预付款与财务对账页完整可用且无横向溢出', async ({ page }) => {
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const panel = page.getByLabel('模拟平台订单与预付款');
    await expect(panel).toBeVisible();
    await expect(panel.getByLabel('模拟平台订单', { exact: true })).toContainText('SIM-1688-PO-0001');
    await expect(panel.getByLabel('财务视图 预付款')).toContainText('¥1380.00');
    const panelBox = await panel.boundingBox();
    expect(panelBox?.width ?? 0).toBeGreaterThan(800);
    const chain = page.getByLabel('采购单独立数量口径');
    await expect(chain.getByLabel('平台已付量 100', { exact: true })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);

    await page.goto('/finance');
    await expect(page.getByRole('heading', { level: 1, name: '财务对账' })).toBeVisible();
    const financeRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(financeRow).toContainText('¥1380.00');
    await expect(financeRow).toContainText('已记录（模拟）');
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});
