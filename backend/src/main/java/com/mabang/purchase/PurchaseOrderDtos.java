package com.mabang.purchase;

import com.mabang.catalog.CatalogDtos.DataSourceLegendItem;
import com.mabang.replenishment.ReplenishmentDtos.InputsView;
import com.mabang.warehouse.WarehouseReceiptDtos.DiscrepancyItemView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseAcceptanceView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseListingView;

import java.util.List;
import java.util.Map;

/**
 * T5 采购单接口响应模型：采购单头、冻结货源的采购行、仓库分配、独立数量口径与派生阶段。
 * 真实快照字段（货源标题、单价、来源快照）与内部模拟补货建议/覆盖分开标识；所有数量与金额均由服务端计算。
 */
public final class PurchaseOrderDtos {

    private PurchaseOrderDtos() {
    }

    public record WarehouseView(String warehouseId, String warehouseName) {
    }

    public record OperatorView(String operatorId, String operatorName, String role, String roleLabel) {
    }

    /** 仓库分配：同时展示该仓已声明发货量与该仓剩余可发量（仓配余量 = 分配量 - 已声明发货量，服务端计算）。 */
    public record AllocationView(String warehouseId, String warehouseName, int quantity,
                                 int declaredShippedQuantity, int shippableRemainingQuantity) {
    }

    /** 阶段是从采购/后续事实派生的显示摘要，不是覆盖数量的唯一状态。 */
    public record StageView(String code, String label, String dataSource, String dataSourceLabel, String note) {
    }

