-- T11：未发（SHORT）与到货破损（DAMAGED）差异：只能处理为「退款、不补发」（迁移版本范围 V281–V299 由本 ticket 独占）。
-- 说明：T9 已创建 discrepancy_items 并自动写入 DAMAGED/PENDING；本迁移只扩展差异事项的处理状态与处理事实，
-- 不修改 T9 迁移、不新建退款到账表或采购单关闭逻辑（由 T12 交付）。
-- 取消未发数量不落冗余汇总列，仍由「已处理为退款、不补发的 SHORT 差异」事实派生：
--   已取消未发 = Σ(discrepancy_items.quantity WHERE discrepancy_type='SHORT' AND status='PROCESSED')
-- 因此待处理的 SHORT 不计入已取消未发；确认后不可撤回、不可重复处理（服务端以 PENDING 条件更新串行化）。
ALTER TABLE discrepancy_items DROP CONSTRAINT ck_discrepancy_status;

ALTER TABLE discrepancy_items ADD COLUMN processing_type VARCHAR(40);
ALTER TABLE discrepancy_items ADD COLUMN refund_amount DECIMAL(14, 2);
ALTER TABLE discrepancy_items ADD COLUMN processed_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE discrepancy_items ADD COLUMN processed_by_operator_id VARCHAR(40);
ALTER TABLE discrepancy_items ADD COLUMN processed_by_operator_name VARCHAR(60);
ALTER TABLE discrepancy_items ADD COLUMN processed_by_role_code VARCHAR(20);
ALTER TABLE discrepancy_items ADD COLUMN process_audit_event_id BIGINT;

ALTER TABLE discrepancy_items ADD CONSTRAINT ck_discrepancy_status
    CHECK (status IN ('PENDING', 'PROCESSED'));

-- 首版差异处理只有一种处理类型：REFUND_NO_REPLACEMENT（退款、不补发）。
-- PENDING 无处理事实；PROCESSED 必须一次写全采购处理人、时间、金额与审计事件，且处理角色只能是采购。
-- 不存在替换发货、退货物流、部分退款或人工改金额的字段。
ALTER TABLE discrepancy_items ADD CONSTRAINT ck_discrepancy_processing CHECK (
    (status = 'PENDING'
        AND processing_type IS NULL
        AND processed_at IS NULL
        AND processed_by_operator_id IS NULL
        AND processed_by_operator_name IS NULL
        AND processed_by_role_code IS NULL
        AND process_audit_event_id IS NULL
        AND refund_amount IS NULL)
    OR
    (status = 'PROCESSED'
        AND processing_type = 'REFUND_NO_REPLACEMENT'
        AND processed_at IS NOT NULL
        AND processed_by_operator_id IS NOT NULL
        AND processed_by_operator_name IS NOT NULL
        AND processed_by_role_code = 'PURCHASER'
        AND process_audit_event_id IS NOT NULL
        AND refund_amount IS NOT NULL
        AND refund_amount >= 0)
);

ALTER TABLE discrepancy_items ADD CONSTRAINT ck_discrepancy_refund_amount
    CHECK (refund_amount IS NULL OR refund_amount >= 0);

CREATE INDEX idx_discrepancy_order_status ON discrepancy_items (purchase_order_id, status);
CREATE INDEX idx_discrepancy_line_type_status ON discrepancy_items (line_id, discrepancy_type, status);
