package com.mabang.warehouse;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * T8 仓库实收持久化：仓库上下文、发货批次（按仓库过滤）、实收事实与按采购单/行/批次的实收汇总。
 * 只读写 goods_receipts；不写库存余额、库存流水、验收或财务表。
 */
@Repository
public class WarehouseReceiptRepository {

    private final JdbcTemplate jdbc;

    public WarehouseReceiptRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record WarehouseRow(String warehouseId, String warehouseName) {
    }

    /** 待收批次基础事实（不包含实收汇总），用于校验与权限判断。 */
    public record BatchRow(
            String shipmentBatchId,
            String shipmentBatchNo,
            String purchaseOrderId,
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String warehouseId,
            String warehouseName,
            int supplierDeclaredQuantity,
            boolean simulated,
            String dataSource,
            String simulatedCarrier,
            String simulatedTrackingNo,
            String logisticsNote,
            OffsetDateTime declaredAt,
            String declaredByOperatorId,
            String declaredByOperatorName,
            String declaredByRoleCode,
            long auditEventId,
            int orderedQuantity,
            OffsetDateTime closedAt) {
    }

    /** 某仓批次的实收汇总：批次累计实收与采购行累计实收（跨仓）。 */
    public record BatchListRow(BatchRow batch, int batchReceivedQuantity, int lineReceivedQuantity) {
    }

    /** 实收记录视图行。 */
    public record GoodsReceiptRow(
            String receiptId, String receiptNo, String purchaseOrderId, long lineId, int lineNo,
            String skuCode, String skuName, String shipmentBatchId, String shipmentBatchNo,
            String warehouseId, String warehouseName, int receivedQuantity, String status,
            String dataSource, OffsetDateTime receivedAt, String receivedByOperatorId,
            String receivedByOperatorName, String receivedByRoleCode, long auditEventId) {
    }

    /** 按采购单的实收数量汇总（行级派生，供数量链使用）。 */
    public record ReceiptQuantityRow(String shipmentBatchId, long lineId, int receivedQuantity) {
    }

    public List<WarehouseRow> findWarehouses() {
        return jdbc.query("SELECT warehouse_id, name FROM warehouses ORDER BY display_order ASC",
                (rs, rowNum) -> new WarehouseRow(rs.getString("warehouse_id"), rs.getString("name")));
    }

    public Optional<WarehouseRow> findWarehouse(String warehouseId) {
        return jdbc.query("SELECT warehouse_id, name FROM warehouses WHERE warehouse_id = ?",
                (rs, rowNum) -> new WarehouseRow(rs.getString("warehouse_id"), rs.getString("name")),
                warehouseId).stream().findFirst();
    }

    private static final String BATCH_SELECT = """
            SELECT b.shipment_batch_id, b.shipment_batch_no, b.purchase_order_id, b.line_id, l.line_no,
                   l.sku_code, l.sku_name, b.warehouse_id, w.name AS warehouse_name,
                   b.supplier_declared_quantity, b.simulated, b.data_source, b.simulated_carrier,
                   b.simulated_tracking_no, b.logistics_note, b.declared_at,
                   b.declared_by_operator_id, b.declared_by_operator_name, b.declared_by_role_code,
                   b.audit_event_id, l.ordered_quantity, o.closed_at
            FROM shipment_batches b
            JOIN purchase_order_lines l ON l.line_id = b.line_id
            JOIN purchase_orders o ON o.purchase_order_id = b.purchase_order_id
            JOIN warehouses w ON w.warehouse_id = b.warehouse_id
            """;

    public Optional<BatchRow> findBatch(String shipmentBatchId) {
        return jdbc.query(BATCH_SELECT + " WHERE b.shipment_batch_id = ?",
                (rs, rowNum) -> mapBatch(rs), shipmentBatchId).stream().findFirst();
    }

    /** 当前仓库上下文中的全部发货批次，仅按目的仓过滤；同时计算批次与采购行累计实收。 */
    public List<BatchListRow> findBatchesByWarehouse(String warehouseId) {
        return jdbc.query("""
                        SELECT b.shipment_batch_id, b.shipment_batch_no, b.purchase_order_id, b.line_id,
                               l.line_no, l.sku_code, l.sku_name, b.warehouse_id, w.name AS warehouse_name,
                               b.supplier_declared_quantity, b.simulated, b.data_source,
                               b.simulated_carrier, b.simulated_tracking_no, b.logistics_note, b.declared_at,
                               b.declared_by_operator_id, b.declared_by_operator_name,
                               b.declared_by_role_code, b.audit_event_id, l.ordered_quantity, o.closed_at,
                               COALESCE((SELECT SUM(r.received_quantity) FROM goods_receipts r
                                         WHERE r.shipment_batch_id = b.shipment_batch_id), 0)
                                   AS batch_received_quantity,
                               COALESCE((SELECT SUM(r.received_quantity) FROM goods_receipts r
                                         WHERE r.line_id = b.line_id), 0)
                                   AS line_received_quantity
                        FROM shipment_batches b
                        JOIN purchase_order_lines l ON l.line_id = b.line_id
                        JOIN purchase_orders o ON o.purchase_order_id = b.purchase_order_id
                        JOIN warehouses w ON w.warehouse_id = b.warehouse_id
                        WHERE b.warehouse_id = ?
                        ORDER BY b.batch_pk ASC
                        """,
                (rs, rowNum) -> new BatchListRow(
                        mapBatch(rs),
                        rs.getInt("batch_received_quantity"),
                        rs.getInt("line_received_quantity")),
                warehouseId);
    }

