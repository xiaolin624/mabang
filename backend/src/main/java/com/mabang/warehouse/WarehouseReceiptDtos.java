package com.mabang.warehouse;

import com.mabang.purchase.PurchaseOrderDtos.OperatorView;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderDetailView;
import com.mabang.store.StoreDtos.StoreEventView;

import java.util.List;
import java.util.Map;

/**
 * T8/T9/T10 仓库实收、验收与上架接口响应模型：当前仓库上下文、待收/已收批次、实收记录、验收记录、
 * 上架记录、待验收/待上架/残次品库存桶、差异事项与不可变库存流水。
 * 所有数量与金额由服务端根据发货批次、实收、验收与库存事实计算；客户端不能提交结果。
 */
public final class WarehouseReceiptDtos {

    private WarehouseReceiptDtos() {
    }

    public record WarehouseContextView(String warehouseId, String warehouseName) {
    }

    public record WarehouseContextListView(String generatedAt, List<WarehouseContextView> items,
                                           Map<String, String> notes) {
    }

    /** 仓库实收记录：只表示某批次在本仓被点收的数量，状态恒为「已实收未验收」。 */
    public record GoodsReceiptView(
            String receiptId,
            String receiptNo,
            String purchaseOrderId,
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String shipmentBatchId,
            String shipmentBatchNo,
            String warehouseId,
            String warehouseName,
            int receivedQuantity,
            String status,
            String statusLabel,
            String receivedAt,
            OperatorView receivedBy,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    /** 当前仓库上下文中的发货批次：供应商声明发货量、本批已实收、批次剩余与采购行可收余量分别展示。 */
    public record WarehouseReceiptBatchView(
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
            int warehouseReceivedQuantity,
            int remainingReceivableQuantity,
            int orderedQuantity,
            int lineReceivedQuantity,
            int lineReceivableRemainingQuantity,
            int receivedNotAcceptedQuantity,
            int acceptedQualifiedQuantity,
            int defectiveQuantity,
            int acceptedQuantity,
            int pendingAcceptanceQuantity,
            int listedSellableQuantity,
            int pendingListingQuantity,
            String acceptanceStatus,
            String acceptanceStatusLabel,
            String receiptStatus,
            String receiptStatusLabel,
            boolean purchaseOrderClosed,
            boolean simulated,
            String simulationLabel,
            String simulatedCarrier,
            String simulatedTrackingNo,
            String logisticsNote,
            String declaredAt,
            OperatorView declaredBy,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    /** T10 上架记录：把某批次已验收合格且未上架的数量在同一仓库转为可卖库存。 */
    public record WarehouseListingView(
            String listingId,
            String listingNo,
            String purchaseOrderId,
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String shipmentBatchId,
            String shipmentBatchNo,
            String warehouseId,
            String warehouseName,
            int listedQuantity,
            String status,
            String statusLabel,
            String listedAt,
            OperatorView listedBy,
            Long storeRecoveryEventId,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    /** 仓库验收记录：一次验收把某批次本次验收数量拆成验收合格量与残次品量。 */
    public record WarehouseAcceptanceView(
            String acceptanceId,
            String acceptanceNo,
            String purchaseOrderId,
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String shipmentBatchId,
            String shipmentBatchNo,
            String warehouseId,
            String warehouseName,
            int acceptedQualifiedQuantity,
            int defectiveQuantity,
            int acceptedQuantity,
            String status,
            String statusLabel,
            String acceptedAt,
            OperatorView acceptedBy,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    /**
     * 差异事项：首版只有未发 SHORT 与到货破损 DAMAGED。
     * T9 自动生成残次对应的待处理 DAMAGED；T11 由采购创建 SHORT，并把两类差异都处理为「退款、不补发」。
     */
    public record DiscrepancyItemView(
            String discrepancyId,
            String discrepancyNo,
            String purchaseOrderId,
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String shipmentBatchId,
            String shipmentBatchNo,
            String warehouseId,
            String warehouseName,
            String discrepancyType,
            String typeLabel,
            int quantity,
            String unitPrice,
            String amount,
            String currency,
            String status,
            String statusLabel,
            String sourceAcceptanceId,
            String createdAt,
            OperatorView createdBy,
            String dataSource,
            String dataSourceLabel,
            String note,
            String processingType,
            String processingTypeLabel,
            String refundAmount,
            String processedAt,
            OperatorView processedBy,
            Long processAuditEventId) {
    }

    /** 仓库 × 内部 SKU 的库存桶余额：验收合格进入 PENDING_LISTING，上架转为 SELLABLE，残次进入 DEFECTIVE。 */
    public record InventoryBucketView(
            String skuCode,
            String skuName,
            String warehouseId,
            String warehouseName,
            int pendingListingQuantity,
            int sellableQuantity,
            int defectiveQuantity,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    /** 不可变库存流水：每次验收只追加流水，不覆盖历史；上架（T10）另记。 */
    public record InventoryMovementView(
            long movementId,
            String occurredAt,
            String skuCode,
            String warehouseId,
            String bucketCode,
            String bucketLabel,
            int quantityDelta,
            String reasonCode,
            String reasonLabel,
            String relatedObjectType,
            String relatedObjectId,
            String note,
            String operatorId,
            String operatorName,
            String source,
            String dataSource,
            String dataSourceLabel) {
    }

    /**
     * 仓库上下文工作台：当前仓库的批次、实收/验收记录、待验收/待上架/残次品库存桶、待处理破损差异与库存流水。
     * 未验收数量不进入待上架库存，更不进入可卖库存；已验收成本只按合格量确认。
     */
    public record WarehouseReceiptWorklistView(
            String warehouseId,
            String warehouseName,
            String generatedAt,
            int pendingBatchCount,
            int pendingReceivableQuantity,
            int receivedNotAcceptedQuantity,
            int acceptedQualifiedQuantity,
            int pendingListingQuantity,
            int listedSellableQuantity,
            int defectiveQuantity,
            String acceptedCost,
            int receiptCount,
            int acceptanceCount,
            int listingCount,
            int pendingDiscrepancyCount,
            List<WarehouseReceiptBatchView> batches,
            List<GoodsReceiptView> receipts,
            List<WarehouseAcceptanceView> acceptances,
            List<WarehouseListingView> listings,
            List<DiscrepancyItemView> discrepancies,
            List<InventoryBucketView> inventoryBuckets,
            List<InventoryMovementView> inventoryMovements,
            Map<String, String> notes) {
    }

    /** 实收结果：返回本次实收记录、当前批次/工作台与最新采购单数量链。 */
    public record WarehouseReceiptActionResult(
            PurchaseOrderDetailView purchaseOrder,
            WarehouseReceiptBatchView shipmentBatch,
            GoodsReceiptView receipt,
            WarehouseReceiptWorklistView worklist,
            long auditEventId,
            String message) {
    }

    /** 验收结果：返回本次验收记录、自动生成的破损差异（如有）、当前批次/工作台与最新采购单数量链。 */
    public record WarehouseAcceptanceActionResult(
            PurchaseOrderDetailView purchaseOrder,
            WarehouseReceiptBatchView shipmentBatch,
            WarehouseAcceptanceView acceptance,
            DiscrepancyItemView createdDiscrepancy,
            WarehouseReceiptWorklistView worklist,
            long auditEventId,
            String message) {
    }

    /** 上架结果：返回本次上架记录、店铺首次恢复事件（如有）、当前批次/工作台与最新采购单数量链。 */
    public record WarehouseListingActionResult(
            PurchaseOrderDetailView purchaseOrder,
            WarehouseReceiptBatchView shipmentBatch,
            WarehouseListingView listing,
            StoreEventView storeRecoveryEvent,
            WarehouseReceiptWorklistView worklist,
            long auditEventId,
            String message) {
    }
}
