import { expect, test } from '@playwright/test';

const PRODUCT_NAME = '客户定制款 316 不锈钢卡通吸管保温杯';

/** 独立于服务端实现，按 Asia/Shanghai 当前日期计算期望的“最近 7 个完整日”（不含当日）。 */
function shanghaiDate(offsetDays: number): string {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(new Date());
  const values: Record<string, string> = {};
  parts.forEach((part) => {
    if (part.type !== 'literal') {
      values[part.type] = part.value;
    }
  });
  const date = new Date(Date.UTC(Number(values.year), Number(values.month) - 1, Number(values.day)));
  date.setUTCDate(date.getUTCDate() + offsetDays);
  return date.toISOString().slice(0, 10);
}

test.describe('T4 店铺断货与模拟销量', () => {
  test('店铺页：主杯子真实商品图、模拟销量历史、断货 2 天、可卖库存 0，且无下单/付款/出库动作', async ({ page }) => {
    await page.goto('/store');

    await expect(page.getByRole('heading', { level: 1, name: '店铺库存' })).toBeVisible();
    await page.getByRole('button', { name: '切换到店铺视角' }).click();
    await expect(page.getByText('苏店长')).toBeVisible();
    await expect(page.getByText('马帮模拟店铺').first()).toBeVisible();

    // 店铺状态与可卖库存：只读、内部模拟数据标识，可卖库存 0、已断货 2 天。
    const status = page.getByLabel('店铺库存状态');
    await expect(status).toBeVisible();
    await expect(status).toContainText('断货');
    await expect(status).toContainText('已断货 2 天');
    await expect(status).toContainText('可卖库存');
    await expect(status).toContainText('0');
    await expect(status.getByText('内部模拟数据').first()).toBeVisible();
    await expect(status).toContainText('深圳仓');
    await expect(status).toContainText('义乌仓');

    // 真实商品图来自本地缓存的真实 1688 主货源快照；内部 SKU 为内部目录主数据。
    const product = page.getByLabel('主推商品');
    await expect(product).toBeVisible();
    await expect(product.getByText('真实 1688 快照').first()).toBeVisible();
    await expect(product.getByText('内部目录主数据').first()).toBeVisible();
    await expect(product.getByText(PRODUCT_NAME).first()).toBeVisible();
    await expect(product.getByText('SKU-0001').first()).toBeVisible();
    const image = product.getByRole('img', { name: PRODUCT_NAME }).first();
    await expect(image).toBeVisible();
    await expect.poll(async () => image.evaluate((el) => (el as HTMLImageElement).naturalWidth))
      .toBeGreaterThan(100);
    await expect(product.getByRole('link', { name: /查看货源详情/ })).toBeVisible();
    await expect(product.getByText('永康市璟航工贸有限公司').first()).toBeVisible();

    // 模拟销量历史：7 个完整日依次为 7/7/7/7/7/0/0，总计 35，日均 5.00，不排除断货日。
    const sales = page.getByLabel('模拟销量历史');
    await expect(sales).toBeVisible();
    await expect(sales).toContainText('最近 7 个完整日');
    await expect(sales).toContainText('35');
    await expect(sales).toContainText('5.00');
    await expect(sales).toContainText('不排除断货日');
    await expect(sales.getByText('内部模拟数据').first()).toBeVisible();
    const days = sales.getByRole('listitem');
    await expect(days).toHaveCount(7);
    const expectedQuantities = [7, 7, 7, 7, 7, 0, 0];
    for (let index = 0; index < expectedQuantities.length; index += 1) {
      await expect(days.nth(index)).toContainText(shanghaiDate(index - 7));
      await expect(days.nth(index).getByText(`${expectedQuantities[index]} 个`, { exact: true })).toBeVisible();
    }

    // 店铺库存恢复事件：初始无恢复事件，仅说明首次出现可卖库存时才会记录。
    const recovery = page.getByLabel('店铺库存恢复事件');
    await expect(recovery).toBeVisible();
    await expect(recovery).toContainText('暂无恢复事件');

    // 店铺页不出现它无法执行的下单、付款、出库、发运或拣货按钮。
    await expect(page.getByRole('button', { name: /下单|付款|支付|出库|发运|拣货/ })).toHaveCount(0);

    // 1366×768 下无横向溢出。
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });
});

