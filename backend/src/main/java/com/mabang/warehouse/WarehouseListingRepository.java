package com.mabang.warehouse;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * T10 上架持久化：上架事实、T4 库存桶余额与不可变流水、以及首次店铺库存恢复事件。
 * 上架只在同一仓库内把 PENDING_LISTING 减少、SELLABLE 增加；不改变残次品、已验收成本或预付款。
 */
@Repository
public class WarehouseListingRepository {

    private final JdbcTemplate jdbc;

    public WarehouseListingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record ListingRow(
            long listingPk, String listingId, String listingNo, String purchaseOrderId, long lineId,
            int lineNo, String skuCode, String skuName, String shipmentBatchId, String shipmentBatchNo,
            String warehouseId, String warehouseName, int listedQuantity, String status, String dataSource,
            OffsetDateTime listedAt, String listedByOperatorId, String listedByOperatorName,
            String listedByRoleCode, long auditEventId, Long storeRecoveryEventId) {
    }

    /** 上架数量汇总行：用于采购单/采购行/批次/仓库的 listedSellable 与 pendingListing 派生。 */
    public record ListingQuantityRow(long lineId, String shipmentBatchId, int listedQuantity) {
    }

    private static final String LISTING_SELECT = """
            SELECT l.listing_pk, l.listing_id, l.listing_no, l.purchase_order_id, l.line_id,
                   pl.line_no, l.sku_code, s.name AS sku_name, l.shipment_batch_id,
                   b.shipment_batch_no, l.warehouse_id, w.name AS warehouse_name, l.listed_quantity,
                   l.status, l.data_source, l.listed_at, l.listed_by_operator_id,
                   l.listed_by_operator_name, l.listed_by_role_code, l.audit_event_id,
                   l.store_recovery_event_id
            FROM goods_listings l
            JOIN purchase_order_lines pl ON pl.line_id = l.line_id
            JOIN internal_skus s ON s.sku_code = l.sku_code
            JOIN shipment_batches b ON b.shipment_batch_id = l.shipment_batch_id
            JOIN warehouses w ON w.warehouse_id = l.warehouse_id
            """;

    public Optional<ListingRow> findListing(String listingId) {
        return jdbc.query(LISTING_SELECT + " WHERE l.listing_id = ?",
                (rs, rowNum) -> mapListing(rs), listingId).stream().findFirst();
    }

    public List<ListingRow> findListingsByOrder(String purchaseOrderId) {
        return jdbc.query(LISTING_SELECT + " WHERE l.purchase_order_id = ? ORDER BY l.listing_pk ASC",
                (rs, rowNum) -> mapListing(rs), purchaseOrderId);
    }

    public List<ListingRow> findListingsByWarehouse(String warehouseId) {
        return jdbc.query(LISTING_SELECT + " WHERE l.warehouse_id = ? ORDER BY l.listing_pk ASC",
                (rs, rowNum) -> mapListing(rs), warehouseId);
    }

