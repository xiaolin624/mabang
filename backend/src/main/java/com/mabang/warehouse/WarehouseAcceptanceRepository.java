package com.mabang.warehouse;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * T9 仓库验收持久化：验收事实、自动生成的到货破损差异、T4 库存桶余额与不可变库存流水。
 * 只追加验收/差异/流水并更新库存余额，不写 SELLABLE 桶、不写 store_events、不改预付款。
 */
@Repository
public class WarehouseAcceptanceRepository {

    private final JdbcTemplate jdbc;

    public WarehouseAcceptanceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record AcceptanceRow(
            long acceptancePk, String acceptanceId, String acceptanceNo, String purchaseOrderId,
            long lineId, int lineNo, String skuCode, String skuName, String shipmentBatchId,
            String shipmentBatchNo, String warehouseId, String warehouseName,
            int acceptedQualifiedQuantity, int defectiveQuantity, String status, String dataSource,
            OffsetDateTime acceptedAt, String acceptedByOperatorId, String acceptedByOperatorName,
            String acceptedByRoleCode, long auditEventId) {
    }

    /** 验收数量汇总行：用于采购单/采购行/批次的合格、残次与未验收口径派生。 */
    public record AcceptanceQuantityRow(long lineId, String shipmentBatchId, int acceptedQualifiedQuantity,
                                        int defectiveQuantity) {
    }

    public record DiscrepancyRow(
            long discrepancyPk, String discrepancyId, String discrepancyNo, String purchaseOrderId,
            long lineId, int lineNo, String skuCode, String skuName, String shipmentBatchId,
            String shipmentBatchNo, String warehouseId, String warehouseName, String discrepancyType,
            int quantity, BigDecimal unitPrice, String currency, String status, String sourceAcceptanceId,
            String dataSource, OffsetDateTime createdAt, String createdByOperatorId,
            String createdByOperatorName, String createdByRoleCode, long auditEventId,
            String processingType, BigDecimal refundAmount, OffsetDateTime processedAt,
            String processedByOperatorId, String processedByOperatorName, String processedByRoleCode,
            Long processAuditEventId) {
    }

    public record InventoryBucketRow(String skuCode, String skuName, String warehouseId, String warehouseName,
                                     int pendingListingQuantity, int sellableQuantity, int defectiveQuantity,
                                     String dataSource) {
    }

    public record InventoryMovementRow(
            long movementId, OffsetDateTime occurredAt, String skuCode, String warehouseId,
            String bucketCode, int quantityDelta, String reasonCode, String relatedObjectType,
            String relatedObjectId, String note, String operatorId, String operatorName,
            String source, String dataSource) {
    }

    private static final String ACCEPTANCE_SELECT = """
            SELECT a.acceptance_pk, a.acceptance_id, a.acceptance_no, a.purchase_order_id,
                   a.line_id, l.line_no, l.sku_code, l.sku_name, a.shipment_batch_id,
                   b.shipment_batch_no, a.warehouse_id, w.name AS warehouse_name,
                   a.accepted_qualified_quantity, a.defective_quantity, a.status, a.data_source,
                   a.accepted_at, a.accepted_by_operator_id, a.accepted_by_operator_name,
                   a.accepted_by_role_code, a.audit_event_id
            FROM goods_acceptances a
            JOIN purchase_order_lines l ON l.line_id = a.line_id
            JOIN shipment_batches b ON b.shipment_batch_id = a.shipment_batch_id
            JOIN warehouses w ON w.warehouse_id = a.warehouse_id
            """;

    public Optional<AcceptanceRow> findAcceptance(String acceptanceId) {
        return jdbc.query(ACCEPTANCE_SELECT + " WHERE a.acceptance_id = ?",
                (rs, rowNum) -> mapAcceptance(rs), acceptanceId).stream().findFirst();
    }

    public List<AcceptanceRow> findAcceptancesByOrder(String purchaseOrderId) {
        return jdbc.query(ACCEPTANCE_SELECT + " WHERE a.purchase_order_id = ? ORDER BY a.acceptance_pk ASC",
                (rs, rowNum) -> mapAcceptance(rs), purchaseOrderId);
    }