test.describe('T4 采购补货建议', () => {
  test('补货建议页：主 SKU 建议 100 与公式输入/依据，只有主 SKU 进入当前告警', async ({ page }) => {
    await page.goto('/replenishment');

    await expect(page.getByRole('heading', { level: 1, name: '补货建议' })).toBeVisible();
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.getByText('林采购')).toBeVisible();

    // 只有主内部 SKU 进入当前补货告警。
    await expect(page.getByRole('region', { name: /^补货建议 SKU-/ })).toHaveCount(1);
    const card = page.getByRole('region', { name: '补货建议 SKU-0001' });
    await expect(card).toBeVisible();
    await expect(card).toContainText('SKU-0001');
    await expect(card).toContainText(PRODUCT_NAME);
    await expect(card.getByText('需补货').first()).toBeVisible();
    await expect(card.getByText('内部模拟数据').first()).toBeVisible();
    await expect(card.getByText('真实 1688 快照').first()).toBeVisible();

    const result = card.getByLabel('补货建议结果');
    await expect(result).toContainText('建议补货');
    await expect(result).toContainText('100');

    // 公式输入：日均销量、交期、覆盖天数、可卖库存、已采购未验收入库数量与目标库存全部可见。
    const inputs = card.getByLabel('补货公式输入');
    await expect(inputs).toBeVisible();
    await expect(inputs).toContainText('最近 7 个完整日模拟销量');
    await expect(inputs).toContainText('35');
    await expect(inputs).toContainText('日均销量');
    await expect(inputs).toContainText('5.00');
    await expect(inputs).toContainText('35 ÷ 7 = 5.00');
    await expect(inputs).toContainText('交期天数');
    await expect(inputs).toContainText('7 天');
    await expect(inputs).toContainText('覆盖天数');
    await expect(inputs).toContainText('13 天');
    await expect(inputs).toContainText('可卖库存');
    await expect(inputs).toContainText('0 个');
    await expect(inputs).toContainText('已采购未验收入库数量');
    await expect(inputs).toContainText('目标库存');
    await expect(inputs).toContainText('100 个');
    await expect(inputs).toContainText('内部模拟');
    await expect(inputs).toContainText('不是 1688 平台字段');

    // 公式与展开计算：结果 100 不是黑盒数字。
    const formula = card.getByLabel('补货公式', { exact: true });
    await expect(formula).toContainText(
      'max(0, ceil(日均销量 ×（交期天数 + 覆盖天数）− 可卖库存 − 已采购未验收入库数量))',
    );
    await expect(formula).toContainText('max(0, ceil(5.00 ×（7 + 13）− 0 − 0)) = 100');
    await expect(formula).toContainText('内部模拟交期 7 天');
    await expect(formula).toContainText('不是 1688 平台字段');

    // 补货建议不自动生成采购单。
    await expect(card).toContainText('不会自动生成采购单');
    await expect(page.getByRole('button', { name: /创建采购单|生成采购单/ })).toHaveCount(0);

    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });

  test('采购覆盖：必须填写正整数与原因，成功后原建议/新数量/原因进入审计，刷新保持且不生成采购单', async ({ page }) => {
    await page.goto('/replenishment');
    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.getByText('林采购')).toBeVisible();

    const card = page.getByRole('region', { name: '补货建议 SKU-0001' });
    await expect(card).toBeVisible();
    const quantityInput = card.getByRole('spinbutton', { name: '覆盖补货数量' });
    const reasonInput = card.getByRole('textbox', { name: '覆盖原因' });
    const submit = card.getByRole('button', { name: '提交覆盖数量' });

    // 空原因：服务端 422 错误可见，且不产生覆盖。
    await quantityInput.fill('120');
    await submit.click();
    await expect(card.getByRole('alert')).toContainText('修改补货数量必须填写原因');
    await expect(card.getByRole('alert')).toContainText('REASON_REQUIRED');
    await expect(card.getByLabel('当前补货覆盖')).toHaveCount(0);

    // 非正数数量：服务端 422 错误可见，且不产生覆盖。
    await quantityInput.fill('0');
    await reasonInput.fill('测试非法数量');
    await submit.click();
    await expect(card.getByRole('alert')).toContainText('正整数');
    await expect(card.getByRole('alert')).toContainText('INVALID_REPLENISHMENT_QUANTITY');
    await expect(card.getByLabel('当前补货覆盖')).toHaveCount(0);

    // 合法覆盖：原建议仍为 100，生效数量 120，原因与操作人可见。
    const reason = '下周促销备货，按运营计划上调 20 个。';
    await quantityInput.fill('120');
    await reasonInput.fill(reason);
    await submit.click();
    await expect(card.getByRole('status')).toContainText('已记录补货数量覆盖');
    await expect(card.getByRole('status')).toContainText('原建议 100');
    await expect(card.getByRole('status')).toContainText('新数量 120');
    await expect(card.getByRole('status')).toContainText('不会自动生成采购单');

    const result = card.getByLabel('补货建议结果');
    await expect(result).toContainText('120');
    const override = card.getByLabel('当前补货覆盖');
    await expect(override).toBeVisible();
    await expect(override).toContainText('原建议 100');
    await expect(override).toContainText('120');
    await expect(override).toContainText(reason);
    await expect(override).toContainText('林采购');
    await expect(override).toContainText('采购');
    // 公式与原始建议未被覆盖改变。
    await expect(card.getByLabel('补货公式', { exact: true })).toContainText('= 100');
    await expect(card.getByLabel('补货公式输入')).toContainText('0 个');

    // 刷新页面后同一覆盖仍存在。
    await page.reload();
    const reloadedCard = page.getByRole('region', { name: '补货建议 SKU-0001' });
    await expect(reloadedCard).toBeVisible();
    await expect(reloadedCard.getByLabel('当前补货覆盖')).toContainText(reason);
    await expect(reloadedCard.getByLabel('补货建议结果')).toContainText('120');

    // 审计页可见覆盖动作：原建议、新数量、原因、操作人与角色。
    await page.goto('/audit');
    await expect(page.getByRole('heading', { level: 1, name: '审计事件' })).toBeVisible();
    const auditRow = page.getByRole('row').filter({ hasText: '采购覆盖补货数量' }).first();
    await expect(auditRow).toBeVisible();
    await expect(auditRow).toContainText('SKU-0001');
    await expect(auditRow).toContainText('林采购');
    await expect(auditRow).toContainText('采购');
    await expect(auditRow).toContainText('100');
    await expect(auditRow).toContainText('120');
    await expect(auditRow).toContainText(reason);
  });

  test('老板、店铺只读，仓库与财务无权修改：控件禁用并说明只有采购可以修改', async ({ page }) => {
    await page.goto('/replenishment');
    const card = page.getByRole('region', { name: '补货建议 SKU-0001' });
    await expect(card).toBeVisible();

    const identities = [
      { roleLabel: '老板', name: '王老板', readOnly: true },
      { roleLabel: '店铺', name: '苏店长', readOnly: true },
      { roleLabel: '仓库', name: '吴仓管', readOnly: false },
      { roleLabel: '财务', name: '周财务', readOnly: false },
    ];
    for (const identity of identities) {
      await page.getByRole('button', { name: `切换到${identity.roleLabel}视角` }).click();
      await expect(page.getByText(identity.name)).toBeVisible();
      await expect(card.getByRole('spinbutton', { name: '覆盖补货数量' })).toBeDisabled();
      await expect(card.getByRole('textbox', { name: '覆盖原因' })).toBeDisabled();
      await expect(card.getByRole('button', { name: '提交覆盖数量' })).toBeDisabled();
      const notice = card.getByLabel('只读或无权提示');
      await expect(notice).toBeVisible();
      await expect(notice).toContainText('只有采购');
      await expect(notice).toContainText(identity.roleLabel);
      if (identity.readOnly) {
        await expect(notice).toContainText('只读');
      }
    }
  });
});

test.describe('T4 1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('店铺与补货页在宽屏下无横向溢出且关键内容完整可用', async ({ page }) => {
    await page.goto('/store');
    await expect(page.getByRole('heading', { level: 1, name: '店铺库存' })).toBeVisible();
    await expect(page.getByLabel('店铺库存状态')).toContainText('已断货 2 天');
    await expect(page.getByLabel('模拟销量历史')).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);

    await page.goto('/replenishment');
    await expect(page.getByRole('heading', { level: 1, name: '补货建议' })).toBeVisible();
    const card = page.getByRole('region', { name: '补货建议 SKU-0001' });
    await expect(card).toBeVisible();
    await expect(card.getByLabel('补货公式', { exact: true })).toBeVisible();
    const formulaBox = await card.getByLabel('补货公式', { exact: true }).boundingBox();
    expect(formulaBox?.width ?? 0).toBeGreaterThan(800);
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
      .toBeLessThanOrEqual(0);
  });
});
