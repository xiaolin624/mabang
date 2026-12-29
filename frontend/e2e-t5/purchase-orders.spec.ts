import { expect, test, type Page } from '@playwright/test';

/**
 * T5 浏览器接缝：驱动后端同源托管的构建前端与重新打包的 jar，使用独立内存库从初始状态出发。
 * 覆盖：T3 人工确认货源 → T4 补货建议 100 → 创建采购单（深圳 50 / 义乌 50）→ 冻结价格 ¥13.80 /
 * 总额 ¥1,380.00 → 独立数量链（下单 100，其余 0）与阶段“待模拟下单” → 起订量校验（已知与缺失）→
 * 角色边界 → 审计与补货联动（已采购未验收入库 100、建议 0，店铺仍断货）。
 * 所有动作通过界面点击/填写完成，不使用 API 替代用户操作。
 */
const MAIN_OFFER = '962583634459';
const MAIN_PRODUCT = '客户定制款 316 不锈钢卡通吸管保温杯';

async function switchToPurchaser(page: Page) {
  await page.getByRole('button', { name: '切换到采购视角' }).click();
  await expect(page.locator('.identity-name').filter({ hasText: '林采购' }).first()).toBeVisible();
}

async function confirmSourceInSourcing(page: Page, skuCode: string, offerId: string, rank = 1) {
  await page.goto(`/sourcing?sku=${skuCode}`);
  await expect(page.getByLabel('内部 SKU 比较概览')).toContainText(skuCode);
  const card = page.getByRole('article', { name: `供应商货源 #${rank} ${offerId}` });
  await expect(card).toBeVisible();
  await card.getByRole('button', { name: '确认此货源' }).click();
  await expect(page.getByRole('status').filter({ hasText: `已人工确认内部 SKU ${skuCode}` })).toBeVisible();
}

