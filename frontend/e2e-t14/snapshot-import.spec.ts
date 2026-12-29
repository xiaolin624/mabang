import { expect, test } from '@playwright/test';
import fs from 'node:fs';
import path from 'node:path';

const OPS_TOKEN = 'local-demo-ops-token';
const NEW_SNAPSHOT_ID = '1688-public-seo-2026-12-30-e2e';
const NEW_OFFER_ID = '9990000000100';

/**
 * 独立的 T14 浏览器只读记录测试。真实导入只通过受控运维入口（X-Ops-Token）在准备阶段执行一次，
 * 之后浏览器只访问只读“来源与导入”页与只读目录页；未把导入暴露成业务角色的流程动作。
 */
function buildRefreshedSnapshot() {
  const file = path.join(process.cwd(), '..', 'data', 'snapshots', '1688-offers.json');
  const snapshot = JSON.parse(fs.readFileSync(file, 'utf8'));
  snapshot.snapshotId = NEW_SNAPSHOT_ID;
  snapshot.capturedAt = '2026-12-30T09:30:00+08:00';
  const offers: any[] = snapshot.offers;
  for (const offer of offers) {
    offer.provenance.capturedAt = snapshot.capturedAt;
  }
  const main = offers.find((offer) => offer.offerId === '962583634459');
  main.title = 'E2E 刷新后的主杯标题 定制款 316 不锈钢吸管保温杯';
  main.listPrice = '16.80';
  main.supplier.name = 'E2E 刷新供应商有限公司';
  main.supplier.yearsOnPlatform = 12;

  const removedIndex = offers.findIndex((offer) => offer.offerId === '1055156460227');
  expect(removedIndex).toBeGreaterThanOrEqual(0);
  offers.splice(removedIndex, 1);

  const added = JSON.parse(JSON.stringify(offers[0]));
  added.offerId = NEW_OFFER_ID;
  added.title = 'E2E 新增货源 316 不锈钢杯';
  added.url = `https://detail.1688.com/offer/${NEW_OFFER_ID}.html`;
  added.imageUrl = `https://cbu01.alicdn.com/img/ibank/e2e-${NEW_OFFER_ID}.jpg`;
  added.supplier.name = 'E2E 新增供应商';
  added.provenance.capturedAt = snapshot.capturedAt;
  offers.push(added);
  snapshot.offerCount = offers.length;
  return snapshot;
}

test.describe('T14 真实快照刷新与只读导入记录', () => {
  test.beforeAll(async ({ request }) => {
    const snapshot = buildRefreshedSnapshot();
    const first = await request.post('/ops/snapshots/import', {
      headers: {
        'X-Ops-Token': OPS_TOKEN,
        'X-Ops-Source': 'e2e/snapshot-2026-12-30.json',
      },
      data: snapshot,
    });
    expect(first.status(), await first.text()).toBe(200);
    const firstBody = await first.json();
    expect(firstBody.status).toBe('IMPORTED');
    expect(firstBody.importRecord).toMatchObject({
      snapshotId: NEW_SNAPSHOT_ID,
      offersInSnapshot: 120,
      totalOffersAfter: 121,
      addedCount: 1,
      updatedCount: 1,
      deactivatedCount: 1,
      unchangedCount: 118,
    });

    // 同一快照文件再次提交：幂等重放既有导入记录，不产生重复变更或第二条导入记录。
    const replay = await request.post('/ops/snapshots/import', {
      headers: {
        'X-Ops-Token': OPS_TOKEN,
        'X-Ops-Source': 'e2e/snapshot-2026-12-30.json',
      },
      data: snapshot,
    });
    expect(replay.status(), await replay.text()).toBe(200);
    const replayBody = await replay.json();
    expect(replayBody.status).toBe('IDEMPOTENT_REPLAY');
    expect(replayBody.idempotentReplay).toBe(true);
    expect(replayBody.importRecord.importId).toBe(firstBody.importRecord.importId);

    // 坏快照失败不留下半成品；导入记录只有基线 + 本次两条。
    const bad = await request.post('/ops/snapshots/import', {
      headers: { 'X-Ops-Token': OPS_TOKEN, 'X-Ops-Source': 'e2e/broken.json' },
      data: { snapshotId: 'broken-e2e', platform: '1688', offers: [{ offerId: NEW_OFFER_ID }] },
    });
    expect(bad.status()).toBe(422);
    expect((await bad.json()).code).toBe('INVALID_SNAPSHOT');
  });

  test('只读页展示新快照版本、导入时间、货源总数、变更摘要与停用标识，且无导入动作', async ({ page }) => {
    await page.goto('/sources');
    await expect(page.getByRole('heading', { level: 1, name: '来源与导入记录' })).toBeVisible();

    const newRow = page.getByRole('row').filter({ hasText: NEW_SNAPSHOT_ID });
    await expect(newRow).toBeVisible();
    await expect(newRow).toContainText('当前快照');
    await expect(newRow).toContainText('快照内 120 条');
    await expect(newRow).toContainText('导入后目录共 121 条');
    await expect(newRow).toContainText('新增 1');
    await expect(newRow).toContainText('更新 1');
    await expect(newRow).toContainText('停用 1');
    await expect(newRow).toContainText('未变 118');
    await expect(newRow).toContainText('e2e/snapshot-2026-12-30.json');
    await expect(newRow).toContainText('演示运维导入');
    await expect(newRow.getByText(/2026-12-30/).first()).toBeVisible();
    // 两条记录：基线与本次导入；幂等重放未新增第三条。
    await expect(page.getByRole('row').filter({ hasText: '1688-public-seo-2026-12-29' })).toBeVisible();
    await expect(page.getByText('2 次')).toBeVisible();

    // 只读：没有导入/上传/修改动作与文件选择控件。
    await expect(page.getByRole('button', { name: /导入|上传|刷新快照/ })).toHaveCount(0);
    await expect(page.locator('input[type=file]')).toHaveCount(0);

    // 展开导入记录：变更新增/更新/停用摘要可见，停用明确“不可用于新采购、不删除”。
    await newRow.getByRole('button', { name: /展开行|展开/ }).first().click();
    await expect(page.getByText(/新增货源 9990000000100/).first()).toBeVisible();
    await expect(page.getByText(/更新货源 962583634459/).first()).toBeVisible();
    await expect(page.getByText(/新快照未包含货源 1055156460227/).first()).toBeVisible();
    await expect(page.getByText(/历史采购单、绑定关系与基线来源证据保留/).first()).toBeVisible();

    // 只读目录页：停用货源明确标识不可用于新采购；被更新货源显示新快照值。
    await page.goto('/catalog/offers/1055156460227');
    await expect(page.getByText('已停用 · 不可用于新采购')).toBeVisible();
    await expect(page.getByText(/历史采购单冻结值、绑定关系与基线来源证据保留/)).toBeVisible();

    await page.goto('/catalog/offers/962583634459');
    await expect(page.getByRole('heading', { level: 1 }))
      .toContainText('E2E 刷新后的主杯标题 定制款 316 不锈钢吸管保温杯');
    await expect(page.getByText('16.80').first()).toBeVisible();
    await expect(page.getByText('E2E 刷新供应商有限公司').first()).toBeVisible();

    // 1920×1080 下只读记录页不出现横向溢出。
    await page.setViewportSize({ width: 1920, height: 1080 });
    await page.goto('/sources');
    await expect(page.getByRole('row').filter({ hasText: NEW_SNAPSHOT_ID })).toBeVisible();
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
  });
});
