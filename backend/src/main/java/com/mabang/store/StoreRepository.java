package com.mabang.store;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 店铺模拟只读查询：模拟店铺、仓库、模拟销量模式、可卖库存余额与店铺库存恢复事件。
 */
@Repository
public class StoreRepository {

    private final JdbcTemplate jdbc;

    public StoreRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record StoreRow(String storeId, String name, String mainSkuCode, String dataSource) {
    }

    public record WarehouseRow(String warehouseId, String name) {
    }

    public record SalesRow(int dayOffset, int quantity) {
    }

    public record StoreEventRow(long eventId, String eventType, OffsetDateTime occurredAt, int sellableQuantity,
                                String source, String dataSource, String note) {
    }

    public Optional<StoreRow> findPrimaryStore() {
        return jdbc.query("""
                        SELECT store_id, name, main_sku_code, data_source
                        FROM simulated_stores
                        ORDER BY display_order ASC
                        LIMIT 1
                        """,
                (rs, rowNum) -> new StoreRow(
                        rs.getString("store_id"),
                        rs.getString("name"),
                        rs.getString("main_sku_code"),
                        rs.getString("data_source"))).stream().findFirst();
    }

    public List<WarehouseRow> findWarehouses() {
        return jdbc.query("""
                        SELECT warehouse_id, name
                        FROM warehouses
                        ORDER BY display_order ASC
                        """,
                (rs, rowNum) -> new WarehouseRow(rs.getString("warehouse_id"), rs.getString("name")));
    }

    public List<SalesRow> findSalesPattern(String skuCode, int windowDays) {
        return jdbc.query("""
                        SELECT day_offset, quantity
                        FROM simulated_daily_sales
                        WHERE sku_code = ? AND day_offset BETWEEN 1 AND ?
                        ORDER BY day_offset DESC
                        """,
                (rs, rowNum) -> new SalesRow(rs.getInt("day_offset"), rs.getInt("quantity")),
                skuCode, windowDays);
    }

    /** 全仓可卖库存：只有 SELLABLE 桶计入；在途、待上架、残次品不计入。 */
    public int sumSellable(String skuCode) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(quantity), 0)
                        FROM inventory_balances
                        WHERE sku_code = ? AND bucket_code = 'SELLABLE'
                        """,
                Integer.class, skuCode);
        return total == null ? 0 : total;
    }

    public int sumSellableByWarehouse(String skuCode, String warehouseId) {
        Integer total = jdbc.queryForObject("""
                        SELECT COALESCE(SUM(quantity), 0)
                        FROM inventory_balances
                        WHERE sku_code = ? AND warehouse_id = ? AND bucket_code = 'SELLABLE'
                        """,
                Integer.class, skuCode, warehouseId);
        return total == null ? 0 : total;
    }

    public List<StoreEventRow> findRecoveryEvents(String storeId, String skuCode) {
        return jdbc.query("""
                        SELECT event_id, event_type, occurred_at, sellable_quantity, source, data_source, note
                        FROM store_events
                        WHERE store_id = ? AND sku_code = ? AND event_type = 'INVENTORY_RECOVERED'
                        ORDER BY occurred_at DESC, event_id DESC
                        """,
                (rs, rowNum) -> mapEvent(rs), storeId, skuCode);
    }

    private static StoreEventRow mapEvent(ResultSet rs) throws SQLException {
        return new StoreEventRow(
                rs.getLong("event_id"),
                rs.getString("event_type"),
                rs.getObject("occurred_at", OffsetDateTime.class),
                rs.getInt("sellable_quantity"),
                rs.getString("source"),
                rs.getString("data_source"),
                rs.getString("note"));
    }
}
