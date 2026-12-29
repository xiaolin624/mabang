import { expect, test, type Page } from '@playwright/test';
import fs from 'node:fs';
import path from 'node:path';

/**
 * T15 补足 T14 的浏览器测试缺口（此前只有 API 测试）：
 *   1. 刷新快照后历史采购单的冻结值（标题、供应商、单价、数量、来源快照、总额）保持不变；
 *   2. 新快照中缺失而停用的货源不能用于新采购，创建页明确列为不可用且创建接口返回 409。
 *
 * 独立 Java 进程与内存 H2（e2e profile，确定性 AI）；先在界面人工确认并创建 PO-0001，
 * 再改确认即将被停用的货源 1055156460227，随后通过受控运维入口导入刷新快照。
 * 历史采购单的验收在浏览器只读页面直接断言；停用货源的接口 409 由浏览器上下文的请求触发。
 */
const OPS_TOKEN = 'local-demo-ops-token';
const NEW_SNAPSHOT_ID = '1688-public-seo-2026-12-30-t15-history';
const NEW_OFFER_ID = '9990000000200';
const MAIN_OFFER = '962583634459';
const DEACTIVATED_OFFER = '1055156460227';

async function switchTo(page: Page, roleLabel: string, name: string) {
  await page.getByRole('button', { name: `切换到${roleLabel}视角` }).click();
  await expect(page.locator('.identity-name').filter({ hasText: name }).first()).toBeVisible();
}

function buildRefreshedSnapshot() {
  const file = path.join(process.cwd(), '..', 'data', 'snapshots', '1688-offers.json');
  const snapshot = JSON.parse(fs.readFileSync(file, 'utf8'));
  snapshot.snapshotId = NEW_SNAPSHOT_ID;
  snapshot.capturedAt = '2026-12-30T10:00:00+08:00';
  const offers: any[] = snapshot.offers;
  for (const offer of offers) {
    offer.provenance.capturedAt = snapshot.capturedAt;
  }
  const main = offers.find((offer) => offer.offerId === MAIN_OFFER);
  expect(main).toBeTruthy();
  main.title = 'T15 刷新后的主杯标题 定制款 316 不锈钢吸管保温杯';
  main.listPrice = '15.80';
  main.supplier.name = 'T15 刷新后供应商有限公司';
  main.supplier.yearsOnPlatform = 12;

  const removedIndex = offers.findIndex((offer) => offer.offerId === DEACTIVATED_OFFER);
  expect(removedIndex).toBeGreaterThanOrEqual(0);
  offers.splice(removedIndex, 1);

  const added = JSON.parse(JSON.stringify(offers[0]));
  added.offerId = NEW_OFFER_ID;
  added.title = 'T15 新增货源 316 不锈钢杯';
  added.url = `https://detail.1688.com/offer/${NEW_OFFER_ID}.html`;
  added.imageUrl = `https://cbu01.alicdn.com/img/ibank/t15-${NEW_OFFER_ID}.jpg`;
  added.supplier.name = 'T15 新增供应商';
  added.provenance.capturedAt = snapshot.capturedAt;
  offers.push(added);
  snapshot.offerCount = offers.length;
  return snapshot;
}

