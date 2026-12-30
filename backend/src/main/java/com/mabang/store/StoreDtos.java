package com.mabang.store;

import com.mabang.catalog.CatalogDtos.DataSourceLegendItem;

import java.util.List;
import java.util.Map;

/**
 * 店铺只读页响应模型。真实商品信息（图片、标题、来源）来自 1688 快照；
 * 模拟销量、可卖库存与店铺状态明确携带 INTERNAL_SIMULATION 标识。
 */
public final class StoreDtos {

    private StoreDtos() {
    }

    public record StoreInfoView(
            String storeId,
            String name,
            String description,
            String dataSource,
            String dataSourceLabel) {
    }

    public record ProductView(
            String skuCode,
            String skuName,
            boolean isMainSku,
            String primaryOfferId,
            String offerTitle,
            String imagePath,
            boolean imageCached,
            String sourceImageUrl,
            String sourceUrl,
            String supplierName,
            String dataSource,
            String dataSourceLabel,
            String imageNote) {
    }

    public record SalesDayView(
            String date,
            int dayOffset,
            int quantity,
            String dataSource,
            String dataSourceLabel) {
    }

    public record SalesHistoryView(
            int windowDays,
            String fromDate,
            String toDate,
            boolean completeDaysOnly,
            String timeZone,
            int total,
            String averageDailySales,
            List<SalesDayView> history,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    public record WarehouseStockView(
            String warehouseId,
            String warehouseName,
            int sellableQuantity) {
    }

    public record StoreInventoryView(
            int sellableStock,
            String status,
            String statusLabel,
            int outOfStockDays,
            List<WarehouseStockView> warehouses,
            String dataSource,
            String dataSourceLabel,
            String statusNote,
            String outOfStockNote) {
    }

    public record StoreEventView(
            long eventId,
            String eventType,
            String eventLabel,
            String occurredAt,
            int sellableQuantity,
            String source,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    public record StoreOverviewView(
            StoreInfoView store,
            String asOfDate,
            String timeZone,
            ProductView product,
            StoreInventoryView inventory,
            SalesHistoryView sales,
            List<StoreEventView> recoveryEvents,
            List<DataSourceLegendItem> dataSourceLegend,
            Map<String, String> notes) {
    }
}
