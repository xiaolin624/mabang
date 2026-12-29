-- 五个固定演示操作人；首版没有登录，操作人标识是演示身份而非安全认证。
INSERT INTO demo_operators (operator_id, display_name, role_code, job_title, display_order) VALUES
    ('op-owner',     '王老板', 'OWNER',     '公司负责人', 1),
    ('op-purchaser', '林采购', 'PURCHASER', '采购专员',   2),
    ('op-warehouse', '吴仓管', 'WAREHOUSE', '仓库主管',   3),
    ('op-finance',   '周财务', 'FINANCE',   '财务专员',   4),
    ('op-store',     '苏店长', 'STORE',     '模拟店铺店长', 5);
