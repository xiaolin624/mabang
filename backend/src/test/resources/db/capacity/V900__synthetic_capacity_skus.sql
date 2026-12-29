-- 仅存在于测试类路径的容量数据：5,000 个明确标记为合成的内部 SKU，用于验证分页与搜索。
-- 它们不对应任何 1688 货源（无货源绑定），不进入演示目录，也不冒充真实数据：
--   data_source = 'SYNTHETIC_CAPACITY_TEST'，category_source = 'SYNTHETIC_CAPACITY_TEST'。
INSERT INTO internal_skus (sku_code, name, category, category_source, is_main_sku, data_source, display_order)
SELECT
    'CAP-' || LPAD(CAST(X AS VARCHAR), 4, '0'),
    '合成容量测试商品 ' || LPAD(CAST(X AS VARCHAR), 4, '0'),
    '容量测试（合成）',
    'SYNTHETIC_CAPACITY_TEST',
    FALSE,
    'SYNTHETIC_CAPACITY_TEST',
    1000 + X
FROM SYSTEM_RANGE(1, 5000);