test.describe.serial('T15 快照刷新后的历史采购单与停用货源', () => {
  test('刷新前：界面人工确认主货源并创建 PO-0001，再改确认将被停用的货源 1055156460227；导入刷新快照', async ({ page, request }) => {
    await page.goto('/overview');
    await switchTo(page, '采购', '林采购');
    await page.goto('/sourcing?sku=SKU-0001');
    await expect(page.getByLabel('内部 SKU 比较概览')).toContainText('SKU-0001');
    const mainCard = page.getByRole('article', { name: `供应商货源 #1 ${MAIN_OFFER}` });
    await expectedToShow(mainCard);
    await mainCard.getByRole('button', { name: '确认此货源' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已人工确认内部 SKU SKU-0001' })).toBeVisible();
    await expect(page.getByLabel('当前已确认货源')).toContainText(MAIN_OFFER);

    // 以主货源创建主场景采购单（100 × ¥13.80，深圳 50 / 义乌 50）。
    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    const lineCard = page.getByRole('article', { name: `采购行 #1 表单 SKU-0001 ${MAIN_OFFER}` });
    await expect(lineCard).toBeVisible();
    await expect(lineCard.getByLabel('第 1 行货源')).toHaveValue(`SKU-0001::${MAIN_OFFER}`);
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行采购数量' })).toHaveValue('100');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行深圳仓分配数量' })).toHaveValue('50');
    await expect(lineCard.getByRole('spinbutton', { name: '第 1 行义乌仓分配数量' })).toHaveValue('50');
    await page.getByRole('button', { name: '创建采购单' }).click();
    await expect(page).toHaveURL(/\/purchase-orders\/PO-0001$/);
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    await expect(page.getByLabel('采购单摘要')).toContainText('¥1380.00');
    await expect(page.getByLabel('采购单摘要')).toContainText('永康市璟航工贸有限公司');

    // 改确认同一内部 SKU 的另一个真实货源；之后该货源在新快照中缺失而被停用。
    await page.goto('/sourcing?sku=SKU-0001');
    const deactivatedCard = page.getByRole('article', { name: new RegExp(`^供应商货源 #\\d+ ${DEACTIVATED_OFFER}$`) });
    await expect(deactivatedCard).toBeVisible();
    await deactivatedCard.getByRole('button', { name: '确认此货源' }).click();
    await expect(page.getByRole('status').filter({ hasText: '已人工确认内部 SKU SKU-0001' })).toBeVisible();
    await expect(page.getByLabel('当前已确认货源')).toContainText(DEACTIVATED_OFFER);

    // 受控运维入口导入新快照：主货源标题/价格/供应商更新；1055156460227 从新快照缺失（停用）；新增一条货源。
    const snapshot = buildRefreshedSnapshot();
    const imported = await request.post('/ops/snapshots/import', {
      headers: {
        'X-Ops-Token': OPS_TOKEN,
        'X-Ops-Source': 'e2e-t15-history/snapshot-2026-12-30.json',
      },
      data: snapshot,
    });
    expect(imported.status(), await imported.text()).toBe(200);
    const importedBody = await imported.json();
    expect(importedBody.status).toBe('IMPORTED');
    expect(importedBody.importRecord).toMatchObject({
      snapshotId: NEW_SNAPSHOT_ID,
      offersInSnapshot: 120,
      totalOffersAfter: 121,
      addedCount: 1,
      updatedCount: 1,
      deactivatedCount: 1,
      unchangedCount: 118,
    });
  });

  test('刷新后：历史采购单冻结值不变；已停用货源在浏览器创建页明确不可用且创建接口 409', async ({ page }) => {
    await page.goto('/purchase-orders/PO-0001');
    await expect(page.getByRole('heading', { level: 1, name: '采购单 PO-0001' })).toBeVisible();
    const frozenLine = page.getByLabel('采购行与冻结货源');
    await expect(frozenLine).toContainText('316不锈钢浮球吸管保温杯女高颜值便携提绳卡通可爱便携水杯定制');
    await expect(frozenLine).toContainText('¥13.80');
    await expect(frozenLine).toContainText('永康市璟航工贸有限公司');
    await expect(frozenLine).toContainText('1688-public-seo-2026-12-29');
    await expect(frozenLine).not.toContainText('T15 刷新后的主杯标题');
    await expect(frozenLine).not.toContainText('T15 刷新后供应商有限公司');
    await expect(frozenLine).not.toContainText('15.80');
    const frozenSummary = page.getByLabel('采购单摘要');
    await expect(frozenSummary).toContainText('永康市璟航工贸有限公司');
    await expect(frozenSummary).toContainText('¥1380.00');
    const frozenChain = page.getByLabel('采购单独立数量口径');
    await expect(frozenChain.getByLabel('下单量 100', { exact: true })).toBeVisible();
    await expect(frozenLine).toContainText('100');

    // 目录中的货源已切换为新快照值；被新快照移除的货源明确停用。
    await page.goto(`/catalog/offers/${MAIN_OFFER}`);
    await expect(page.getByRole('heading', { level: 1 }))
      .toContainText('T15 刷新后的主杯标题 定制款 316 不锈钢吸管保温杯');
    await expect(page.getByText('15.80').first()).toBeVisible();
    await expect(page.getByText('T15 刷新后供应商有限公司').first()).toBeVisible();
    await page.goto(`/catalog/offers/${DEACTIVATED_OFFER}`);
    await expect(page.getByText('已停用 · 不可用于新采购')).toBeVisible();

    // 只读来源页展示新快照版本；业务页面不提供导入动作。
    await page.goto('/sources');
    await expect(page.getByRole('row').filter({ hasText: NEW_SNAPSHOT_ID })).toContainText('当前快照');
    await expect(page.getByRole('button', { name: /导入|上传|刷新快照/ })).toHaveCount(0);

    // 创建页（浏览器直接验证）：最新确认的 1055156460227 已被停用，不能用于新采购。
    await switchTo(page, '采购', '林采购');
    await page.goto('/purchase-orders/new');
    await expect(page.getByRole('heading', { level: 1, name: '创建采购单' })).toBeVisible();
    await expect(page.getByText('暂无可创建采购单的已确认货源')).toBeVisible();
    const unavailable = page.getByText('已确认但暂不可用于新采购的货源');
    await expect(unavailable).toBeVisible();
    await expect(page.locator('.po-ineligible-list')).toContainText('SKU-0001');
    await expect(page.locator('.po-ineligible-list')).toContainText(DEACTIVATED_OFFER);
    await expect(page.locator('.po-ineligible-list')).toContainText('货源已不可用于新采购');
    await expect(page.getByRole('button', { name: '创建采购单' })).toHaveCount(0);
    await expect(page.getByLabel('第 1 行货源')).toHaveCount(0);

    // 浏览器上下文直接提交使用停用货源的创建请求：服务端 409 且不生成新采购单。
    const rejected = await page.request.post('/api/purchase-orders', {
      headers: { 'X-Demo-Operator': 'op-purchaser' },
      data: {
        lines: [{
          skuCode: 'SKU-0001',
          offerId: DEACTIVATED_OFFER,
          quantity: 100,
          allocations: [
            { warehouseId: 'WH-SZ', quantity: 50 },
            { warehouseId: 'WH-YW', quantity: 50 },
          ],
        }],
      },
    });
    expect(rejected.status()).toBe(409);
    const rejectedBody = await rejected.json();
    expect(rejectedBody.category).toBe('BUSINESS_STATE');
    expect(rejectedBody.code).toBe('OFFER_INACTIVE_FOR_NEW_PURCHASE');

    await page.goto('/purchase-orders');
    await expect(page.getByRole('row').filter({ hasText: 'PO-0001' })).toHaveCount(1);
    await expect(page.getByRole('row').filter({ hasText: 'PO-0002' })).toHaveCount(0);
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });
});

async function expectedToShow(card: any) {
  await expect(card).toBeVisible();
  await expect(card).toContainText('13.80');
}
