package com.mabang.overview;

import com.mabang.catalog.CatalogDtos.DataSourceLegendItem;

import java.util.List;
import java.util.Map;

/**
 * T13 老板总览响应模型：缺货/店铺状态、在途、待处理差异、供应商待退/待退款、采购单阶段摘要与统一时间线摘要。
 * 全部由服务端从真实业务事实派生（SERVER_DERIVED），不包含客户端可提交的结果字段，也不读取演示脚本假数据。
 */
public final class OverviewDtos {

    private OverviewDtos() {
    }

    public record OverviewView(
            String generatedAt,
            String timeZone,
            String dataSource,
            String dataSourceLabel,
            StoreStatusView store,
            InTransitView inTransit,
            PendingDiscrepancyView pendingDiscrepancies,
            PendingRefundView pendingRefunds,
            PurchaseOrderStageSummaryView purchaseOrders,
            TimelineSummaryView timeline,
            List<DataSourceLegendItem> dataSourceLegend,
            Map<String, String> notes) {
    }

    /** 缺货/店铺状态：来自模拟店铺只读概览与全仓可卖库存，店铺页与具体 SKU 均可下钻。 */
    public record StoreStatusView(
            String status,
            String statusLabel,
            int sellableStock,
            int outOfStockDays,
            int outOfStockSkuCount,
            int onSaleSkuCount,
            List<StoreShortageItemView> outOfStockItems,
            String statusNote,
            String outOfStockNote,
            String drillPath) {
    }

    public record StoreShortageItemView(
            String skuCode,
            String skuName,
            String status,
            String statusLabel,
            int sellableStock,
            int outOfStockDays,
            String imagePath,
            boolean imageCached,
            String drillPath,
            String skuPath) {
    }

    /** 在途库存：供应商已声明发货但仓库尚未实收的数量，按发货批次下钻到采购单详情。 */
    public record InTransitView(
            int totalQuantity,
            int orderCount,
            int batchCount,
            List<InTransitItemView> items,
            String note) {
    }

    public record InTransitItemView(
            String purchaseOrderId,
            String purchaseOrderPath,
            String supplierName,
            String stageCode,
            String stageLabel,
            String shipmentBatchId,
            String shipmentBatchNo,
            int lineNo,
            String skuCode,
            String skuName,
            String warehouseId,
            String warehouseName,
            int supplierDeclaredQuantity,
            int warehouseReceivedQuantity,
            int inTransitQuantity,
            String drillPath) {
    }

    /** 待处理差异：验收残次自动生成的 DAMAGED 与采购创建的 SHORT 中仍为 PENDING 的事项。 */
    public record PendingDiscrepancyView(
            int count,
            int totalQuantity,
            String totalAmount,
            List<PendingDiscrepancyItemView> items,
            String note) {
    }

    public record PendingDiscrepancyItemView(
            String discrepancyId,
            String purchaseOrderId,
            String purchaseOrderPath,
            String supplierName,
            int lineNo,
            String skuCode,
            String skuName,
            String discrepancyType,
            String typeLabel,
            int quantity,
            String unitPrice,
            String amount,
            String amountBasis,
            String status,
            String statusLabel,
            String createdAt,
            String drillPath) {
    }

    /** 供应商待退/待退款：已处理差异形成的待退金额减去财务确认到账的模拟退款。 */
    public record PendingRefundView(
            int orderCount,
            String outstandingAmount,
            int outstandingQuantity,
            String processedRefundAmount,
            String refundArrivedAmount,
            List<PendingRefundItemView> items,
            String note) {
    }

    public record PendingRefundItemView(
            String purchaseOrderId,
            String purchaseOrderPath,
            String supplierId,
            String supplierName,
            String outstandingAmount,
            int outstandingQuantity,
            String processedRefundAmount,
            String refundArrivedAmount,
            int refundArrivedQuantity,
            String refundStatus,
            String refundStatusLabel,
            String stageCode,
            String stageLabel,
            String drillPath,
            String financePath) {
    }

    /** 采购单阶段摘要：七个阶段桶与每张采购单的关键金额/数量均由服务端从事实派生。 */
    public record PurchaseOrderStageSummaryView(
            int totalOrders,
            int openOrders,
            int closedOrders,
            String totalAmount,
            int totalQuantity,
            List<StageBucketView> stages,
            List<OrderOverviewItemView> orders,
            String note) {
    }

    public record StageBucketView(
            String stageCode,
            String stageLabel,
            int orderCount,
            int totalQuantity,
            String totalAmount,
            List<String> purchaseOrderIds,
            String drillPath) {
    }

    public record OrderOverviewItemView(
            String purchaseOrderId,
            String supplierName,
            List<String> skuCodes,
            String stageCode,
            String stageLabel,
            String totalAmount,
            int totalQuantity,
            int platformPaidQuantity,
            int supplierDeclaredShippedQuantity,
            int inTransitQuantity,
            int warehouseReceivedQuantity,
            int acceptedQualifiedQuantity,
            int listedSellableQuantity,
            int defectiveQuantity,
            int cancelledUnshippedQuantity,
            int settledQuantity,
            int pendingDiscrepancyCount,
            String acceptedCost,
            String supplierPendingRefund,
            String refundArrivedAmount,
            String supplierRefundOutstandingAmount,
            boolean closed,
            String createdAt,
            String drillPath) {
    }

    /** 统一时间线摘要：事件数与最新事件时间来自同一审计事件表。 */
    public record TimelineSummaryView(
            long eventCount,
            String latestOccurredAt,
            String drillPath,
            String note) {
    }
}
