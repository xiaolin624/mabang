package com.mabang.purchase;

import com.mabang.purchase.PurchaseOrderDtos.CloseReadinessView;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;

import java.math.BigDecimal;
import java.util.List;

/**
 * T16 按单聚合的采购单履约事实中性结果：包含视图展示所需的基础事实行、订单级与行级派生数量、
 * 供应商待退/退款到账汇总与关闭就绪。不返回任何展示 DTO（关闭就绪是详情、财务与关闭审计共用的
 * 规范形状，是唯一例外）。
 */
public record FulfillmentFacts(
        OrderRow order,
        FulfillmentFactSnapshot baseFacts,
        List<LineFulfillment> lines,
        int declaredShippedQuantity,
        int receivedQuantity,
        int receivableRemainingQuantity,
        int unshippedRemainingQuantity,
        int cancelledUnshippedQuantity,
        int acceptedQualifiedQuantity,
        int defectiveQuantity,
        int listedSellableQuantity,
        int receivedNotAcceptedQuantity,
        int pendingListingQuantity,
        BigDecimal acceptedCostAmount,
        List<AcceptedCostLine> acceptedCostLines,
        int pendingDiscrepancyCount,
        int processedDiscrepancyCount,
        int processedShortQuantity,
        int processedDamagedQuantity,
        List<RefundLine> refundLines,
        BigDecimal supplierPendingRefundAmount,
        int supplierPendingRefundQuantity,
        BigDecimal refundArrivedAmount,
        int refundArrivedQuantity,
        BigDecimal refundOutstandingAmount,
        int refundOutstandingQuantity,
        String refundStatus,
        String stageCode,
        int platformPaidQuantity,
        OrderQuantityChain quantityChain,
        boolean closed,
        CloseReadinessView closeReadiness) {

    /**
     * 订单级数量链：与既有采购单数量链展示同一组口径。未发余量按采购单头下单量派生，
     * 与关闭评估使用的逐行 max(0) 后相加的 {@link #unshippedRemainingQuantity()} 分别保留。
     */
    public record OrderQuantityChain(
            int orderedQuantity,
            int platformPaidQuantity,
            int declaredShippedQuantity,
            int inTransitQuantity,
            int unshippedQuantity,
            int receivedQuantity,
            int receivedNotAcceptedQuantity,
            int acceptedQualifiedQuantity,
            int pendingListingQuantity,
            int listedSellableQuantity,
            int defectiveQuantity,
            int cancelledUnshippedQuantity,
            int settledQuantity) {
    }

    /** 采购行级履约派生：采购行可收余量、未发余量与已取消未发等。 */
    public record LineFulfillment(
            long lineId,
            int orderedQuantity,
            int declaredShippedQuantity,
            int receivedQuantity,
            int cancelledUnshippedQuantity,
            int pendingShortQuantity,
            int receivableRemainingQuantity,
            int unshippedRemainingQuantity) {
    }

    /** 采购行级已验收成本：只按验收合格量 × 采购行冻结单价计算，行金额两位小数 HALF_UP。 */
    public record AcceptedCostLine(
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            BigDecimal unitPrice,
            int acceptedQualifiedQuantity,
            BigDecimal acceptedCostAmount) {
    }

    /** 已处理差异的待退明细金额依据：差异行 + 待退金额（优先保存值，缺失时数量 × 冻结单价）。 */
    public record RefundLine(
            DiscrepancyRow discrepancy,
            BigDecimal refundAmount) {
    }
}