    /** 独立数量口径：每个口径由服务端按对应事实计算，未发生为 0，互不覆盖。 */
    public record QuantityChainView(
            int orderedQuantity,
            int platformPaidQuantity,
            int supplierDeclaredShippedQuantity,
            int inTransitQuantity,
            int unshippedQuantity,
            int warehouseReceivedQuantity,
            int receivedNotAcceptedQuantity,
            int acceptedQualifiedQuantity,
            int pendingListingQuantity,
            int listedSellableQuantity,
            int defectiveQuantity,
            int cancelledUnshippedQuantity,
            int settledQuantity,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    public record MoqView(Integer quantity, String text, String unit, String label, boolean missing, String note) {
    }

    /** 创建时冻结的来源快照信息；后续快照刷新不改写历史采购单。 */
    public record SourceSnapshotView(
            String snapshotId,
            String capturedAt,
            String rawFile,
            String rawSha256,
            String channelKeyword,
            String channelUrl,
            String extraction,
            String sourceUrl,
            String sourceImageUrl,
            String imagePath,
            boolean imageCached,
            String platform,
            String dataSource,
            String dataSourceLabel,
            String priceBasis,
            String priceNote) {
    }

    public record OverrideSnapshotView(
            long overrideId,
            int quantity,
            int originalSuggestion,
            String reason,
            String createdAt,
            String operatorId,
            String operatorName,
            String role,
            String roleLabel,
            String dataSource,
            String dataSourceLabel) {
    }

    public record ReplenishmentContextView(
            String skuCode,
            int suggestedQuantity,
            int effectiveQuantity,
            String quantitySource,
            String quantitySourceLabel,
            OverrideSnapshotView override,
            InputsView inputs,
            String formulaExpanded,
            String asOfDate,
            String dataSource,
            String dataSourceLabel) {
    }

    /** 模拟 1688 平台订单：待拉取时未视为已支付；订单拉取后视为已支付（模拟），不代表真实交易或真实付款。 */
    public record PlatformOrderView(
            String platformOrderId,
            String platformOrderNo,
            String purchaseOrderId,
            String status,
            String statusLabel,
            boolean simulated,
            String simulationLabel,
            boolean paid,
            int platformPaidQuantity,
            String currency,
            int totalQuantity,
            String totalAmount,
            String placedAt,
            OperatorView placedBy,
            String pulledAt,
            OperatorView pulledBy,
            String dataSource,
            String dataSourceLabel,
            Map<String, String> notes) {
    }

    /** T7 模拟供应商发货批次：只表示供应商声明发货（模拟）与在途，不代表仓库实收或真实物流。 */
    public record ShipmentBatchView(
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
            String statusLabel,
            int warehouseReceivedQuantity,
            int remainingReceivableQuantity,
            int lineReceivableRemainingQuantity,
            int receivedNotAcceptedQuantity,
            String receiptStatus,
            String receiptStatusLabel,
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

    /** 发货汇总：声明发货量、在途与未发余量由服务端按批次事实计算，不覆盖其他数量口径。 */
    public record ShipmentSummaryView(
            int declaredShippedQuantity,
            int inTransitQuantity,
            int unshippedRemainingQuantity,
            int batchCount,
            int warehouseReceivedQuantity,
            int receivedNotAcceptedQuantity,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    /**
     * 未发差异（SHORT）待处理预占口径：pendingShortQuantity 是未发余量中被 PENDING SHORT 预占的数量，
     * 尚未取消，不是已取消未发；可创建未发差异余量/可继续声明发货余量 = max(0, 未发余量 - 待处理 SHORT 预占)。
     * 发货还受各仓仓配余量限制。
     */
    public record ShortReservationView(
            int pendingShortQuantity,
            int availableToCreateShortQuantity,
            int availableToShipQuantity,
            String note) {
    }

    /** 模拟发货结果：返回最新采购单详情、本次批次与审计事件。 */
    public record ShipmentActionResult(
            PurchaseOrderDetailView purchaseOrder,
            ShipmentBatchView shipmentBatch,
            long auditEventId,
            String message) {
    }

    /** T11 差异处理结果：返回最新采购单详情、本次差异事项与审计事件。 */
    public record DiscrepancyActionResult(
            PurchaseOrderDetailView purchaseOrder,
            DiscrepancyItemView discrepancy,
            long auditEventId,
            String message) {
    }

    /** 预付款：仅订单拉取时生成一笔，金额等于平台订单（采购单）整单金额；仅模拟记录，不代表真实付款。 */
    public record PrepaymentView(
            String prepaymentId,
            String purchaseOrderId,
            String platformOrderId,
            String platformOrderNo,
            String amount,
            String currency,
            int paidQuantity,
            String status,
            String statusLabel,
            boolean simulated,
            String simulationLabel,
            String dataSource,
            String dataSourceLabel,
            String recordedAt,
            OperatorView recordedBy,
            String note) {
    }

    /** 发货/收货状态边界：只有完成订单拉取（视为已支付）后才允许后续发货（发货接口由 T7 交付）。 */
    public record FulfillmentBoundaryView(
            boolean orderPulled,
            boolean shipmentAllowed,
            boolean receiptAllowed,
            String reason,
            String note) {
    }

    /** 模拟平台动作结果：返回最新采购单详情、审计事件与是否幂等（重复订单拉取）。 */
    public record PlatformOrderActionResult(
            PurchaseOrderDetailView purchaseOrder,
            long auditEventId,
            boolean idempotent,
            String message) {
    }

    /**
     * 财务视图：展示预付款、平台已付数量、已验收成本/明细、由已处理为「退款、不补发」的差异事实派生的
     * 供应商待退与明细；T12 起增加退款到账事实、关闭条件与关闭派生结果，并支持财务确认退款到账。
     */
    public record FinancePurchaseOrderView(
            String purchaseOrderId,
            String supplierId,
            String supplierName,
            String currency,
            String totalAmount,
            int totalQuantity,
            StageView stage,
            PlatformOrderView platformOrder,
            PrepaymentView prepayment,
            int platformPaidQuantity,
            String acceptedCost,
            String acceptedCostNote,
            int receivedNotAcceptedQuantity,
            int acceptedQualifiedQuantity,
            int defectiveQuantity,
            int pendingListingQuantity,
            int listedSellableQuantity,
            int receivableRemainingQuantity,
            int unshippedRemainingQuantity,
            int cancelledUnshippedQuantity,
            List<AcceptedCostLineView> acceptedCostLines,
            String supplierPendingRefund,
            int supplierPendingRefundQuantity,
            List<SupplierRefundLineView> supplierRefundLines,
            String supplierPendingRefundNote,
            String refundArrivedAmount,
            int refundArrivedQuantity,
            String supplierRefundOutstandingAmount,
            String refundStatus,
            String refundStatusLabel,
            RefundArrivalView refundArrival,
            List<RefundArrivalView> refundArrivals,
            boolean canConfirmRefundArrival,
            List<String> refundConfirmationBlockedReasons,
            CloseReadinessView closeReadiness,
            OperatorView closedBy,
            boolean closed,
            String closedAt,
            String prepaymentStatus,
            String prepaymentStatusLabel,
            List<DataSourceLegendItem> dataSourceLegend,
            Map<String, String> notes) {
    }

    /** 已验收成本明细：只按验收合格量 × 采购行冻结单价计算；残次与未验收不计入。 */
    public record AcceptedCostLineView(
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String unitPrice,
            int acceptedQualifiedQuantity,
            String acceptedCost,
            String formula,
            String note) {
    }

    /**
     * 供应商待退明细：只来自已处理为「退款、不补发」的差异事项。
     * 金额 = 差异数量 × 采购行冻结单价（服务端十进制两位小数计算，不接受客户端提交或人工调整）。
     */
    public record SupplierRefundLineView(
            String discrepancyId,
            String discrepancyType,
            String typeLabel,
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            int quantity,
            String unitPrice,
            String currency,
            String refundAmount,
            String formula,
            String processingType,
            String processingTypeLabel,
            String processedAt,
            OperatorView processedBy,
            String sourceAcceptanceId,
            String note) {
    }

    /**
     * T12 退款到账事实：财务确认本单当前全部供应商待退的模拟到账记录。
     * 每次确认结清截至当时的全部未到账待退；重复确认不新增记录（幂等）。
     */
    public record RefundArrivalView(
            String refundArrivalId,
            String purchaseOrderId,
            String amount,
            String currency,
            int refundQuantity,
            String status,
            String statusLabel,
            boolean simulated,
            String simulationLabel,
            String dataSource,
            String dataSourceLabel,
            String recordedAt,
            OperatorView recordedBy,
            String note) {
    }

    /** 采购单关闭条件逐项结果：由服务端按真实事实派生，用于采购单详情与财务视图（禁用原因）。 */
    public record CloseConditionView(
            String code,
            String label,
            boolean satisfied,
            String detail) {
    }

    /** 关闭派生结果：allSatisfied 为 true 时最后一个动作完成后自动关闭，无需额外“关闭”按钮。 */
    public record CloseReadinessView(
            boolean closed,
            boolean allSatisfied,
            List<CloseConditionView> conditions,
            List<String> blockingReasons) {
    }

    /** T12 退款到账结果：返回最新财务视图、本次到账事实、审计事件与是否幂等。 */
    public record RefundArrivalActionResult(
            FinancePurchaseOrderView finance,
            RefundArrivalView refundArrival,
            long auditEventId,
            boolean idempotent,
            String message) {
    }

    public record PurchaseOrderLineView(
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String offerId,
            String offerTitle,
            String supplierId,
            String supplierName,
            String unitPrice,
            String currency,
            int orderedQuantity,
            String lineAmount,
            String acceptedCost,
            MoqView moq,
            boolean moqMissingAcknowledged,
            SourceSnapshotView sourceSnapshot,
            String creationQuantitySource,
            String creationQuantitySourceLabel,
            ReplenishmentContextView replenishment,
            List<AllocationView> allocations,
            ShipmentSummaryView shipmentSummary,
            ShortReservationView shortReservation,
            List<ShipmentBatchView> shipmentBatches,
            QuantityChainView quantityChain,
            Map<String, String> notes) {
    }

    public record PurchaseOrderDetailView(
            String purchaseOrderId,
            String supplierId,
            String supplierName,
            StageView stage,
            String currency,
            String totalAmount,
            int totalQuantity,
            int lineCount,
            String createdAt,
            OperatorView createdBy,
            String creationDataSource,
            String creationDataSourceLabel,
            boolean closed,
            String closedAt,
            PlatformOrderView platformOrder,
            PrepaymentView prepayment,
            FulfillmentBoundaryView fulfillmentBoundary,
            List<ShipmentBatchView> shipmentBatches,
            ShipmentSummaryView shipmentSummary,
            ShortReservationView shortReservation,
            int receivableRemainingQuantity,
            String acceptedCost,
            String acceptedCostNote,
            List<AcceptedCostLineView> acceptedCostLines,
            List<WarehouseAcceptanceView> acceptances,
            List<DiscrepancyItemView> discrepancyItems,
            List<WarehouseListingView> listings,
            int pendingDiscrepancyCount,
            String supplierPendingRefund,
            int supplierPendingRefundQuantity,
            List<SupplierRefundLineView> supplierRefundLines,
            String supplierPendingRefundNote,
            String refundArrivedAmount,
            int refundArrivedQuantity,
            String supplierRefundOutstandingAmount,
            String refundStatus,
            String refundStatusLabel,
            RefundArrivalView refundArrival,
            List<RefundArrivalView> refundArrivals,
            CloseReadinessView closeReadiness,
            OperatorView closedBy,
            List<PurchaseOrderLineView> lines,
            QuantityChainView quantityChain,
            List<DataSourceLegendItem> dataSourceLegend,
            Map<String, String> notes) {
    }

    public record PurchaseOrderListItemView(
            String purchaseOrderId,
            String supplierId,
            String supplierName,
            StageView stage,
            String currency,
            String totalAmount,
            int totalQuantity,
            int lineCount,
            QuantityChainView quantityChain,
            PlatformOrderView platformOrder,
            PrepaymentView prepayment,
            List<String> skuCodes,
            String createdAt,
            OperatorView createdBy,
            String creationDataSource,
            String creationDataSourceLabel) {
    }

    public record PurchaseOrderCreationResult(
            PurchaseOrderDetailView purchaseOrder,
            long auditEventId,
            String message) {
    }

    public record ReplenishmentOptionView(
            boolean monitored,
            int suggestion,
            int effectiveQuantity,
            boolean needsReplenishment,
            String alertLabel,
            OverrideSnapshotView override,
            InputsView inputs,
            String formulaExpanded,
            String asOfDate,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    public record ConfirmedSourceOptionView(
            String skuCode,
            String skuName,
            boolean isMainSku,
            String offerId,
            String offerTitle,
            String supplierId,
            String supplierName,
            String unitPrice,
            String currency,
            MoqView moq,
            String sourceUrl,
            String sourceImageUrl,
            String imagePath,
            boolean imageCached,
            SourceSnapshotView sourceSnapshot,
            String confirmedAt,
            String confirmedBy,
            boolean activeForNewPurchase,
            boolean boundToSku,
            boolean eligible,
            String unavailableReason,
            ReplenishmentOptionView replenishment) {
    }

    public record CreationOptionsView(
            String generatedAt,
            List<WarehouseView> warehouses,
            List<ConfirmedSourceOptionView> confirmedSources,
            List<DataSourceLegendItem> dataSourceLegend,
            Map<String, String> notes) {
    }
}
