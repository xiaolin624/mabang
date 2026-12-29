package com.mabang.purchase;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * T5 持久化：采购单、冻结货源的采购行与仓库分配。
 * 不写平台订单、预付款、库存、验收、差异或财务表；这些由后续票据以独立事实表扩展。
 */
@Repository
public class PurchaseOrderRepository {

    private final JdbcTemplate jdbc;

    public PurchaseOrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record WarehouseRow(String warehouseId, String warehouseName) {
    }

    public record OfferMetaRow(String offerId, String supplierId, boolean activeForNewPurchase) {
    }

    public record OrderRow(
            long orderPk,
            String purchaseOrderId,
            String supplierId,
            String supplierName,
            String currency,
            int totalQuantity,
            BigDecimal totalAmount,
            int lineCount,
            String createdByOperatorId,
            String createdByOperatorName,
            String createdByRoleCode,
            OffsetDateTime createdAt,
            String creationDataSource,
            OffsetDateTime closedAt,
            String closedByOperatorId,
            String closedByOperatorName,
            String closedByRoleCode) {
    }

    public record LineRow(
            long lineId,
            String purchaseOrderId,
            int lineNo,
            String skuCode,
            String skuName,
            String offerId,
            String offerTitle,
            String offerPlatform,
            String supplierId,
            String supplierName,
            BigDecimal unitPrice,
            String currency,
            int orderedQuantity,
            BigDecimal lineAmount,
            Integer moqQuantity,
            String moqText,
            String moqUnit,
            String moqLabel,
            boolean moqMissing,
            boolean moqMissingAcknowledged,
            String sourceUrl,
            String sourceImageUrl,
            String imagePath,
            boolean imageCached,
            String snapshotId,
            String capturedAt,
            String rawFile,
            String rawSha256,
            String channelKeyword,
            String channelUrl,
            String extraction,
            String offerDataSource,
            String creationQuantitySource,
            Integer replenishmentSuggestedQuantity,
            Integer replenishmentEffectiveQuantity,
            Long replenishmentOverrideId,
            String replenishmentOverrideReason,
            String replenishmentContextJson,
            OffsetDateTime createdAt) {
    }

    public record AllocationRow(long allocationId, long lineId, String purchaseOrderId, String warehouseId,
                                String warehouseName, int quantity) {
    }

    /** T6：1688 模拟平台订单事实。status 只有 PENDING_PULL（待拉取）与 PAID（订单拉取后视为已支付）。 */
    public record PlatformOrderRow(
            long platformOrderPk,
            String platformOrderId,
            String platformOrderNo,
            String purchaseOrderId,
            String status,
            String currency,
            int totalQuantity,
            BigDecimal totalAmount,
            boolean simulated,
            String dataSource,
            OffsetDateTime placedAt,
            String placedByOperatorId,
            String placedByOperatorName,
            String placedByRoleCode,
            OffsetDateTime pulledAt,
            String pulledByOperatorId,
            String pulledByOperatorName,
            String pulledByRoleCode,
            Long pullAuditEventId) {
    }

    /** T6：预付款事实。金额等于平台订单整单金额；仅订单拉取时生成一笔。 */
    public record PrepaymentRow(
            long prepaymentPk,
            String prepaymentId,
            String purchaseOrderId,
            String platformOrderId,
            BigDecimal amount,
            String currency,
            int paidQuantity,
            String status,
            boolean simulated,
            String dataSource,
            OffsetDateTime recordedAt,
            String recordedByOperatorId,
            String recordedByOperatorName,
            String recordedByRoleCode,
            long auditEventId) {
    }

    /** T7：模拟供应商发货批次事实；状态只表示供应商已声明发货（模拟），不代表仓库实收。 */
    public record ShipmentBatchRow(
            long batchPk,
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
            String status,
            boolean simulated,
            String dataSource,
            String simulatedCarrier,
            String simulatedTrackingNo,
            String logisticsNote,
            OffsetDateTime declaredAt,
            String declaredByOperatorId,
            String declaredByOperatorName,
            String declaredByRoleCode,
            long auditEventId) {
    }