    public List<AcceptanceRow> findAcceptancesByWarehouse(String warehouseId) {
        return jdbc.query(ACCEPTANCE_SELECT + " WHERE a.warehouse_id = ? ORDER BY a.acceptance_pk ASC",
                (rs, rowNum) -> mapAcceptance(rs), warehouseId);
    }

    public List<AcceptanceQuantityRow> findAcceptanceQuantitiesByOrder(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT line_id, shipment_batch_id, accepted_qualified_quantity, defective_quantity
                        FROM goods_acceptances
                        WHERE purchase_order_id = ?
                        ORDER BY acceptance_pk ASC
                        """,
                (rs, rowNum) -> new AcceptanceQuantityRow(
                        rs.getLong("line_id"),
                        rs.getString("shipment_batch_id"),
                        rs.getInt("accepted_qualified_quantity"),
                        rs.getInt("defective_quantity")),
                purchaseOrderId);
    }

    public List<AcceptanceQuantityRow> findAcceptanceQuantitiesByWarehouse(String warehouseId) {
        return jdbc.query("""
                        SELECT line_id, shipment_batch_id, accepted_qualified_quantity, defective_quantity
                        FROM goods_acceptances
                        WHERE warehouse_id = ?
                        ORDER BY acceptance_pk ASC
                        """,
                (rs, rowNum) -> new AcceptanceQuantityRow(
                        rs.getLong("line_id"),
                        rs.getString("shipment_batch_id"),
                        rs.getInt("accepted_qualified_quantity"),
                        rs.getInt("defective_quantity")),
                warehouseId);
    }

    public int acceptedTotalByBatch(String shipmentBatchId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(accepted_qualified_quantity + defective_quantity), 0)
                        FROM goods_acceptances
                        WHERE shipment_batch_id = ?
                        """,
                Integer.class, shipmentBatchId);
        return total == null ? 0 : total;
    }

    public int acceptedQualifiedByBatch(String shipmentBatchId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(accepted_qualified_quantity), 0)
                        FROM goods_acceptances
                        WHERE shipment_batch_id = ?
                        """,
                Integer.class, shipmentBatchId);
        return total == null ? 0 : total;
    }

    public int acceptedTotalByLine(long lineId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(accepted_qualified_quantity + defective_quantity), 0)
                        FROM goods_acceptances
                        WHERE line_id = ?
                        """,
                Integer.class, lineId);
        return total == null ? 0 : total;
    }

    public int acceptedQualifiedByOrder(String purchaseOrderId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(accepted_qualified_quantity), 0)
                        FROM goods_acceptances
                        WHERE purchase_order_id = ?
                        """,
                Integer.class, purchaseOrderId);
        return total == null ? 0 : total;
    }

    public int defectiveByOrder(String purchaseOrderId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(defective_quantity), 0)
                        FROM goods_acceptances
                        WHERE purchase_order_id = ?
                        """,
                Integer.class, purchaseOrderId);
        return total == null ? 0 : total;
    }

    public int acceptedQualifiedByWarehouse(String warehouseId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(accepted_qualified_quantity), 0)
                        FROM goods_acceptances
                        WHERE warehouse_id = ?
                        """,
                Integer.class, warehouseId);
        return total == null ? 0 : total;
    }

    public int defectiveByWarehouse(String warehouseId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(defective_quantity), 0)
                        FROM goods_acceptances
                        WHERE warehouse_id = ?
                        """,
                Integer.class, warehouseId);
        return total == null ? 0 : total;
    }

    /** 当前仓库的验收合格待上架库存桶余额（PENDING_LISTING）；由验收写入，上架（T10）移出。 */
    public int pendingListingByWarehouse(String warehouseId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(quantity), 0)
                        FROM inventory_balances
                        WHERE warehouse_id = ? AND bucket_code = 'PENDING_LISTING'
                        """,
                Integer.class, warehouseId);
        return total == null ? 0 : total;
    }

    /** 当前仓库的残次品库存桶余额（DEFECTIVE）；由验收残次写入。 */
    public int defectiveInventoryByWarehouse(String warehouseId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(quantity), 0)
                        FROM inventory_balances
                        WHERE warehouse_id = ? AND bucket_code = 'DEFECTIVE'
                        """,
                Integer.class, warehouseId);
        return total == null ? 0 : total;
    }

    /** 当前仓库的已验收成本 = Σ(验收合格数量 × 采购行冻结单价)；残次与未验收不计入。 */
    public BigDecimal acceptedCostByWarehouse(String warehouseId) {
        BigDecimal total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(a.accepted_qualified_quantity * l.unit_price), 0)
                        FROM goods_acceptances a
                        JOIN purchase_order_lines l ON l.line_id = a.line_id
                        WHERE a.warehouse_id = ?
                        """,
                BigDecimal.class, warehouseId);
        return total == null ? BigDecimal.ZERO : total;
    }

    private static final String DISCREPANCY_SELECT = """
            SELECT d.discrepancy_pk, d.discrepancy_id, d.discrepancy_no, d.purchase_order_id,
                   d.line_id, l.line_no, l.sku_code, l.sku_name, d.shipment_batch_id,
                   b.shipment_batch_no, d.warehouse_id, w.name AS warehouse_name, d.discrepancy_type,
                   d.quantity, d.unit_price, d.currency, d.status, d.source_acceptance_id,
                   d.data_source, d.created_at, d.created_by_operator_id, d.created_by_operator_name,
                   d.created_by_role_code, d.audit_event_id, d.processing_type, d.refund_amount,
                   d.processed_at, d.processed_by_operator_id, d.processed_by_operator_name,
                   d.processed_by_role_code, d.process_audit_event_id
            FROM discrepancy_items d
            JOIN purchase_order_lines l ON l.line_id = d.line_id
            LEFT JOIN shipment_batches b ON b.shipment_batch_id = d.shipment_batch_id
            LEFT JOIN warehouses w ON w.warehouse_id = d.warehouse_id
            """;

    public List<DiscrepancyRow> findDiscrepancyItemsByOrder(String purchaseOrderId) {
        return jdbc.query(DISCREPANCY_SELECT + " WHERE d.purchase_order_id = ? ORDER BY d.discrepancy_pk ASC",
                (rs, rowNum) -> mapDiscrepancy(rs), purchaseOrderId);
    }

    public List<DiscrepancyRow> findDiscrepancyItemsByWarehouse(String warehouseId) {
        return jdbc.query(DISCREPANCY_SELECT + " WHERE d.warehouse_id = ? ORDER BY d.discrepancy_pk ASC",
                (rs, rowNum) -> mapDiscrepancy(rs), warehouseId);
    }

    public Optional<DiscrepancyRow> findDiscrepancy(String purchaseOrderId, String discrepancyId) {
        return jdbc.query(DISCREPANCY_SELECT
                        + " WHERE d.purchase_order_id = ? AND d.discrepancy_id = ?",
                (rs, rowNum) -> mapDiscrepancy(rs), purchaseOrderId, discrepancyId).stream().findFirst();
    }

    /**
     * 已取消未发数量：只统计已处理为「退款、不补发」的 SHORT 差异；待处理（PENDING）不计入。
     * 与 T5/T7/T8/T9 的数量链、发货上限、可收余量、在途与补货查询使用同一事实。
     */
    public int processedShortQuantityByLine(long lineId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(quantity), 0)
                        FROM discrepancy_items
                        WHERE line_id = ? AND discrepancy_type = 'SHORT' AND status = 'PROCESSED'
                        """,
                Integer.class, lineId);
        return total == null ? 0 : total;
    }

    /**
     * 待处理（PENDING）未发（SHORT）差异预占数量：这些数量仍属于未发余量，尚未取消，不是已取消未发。
     * 同一采购行多次创建 PENDING SHORT 的累计数量不得超过未发余量；可创建/可继续发货余量 = 未发余量 - 本值。
     */
    public int pendingShortQuantityByLine(long lineId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(quantity), 0)
                        FROM discrepancy_items
                        WHERE line_id = ? AND discrepancy_type = 'SHORT' AND status = 'PENDING'
                        """,
                Integer.class, lineId);
        return total == null ? 0 : total;
    }

    public int processedShortQuantityByOrder(String purchaseOrderId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(quantity), 0)
                        FROM discrepancy_items
                        WHERE purchase_order_id = ? AND discrepancy_type = 'SHORT' AND status = 'PROCESSED'
                        """,
                Integer.class, purchaseOrderId);
        return total == null ? 0 : total;
    }

    /**
     * 条件更新差异为已处理（退款、不补发）：仅 PENDING 可转换为 PROCESSED；
     * 返回受影响行数，0 表示已被其他请求处理，调用方据此 409 且不重复形成待退或取消。
     */
    public int markDiscrepancyProcessed(String discrepancyId, String processingType, BigDecimal refundAmount,
                                        OffsetDateTime processedAt, String operatorId, String operatorName,
                                        String roleCode, long processAuditEventId) {
        return jdbc.update("""
                        UPDATE discrepancy_items
                        SET status = 'PROCESSED', processing_type = ?, refund_amount = ?, processed_at = ?,
                            processed_by_operator_id = ?, processed_by_operator_name = ?,
                            processed_by_role_code = ?, process_audit_event_id = ?
                        WHERE discrepancy_id = ? AND status = 'PENDING'
                        """,
                processingType, refundAmount, processedAt, operatorId, operatorName, roleCode,
                processAuditEventId, discrepancyId);
    }

    /**
     * 当前仓库关联的 SKU 库存桶：只取在本仓有实收记录的 SKU，避免把未参与当前作业的背景库存混入工作台；
     * 余额仍读取 T4 inventory_balances（内部 SKU × 仓库 × 库存桶）。
     */
    public List<InventoryBucketRow> findInventoryBucketsByWarehouse(String warehouseId) {
        return jdbc.query("""
                        SELECT b.sku_code, s.name AS sku_name, b.warehouse_id, w.name AS warehouse_name,
                               MAX(CASE WHEN b.bucket_code = 'PENDING_LISTING' THEN b.quantity ELSE 0 END)
                                   AS pending_listing_quantity,
                               MAX(CASE WHEN b.bucket_code = 'SELLABLE' THEN b.quantity ELSE 0 END)
                                   AS sellable_quantity,
                               MAX(CASE WHEN b.bucket_code = 'DEFECTIVE' THEN b.quantity ELSE 0 END)
                                   AS defective_quantity,
                               MAX(b.data_source) AS data_source
                        FROM inventory_balances b
                        JOIN internal_skus s ON s.sku_code = b.sku_code
                        JOIN warehouses w ON w.warehouse_id = b.warehouse_id
                        WHERE b.warehouse_id = ?
                          AND b.sku_code IN (
                              SELECT DISTINCT l.sku_code
                              FROM goods_receipts r
                              JOIN purchase_order_lines l ON l.line_id = r.line_id
                              WHERE r.warehouse_id = ?)
                        GROUP BY b.sku_code, s.name, b.warehouse_id, w.name
                        ORDER BY b.sku_code
                        """,
                (rs, rowNum) -> new InventoryBucketRow(
                        rs.getString("sku_code"),
                        rs.getString("sku_name"),
                        rs.getString("warehouse_id"),
                        rs.getString("warehouse_name"),
                        rs.getInt("pending_listing_quantity"),
                        rs.getInt("sellable_quantity"),
                        rs.getInt("defective_quantity"),
                        rs.getString("data_source")),
                warehouseId, warehouseId);
    }

    /**
     * 当前仓库由验收与上架产生的不可变库存流水（只读；不含期初背景库存）。
     * 验收写入待上架/残次入桶流水，上架另写待上架转出与可卖转入两条流水。
     */
    public List<InventoryMovementRow> findInventoryMovementsByWarehouse(String warehouseId) {
        return jdbc.query("""
                        SELECT m.movement_id, m.occurred_at, m.sku_code, m.warehouse_id, m.bucket_code,
                               m.quantity_delta, m.reason_code, m.related_object_type, m.related_object_id,
                               m.note, m.operator_id, d.display_name AS operator_name, m.source, m.data_source
                        FROM inventory_movements m
                        LEFT JOIN demo_operators d ON d.operator_id = m.operator_id
                        WHERE m.warehouse_id = ?
                          AND m.reason_code IN ('GOODS_ACCEPTED_QUALIFIED', 'GOODS_ACCEPTED_DEFECTIVE',
                                                'GOODS_LISTED_OUT_OF_PENDING', 'GOODS_LISTED_SELLABLE')
                        ORDER BY m.movement_id ASC
                        """,
                (rs, rowNum) -> new InventoryMovementRow(
                        rs.getLong("movement_id"),
                        rs.getObject("occurred_at", OffsetDateTime.class),
                        rs.getString("sku_code"),
                        rs.getString("warehouse_id"),
                        rs.getString("bucket_code"),
                        rs.getInt("quantity_delta"),
                        rs.getString("reason_code"),
                        rs.getString("related_object_type"),
                        rs.getString("related_object_id"),
                        rs.getString("note"),
                        rs.getString("operator_id"),
                        rs.getString("operator_name"),
                        rs.getString("source"),
                        rs.getString("data_source")),
                warehouseId);
    }

    public long nextAcceptanceSequence() {
        Long value = jdbc.queryForObject("SELECT NEXT VALUE FOR goods_acceptance_no_seq", Long.class);
        if (value == null) {
            throw new IllegalStateException("无法读取仓库验收编号序列");
        }
        return value;
    }

    public long nextDiscrepancySequence() {
        Long value = jdbc.queryForObject("SELECT NEXT VALUE FOR discrepancy_item_no_seq", Long.class);
        if (value == null) {
            throw new IllegalStateException("无法读取差异事项编号序列");
        }
        return value;
    }

    public void insertAcceptance(AcceptanceRow acceptance) {
        jdbc.update("""
                        INSERT INTO goods_acceptances
                          (acceptance_id, acceptance_no, purchase_order_id, line_id, shipment_batch_id,
                           warehouse_id, accepted_qualified_quantity, defective_quantity, status,
                           data_source, accepted_at, accepted_by_operator_id, accepted_by_operator_name,
                           accepted_by_role_code, audit_event_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                acceptance.acceptanceId(),
                acceptance.acceptanceNo(),
                acceptance.purchaseOrderId(),
                acceptance.lineId(),
                acceptance.shipmentBatchId(),
                acceptance.warehouseId(),
                acceptance.acceptedQualifiedQuantity(),
                acceptance.defectiveQuantity(),
                acceptance.status(),
                acceptance.dataSource(),
                acceptance.acceptedAt(),
                acceptance.acceptedByOperatorId(),
                acceptance.acceptedByOperatorName(),
                acceptance.acceptedByRoleCode(),
                acceptance.auditEventId());
    }

    public void insertDiscrepancy(DiscrepancyRow discrepancy) {
        jdbc.update("""
                        INSERT INTO discrepancy_items
                          (discrepancy_id, discrepancy_no, purchase_order_id, line_id, shipment_batch_id,
                           warehouse_id, sku_code, discrepancy_type, quantity, unit_price, currency,
                           status, source_acceptance_id, data_source, created_at,
                           created_by_operator_id, created_by_operator_name, created_by_role_code,
                           audit_event_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                discrepancy.discrepancyId(),
                discrepancy.discrepancyNo(),
                discrepancy.purchaseOrderId(),
                discrepancy.lineId(),
                discrepancy.shipmentBatchId(),
                discrepancy.warehouseId(),
                discrepancy.skuCode(),
                discrepancy.discrepancyType(),
                discrepancy.quantity(),
                discrepancy.unitPrice(),
                discrepancy.currency(),
                discrepancy.status(),
                discrepancy.sourceAcceptanceId(),
                discrepancy.dataSource(),
                discrepancy.createdAt(),
                discrepancy.createdByOperatorId(),
                discrepancy.createdByOperatorName(),
                discrepancy.createdByRoleCode(),
                discrepancy.auditEventId());
    }

    /** 追加或增加库存桶余额；验收只会向 PENDING_LISTING / DEFECTIVE 增加，不会写 SELLABLE。 */
    public void addInventoryBalance(String skuCode, String warehouseId, String bucketCode, int quantityDelta,
                                    OffsetDateTime now, String dataSource) {
        int updated = jdbc.update("""
                        UPDATE inventory_balances
                        SET quantity = quantity + ?, updated_at = ?, data_source = ?
                        WHERE sku_code = ? AND warehouse_id = ? AND bucket_code = ?
                        """,
                quantityDelta, now, dataSource, skuCode, warehouseId, bucketCode);
        if (updated == 0) {
            jdbc.update("""
                            INSERT INTO inventory_balances
                              (sku_code, warehouse_id, bucket_code, quantity, data_source, updated_at)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """,
                    skuCode, warehouseId, bucketCode, quantityDelta, dataSource, now);
        }
    }

    public void insertInventoryMovement(OffsetDateTime occurredAt, String skuCode, String warehouseId,
                                        String bucketCode, int quantityDelta, String reasonCode,
                                        String relatedObjectType, String relatedObjectId, String note,
                                        String operatorId, String source, String dataSource) {
        jdbc.update("""
                        INSERT INTO inventory_movements
                          (occurred_at, sku_code, warehouse_id, bucket_code, quantity_delta, reason_code,
                           related_object_type, related_object_id, note, operator_id, source, data_source)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                occurredAt, skuCode, warehouseId, bucketCode, quantityDelta, reasonCode,
                relatedObjectType, relatedObjectId, note, operatorId, source, dataSource);
    }

    private static AcceptanceRow mapAcceptance(ResultSet rs) throws SQLException {
        return new AcceptanceRow(
                rs.getLong("acceptance_pk"),
                rs.getString("acceptance_id"),
                rs.getString("acceptance_no"),
                rs.getString("purchase_order_id"),
                rs.getLong("line_id"),
                rs.getInt("line_no"),
                rs.getString("sku_code"),
                rs.getString("sku_name"),
                rs.getString("shipment_batch_id"),
                rs.getString("shipment_batch_no"),
                rs.getString("warehouse_id"),
                rs.getString("warehouse_name"),
                rs.getInt("accepted_qualified_quantity"),
                rs.getInt("defective_quantity"),
                rs.getString("status"),
                rs.getString("data_source"),
                rs.getObject("accepted_at", OffsetDateTime.class),
                rs.getString("accepted_by_operator_id"),
                rs.getString("accepted_by_operator_name"),
                rs.getString("accepted_by_role_code"),
                rs.getLong("audit_event_id"));
    }

    private static DiscrepancyRow mapDiscrepancy(ResultSet rs) throws SQLException {
        return new DiscrepancyRow(
                rs.getLong("discrepancy_pk"),
                rs.getString("discrepancy_id"),
                rs.getString("discrepancy_no"),
                rs.getString("purchase_order_id"),
                rs.getLong("line_id"),
                rs.getInt("line_no"),
                rs.getString("sku_code"),
                rs.getString("sku_name"),
                rs.getString("shipment_batch_id"),
                rs.getString("shipment_batch_no"),
                rs.getString("warehouse_id"),
                rs.getString("warehouse_name"),
                rs.getString("discrepancy_type"),
                rs.getInt("quantity"),
                rs.getBigDecimal("unit_price"),
                rs.getString("currency"),
                rs.getString("status"),
                rs.getString("source_acceptance_id"),
                rs.getString("data_source"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getString("created_by_operator_id"),
                rs.getString("created_by_operator_name"),
                rs.getString("created_by_role_code"),
                rs.getLong("audit_event_id"),
                rs.getString("processing_type"),
                rs.getBigDecimal("refund_amount"),
                rs.getObject("processed_at", OffsetDateTime.class),
                rs.getString("processed_by_operator_id"),
                rs.getString("processed_by_operator_name"),
                rs.getString("processed_by_role_code"),
                rs.getObject("process_audit_event_id") == null ? null : rs.getLong("process_audit_event_id"));
    }
}
