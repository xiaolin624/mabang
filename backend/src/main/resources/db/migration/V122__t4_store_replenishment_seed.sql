-- T4：店铺断货与补货建议初始种子
-- 所有销量、库存、交期与覆盖天数均为内部模拟数据（INTERNAL_SIMULATION），不是 1688 平台字段。
-- 主场景初始状态：最近 7 个完整日模拟销量 = 前 5 天每天 7 个 + 最近 2 天 0 个，
-- 7 天总销量 35、日均 5.00；内部模拟交期 7 天、覆盖 13 天；可卖库存与已采购未验收入库数量均为 0，
-- 因此目标库存 = ceil(5.00 × (7 + 13)) = 100，补货建议 = 100。

INSERT INTO warehouses (warehouse_id, name, data_source, display_order) VALUES
    ('WH-SZ', '深圳仓', 'INTERNAL_CATALOG', 1),
    ('WH-YW', '义乌仓', 'INTERNAL_CATALOG', 2);

INSERT INTO simulated_stores (store_id, name, main_sku_code, data_source, display_order) VALUES
    ('STORE-0001', '马帮模拟店铺', 'SKU-0001', 'INTERNAL_SIMULATION', 1);

-- day_offset：1 = 最近 1 个完整日（昨天），7 = 最近第 7 个完整日；读取时按 Asia/Shanghai 当日动态解析日期。
INSERT INTO simulated_daily_sales (sku_code, day_offset, quantity, data_source, note) VALUES
    ('SKU-0001', 1, 0, 'INTERNAL_SIMULATION', '内部模拟销量：最近 1 个完整日，断货为 0'),
    ('SKU-0001', 2, 0, 'INTERNAL_SIMULATION', '内部模拟销量：最近 2 个完整日，断货为 0'),
    ('SKU-0001', 3, 7, 'INTERNAL_SIMULATION', '内部模拟销量：每天 7 个'),
    ('SKU-0001', 4, 7, 'INTERNAL_SIMULATION', '内部模拟销量：每天 7 个'),
    ('SKU-0001', 5, 7, 'INTERNAL_SIMULATION', '内部模拟销量：每天 7 个'),
    ('SKU-0001', 6, 7, 'INTERNAL_SIMULATION', '内部模拟销量：每天 7 个'),
    ('SKU-0001', 7, 7, 'INTERNAL_SIMULATION', '内部模拟销量：每天 7 个');

-- 仅主内部 SKU 启用补货策略；其余 116 个内部 SKU 不进入当前补货告警。
INSERT INTO replenishment_policies
    (sku_code, lead_time_days, coverage_days, sales_window_days, alert_enabled, data_source, note)
VALUES
    ('SKU-0001', 7, 13, 7, TRUE, 'INTERNAL_SIMULATION',
     '内部模拟配置：交期 7 天、覆盖 13 天；不是 1688 平台字段。');

-- 主 SKU 初始库存：两个仓库的可卖、验收合格待上架、残次品均为 0。
INSERT INTO inventory_balances (sku_code, warehouse_id, bucket_code, quantity, data_source, updated_at) VALUES
    ('SKU-0001', 'WH-SZ', 'SELLABLE', 0, 'INTERNAL_SIMULATION', CURRENT_TIMESTAMP),
    ('SKU-0001', 'WH-SZ', 'PENDING_LISTING', 0, 'INTERNAL_SIMULATION', CURRENT_TIMESTAMP),
    ('SKU-0001', 'WH-SZ', 'DEFECTIVE', 0, 'INTERNAL_SIMULATION', CURRENT_TIMESTAMP),
    ('SKU-0001', 'WH-YW', 'SELLABLE', 0, 'INTERNAL_SIMULATION', CURRENT_TIMESTAMP),
    ('SKU-0001', 'WH-YW', 'PENDING_LISTING', 0, 'INTERNAL_SIMULATION', CURRENT_TIMESTAMP),
    ('SKU-0001', 'WH-YW', 'DEFECTIVE', 0, 'INTERNAL_SIMULATION', CURRENT_TIMESTAMP);

-- 其余 116 个内部 SKU 的确定性背景可卖库存，每个 SKU 分别落到两个仓库；
-- 它们不进入当前店铺页，也不进入补货建议/告警。
-- 确定性数量公式（仅用于初始种子）：index = SUBSTRING(sku_code, 5)；
-- 深圳仓 = 12 + MOD(index * 7, 30)，义乌仓 = 10 + MOD(index * 11, 30)。
INSERT INTO inventory_balances (sku_code, warehouse_id, bucket_code, quantity, data_source, updated_at)
SELECT s.sku_code,
       w.warehouse_id,
       'SELLABLE',
       CASE w.warehouse_id
           WHEN 'WH-SZ' THEN 12 + MOD(CAST(SUBSTRING(s.sku_code, 5) AS INT) * 7, 30)
           ELSE 10 + MOD(CAST(SUBSTRING(s.sku_code, 5) AS INT) * 11, 30)
       END,
       'INTERNAL_SIMULATION',
       CURRENT_TIMESTAMP
FROM internal_skus s
CROSS JOIN warehouses w
WHERE s.sku_code <> 'SKU-0001'
ORDER BY s.display_order, w.display_order;

-- 背景库存的期初不可变流水；主 SKU 数量为 0，不产生流水。
INSERT INTO inventory_movements (occurred_at, sku_code, warehouse_id, bucket_code, quantity_delta, reason_code,
                                 related_object_type, related_object_id, note, operator_id, source, data_source)
SELECT CURRENT_TIMESTAMP, b.sku_code, b.warehouse_id, b.bucket_code, b.quantity,
       'OPENING_BALANCE', 'SEED', 'T4-BACKGROUND-STOCK',
       '内部模拟背景库存期初余额；不参与当前店铺页与补货告警。', NULL, 'SEED_DATA', 'INTERNAL_SIMULATION'
FROM inventory_balances b
WHERE b.sku_code <> 'SKU-0001' AND b.quantity > 0;
