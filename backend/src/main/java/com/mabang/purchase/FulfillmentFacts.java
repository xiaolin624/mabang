package com.mabang.purchase;

import com.mabang.purchase.PurchaseOrderDtos.CloseReadinessView;
import com.mabang.purchase.PurchaseOrderRepository.AllocationRow;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.PurchaseOrderRepository.ShipmentBatchRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;

import java.math.BigDecimal;
import java.util.List;

/**
 * T16 按单聚合的采购单履约事实中性结果：包含视图展示所需的基础事实行、订单级与行级派生数量、
 * 供应商待退/退款到账汇总、待处理差异汇总与关闭就绪。不返回任何展示 DTO（关闭就绪是详情、财务与
 * 关闭审计共用的规范形状，是唯一例外）。
 */
public record FulfillmentFacts(
        OrderRow order,
        FulfillmentFactSnapshot baseFacts,
        List<LineFulfillment> lines,
        List<AllocationFulfillment> allocations,
        List<BatchFulfillment> batches,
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
        int pendingShortQuantity,
        int availableAfterShortReservationQuantity,
        PendingReceipt pendingReceipt,
        int shipmentBatchCount,
        BigDecimal acceptedCostAmount,
        List<AcceptedCostLine> acceptedCostLines,
        int processedShortQuantity,
        int processedDamagedQuantity,
        List<RefundLine> refundLines,
        SupplierRefundLedger.RefundSummary refundSummary,
        String refundStatus,
        PendingDiscrepancySummary pendingDiscrepancySummary,
        String stageCode,
        int platformPaidQuantity,
        OrderQuantityChain quantityChain,
        boolean closed,
        CloseReadinessView closeReadiness) {

    /** 待处理（PENDING）差异条数：与关闭条件共用同一份供应商待退汇总来源。 */
    public int pendingDiscrepancyCount() {
        return refundSummary.pendingDiscrepancyCount();
    }

    /** 已处理（PROCESSED）差异条数。 */
    public int processedDiscrepancyCount() {
        return refundSummary.processedDiscrepancyCount();
    }

    /** 已处理差异形成的供应商待退金额。 */
    public BigDecimal supplierPendingRefundAmount() {
        return refundSummary.pendingAmount();
    }

    /** 已处理差异形成的供应商待退数量。 */
    public int supplierPendingRefundQuantity() {
        return refundSummary.pendingQuantity();
    }

    /** 财务确认的退款到账金额。 */
    public BigDecimal refundArrivedAmount() {
        return refundSummary.arrivedAmount();
    }

    /** 财务确认的退款到账数量。 */
    public int refundArrivedQuantity() {
        return refundSummary.arrivedQuantity();
    }

    /** 尚未到账的供应商待退金额。 */
    public BigDecimal refundOutstandingAmount() {
        return refundSummary.outstandingAmount();
    }

    /** 尚未到账的供应商待退数量。 */
    public int refundOutstandingQuantity() {
        return refundSummary.outstandingQuantity();
    }

    /** 待处理差异总量：按数量 × 采购行冻结单价派生，不形成供应商待退。 */
    public int pendingDiscrepancyQuantity() {
        return pendingDiscrepancySummary.quantity();
    }

    /** 待处理差异金额合计：按数量 × 采购行冻结单价派生。 */
    public BigDecimal pendingDiscrepancyAmount() {
        return pendingDiscrepancySummary.amount();
    }

    /** 待处理差异明细（按基础事实中的原始顺序）：含每条差异的数量 × 冻结单价金额依据。 */
    public List<PendingDiscrepancy> pendingDiscrepancies() {
        return pendingDiscrepancySummary.lines();
    }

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

    /** 采购行级履约派生：数量链、在途、待处理 SHORT 预占与可继续发货/可创建未发差异余量等。 */
    public record LineFulfillment(
            long lineId,
            int orderedQuantity,
            int platformPaidQuantity,
            int declaredShippedQuantity,
            int receivedQuantity,
            int inTransitQuantity,
            int cancelledUnshippedQuantity,
            int pendingShortQuantity,
            int availableAfterShortReservationQuantity,
            int receivableRemainingQuantity,
            int unshippedRemainingQuantity,
            int receivedNotAcceptedQuantity,
            int acceptedQualifiedQuantity,
            int defectiveQuantity,
            int pendingListingQuantity,
            int listedSellableQuantity,
            int batchCount) {
    }

    /** 仓库分配级派生：该采购行在该仓已声明发货量与该仓仓配余量（分配数量 - 已声明发货）。 */
    public record AllocationFulfillment(
            AllocationRow allocation,
            int declaredShippedQuantity,
            int remainingQuantity) {
    }

    /** 发货批次级派生：批次已实收、剩余可收、所属采购行可收余量、验收数量与批次收货状态代码。 */
    public record BatchFulfillment(
            ShipmentBatchRow batch,
            int receivedQuantity,
            int remainingReceivableQuantity,
            int lineReceivableRemainingQuantity,
            int acceptedQualifiedQuantity,
            int defectiveQuantity,
            int receivedNotAcceptedQuantity,
            String receiptStatus) {
    }

    /** 尚未收完的可收批次汇总：仅计入批次剩余与所属采购行可收余量都大于 0 的批次。 */
    public record PendingReceipt(int batchCount, int quantity) {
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

    /** 待处理差异明细的金额依据：差异行 + 数量 × 采购行冻结单价（两位小数 HALF_UP）。 */
    public record PendingDiscrepancy(
            DiscrepancyRow discrepancy,
            BigDecimal amount) {
    }

    /** 单张采购单的待处理差异汇总：总量、金额合计与按原始顺序的明细。 */
    public record PendingDiscrepancySummary(
            int quantity,
            BigDecimal amount,
            List<PendingDiscrepancy> lines) {

        public PendingDiscrepancySummary {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }
}
