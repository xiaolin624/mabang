package com.mabang.purchase;

import com.mabang.purchase.PurchaseOrderDtos.CloseReadinessView;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;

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
        int pendingDiscrepancyCount,
        int processedDiscrepancyCount,
        BigDecimal supplierPendingRefundAmount,
        int supplierPendingRefundQuantity,
        BigDecimal refundArrivedAmount,
        int refundArrivedQuantity,
        BigDecimal refundOutstandingAmount,
        int refundOutstandingQuantity,
        String refundStatus,
        boolean closed,
        CloseReadinessView closeReadiness) {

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
}
