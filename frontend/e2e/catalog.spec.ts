import { expect, test } from '@playwright/test';

/**
 * T1 浏览器主线（构建后前端由后端同源托管）：
 * 目录浏览、筛选/分页、五角色切换、来源证据、列表价与起订量口径、缺失图片明确标识。
 */
test.describe('T1 真实货源目录', () => {
  test('目录首页：120/117/10 概览、主 SKU、来源标签与本地采集证据', async ({ page }) => {
    await page.goto('/catalog');

    await expect(page.getByRole('heading', { level: 1, name: '真实货源目录' })).toBeVisible();

    // 默认演示身份为老板（只读），角色与只读标记来自服务端 /api/me
    await expect(page.getByText('王老板')).toBeVisible();
    await expect(page.getByText('老板', { exact: true }).first()).toBeVisible();
    await expect(page.getByText('只读', { exact: true })).toBeVisible();

    // 概览指标来自目录接口，不是前端写死
    const rail = page.getByLabel('目录概览');
    await expect(rail).toContainText('120');
    await expect(rail).toContainText('117');
    await expect(rail).toContainText('10');
    await expect(rail).toContainText('119');
    await expect(rail).toContainText('/ 120');

    // 主内部 SKU 与 4 个货源归并
    const mainRow = page.getByRole('row').filter({ hasText: '客户定制款 316 不锈钢卡通吸管保温杯' });
    await expect(mainRow).toBeVisible();
    await expect(mainRow).toContainText('SKU-0001');
    await expect(mainRow).toContainText('主推 SKU');
    await expect(mainRow).toContainText('4 个真实货源');
    await expect(mainRow).toContainText('13.80');
    await expect(mainRow).toContainText('50个起订');
    await expect(mainRow).toContainText('永康市璟航工贸有限公司');
    await expect(mainRow.getByText('真实 1688 快照')).toBeVisible();
    await expect(mainRow.getByText('内部目录主数据')).toBeVisible();
    await expect(mainRow.getByText('列表展示价 · 未在详情页复核')).toBeVisible();

    // 10 条缺失起订量的货源：显示“平台列表未展示”并保留原始文案
    await expect(page.getByText('平台列表未展示').first()).toBeVisible();
    await expect(page.getByText('原文：已售100+件').first()).toBeVisible();

    // 分页与服务端总数
    await expect(page.getByText('共 117 个内部 SKU · 第 1 / 6 页')).toBeVisible();

    // 真实商品图由本地同源静态资源加载
    const productImage = page.getByRole('img', { name: '客户定制款 316 不锈钢卡通吸管保温杯' }).first();
    await expect(productImage).toBeVisible();
    await expect.poll(async () => productImage.evaluate((el) => (el as HTMLImageElement).naturalWidth))
      .toBeGreaterThan(100);

    // 原始采集证据（原始页文件、SHA-256、采集时间）
    await page.getByRole('heading', { name: '数据来源与采集证据' }).scrollIntoViewIfNeeded();
    await expect(page.getByText('data/raw/1688/chanpin-B1A3CEF1B1AD.html')).toBeVisible();
    await expect(page.getByText('ac55415c694e7bc7dc245649ff110ed3e26a2325b7fa53bf4beab6f23f0aa8d9')).toBeVisible();
    await expect(page.getByText('2026-12-29 18:02:53').first()).toBeVisible();
    await expect(page.getByText('列表展示价与起订量，未在详情页二次核验').first()).toBeVisible();

    // 1366×768 下页面不出现横向溢出
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);

    // 数据口径说明：五类数据来源可访问
    await page.getByRole('button', { name: '数据口径说明' }).click();
    await expect(page.getByText('数据口径：五类数据来源')).toBeVisible();
    await expect(page.getByText('真实 1688 快照').last()).toBeVisible();
    await expect(page.getByText('内部模拟数据').first()).toBeVisible();
    await expect(page.getByText('AI 建议').first()).toBeVisible();
  });

  test('角色切换：五个演示操作人逐一可切换，只读标记由服务端角色决定并跨刷新保留', async ({ page }) => {
    await page.goto('/catalog');
    await expect(page.getByText('王老板')).toBeVisible();

    const identities = [
      { roleLabel: '老板', name: '王老板', meta: /老板.*公司负责人/, readOnly: true },
      { roleLabel: '采购', name: '林采购', meta: /采购.*采购专员/, readOnly: false },
      { roleLabel: '仓库', name: '吴仓管', meta: /仓库.*仓库主管/, readOnly: false },
      { roleLabel: '财务', name: '周财务', meta: /财务.*财务专员/, readOnly: false },
      { roleLabel: '店铺', name: '苏店长', meta: /店铺.*模拟店铺店长/, readOnly: true },
    ];

    for (const identity of identities) {
      const button = page.getByRole('button', { name: `切换到${identity.roleLabel}视角` });
      await button.click();
      await expect(button).toHaveAttribute('aria-pressed', 'true');
      await expect(page.getByText(identity.name)).toBeVisible();
      await expect(page.getByText(identity.meta)).toBeVisible();
      if (identity.readOnly) {
        await expect(page.getByText('只读', { exact: true })).toBeVisible();
      } else {
        await expect(page.getByText('只读', { exact: true })).toHaveCount(0);
      }
    }

    // 刷新后仍是当前演示操作人（localStorage 只保存操作人标识，角色仍由服务端推导）
    await page.reload();
    await expect(page.getByText('苏店长')).toBeVisible();
    await expect(page.getByText(/店铺.*模拟店铺店长/)).toBeVisible();
    await expect(page.getByRole('button', { name: '切换到店铺视角' })).toHaveAttribute('aria-pressed', 'true');
  });

  test('SKU 详情与 1688 货源详情：四个杯子货源、价格/起订量口径与来源证据', async ({ page }) => {
    await page.goto('/catalog');

    const mainRow = page.getByRole('row').filter({ hasText: 'SKU-0001' });
    await mainRow.getByRole('link', { name: '客户定制款 316 不锈钢卡通吸管保温杯' }).click();

    await expect(page.getByRole('heading', { level: 1, name: '客户定制款 316 不锈钢卡通吸管保温杯' })).toBeVisible();
    await expect(page.getByText('关联 4 个真实 1688 货源')).toBeVisible();
    await expect(page.getByText('主推 SKU', { exact: true })).toBeVisible();

    const expected = [
      { id: '962583634459', price: '13.80', supplier: '永康市璟航工贸有限公司', moq: '50个起订' },
      { id: '1055156460227', price: '13.00', supplier: '永康市正曜工贸有限公司', moq: '2个起订' },
      { id: '1080236710938', price: '12.50', supplier: '永康市叶迪工贸有限公司', moq: '2个起订' },
      { id: '1091495901844', price: '13.50', supplier: '永康市澜慕工贸有限公司', moq: '2个起订' },
    ];
    for (const offer of expected) {
      const card = page.getByRole('article', { name: `货源 ${offer.id}` });
      await expect(card).toBeVisible();
      await expect(card).toContainText(offer.price);
      await expect(card).toContainText(offer.supplier);
      await expect(card).toContainText(offer.moq);
      await expect(card.getByText('真实 1688 快照')).toBeVisible();
      await expect(card).toContainText('未在详情页复核');
    }
    const mainOfferCard = page.getByRole('article', { name: '货源 962583634459' });
    await expect(mainOfferCard.getByText('主货源', { exact: true })).toBeVisible();
    await expect(mainOfferCard).toContainText('平台年限：10 年');
    await expect(page.getByRole('article', { name: '货源 1080236710938' })).toContainText('平台年限：平台列表未展示');

    // 进入主货源的 1688 货源详情
    await mainOfferCard.getByRole('link', { name: /查看货源详情/ }).click();
    await expect(page.getByRole('heading', { level: 1 })).toContainText('316不锈钢浮球吸管保温杯');
    await expect(page.getByText('¥').first()).toBeVisible();
    await expect(page.getByText('13.80').first()).toBeVisible();
    await expect(page.getByText('50个起订').first()).toBeVisible();
    await expect(page.getByText('永康市璟航工贸有限公司').first()).toBeVisible();
    await expect(page.getByText('10 年').first()).toBeVisible();
    await expect(page.getByText('1688 列表展示价').first()).toBeVisible();
    await expect(page.getByText('1688 列表展示价，未在详情页复核').first()).toBeVisible();
    await expect(page.getByText('2026-12-29 18:02:53').first()).toBeVisible();
    await expect(page.getByText('data/raw/1688/chanpin-B1A3CEF1B1AD.html').first()).toBeVisible();
    await expect(page.getByText('ac55415c694e7bc7dc245649ff110ed3e26a2325b7fa53bf4beab6f23f0aa8d9').first()).toBeVisible();
    await expect(page.getByText('真实 1688 快照').first()).toBeVisible();

    const external = page.getByRole('link', { name: /打开 1688 原始货源页/ });
    await expect(external).toHaveAttribute('href', 'https://detail.1688.com/offer/962583634459.html');
    await expect(external).toHaveAttribute('target', '_blank');

    const heroImage = page.getByRole('img', { name: /316不锈钢浮球吸管保温杯/ });
    await expect(heroImage).toBeVisible();
    await expect.poll(async () => heroImage.evaluate((el) => (el as HTMLImageElement).naturalWidth))
      .toBeGreaterThan(100);

    // 缺失起订量的货源详情：明确显示“平台列表未展示”与原始文案
    await page.goto('/catalog/offers/1101830242781');
    await expect(page.getByText('平台列表未展示').first()).toBeVisible();
    await expect(page.getByText(/原始文案：已售100\+件/)).toBeVisible();
    await expect(page.getByText('平台年限', { exact: true })).toBeVisible();
    await expect(page.getByText('平台列表未展示').nth(1)).toBeVisible();
    await expect(page.getByText(/未将缺失起订量推定为数字/)).toBeVisible();
  });

  test('筛选与分页：关键词、来源频道、分类与服务端分页', async ({ page }) => {
    await page.goto('/catalog');
    const search = page.getByRole('textbox', { name: '关键词搜索' });
    await expect(page.getByText('共 117 个内部 SKU · 第 1 / 6 页')).toBeVisible();

    await search.fill('客户定制款');
    await page.getByRole('button', { name: '查询' }).click();
    await expect(page.getByText('共 1 个内部 SKU · 第 1 / 1 页')).toBeVisible();
    await expect(page.getByRole('row').filter({ hasText: '客户定制款 316 不锈钢卡通吸管保温杯' })).toBeVisible();

    await page.getByRole('button', { name: '重置' }).click();
    await expect(page.getByText('共 117 个内部 SKU · 第 1 / 6 页')).toBeVisible();

    // 来源频道筛选（保务杯：60 条货源，归并为 57 个 SKU）
    await page.getByRole('combobox', { name: '来源筛选' }).click();
    await page.getByTitle('1688 SEO 频道「保务杯」 · 57 个 SKU').click();
    await expect(page.getByText('共 57 个内部 SKU · 第 1 / 3 页')).toBeVisible();

    await page.getByRole('button', { name: '重置' }).click();
    await expect(page.getByText('共 117 个内部 SKU · 第 1 / 6 页')).toBeVisible();

    // 分类筛选（内部整理分类：女装 14 个 SKU）
    await page.getByRole('combobox', { name: '分类筛选' }).click();
    await page.getByTitle('女装（14）').click();
    await expect(page.getByText('共 14 个内部 SKU · 第 1 / 1 页')).toBeVisible();
    await expect(page.getByRole('row').filter({ hasText: '女装' }).first()).toBeVisible();

    await page.getByRole('button', { name: '重置' }).click();
    await expect(page.getByText('共 117 个内部 SKU · 第 1 / 6 页')).toBeVisible();

    // 服务端分页：第 2 页
    await page.getByTitle('2', { exact: true }).click();
    await expect(page.getByText('共 117 个内部 SKU · 第 2 / 6 页')).toBeVisible();
    await expect(page.getByRole('row').filter({ hasText: 'SKU-0001' })).toHaveCount(0);
  });

  test('缺失源图明确标识“图片未缓存”，不使用替代图', async ({ page }) => {
    await page.goto('/catalog');
    const search = page.getByRole('textbox', { name: '关键词搜索' });
    await search.fill('1043822428588');
    await page.getByRole('button', { name: '查询' }).click();

    const missingRow = page.getByRole('row').filter({ hasText: '久爱珠皇' });
    await expect(missingRow).toBeVisible();
    await expect(missingRow.getByText('图片未缓存')).toBeVisible();

    await missingRow.getByRole('link', { name: /久爱珠皇/ }).click();
    await expect(page.getByRole('img', { name: /图片未缓存/ }).first()).toBeVisible();

    await page.getByRole('link', { name: '查看货源详情' }).click();
    await expect(page.getByText('图片未缓存').first()).toBeVisible();
    await expect(page.getByText('源图不可用 · 未使用替代图冒充真实图片')).toBeVisible();
    await expect(page.getByText('真实 1688 快照').first()).toBeVisible();
  });
});

test.describe('1920×1080 视觉基线', () => {
  test.use({ viewport: { width: 1920, height: 1080 } });

  test('页面无横向溢出，指挥栏与目录在宽屏下完整可用', async ({ page }) => {
    await page.goto('/catalog');
    await expect(page.getByRole('heading', { level: 1, name: '真实货源目录' })).toBeVisible();
    await expect(page.getByRole('button', { name: '切换到采购视角' })).toBeVisible();
    await expect(page.getByText('共 117 个内部 SKU · 第 1 / 6 页')).toBeVisible();

    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);

    const rail = page.getByLabel('目录概览');
    const railBox = await rail.boundingBox();
    expect(railBox?.width ?? 0).toBeGreaterThan(1200);

    await page.getByRole('button', { name: '切换到采购视角' }).click();
    await expect(page.getByText('林采购')).toBeVisible();
    await expect(page.getByText(/采购.*采购专员/)).toBeVisible();
  });
});