    public List<GoodsReceiptRow> findReceiptsByWarehouse(String warehouseId) {
        return jdbc.query("""
                        SELECT r.receipt_id, r.receipt_no, r.purchase_order_id, r.line_id, l.line_no,
                               l.sku_code, l.sku_name, r.shipment_batch_id, b.shipment_batch_no,
                               r.warehouse_id, w.name AS warehouse_name, r.received_quantity, r.status,
                               r.data_source, r.received_at, r.received_by_operator_id,
                               r.received_by_operator_name, r.received_by_role_code, r.audit_event_id
                        FROM goods_receipts r
                        JOIN shipment_batches b ON b.shipment_batch_id = r.shipment_batch_id
                        JOIN purchase_order_lines l ON l.line_id = r.line_id
                        JOIN warehouses w ON w.warehouse_id = r.warehouse_id
                        WHERE r.warehouse_id = ?
                        ORDER BY r.receipt_pk ASC
                        """,
                (rs, rowNum) -> mapReceipt(rs), warehouseId);
    }

    public List<ReceiptQuantityRow> findReceiptQuantitiesByOrder(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT shipment_batch_id, line_id, received_quantity
                        FROM goods_receipts
                        WHERE purchase_order_id = ?
                        ORDER BY receipt_pk ASC
                        """,
                (rs, rowNum) -> new ReceiptQuantityRow(
                        rs.getString("shipment_batch_id"),
                        rs.getLong("line_id"),
                        rs.getInt("received_quantity")),
                purchaseOrderId);
    }

    public int receivedQuantityByOrder(String purchaseOrderId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(received_quantity), 0)
                        FROM goods_receipts
                        WHERE purchase_order_id = ?
                        """,
                Integer.class, purchaseOrderId);
        return total == null ? 0 : total;
    }

    public int receivedQuantityByLine(long lineId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(received_quantity), 0)
                        FROM goods_receipts
                        WHERE line_id = ?
                        """,
                Integer.class, lineId);
        return total == null ? 0 : total;
    }

    public int receivedQuantityByBatch(String shipmentBatchId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(received_quantity), 0)
                        FROM goods_receipts
                        WHERE shipment_batch_id = ?
                        """,
                Integer.class, shipmentBatchId);
        return total == null ? 0 : total;
    }

    public long nextReceiptSequence() {
        Long value = jdbc.queryForObject("SELECT NEXT VALUE FOR goods_receipt_no_seq", Long.class);
        if (value == null) {
            throw new IllegalStateException("无法读取仓库实收编号序列");
        }
        return value;
    }

    public void insertReceipt(GoodsReceiptRow receipt, long auditEventId) {
        jdbc.update("""
                        INSERT INTO goods_receipts
                          (receipt_id, receipt_no, purchase_order_id, line_id, shipment_batch_id,
                           warehouse_id, received_quantity, status, data_source, received_at,
                           received_by_operator_id, received_by_operator_name, received_by_role_code,
                           audit_event_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                receipt.receiptId(),
                receipt.receiptNo(),
                receipt.purchaseOrderId(),
                receipt.lineId(),
                receipt.shipmentBatchId(),
                receipt.warehouseId(),
                receipt.receivedQuantity(),
                receipt.status(),
                receipt.dataSource(),
                receipt.receivedAt(),
                receipt.receivedByOperatorId(),
                receipt.receivedByOperatorName(),
                receipt.receivedByRoleCode(),
                auditEventId);
    }

    private static BatchRow mapBatch(ResultSet rs) throws SQLException {
        return new BatchRow(
                rs.getString("shipment_batch_id"),
                rs.getString("shipment_batch_no"),
                rs.getString("purchase_order_id"),
                rs.getLong("line_id"),
                rs.getInt("line_no"),
                rs.getString("sku_code"),
                rs.getString("sku_name"),
                rs.getString("warehouse_id"),
                rs.getString("warehouse_name"),
                rs.getInt("supplier_declared_quantity"),
                rs.getBoolean("simulated"),
                rs.getString("data_source"),
                rs.getString("simulated_carrier"),
                rs.getString("simulated_tracking_no"),
                rs.getString("logistics_note"),
                rs.getObject("declared_at", OffsetDateTime.class),
                rs.getString("declared_by_operator_id"),
                rs.getString("declared_by_operator_name"),
                rs.getString("declared_by_role_code"),
                rs.getLong("audit_event_id"),
                rs.getInt("ordered_quantity"),
                rs.getObject("closed_at", OffsetDateTime.class));
    }

    private static GoodsReceiptRow mapReceipt(ResultSet rs) throws SQLException {
        return new GoodsReceiptRow(
                rs.getString("receipt_id"),
                rs.getString("receipt_no"),
                rs.getString("purchase_order_id"),
                rs.getLong("line_id"),
                rs.getInt("line_no"),
                rs.getString("sku_code"),
                rs.getString("sku_name"),
                rs.getString("shipment_batch_id"),
                rs.getString("shipment_batch_no"),
                rs.getString("warehouse_id"),
                rs.getString("warehouse_name"),
                rs.getInt("received_quantity"),
                rs.getString("status"),
                rs.getString("data_source"),
                rs.getObject("received_at", OffsetDateTime.class),
                rs.getString("received_by_operator_id"),
                rs.getString("received_by_operator_name"),
                rs.getString("received_by_role_code"),
                rs.getLong("audit_event_id"));
    }
}