test.describe('T5 采购单创建与独立数量链', () => {
  test('主场景：人工确认货源→默认补货建议 100→创建采购单→冻结价格/两仓分配/独立数量链/审计/补货联动', async ({ page }) => {
    // 初始：无采购单；老板只读，创建入口禁用并说明原因。
    await page.goto('/purchase-orders');
    await expect(page.getByRole('heading', { level: 1, name: '采购单' })).toBeVisible();
    await expect(page.getByText('暂无采购单')).toBeVisible();
    await expect(page.getByRole('button', { name: '创建采购单' })).toBeDisabled();
    await expect(page.getByLabel('只读或无权提示')).toContainText('只有采购可以创建采购单');
    await expect(page.getByLabel('只读或无权提示')).toContainText('老板');

    // 切换采购后出现创建入口；未确认货源时创建页为空状态并引导到供应商比较页。
    await switchToPurchaser(page);
    await expect(page.getByRole('link', { name: '创建采购单' })).toBeVisible();
    await page.getByRole('link', { name: '创建采购单' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    await expect(page.getByText('暂无可创建采购单的已确认货源')).toBeVisible();
    await expect(page.getByLabel('只读或无权提示')).toHaveCount(0);
    await page.getByRole('link', { name: /去供应商比较页人工确认货源/ }).click();
    await expect(page.getByRole('heading', { level: 1, name: '供应商比较' })).toBeVisible();

    // T3：采购人工确认主货源 962583634459（系统仍不自动确认）。
    const mainCard = page.getByRole('article', { name: `供应商货源 #1 ${MAIN_OFFER}` });
    await expect(mainCard).toBeVisible();
    await mainCard.getByRole('button', { name: '确认此货源' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已人工确认内部 SKU SKU-0001' })).toBeVisible();
    await expect(page.getByLabel('当前已确认货源')).toContainText(MAIN_OFFER);
    await expect(page.getByLabel('当前已确认货源')).toContainText('永康市璟航工贸有限公司');

    // 进入创建页：默认主场景 SKU-0001 / 962583634459 / 数量 100（T4 建议）/ 深圳 50 / 义乌 50。
    await page.getByRole('link', { name: '采购单' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '采购单' })).toBeVisible();
    await page.getByRole('link', { name: '创建采购单' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();

    const supplierPanel = page.getByLabel('采购单供应商与提交边界');
    await expect(supplierPanel).toContainText('永康市璟航工贸有限公司');
    await expect(supplierPanel).toContainText('SUP-0007');
    await expect(supplierPanel).toContainText('一张采购单只对应一个供应商');

    const lineCard = page.getByRole('article', { name: `采购行 #1 表单 SKU-0001 ${MAIN_OFFER}` });
    await expect(lineCard).toBeVisible();
    await expect(lineCard.getByLabel('第 1 行货源')).toHaveValue('SKU-0001::962583634459');
    await expect(lineCard).toContainText(MAIN_PRODUCT);
    // 单价冻结自货源快照且没有可编辑的价格输入。
    await expect(lineCard).toContainText('¥13.80');
    await expect(lineCard).toContainText('不可修改');
    await expect(lineCard.getByRole('spinbutton', { name: /单价|价格/ })).toHaveCount(0);
    await expect(lineCard.getByRole('textbox', { name: /单价|价格/ })).toHaveCount(0);
    await expect(lineCard).toContainText('50个起订');
    await expect(lineCard).toContainText('真实 1688 快照');
    await expect(lineCard).toContainText('1688-public-seo-2026-12-29');
    await expect(lineCard).toContainText('补货建议 100');
    await expect(lineCard.getByRole('link', { name: '1688 原始链接' }))
      .toHaveAttribute('href', 'https://detail.1688.com/offer/962583634459.html');

    // T4 建议 100 由服务端给出：数量只读；仓库分配默认 50 / 50。
    const quantityInput = lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' });
    await expect(quantityInput).toBeDisabled();
    await expect(quantityInput).toHaveValue('100');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' })).toHaveValue('50');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' })).toHaveValue('50');
    await expect(lineCard.getByRole('status')).toContainText('已分配 100 / 下单量 100');
    await expect(lineCard).not.toContainText('各仓分配之和必须等于下单数量（由服务端校验）');

    // 提交创建采购单（采购单号由服务端生成）。
    await page.getByRole('button', { name: '创建采购单' }).click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0001$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const success = page.getByRole('status').filter({ hasText: '已创建采购单 PO-0001' });
    await expect(success).toBeVisible();
    await expect(success).toContainText('不会生成 1688 平台订单');
    await expect(success).toContainText('库存、验收或财务记录');

    // 采购单摘要：供应商、总额 1380.00、阶段 待模拟下单。
    const summary = page.getByLabel('采购单摘要');
    await expect(summary).toContainText('永康市璟航工贸有限公司');
    await expect(summary).toContainText('¥1380.00');
    await expect(summary).toContainText('待模拟下单');
    await expect(summary).toContainText('PENDING_SIMULATED_ORDER');
    await expect(summary).toContainText('服务端派生');

    // 独立数量链：下单量 100，其余口径全部为 0；不显示已发/已收/已验/可卖进度。
    const chain = page.getByLabel('采购单独立数量口径');
    await expect(chain).toBeVisible();
    await expect(chain.getByLabel('下单量 100', { exact: true })).toBeVisible();
    for (const label of [
      '平台已付量 0',
      '供应商声明发货量 0',
      '在途 0',
      '仓库实收 0',
      '验收合格 0',
      '上架可卖 0',
      '残次 0',
      '已取消未发 0',
      '已结算 0',
    ]) {
      await expect(chain.getByLabel(label, { exact: true })).toBeVisible();
    }
    await expect(chain).toContainText('每个口径独立计算、互不覆盖');

    // 采购行：冻结货源标题/供应商/单价/来源快照与两仓分配（深圳 50 / 义乌 50）。
    const detailLine = page.getByLabel(`采购行 #1 SKU-0001 ${MAIN_OFFER}`);
    await expect(detailLine).toBeVisible();
    await expect(detailLine).toContainText(MAIN_PRODUCT);
    await expect(detailLine).toContainText('永康市璟航工贸有限公司');
    await expect(detailLine).toContainText('SUP-0007');
    await expect(detailLine).toContainText('¥13.80');
    await expect(detailLine).toContainText('50个起订');
    await expect(detailLine).toContainText('真实 1688 快照');
    await expect(detailLine).toContainText('1688-public-seo-2026-12-29');
    await expect(detailLine).toContainText('data/raw/1688/chanpin-B1A3CEF1B1AD.html');
    await expect(detailLine).toContainText('JSON-LD');
    await expect(detailLine).toContainText('客户端不能改写');
    await expect(detailLine.getByRole('link', { name: '1688 原始链接' }))
      .toHaveAttribute('href', 'https://detail.1688.com/offer/962583634459.html');
    await expect(detailLine.getByLabel('深圳仓 50 个', { exact: true })).toBeVisible();
    await expect(detailLine.getByLabel('义乌仓 50 个', { exact: true })).toBeVisible();
    const detailImage = detailLine.locator('img[src*="/images/1688/962583634459.jpg"]').first();
    await expect(detailImage).toBeVisible();
    await expect.poll(async () => detailImage.evaluate((el) => (el as HTMLImageElement).naturalWidth))
      .toBeGreaterThan(100);
    // 本行独立数量链同样显示下单 100、其余 0。
    await expect(detailLine.getByLabel('下单量 100', { exact: true })).toBeVisible();
    await expect(detailLine.getByLabel('平台已付量 0', { exact: true })).toBeVisible();

    // 补货建议依据随采购单保存（T4 服务端计算）。
    const replenishmentPanel = page.getByLabel('补货建议与覆盖依据');
    await expect(replenishmentPanel).toBeVisible();
    await expect(replenishmentPanel).toContainText('T4 服务端计算');
    await expect(replenishmentPanel).toContainText('补货建议数量');
    await expect(replenishmentPanel).toContainText('100 个');
    await expect(replenishmentPanel).toContainText('未发生采购数量覆盖');
    await expect(replenishmentPanel).toContainText('max(0, ceil(5.00 ×（7 + 13）− 0 − 0)) = 100');
    await expect(replenishmentPanel).toContainText('已采购未验收入库数量');

    // 刷新页面后同一采购单、冻结价格、分配与数量链保持一致。
    await page.reload();
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('¥1380.00');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('下单量 100', { exact: true }))
      .toBeVisible();
    await expect(page.getByLabel(`采购行 #1 SKU-0001 ${MAIN_OFFER}`)).toContainText('深圳仓');

    // 采购单列表显示阶段、总额与独立数量链摘要。
    await page.getByRole('link', { name: '返回采购单列表' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '采购单' })).toBeVisible();
    const listRow = page.getByRole('row').filter({ hasText: 'PO-0001' });
    await expect(listRow).toBeVisible();
    await expect(listRow).toContainText('永康市璟航工贸有限公司');
    await expect(listRow).toContainText('待模拟下单');
    await expect(listRow).toContainText('100 个');
    await expect(listRow).toContainText('¥1380.00');
    await expect(listRow).toContainText('SKU-0001');

    // 审计可见：创建采购单、操作人/角色、PO-0001、冻结总额与来源。
    await page.getByRole('link', { name: '审计事件' }).click();
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const auditRow = page.getByRole('row').filter({ hasText: 'PURCHASE_ORDER_CREATED' }).first();
    await expect(auditRow).toBeVisible();
    await expect(auditRow).toContainText('创建采购单');
    await expect(auditRow).toContainText('PO-0001');
    await expect(auditRow).toContainText('林采购');
    await expect(auditRow).toContainText('PURCHASER_DECISION');
    await expect(auditRow).toContainText('1380.00');

    // 补货联动：已采购未验收入库 100（服务端计算），建议 0、无需补货；店铺仍断货、可卖 0、无恢复事件。
    await page.getByRole('link', { name: '补货建议' }).click();
    const suggestionCard = page.getByRole('region', { name: '补货建议 SKU-0001' });
    await expect(suggestionCard).toBeVisible();
    await expect(suggestionCard.getByText('无需补货').first()).toBeVisible();
    await expect(suggestionCard.getByLabel('补货建议结果')).toContainText('0');
    const formulaInputs = suggestionCard.getByLabel('补货公式输入');
    const incomingInput = formulaInputs.locator('.formula-input').filter({
      hasText: '已采购未验收入库数量',
    });
    await expect(incomingInput).toContainText('100 个');
    await expect(incomingInput).toContainText('由服务端计算');
    await expect(suggestionCard.getByLabel('补货公式', { exact: true }))
      .toContainText('max(0, ceil(5.00 ×（7 + 13）− 0 − 100)) = 0');

    await page.getByRole('link', { name: '店铺库存' }).click();
    const status = page.getByLabel('店铺库存状态');
    await expect(status).toContainText('断货');
    await expect(status).toContainText('可卖库存');
    await expect(status).toContainText('0');
    await expect(page.getByLabel('店铺库存恢复事件')).toContainText('暂无恢复事件');

    // 1366×768 无横向溢出。
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });

  test('起订量校验：数量 1 低于 SKU-0007 货源起订量 2 被拒绝并说明原因，达到起订量后创建成功', async ({ page }) => {
    await page.goto('/sourcing?sku=SKU-0007');
    await switchToPurchaser(page);
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('SKU-0007');
    const offerCard = page.getByRole('article', { name: '供应商货源 #1 867078101893' });
    await expect(offerCard).toBeVisible();
    await offerCard.getByRole('button', { name: '确认此货源' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已人工确认内部 SKU SKU-0007' })).toBeVisible();

    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    const lineCard = page.getByRole('article', { name: '采购行 #1 表单 SKU-0007 867078101893' });
    await expect(lineCard).toBeVisible();
    await expect(lineCard).toContainText('2个起订');
    await expect(lineCard).toContainText('¥21.00');
    // 未纳入补货告警的 SKU 允许手工数量（默认取已知起订量 2）。
    const quantityInput = lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' });
    await expect(quantityInput).toBeEnabled();
    await expect(quantityInput).toHaveValue('2');
    await quantityInput.fill('1');
    await expect(quantityInput).toHaveValue('1');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' })).toHaveValue('0');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' })).toHaveValue('1');

    // 数量 1 < 起订量 2：服务端 422 拒绝并显示中文原因与稳定错误码；不创建采购单。
    await page.getByRole('button', { name: '创建采购单' }).click();
    const moqError = page.getByRole('alert').filter({ hasText: 'QUANTITY_BELOW_MOQ' });
    await expect(moqError).toBeVisible();
    await expect(moqError).toContainText('起订量');
    await expect(moqError).toContainText('1');
    await expect(moqError).toContainText('2');
    await expect(page).toHaveURL(/\/purchase-orders\/new$/);
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();

    // 调整为满足起订量的 2 个：成功创建，金额由服务端计算（2 × 21.00 = 42.00）。
    await quantityInput.fill('2');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' })).toHaveValue('1');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' })).toHaveValue('1');
    await page.getByRole('button', { name: '创建采购单' }).click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0002$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0002' })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('¥42.00');
    const detailLine = page.getByLabel('采购行 #1 SKU-0007 867078101893');
    await expect(detailLine).toContainText('¥21.00');
    await expect(detailLine).toContainText('2个起订');
    await expect(detailLine.getByLabel('深圳仓 1 个', { exact: true })).toBeVisible();
    await expect(detailLine.getByLabel('义乌仓 1 个', { exact: true })).toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('下单量 2', { exact: true }))
      .toBeVisible();
    await expect(page.getByLabel('补货建议与覆盖依据')).toHaveCount(0);
  });

  test('起订量缺失：平台列表未展示起订量必须显式勾选确认“列表未展示起订量”后才能创建（SKU-0009 / 985478552803）', async ({ page }) => {
    await page.goto('/sourcing?sku=SKU-0009');
    await switchToPurchaser(page);
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('SKU-0009');
    const offerCard = page.getByRole('article', { name: '供应商货源 #1 985478552803' });
    await expect(offerCard).toBeVisible();
    await expect(offerCard).toContainText('平台列表未展示');
    await offerCard.getByRole('button', { name: '确认此货源' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已人工确认内部 SKU SKU-0009' })).toBeVisible();

    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    // 选择已确认的 SKU-0009 货源（未确认/不可用货源不会出现）。
    await page.getByLabel('第 1 行货源').selectOption('SKU-0009::985478552803');
    const lineCard = page.getByRole('article', { name: '采购行 #1 表单 SKU-0009 985478552803' });
    await expect(lineCard).toBeVisible();
    await expect(lineCard).toContainText('平台列表未展示');
    await expect(lineCard).toContainText('已售100+件');
    await expect(lineCard).toContainText('¥7.30');
    await expect(lineCard).toContainText('不推定数字、不用价格补齐');

    const quantityInput = lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' });
    await quantityInput.fill('8');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' })).toHaveValue('4');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' })).toHaveValue('4');

    // 未勾选确认：422 MOQ_CONFIRMATION_REQUIRED，明确说明必须显式确认“列表未展示起订量”。
    await page.getByRole('button', { name: '创建采购单' }).click();
    const ackError = page.getByRole('alert').filter({ hasText: 'MOQ_CONFIRMATION_REQUIRED' });
    await expect(ackError).toBeVisible();
    await expect(ackError).toContainText('平台列表未展示起订量');
    await expect(ackError).toContainText('显式确认');
    await expect(ackError).toContainText('列表未展示起订量');
    await expect(page).toHaveURL(/\/purchase-orders\/new$/);
    const ack = lineCard.getByRole('checkbox', { name: '第 1 行确认：平台列表未展示起订量' });
    await expect(ack).not.toBeChecked();
    await ack.check();
    await expect(ack).toBeChecked();

    // 显式确认后创建成功：金额 8 × 7.30 = 58.40，详情保留缺失起订量口径与已确认状态。
    await page.getByRole('button', { name: '创建采购单' }).click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0003$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0003' })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('¥58.40');
    await expect(page.getByLabel('采购单摘要')).toContainText('永康市锐硕工贸有限公司');
    const detailLine = page.getByLabel('采购行 #1 SKU-0009 985478552803');
    await expect(detailLine).toContainText('平台列表未展示');
    await expect(detailLine).toContainText('已售100+件');
    await expect(detailLine).toContainText('已确认');
    await expect(detailLine).toContainText('¥7.30');
    await expect(detailLine).toContainText('¥58.40');
    await expect(detailLine.getByRole('link', { name: '1688 原始链接' }))
      .toHaveAttribute('href', 'https://detail.1688.com/offer/985478552803.html');
    await expect(page.getByLabel('补货建议与覆盖依据')).toHaveCount(0);

    // 刷新后仍保留缺失起订量的原始文案与确认结果。
    await page.reload();
    await expect(page.getByLabel('采购行 #1 SKU-0009 985478552803')).toContainText('已售100+件');
    await expect(page.getByLabel('采购行 #1 SKU-0009 985478552803')).toContainText('已确认');
  });

  test('角色边界：只有采购可创建；老板/店铺/仓库/财务看到禁用控件与明确说明，但都能只读查看采购单详情', async ({ page }) => {
    await page.goto('/purchase-orders');
    await expect(page.getByRole('heading', { level: 1, name: '采购单' })).toBeVisible();
    // 默认老板只读。
    await expect(page.getByRole('button', { name: '创建采购单' })).toBeDisabled();
    await expect(page.getByLabel('只读或无权提示')).toContainText('只有采购可以创建采购单');
    await expect(page.getByLabel('只读或无权提示')).toContainText('只读');

    const identities = [
      { roleLabel: '店铺', name: '苏店长', readOnly: true },
      { roleLabel: '仓库', name: '吴仓管', readOnly: false },
      { roleLabel: '财务', name: '周财务', readOnly: false },
    ];
    for (const identity of identities) {
      await page.getByRole('button', { name: `切换到${identity.roleLabel}视角` }).click();
      await expect(page.locator('.identity-name').filter({ hasText: identity.name }).first()).toBeVisible();
      await expect(page.getByRole('button', { name: '创建采购单' })).toBeDisabled();
      const notice = page.getByLabel('只读或无权提示');
      await expect(notice).toContainText('只有采购');
      await expect(notice).toContainText(identity.roleLabel);
      if (identity.readOnly) {
        await expect(notice).toContainText('只读');
      }
    }

    // 所有角色仍可只读查看采购单详情与独立数量链。
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('¥1380.00');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('下单量 100', { exact: true }))
      .toBeVisible();

    // 直接进入创建页：表单为只读禁用状态并给出角色说明，不能提交。
    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    await expect(page.getByLabel('只读或无权提示')).toContainText('只有采购可以创建采购单');
    await expect(page.getByRole('button', { name: '创建采购单' })).toBeDisabled();
    const lineCard = page.getByRole('article', { name: /^采购行 #1 表单 / });
    await expect(lineCard).toBeVisible();
    await expect(lineCard.getByRole('combobox', { name: '第 1 行货源' })).toBeDisabled();
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' })).toBeDisabled();
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' })).toBeDisabled();
  });
  test('补货覆盖 → 采购单：在 T4 覆盖数量并填写原因，创建采购单保留覆盖数量与原因且审计可追溯', async ({ page }) => {
    const reason = '浏览器验证：下周促销备货，按运营计划覆盖为 110 个。';
    await page.goto('/replenishment');
    await switchToPurchaser(page);
    const card = page.getByRole('region', { name: '补货建议 SKU-0001' });
    await expect(card).toBeVisible();
    // 主场景 PO-0001 已创建：建议 0、无需补货、没有覆盖。
    await expect(card.getByLabel('补货建议结果')).toContainText('0');
    await expect(card.getByText('无需补货').first()).toBeVisible();
    await card.getByRole('spinbutton', { name: '覆盖补货数量' }).fill('110');
    await card.getByRole('textbox', { name: '覆盖原因' }).fill(reason);
    await card.getByRole('button', { name: '提交覆盖数量' }).click();
    await expect(card.getByRole('status')).toContainText('已记录补货数量覆盖');
    await expect(card.getByLabel('当前补货覆盖')).toContainText(reason);
    await expect(card.getByLabel('当前补货覆盖')).toContainText('110');
    await expect(card.getByLabel('补货建议结果')).toContainText('110');

    // 创建页默认选中主货源 SKU-0001（最新覆盖生效 110），展示覆盖原因；数量只读，分配默认 55 / 55。
    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    const lineCard = page.getByRole('article', { name: `采购行 #1 表单 SKU-0001 ${MAIN_OFFER}` });
    await expect(lineCard).toBeVisible();
    const quantityInput = lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' });
    await expect(quantityInput).toBeDisabled();
    await expect(quantityInput).toHaveValue('110');
    await expect(lineCard).toContainText('采购覆盖');
    await expect(lineCard).toContainText('原建议 0 → 覆盖 110');
    await expect(lineCard.getByLabel('第 1 行补货覆盖原因')).toContainText(reason);
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' })).toHaveValue('55');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' })).toHaveValue('55');

    await page.getByRole('button', { name: '创建采购单' }).click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0004$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0004' })).toBeVisible();
    // 110 × 13.80 = 1518.00，由服务端计算；数量链下单 110、其余 0。
    await expect(page.getByLabel('采购单摘要')).toContainText('¥1518.00');
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('下单量 110', { exact: true }))
      .toBeVisible();
    await expect(page.getByLabel('采购单独立数量口径').getByLabel('平台已付量 0', { exact: true }))
      .toBeVisible();
    const replenishmentPanel = page.getByLabel('补货建议与覆盖依据');
    await expect(replenishmentPanel).toContainText('采购覆盖原因');
    await expect(replenishmentPanel).toContainText(reason);
    await expect(replenishmentPanel).toContainText('原建议 0 个 → 覆盖 110 个');
    await expect(replenishmentPanel).toContainText('林采购');
    const detailLine = page.getByLabel(`采购行 #1 SKU-0001 ${MAIN_OFFER}`);
    await expect(detailLine).toContainText('数量来源：采购覆盖');
    await expect(detailLine.getByLabel('深圳仓 55 个', { exact: true })).toBeVisible();
    await expect(detailLine.getByLabel('义乌仓 55 个', { exact: true })).toBeVisible();

    // 审计可追溯覆盖原因与采购单创建。
    await page.getByRole('link', { name: '审计事件' }).click();
    const auditRow = page.getByRole('row').filter({ hasText: 'PURCHASE_ORDER_CREATED' }).first();
    await expect(auditRow).toBeVisible();
    await expect(auditRow).toContainText('PO-0004');
    await expect(auditRow).toContainText(reason);
    await expect(auditRow).toContainText('PURCHASER_DECISION');
  });
});

test.describe('T5 1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('宽屏下采购单列表、创建页与详情页完整可用且无横向溢出', async ({ page }) => {
    await page.goto('/purchase-orders');
    await expect(page.getByRole('heading', { level: 1, name: '采购单' })).toBeVisible();
    await expect(page.getByRole('row').filter({ hasText: 'PO-0001' })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);

    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);

    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const chain = page.getByLabel('采购单独立数量口径');
    await expect(chain).toBeVisible();
    await expect(chain.getByLabel('下单量 100', { exact: true })).toBeVisible();
    await expect(page.getByLabel('补货建议与覆盖依据')).toBeVisible();
    const chainBox = await chain.boundingBox();
    expect(chainBox?.width ?? 0).toBeGreaterThan(800);
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});