    public List<WarehouseRow> findWarehouses() {
        return jdbc.query("SELECT warehouse_id, name FROM warehouses ORDER BY display_order ASC",
                (rs, rowNum) -> new WarehouseRow(rs.getString("warehouse_id"), rs.getString("name")));
    }

    /** 货源所属供应商与是否可用于新采购；货源不存在返回 null。 */
    public OfferMetaRow findOfferMeta(String offerId) {
        List<OfferMetaRow> rows = jdbc.query(
                "SELECT offer_id, supplier_id, active_for_new_purchase FROM offers WHERE offer_id = ?",
                (rs, rowNum) -> new OfferMetaRow(
                        rs.getString("offer_id"),
                        rs.getString("supplier_id"),
                        rs.getBoolean("active_for_new_purchase")),
                offerId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public long nextOrderSequence() {
        Long value = jdbc.queryForObject("SELECT NEXT VALUE FOR purchase_order_no_seq", Long.class);
        if (value == null) {
            throw new IllegalStateException("无法读取采购单编号序列");
        }
        return value;
    }

    public long countOrders() {
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM purchase_orders", Long.class);
        return total == null ? 0 : total;
    }

    public List<OrderRow> findOrderPage(int limit, int offset) {
        return jdbc.query("""
                        SELECT order_pk, purchase_order_id, supplier_id, supplier_name, currency,
                               total_quantity, total_amount, line_count,
                               created_by_operator_id, created_by_operator_name, created_by_role_code,
                               created_at, creation_data_source, closed_at,
                               closed_by_operator_id, closed_by_operator_name, closed_by_role_code
                        FROM purchase_orders
                        ORDER BY created_at DESC, order_pk DESC
                        LIMIT ? OFFSET ?
                        """,
                (rs, rowNum) -> mapOrder(rs), limit, offset);
    }

    public Optional<OrderRow> findOrder(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT order_pk, purchase_order_id, supplier_id, supplier_name, currency,
                               total_quantity, total_amount, line_count,
                               created_by_operator_id, created_by_operator_name, created_by_role_code,
                               created_at, creation_data_source, closed_at,
                               closed_by_operator_id, closed_by_operator_name, closed_by_role_code
                        FROM purchase_orders
                        WHERE purchase_order_id = ?
                        """,
                (rs, rowNum) -> mapOrder(rs), purchaseOrderId).stream().findFirst();
    }

    public void insertOrder(OrderRow order) {
        jdbc.update("""
                        INSERT INTO purchase_orders
                          (purchase_order_id, supplier_id, supplier_name, currency, total_quantity,
                           total_amount, line_count, created_by_operator_id, created_by_operator_name,
                           created_by_role_code, created_at, creation_data_source)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                order.purchaseOrderId(),
                order.supplierId(),
                order.supplierName(),
                order.currency(),
                order.totalQuantity(),
                order.totalAmount(),
                order.lineCount(),
                order.createdByOperatorId(),
                order.createdByOperatorName(),
                order.createdByRoleCode(),
                order.createdAt(),
                order.creationDataSource());
    }

    public long insertLine(LineRow line) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO purchase_order_lines
                      (purchase_order_id, line_no, sku_code, sku_name, offer_id, offer_title, offer_platform,
                       supplier_id, supplier_name, unit_price, currency, ordered_quantity, line_amount,
                       moq_quantity, moq_text, moq_unit, moq_label, moq_missing, moq_missing_acknowledged,
                       source_url, source_image_url, image_path, image_cached, snapshot_id, captured_at,
                       raw_file, raw_sha256, channel_keyword, channel_url, extraction, offer_data_source,
                       creation_quantity_source, replenishment_suggested_quantity,
                       replenishment_effective_quantity, replenishment_override_id,
                       replenishment_override_reason, replenishment_context_json, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                            ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, line.purchaseOrderId());
            statement.setInt(2, line.lineNo());
            statement.setString(3, line.skuCode());
            statement.setString(4, line.skuName());
            statement.setString(5, line.offerId());
            statement.setString(6, line.offerTitle());
            statement.setString(7, line.offerPlatform());
            statement.setString(8, line.supplierId());
            statement.setString(9, line.supplierName());
            statement.setBigDecimal(10, line.unitPrice());
            statement.setString(11, line.currency());
            statement.setInt(12, line.orderedQuantity());
            statement.setBigDecimal(13, line.lineAmount());
            setNullableInt(statement, 14, line.moqQuantity());
            statement.setString(15, line.moqText());
            statement.setString(16, line.moqUnit());
            statement.setString(17, line.moqLabel());
            statement.setBoolean(18, line.moqMissing());
            statement.setBoolean(19, line.moqMissingAcknowledged());
            statement.setString(20, line.sourceUrl());
            statement.setString(21, line.sourceImageUrl());
            statement.setString(22, line.imagePath());
            statement.setBoolean(23, line.imageCached());
            statement.setString(24, line.snapshotId());
            statement.setString(25, line.capturedAt());
            statement.setString(26, line.rawFile());
            statement.setString(27, line.rawSha256());
            statement.setString(28, line.channelKeyword());
            statement.setString(29, line.channelUrl());
            statement.setString(30, line.extraction());
            statement.setString(31, line.offerDataSource());
            statement.setString(32, line.creationQuantitySource());
            setNullableInt(statement, 33, line.replenishmentSuggestedQuantity());
            setNullableInt(statement, 34, line.replenishmentEffectiveQuantity());
            setNullableLong(statement, 35, line.replenishmentOverrideId());
            statement.setString(36, line.replenishmentOverrideReason());
            statement.setString(37, line.replenishmentContextJson());
            statement.setObject(38, line.createdAt());
            return statement;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("无法读取采购行主键");
        }
        return key.longValue();
    }

    public void insertAllocation(long lineId, String purchaseOrderId, String warehouseId, int quantity) {
        jdbc.update("""
                        INSERT INTO purchase_order_allocations
                          (line_id, purchase_order_id, warehouse_id, quantity)
                        VALUES (?, ?, ?, ?)
                        """,
                lineId, purchaseOrderId, warehouseId, quantity);
    }

    public List<LineRow> findLines(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT line_id, purchase_order_id, line_no, sku_code, sku_name, offer_id,
                               offer_title, offer_platform, supplier_id, supplier_name, unit_price, currency,
                               ordered_quantity, line_amount, moq_quantity, moq_text, moq_unit, moq_label,
                               moq_missing, moq_missing_acknowledged, source_url, source_image_url, image_path,
                               image_cached, snapshot_id, captured_at, raw_file, raw_sha256, channel_keyword,
                               channel_url, extraction, offer_data_source, creation_quantity_source,
                               replenishment_suggested_quantity, replenishment_effective_quantity,
                               replenishment_override_id, replenishment_override_reason,
                               replenishment_context_json, created_at
                        FROM purchase_order_lines
                        WHERE purchase_order_id = ?
                        ORDER BY line_no ASC
                        """,
                (rs, rowNum) -> mapLine(rs), purchaseOrderId);
    }

    public List<AllocationRow> findOrderAllocations(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT a.allocation_id, a.line_id, a.purchase_order_id, a.warehouse_id,
                               w.name AS warehouse_name, a.quantity
                        FROM purchase_order_allocations a
                        JOIN warehouses w ON w.warehouse_id = a.warehouse_id
                        WHERE a.purchase_order_id = ?
                        ORDER BY a.line_id ASC, a.allocation_id ASC
                        """,
                (rs, rowNum) -> new AllocationRow(
                        rs.getLong("allocation_id"),
                        rs.getLong("line_id"),
                        rs.getString("purchase_order_id"),
                        rs.getString("warehouse_id"),
                        rs.getString("warehouse_name"),
                        rs.getInt("quantity")),
                purchaseOrderId);
    }

    /**
     * 采购单关闭（T12 终态）：仅当尚未关闭时写入关闭时间与触发动作的操作人；返回受影响行数。
     * 已关闭的采购单不会再次更新（不能重开、不能改关闭事实）。
     */
    public int markOrderClosed(String purchaseOrderId, OffsetDateTime closedAt, String operatorId,
                               String operatorName, String roleCode) {
        return jdbc.update("""
                        UPDATE purchase_orders
                        SET closed_at = ?, closed_by_operator_id = ?, closed_by_operator_name = ?,
                            closed_by_role_code = ?
                        WHERE purchase_order_id = ? AND closed_at IS NULL
                        """,
                closedAt, operatorId, operatorName, roleCode, purchaseOrderId);
    }

    /** 锁定采购单行以串行化同一采购单的模拟下单/订单拉取，避免并发产生重复平台订单或重复预付款。 */
    public Optional<OrderRow> lockOrder(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT order_pk, purchase_order_id, supplier_id, supplier_name, currency,
                               total_quantity, total_amount, line_count,
                               created_by_operator_id, created_by_operator_name, created_by_role_code,
                               created_at, creation_data_source, closed_at,
                               closed_by_operator_id, closed_by_operator_name, closed_by_role_code
                        FROM purchase_orders
                        WHERE purchase_order_id = ?
                        FOR UPDATE
                        """,
                (rs, rowNum) -> mapOrder(rs), purchaseOrderId).stream().findFirst();
    }

    public Optional<PlatformOrderRow> findPlatformOrder(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT platform_order_pk, platform_order_id, platform_order_no, purchase_order_id,
                               status, currency, total_quantity, total_amount, simulated, data_source,
                               placed_at, placed_by_operator_id, placed_by_operator_name, placed_by_role_code,
                               pulled_at, pulled_by_operator_id, pulled_by_operator_name, pulled_by_role_code,
                               pull_audit_event_id
                        FROM platform_orders
                        WHERE purchase_order_id = ?
                        """,
                (rs, rowNum) -> mapPlatformOrder(rs), purchaseOrderId).stream().findFirst();
    }

    public Optional<PlatformOrderRow> lockPlatformOrder(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT platform_order_pk, platform_order_id, platform_order_no, purchase_order_id,
                               status, currency, total_quantity, total_amount, simulated, data_source,
                               placed_at, placed_by_operator_id, placed_by_operator_name, placed_by_role_code,
                               pulled_at, pulled_by_operator_id, pulled_by_operator_name, pulled_by_role_code,
                               pull_audit_event_id
                        FROM platform_orders
                        WHERE purchase_order_id = ?
                        FOR UPDATE
                        """,
                (rs, rowNum) -> mapPlatformOrder(rs), purchaseOrderId).stream().findFirst();
    }

    public void insertPlatformOrder(PlatformOrderRow order) {
        jdbc.update("""
                        INSERT INTO platform_orders
                          (platform_order_id, platform_order_no, purchase_order_id, status, currency,
                           total_quantity, total_amount, simulated, data_source, placed_at,
                           placed_by_operator_id, placed_by_operator_name, placed_by_role_code)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                order.platformOrderId(),
                order.platformOrderNo(),
                order.purchaseOrderId(),
                order.status(),
                order.currency(),
                order.totalQuantity(),
                order.totalAmount(),
                order.simulated(),
                order.dataSource(),
                order.placedAt(),
                order.placedByOperatorId(),
                order.placedByOperatorName(),
                order.placedByRoleCode());
    }

    /** 仅允许 PENDING_PULL -> PAID 的状态转换；返回受影响行数。 */
    public int markPlatformOrderPaid(String platformOrderId, OffsetDateTime pulledAt, String operatorId,
                                     String operatorName, String roleCode, long pullAuditEventId) {
        return jdbc.update("""
                        UPDATE platform_orders
                        SET status = 'PAID', pulled_at = ?, pulled_by_operator_id = ?,
                            pulled_by_operator_name = ?, pulled_by_role_code = ?, pull_audit_event_id = ?
                        WHERE platform_order_id = ? AND status = 'PENDING_PULL'
                        """,
                pulledAt, operatorId, operatorName, roleCode, pullAuditEventId, platformOrderId);
    }

    public Optional<PrepaymentRow> findPrepayment(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT prepayment_pk, prepayment_id, purchase_order_id, platform_order_id,
                               amount, currency, paid_quantity, status, simulated, data_source,
                               recorded_at, recorded_by_operator_id, recorded_by_operator_name,
                               recorded_by_role_code, audit_event_id
                        FROM prepayments
                        WHERE purchase_order_id = ?
                        """,
                (rs, rowNum) -> mapPrepayment(rs), purchaseOrderId).stream().findFirst();
    }

    public void insertPrepayment(PrepaymentRow prepayment) {
        jdbc.update("""
                        INSERT INTO prepayments
                          (prepayment_id, purchase_order_id, platform_order_id, amount, currency, paid_quantity,
                           status, simulated, data_source, recorded_at, recorded_by_operator_id,
                           recorded_by_operator_name, recorded_by_role_code, audit_event_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                prepayment.prepaymentId(),
                prepayment.purchaseOrderId(),
                prepayment.platformOrderId(),
                prepayment.amount(),
                prepayment.currency(),
                prepayment.paidQuantity(),
                prepayment.status(),
                prepayment.simulated(),
                prepayment.dataSource(),
                prepayment.recordedAt(),
                prepayment.recordedByOperatorId(),
                prepayment.recordedByOperatorName(),
                prepayment.recordedByRoleCode(),
                prepayment.auditEventId());
    }

    public long nextShipmentBatchSequence() {
        Long value = jdbc.queryForObject("SELECT NEXT VALUE FOR shipment_batch_no_seq", Long.class);
        if (value == null) {
            throw new IllegalStateException("无法读取发货批次编号序列");
        }
        return value;
    }

    public void insertShipmentBatch(ShipmentBatchRow batch) {
        jdbc.update("""
                        INSERT INTO shipment_batches
                          (shipment_batch_id, shipment_batch_no, purchase_order_id, line_id, warehouse_id,
                           supplier_declared_quantity, status, simulated, data_source, simulated_carrier,
                           simulated_tracking_no, logistics_note, declared_at, declared_by_operator_id,
                           declared_by_operator_name, declared_by_role_code, audit_event_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                batch.shipmentBatchId(),
                batch.shipmentBatchNo(),
                batch.purchaseOrderId(),
                batch.lineId(),
                batch.warehouseId(),
                batch.supplierDeclaredQuantity(),
                batch.status(),
                batch.simulated(),
                batch.dataSource(),
                batch.simulatedCarrier(),
                batch.simulatedTrackingNo(),
                batch.logisticsNote(),
                batch.declaredAt(),
                batch.declaredByOperatorId(),
                batch.declaredByOperatorName(),
                batch.declaredByRoleCode(),
                batch.auditEventId());
    }

    public List<ShipmentBatchRow> findShipmentBatches(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT b.batch_pk, b.shipment_batch_id, b.shipment_batch_no, b.purchase_order_id,
                               b.line_id, l.line_no, l.sku_code, l.sku_name, b.warehouse_id,
                               w.name AS warehouse_name, b.supplier_declared_quantity, b.status,
                               b.simulated, b.data_source, b.simulated_carrier, b.simulated_tracking_no,
                               b.logistics_note, b.declared_at, b.declared_by_operator_id,
                               b.declared_by_operator_name, b.declared_by_role_code, b.audit_event_id
                        FROM shipment_batches b
                        JOIN purchase_order_lines l ON l.line_id = b.line_id
                        JOIN warehouses w ON w.warehouse_id = b.warehouse_id
                        WHERE b.purchase_order_id = ?
                        ORDER BY b.batch_pk ASC
                        """,
                (rs, rowNum) -> mapShipmentBatch(rs), purchaseOrderId);
    }

    public int declaredQuantityByOrder(String purchaseOrderId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(supplier_declared_quantity), 0)
                        FROM shipment_batches
                        WHERE purchase_order_id = ?
                        """,
                Integer.class, purchaseOrderId);
        return total == null ? 0 : total;
    }

    public int declaredQuantityByLine(long lineId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(supplier_declared_quantity), 0)
                        FROM shipment_batches
                        WHERE line_id = ?
                        """,
                Integer.class, lineId);
        return total == null ? 0 : total;
    }

    public int declaredQuantityByLineWarehouse(long lineId, String warehouseId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(supplier_declared_quantity), 0)
                        FROM shipment_batches
                        WHERE line_id = ? AND warehouse_id = ?
                        """,
                Integer.class, lineId, warehouseId);
        return total == null ? 0 : total;
    }

    public List<AllocationRow> findLineAllocations(long lineId) {
        return jdbc.query("""
                        SELECT a.allocation_id, a.line_id, a.purchase_order_id, a.warehouse_id,
                               w.name AS warehouse_name, a.quantity
                        FROM purchase_order_allocations a
                        JOIN warehouses w ON w.warehouse_id = a.warehouse_id
                        WHERE a.line_id = ?
                        ORDER BY a.allocation_id ASC
                        """,
                (rs, rowNum) -> new AllocationRow(
                        rs.getLong("allocation_id"),
                        rs.getLong("line_id"),
                        rs.getString("purchase_order_id"),
                        rs.getString("warehouse_id"),
                        rs.getString("warehouse_name"),
                        rs.getInt("quantity")),
                lineId);
    }

    /**
     * 已采购未验收入库数量：未关闭采购单中尚未验收合格、且未被残次或取消扣除的已采购预期入库数量。
     * 按采购行计算：下单数量 - 累计验收合格数量 - 累计残次品数量（T9 验收事实）- 已取消未发数量
     * （T11：已处理为退款、不补发的 SHORT 差异；待处理 SHORT 不计入）。未验收的实收仍属于预期入库数量，不在此扣除。
     * 该值只由服务端计算，客户端不能提交。
     */
    public int incomingNotAcceptedQuantity(String skuCode) {
        Integer incoming = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(
                            CASE WHEN l.ordered_quantity
                                      - COALESCE((SELECT SUM(a.accepted_qualified_quantity + a.defective_quantity)
                                                  FROM goods_acceptances a
                                                  WHERE a.line_id = l.line_id), 0)
                                      - COALESCE((SELECT SUM(d.quantity)
                                                  FROM discrepancy_items d
                                                  WHERE d.line_id = l.line_id
                                                    AND d.discrepancy_type = 'SHORT'
                                                    AND d.status = 'PROCESSED'), 0) > 0
                                 THEN l.ordered_quantity
                                      - COALESCE((SELECT SUM(a.accepted_qualified_quantity + a.defective_quantity)
                                                  FROM goods_acceptances a
                                                  WHERE a.line_id = l.line_id), 0)
                                      - COALESCE((SELECT SUM(d.quantity)
                                                  FROM discrepancy_items d
                                                  WHERE d.line_id = l.line_id
                                                    AND d.discrepancy_type = 'SHORT'
                                                    AND d.status = 'PROCESSED'), 0)
                                 ELSE 0 END), 0)
                        FROM purchase_order_lines l
                        JOIN purchase_orders o ON o.purchase_order_id = l.purchase_order_id
                        WHERE l.sku_code = ? AND o.closed_at IS NULL
                        """,
                Integer.class, skuCode);
        return incoming == null ? 0 : incoming;
    }

    private static void setNullableInt(PreparedStatement statement, int index, Integer value)
            throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.INTEGER);
        } else {
            statement.setInt(index, value);
        }
    }

    private static void setNullableLong(PreparedStatement statement, int index, Long value)
            throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.BIGINT);
        } else {
            statement.setLong(index, value);
        }
    }

    private static OrderRow mapOrder(ResultSet rs) throws SQLException {
        return new OrderRow(
                rs.getLong("order_pk"),
                rs.getString("purchase_order_id"),
                rs.getString("supplier_id"),
                rs.getString("supplier_name"),
                rs.getString("currency"),
                rs.getInt("total_quantity"),
                rs.getBigDecimal("total_amount"),
                rs.getInt("line_count"),
                rs.getString("created_by_operator_id"),
                rs.getString("created_by_operator_name"),
                rs.getString("created_by_role_code"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getString("creation_data_source"),
                rs.getObject("closed_at", OffsetDateTime.class),
                rs.getString("closed_by_operator_id"),
                rs.getString("closed_by_operator_name"),
                rs.getString("closed_by_role_code"));
    }

    private static PlatformOrderRow mapPlatformOrder(ResultSet rs) throws SQLException {
        Long pullAuditEventId = rs.getObject("pull_audit_event_id") == null
                ? null : rs.getLong("pull_audit_event_id");
        return new PlatformOrderRow(
                rs.getLong("platform_order_pk"),
                rs.getString("platform_order_id"),
                rs.getString("platform_order_no"),
                rs.getString("purchase_order_id"),
                rs.getString("status"),
                rs.getString("currency"),
                rs.getInt("total_quantity"),
                rs.getBigDecimal("total_amount"),
                rs.getBoolean("simulated"),
                rs.getString("data_source"),
                rs.getObject("placed_at", OffsetDateTime.class),
                rs.getString("placed_by_operator_id"),
                rs.getString("placed_by_operator_name"),
                rs.getString("placed_by_role_code"),
                rs.getObject("pulled_at", OffsetDateTime.class),
                rs.getString("pulled_by_operator_id"),
                rs.getString("pulled_by_operator_name"),
                rs.getString("pulled_by_role_code"),
                pullAuditEventId);
    }

    private static PrepaymentRow mapPrepayment(ResultSet rs) throws SQLException {
        return new PrepaymentRow(
                rs.getLong("prepayment_pk"),
                rs.getString("prepayment_id"),
                rs.getString("purchase_order_id"),
                rs.getString("platform_order_id"),
                rs.getBigDecimal("amount"),
                rs.getString("currency"),
                rs.getInt("paid_quantity"),
                rs.getString("status"),
                rs.getBoolean("simulated"),
                rs.getString("data_source"),
                rs.getObject("recorded_at", OffsetDateTime.class),
                rs.getString("recorded_by_operator_id"),
                rs.getString("recorded_by_operator_name"),
                rs.getString("recorded_by_role_code"),
                rs.getLong("audit_event_id"));
    }

    private static ShipmentBatchRow mapShipmentBatch(ResultSet rs) throws SQLException {
        return new ShipmentBatchRow(
                rs.getLong("batch_pk"),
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
                rs.getString("status"),
                rs.getBoolean("simulated"),
                rs.getString("data_source"),
                rs.getString("simulated_carrier"),
                rs.getString("simulated_tracking_no"),
                rs.getString("logistics_note"),
                rs.getObject("declared_at", OffsetDateTime.class),
                rs.getString("declared_by_operator_id"),
                rs.getString("declared_by_operator_name"),
                rs.getString("declared_by_role_code"),
                rs.getLong("audit_event_id"));
    }

    private static LineRow mapLine(ResultSet rs) throws SQLException {
        Integer moqQuantity = rs.getObject("moq_quantity") == null ? null : rs.getInt("moq_quantity");
        Integer suggested = rs.getObject("replenishment_suggested_quantity") == null
                ? null : rs.getInt("replenishment_suggested_quantity");
        Integer effective = rs.getObject("replenishment_effective_quantity") == null
                ? null : rs.getInt("replenishment_effective_quantity");
        Long overrideId = rs.getObject("replenishment_override_id") == null
                ? null : rs.getLong("replenishment_override_id");
        return new LineRow(
                rs.getLong("line_id"),
                rs.getString("purchase_order_id"),
                rs.getInt("line_no"),
                rs.getString("sku_code"),
                rs.getString("sku_name"),
                rs.getString("offer_id"),
                rs.getString("offer_title"),
                rs.getString("offer_platform"),
                rs.getString("supplier_id"),
                rs.getString("supplier_name"),
                rs.getBigDecimal("unit_price"),
                rs.getString("currency"),
                rs.getInt("ordered_quantity"),
                rs.getBigDecimal("line_amount"),
                moqQuantity,
                rs.getString("moq_text"),
                rs.getString("moq_unit"),
                rs.getString("moq_label"),
                rs.getBoolean("moq_missing"),
                rs.getBoolean("moq_missing_acknowledged"),
                rs.getString("source_url"),
                rs.getString("source_image_url"),
                rs.getString("image_path"),
                rs.getBoolean("image_cached"),
                rs.getString("snapshot_id"),
                rs.getString("captured_at"),
                rs.getString("raw_file"),
                rs.getString("raw_sha256"),
                rs.getString("channel_keyword"),
                rs.getString("channel_url"),
                rs.getString("extraction"),
                rs.getString("offer_data_source"),
                rs.getString("creation_quantity_source"),
                suggested,
                effective,
                overrideId,
                rs.getString("replenishment_override_reason"),
                rs.getString("replenishment_context_json"),
                rs.getObject("created_at", OffsetDateTime.class));
    }
}