    public List<ListingQuantityRow> findListingQuantitiesByOrder(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT line_id, shipment_batch_id, listed_quantity
                        FROM goods_listings
                        WHERE purchase_order_id = ?
                        ORDER BY listing_pk ASC
                        """,
                (rs, rowNum) -> new ListingQuantityRow(
                        rs.getLong("line_id"),
                        rs.getString("shipment_batch_id"),
                        rs.getInt("listed_quantity")),
                purchaseOrderId);
    }

    public int listedQuantityByBatch(String shipmentBatchId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(listed_quantity), 0)
                        FROM goods_listings
                        WHERE shipment_batch_id = ?
                        """,
                Integer.class, shipmentBatchId);
        return total == null ? 0 : total;
    }

    public int listedQuantityByOrder(String purchaseOrderId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(listed_quantity), 0)
                        FROM goods_listings
                        WHERE purchase_order_id = ?
                        """,
                Integer.class, purchaseOrderId);
        return total == null ? 0 : total;
    }

    public int listedQuantityByWarehouse(String warehouseId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(listed_quantity), 0)
                        FROM goods_listings
                        WHERE warehouse_id = ?
                        """,
                Integer.class, warehouseId);
        return total == null ? 0 : total;
    }

    public int pendingListingBalanceBySkuAndWarehouse(String skuCode, String warehouseId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(quantity), 0)
                        FROM inventory_balances
                        WHERE sku_code = ? AND warehouse_id = ? AND bucket_code = 'PENDING_LISTING'
                        """,
                Integer.class, skuCode, warehouseId);
        return total == null ? 0 : total;
    }

    public long nextListingSequence() {
        Long value = jdbc.queryForObject("SELECT NEXT VALUE FOR goods_listing_no_seq", Long.class);
        if (value == null) {
            throw new IllegalStateException("无法读取仓库上架编号序列");
        }
        return value;
    }

    public void insertListing(ListingRow listing) {
        jdbc.update("""
                        INSERT INTO goods_listings
                          (listing_id, listing_no, purchase_order_id, line_id, shipment_batch_id,
                           warehouse_id, sku_code, listed_quantity, status, data_source, listed_at,
                           listed_by_operator_id, listed_by_operator_name, listed_by_role_code,
                           audit_event_id, store_recovery_event_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                listing.listingId(),
                listing.listingNo(),
                listing.purchaseOrderId(),
                listing.lineId(),
                listing.shipmentBatchId(),
                listing.warehouseId(),
                listing.skuCode(),
                listing.listedQuantity(),
                listing.status(),
                listing.dataSource(),
                listing.listedAt(),
                listing.listedByOperatorId(),
                listing.listedByOperatorName(),
                listing.listedByRoleCode(),
                listing.auditEventId(),
                listing.storeRecoveryEventId());
    }

    /** 追加或增加库存桶余额（上架对 PENDING_LISTING 使用负增量、对 SELLABLE 使用正增量）。 */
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

    public boolean recoveryEventExists(String storeId, String skuCode) {
        Integer count = jdbc.queryForObject("""
                        SELECT COUNT(*)
                        FROM store_events
                        WHERE store_id = ? AND sku_code = ? AND event_type = 'INVENTORY_RECOVERED'
                        """,
                Integer.class, storeId, skuCode);
        return count != null && count > 0;
    }

    /** 写入店铺库存恢复事件并返回事件 ID；唯一约束保证同一店铺 × SKU × 事件类型只写入一次。 */
    public long insertRecoveryEvent(String storeId, String skuCode, String eventType, OffsetDateTime occurredAt,
                                    int sellableQuantity, String source, String dataSource, String note) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO store_events
                      (store_id, sku_code, event_type, occurred_at, sellable_quantity, source, data_source, note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, storeId);
            statement.setString(2, skuCode);
            statement.setString(3, eventType);
            statement.setObject(4, occurredAt);
            statement.setInt(5, sellableQuantity);
            statement.setString(6, source);
            statement.setString(7, dataSource);
            statement.setString(8, note);
            return statement;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("无法读取店铺库存恢复事件主键");
        }
        return key.longValue();
    }

    private static ListingRow mapListing(ResultSet rs) throws SQLException {
        long storeRecoveryEventId = rs.getLong("store_recovery_event_id");
        Long storeEvent = rs.wasNull() ? null : storeRecoveryEventId;
        return new ListingRow(
                rs.getLong("listing_pk"),
                rs.getString("listing_id"),
                rs.getString("listing_no"),
                rs.getString("purchase_order_id"),
                rs.getLong("line_id"),
                rs.getInt("line_no"),
                rs.getString("sku_code"),
                rs.getString("sku_name"),
                rs.getString("shipment_batch_id"),
                rs.getString("shipment_batch_no"),
                rs.getString("warehouse_id"),
                rs.getString("warehouse_name"),
                rs.getInt("listed_quantity"),
                rs.getString("status"),
                rs.getString("data_source"),
                rs.getObject("listed_at", OffsetDateTime.class),
                rs.getString("listed_by_operator_id"),
                rs.getString("listed_by_operator_name"),
                rs.getString("listed_by_role_code"),
                rs.getLong("audit_event_id"),
                storeEvent);
    }
}
