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
     * T5 尚无收货/验收/差异/取消事实，未关闭采购行的下单数量全部仍是尚未验收合格的预期入库数量。
     * T9/T11 接入验收合格、残次与已取消未发事实后，在本查询中按采购行扣除；该值只由服务端计算。
     */
    public int incomingNotAcceptedQuantity(String skuCode) {
        Integer incoming = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(l.ordered_quantity), 0)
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
