package com.mabang.purchase;

import com.mabang.purchase.PurchaseOrderDtos.CloseConditionView;
import com.mabang.purchase.PurchaseOrderDtos.CloseReadinessView;
import com.mabang.purchase.PurchaseOrderRepository.AllocationRow;
import com.mabang.purchase.PurchaseOrderRepository.LineRow;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.PurchaseOrderRepository.ShipmentBatchRow;
import com.mabang.purchase.SupplierRefundArrivalRepository.RefundArrivalRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.AcceptanceQuantityRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseAcceptanceViews;
import com.mabang.warehouse.WarehouseListingRepository.ListingQuantityRow;
import com.mabang.warehouse.WarehouseReceiptRepository.ReceiptQuantityRow;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T16 采购单履约事实的唯一拥有者（只读、无副作用）：一次读取一张采购单的基础事实并在内存派生
 * 关闭评估所需的数量、金额、退款状态与关闭就绪。所有 max(0)、只有已处理为「退款、不补发」的
 * SHORT 差异计入已取消未发、金额舍入、退款状态与关闭条件规则都藏在实现内部。
 * <p>
 * 供应商待退与退款到账汇总继续组合 {@link SupplierRefundLedger}，不复制其金额与到账规则。
 */
@Service
public class PurchaseOrderFulfillment {

    public static final String CONDITION_RECEIVABLE_ZERO = "RECEIVABLE_REMAINING_ZERO";
    public static final String CONDITION_UNSHIPPED_CANCELLED = "UNSHIPPED_ALL_CANCELLED";
    public static final String CONDITION_RECEIVED_ACCEPTED = "RECEIVED_ALL_ACCEPTED";
    public static final String CONDITION_QUALIFIED_LISTED = "QUALIFIED_ALL_LISTED";
    public static final String CONDITION_NO_PENDING_DISCREPANCY = "PENDING_DISCREPANCIES_NONE";
    public static final String CONDITION_REFUND_ARRIVED = "SUPPLIER_REFUND_ALL_ARRIVED";

    public static final String REFUND_STATUS_NONE = "NONE";
    public static final String REFUND_STATUS_PENDING_ARRIVAL = "PENDING_ARRIVAL";
    public static final String REFUND_STATUS_ARRIVED = "ARRIVED";

    public static final String STAGE_PENDING_SIMULATED_ORDER = "PENDING_SIMULATED_ORDER";
    public static final String STAGE_PENDING_ORDER_PULL = "PENDING_ORDER_PULL";
    public static final String STAGE_PENDING_SHIPMENT = "PENDING_SHIPMENT";
    public static final String STAGE_PERFORMANCE_IN_PROGRESS = "PERFORMANCE_IN_PROGRESS";
    public static final String STAGE_PENDING_DISCREPANCY = "PENDING_DISCREPANCY";
    public static final String STAGE_PENDING_REFUND_ARRIVAL = "PENDING_REFUND_ARRIVAL";
    public static final String STAGE_CLOSED = "CLOSED";

    public static final String BATCH_RECEIPT_STATUS_PENDING = "PENDING_RECEIPT";
    public static final String BATCH_RECEIPT_STATUS_PARTIALLY_RECEIVED = "PARTIALLY_RECEIVED";
    public static final String BATCH_RECEIPT_STATUS_RECEIVED = "RECEIVED";

    public static final String PLATFORM_ORDER_STATUS_PAID = "PAID";

    private final FulfillmentFactSource factSource;
    private final IncomingNotAcceptedFactSource incomingNotAcceptedFactSource;

    public PurchaseOrderFulfillment(FulfillmentFactSource factSource,
                                    IncomingNotAcceptedFactSource incomingNotAcceptedFactSource) {
        this.factSource = factSource;
        this.incomingNotAcceptedFactSource = incomingNotAcceptedFactSource;
    }

    /**
     * T22 补货输入的「已采购未验收入库数量」：未关闭采购单中按采购行计算
     * max(0, 下单数量 − 验收合格量 − 残次品量 − 已取消未发量) 并按 SKU 汇总。
     * 已取消未发量只含已处理为退款、不补发的 SHORT 差异；待处理 SHORT 不扣除。
     */
    public int incomingNotAcceptedQuantity(String skuCode) {
        int total = 0;
        for (IncomingNotAcceptedFactSource.IncomingNotAcceptedLineFacts line
                : incomingNotAcceptedFactSource.linesForSku(skuCode)) {
            if (line.closed()) {
                continue;
            }
            total += Math.max(0, line.orderedQuantity() - line.acceptedQualifiedQuantity()
                    - line.defectiveQuantity() - line.cancelledUnshippedQuantity());
        }
        return total;
    }

    /** 按调用方已持有的采购单头读取基础事实并派生当前履约事实与关闭就绪。 */
    public FulfillmentFacts facts(OrderRow order) {
        FulfillmentFactSnapshot baseFacts = factSource.load(order);

        Map<Long, Integer> declaredByLine = new LinkedHashMap<>();
        Map<Long, Map<String, Integer>> declaredByLineWarehouse = new LinkedHashMap<>();
        Map<Long, Integer> batchCountByLine = new LinkedHashMap<>();
        int declaredShippedTotal = 0;
        for (ShipmentBatchRow batch : baseFacts.shipmentBatches()) {
            declaredByLine.merge(batch.lineId(), batch.supplierDeclaredQuantity(), Integer::sum);
            declaredByLineWarehouse
                    .computeIfAbsent(batch.lineId(), key -> new LinkedHashMap<>())
                    .merge(batch.warehouseId(), batch.supplierDeclaredQuantity(), Integer::sum);
            batchCountByLine.merge(batch.lineId(), 1, Integer::sum);
            declaredShippedTotal += batch.supplierDeclaredQuantity();
        }
        Map<Long, Integer> receivedByLine = new LinkedHashMap<>();
        Map<String, Integer> receivedByBatch = new LinkedHashMap<>();
        int receivedTotal = 0;
        for (ReceiptQuantityRow receipt : baseFacts.receiptQuantities()) {
            receivedByLine.merge(receipt.lineId(), receipt.receivedQuantity(), Integer::sum);
            receivedByBatch.merge(receipt.shipmentBatchId(), receipt.receivedQuantity(), Integer::sum);
            receivedTotal += receipt.receivedQuantity();
        }
        int acceptedQualifiedTotal = 0;
        int defectiveTotal = 0;
        Map<Long, Integer> qualifiedByLine = new LinkedHashMap<>();
        Map<Long, Integer> defectiveByLine = new LinkedHashMap<>();
        Map<String, Integer> qualifiedByBatch = new LinkedHashMap<>();
        Map<String, Integer> defectiveByBatch = new LinkedHashMap<>();
        for (AcceptanceQuantityRow acceptance : baseFacts.acceptanceQuantities()) {
            acceptedQualifiedTotal += acceptance.acceptedQualifiedQuantity();
            defectiveTotal += acceptance.defectiveQuantity();
            qualifiedByLine.merge(acceptance.lineId(), acceptance.acceptedQualifiedQuantity(), Integer::sum);
            defectiveByLine.merge(acceptance.lineId(), acceptance.defectiveQuantity(), Integer::sum);
            qualifiedByBatch.merge(acceptance.shipmentBatchId(), acceptance.acceptedQualifiedQuantity(), Integer::sum);
            defectiveByBatch.merge(acceptance.shipmentBatchId(), acceptance.defectiveQuantity(), Integer::sum);
        }
        int acceptedTotal = acceptedQualifiedTotal + defectiveTotal;
        int listedTotal = 0;
        Map<Long, Integer> listedByLine = new LinkedHashMap<>();
        for (ListingQuantityRow listing : baseFacts.listingQuantities()) {
            listedTotal += listing.listedQuantity();
            listedByLine.merge(listing.lineId(), listing.listedQuantity(), Integer::sum);
        }
        Map<Long, Integer> cancelledShortByLine = new LinkedHashMap<>();
        Map<Long, Integer> pendingShortByLine = new LinkedHashMap<>();
        int cancelledTotal = 0;
        int pendingShortTotal = 0;
        int pendingDiscrepancyQuantity = 0;
        BigDecimal pendingDiscrepancyAmount = BigDecimal.ZERO;
        List<FulfillmentFacts.PendingDiscrepancy> pendingDiscrepancies = new ArrayList<>();
        List<ClassifiedDiscrepancy> classifiedDiscrepancies = new ArrayList<>();
        for (DiscrepancyRow discrepancy : baseFacts.discrepancies()) {
            ClassifiedDiscrepancy classified = classify(discrepancy);
            classifiedDiscrepancies.add(classified);
            if (classified.processed() && classified.shortType()) {
                cancelledShortByLine.merge(discrepancy.lineId(), discrepancy.quantity(), Integer::sum);
                cancelledTotal += discrepancy.quantity();
            }
            if (classified.pending() && classified.shortType()) {
                pendingShortByLine.merge(discrepancy.lineId(), discrepancy.quantity(), Integer::sum);
                pendingShortTotal += discrepancy.quantity();
            }
            if (classified.pending()) {
                BigDecimal amount = SupplierRefundLedger.computedRefundAmount(
                        discrepancy.unitPrice(), discrepancy.quantity());
                pendingDiscrepancyQuantity += discrepancy.quantity();
                pendingDiscrepancyAmount = pendingDiscrepancyAmount.add(amount);
                pendingDiscrepancies.add(new FulfillmentFacts.PendingDiscrepancy(discrepancy, amount));
            }
        }
        pendingDiscrepancyAmount = pendingDiscrepancyAmount.setScale(2, RoundingMode.HALF_UP);

        int receivableRemainingTotal = 0;
        int unshippedRemainingTotal = 0;
        int availableAfterShortReservationTotal = 0;
        boolean orderPaid = baseFacts.platformOrder() != null
                && PLATFORM_ORDER_STATUS_PAID.equals(baseFacts.platformOrder().status());
        List<FulfillmentFacts.LineFulfillment> lineFacts = new ArrayList<>();
        List<FulfillmentFacts.AcceptedCostLine> acceptedCostLines = new ArrayList<>();
        BigDecimal acceptedCostTotal = BigDecimal.ZERO;
        for (LineRow line : baseFacts.lines()) {
            int declared = declaredByLine.getOrDefault(line.lineId(), 0);
            int received = receivedByLine.getOrDefault(line.lineId(), 0);
            int cancelled = cancelledShortByLine.getOrDefault(line.lineId(), 0);
            int pendingShort = pendingShortByLine.getOrDefault(line.lineId(), 0);
            int receivableRemaining = Math.max(0, line.orderedQuantity() - received - cancelled);
            int unshippedRemaining = Math.max(0, line.orderedQuantity() - declared - cancelled);
            int availableAfterShortReservation = Math.max(0, unshippedRemaining - pendingShort);
            int inTransit = Math.max(0, declared - received);
            int defective = defectiveByLine.getOrDefault(line.lineId(), 0);
            int qualified = qualifiedByLine.getOrDefault(line.lineId(), 0);
            int receivedNotAccepted = Math.max(0, received - qualified - defective);
            int listed = listedByLine.getOrDefault(line.lineId(), 0);
            int pendingListing = Math.max(0, qualified - listed);
            receivableRemainingTotal += receivableRemaining;
            unshippedRemainingTotal += unshippedRemaining;
            availableAfterShortReservationTotal += availableAfterShortReservation;
            lineFacts.add(new FulfillmentFacts.LineFulfillment(
                    line.lineId(),
                    line.orderedQuantity(),
                    orderPaid ? line.orderedQuantity() : 0,
                    declared,
                    received,
                    inTransit,
                    cancelled,
                    pendingShort,
                    availableAfterShortReservation,
                    receivableRemaining,
                    unshippedRemaining,
                    receivedNotAccepted,
                    qualified,
                    defective,
                    pendingListing,
                    listed,
                    batchCountByLine.getOrDefault(line.lineId(), 0)));
            BigDecimal lineCost = line.unitPrice().multiply(BigDecimal.valueOf(qualified))
                    .setScale(2, RoundingMode.HALF_UP);
            acceptedCostTotal = acceptedCostTotal.add(lineCost);
            acceptedCostLines.add(new FulfillmentFacts.AcceptedCostLine(
                    line.lineId(),
                    line.lineNo(),
                    line.skuCode(),
                    line.skuName(),
                    line.unitPrice(),
                    qualified,
                    lineCost));
        }

        List<FulfillmentFacts.AllocationFulfillment> allocationFacts = new ArrayList<>();
        for (AllocationRow allocation : baseFacts.allocations()) {
            int declared = declaredByLineWarehouse
                    .getOrDefault(allocation.lineId(), Map.of())
                    .getOrDefault(allocation.warehouseId(), 0);
            allocationFacts.add(new FulfillmentFacts.AllocationFulfillment(
                    allocation, declared, Math.max(0, allocation.quantity() - declared)));
        }
        Map<Long, LineRow> lineById = new LinkedHashMap<>();
        for (LineRow line : baseFacts.lines()) {
            lineById.put(line.lineId(), line);
        }
        List<FulfillmentFacts.BatchFulfillment> batchFacts = new ArrayList<>();
        for (ShipmentBatchRow batch : baseFacts.shipmentBatches()) {
            int received = receivedByBatch.getOrDefault(batch.shipmentBatchId(), 0);
            int remainingReceivable = Math.max(0, batch.supplierDeclaredQuantity() - received);
            LineRow line = lineById.get(batch.lineId());
            int lineOrdered = line == null ? 0 : line.orderedQuantity();
            int lineReceived = receivedByLine.getOrDefault(batch.lineId(), 0);
            int cancelled = cancelledShortByLine.getOrDefault(batch.lineId(), 0);
            int lineReceivableRemaining = Math.max(0, lineOrdered - lineReceived - cancelled);
            int qualified = qualifiedByBatch.getOrDefault(batch.shipmentBatchId(), 0);
            int defective = defectiveByBatch.getOrDefault(batch.shipmentBatchId(), 0);
            int receivedNotAccepted = Math.max(0, received - qualified - defective);
            String receiptStatus = received <= 0
                    ? BATCH_RECEIPT_STATUS_PENDING
                    : received < batch.supplierDeclaredQuantity()
                    ? BATCH_RECEIPT_STATUS_PARTIALLY_RECEIVED : BATCH_RECEIPT_STATUS_RECEIVED;
            batchFacts.add(new FulfillmentFacts.BatchFulfillment(
                    batch, received, remainingReceivable, lineReceivableRemaining,
                    qualified, defective, receivedNotAccepted, receiptStatus));
        }
        // 待收批次直接复用 batchFacts 已派生的批次剩余与采购行可收余量，不再从原始行重算。
        Map<Long, Integer> batchRemainingByLine = new LinkedHashMap<>();
        int pendingReceiptBatchCount = 0;
        for (FulfillmentFacts.BatchFulfillment batch : batchFacts) {
            if (batch.remainingReceivableQuantity() <= 0 || batch.lineReceivableRemainingQuantity() <= 0) {
                continue;
            }
            pendingReceiptBatchCount += 1;
            batchRemainingByLine.merge(batch.batch().lineId(), batch.remainingReceivableQuantity(), Integer::sum);
        }
        Map<Long, Integer> lineReceivableRemainingByLine = new LinkedHashMap<>();
        for (FulfillmentFacts.LineFulfillment line : lineFacts) {
            lineReceivableRemainingByLine.put(line.lineId(), line.receivableRemainingQuantity());
        }
        int pendingReceiptQuantity = 0;
        for (Map.Entry<Long, Integer> entry : batchRemainingByLine.entrySet()) {
            int lineRemaining = lineReceivableRemainingByLine.getOrDefault(entry.getKey(), 0);
            pendingReceiptQuantity += Math.min(lineRemaining, entry.getValue());
        }

        List<RefundArrivalRow> arrivals = baseFacts.refundArrivals();
        List<DiscrepancyRow> discrepancies = baseFacts.discrepancies();
        SupplierRefundLedger.RefundSummary refund = SupplierRefundLedger.summarize(discrepancies, arrivals);
        String refundStatus = refundStatus(refund.processedDiscrepancyCount(), refund.outstandingAmount(),
                refund.outstandingQuantity());
        int processedShortQuantity = 0;
        int processedDamagedQuantity = 0;
        List<FulfillmentFacts.RefundLine> refundLines = new ArrayList<>();
        for (ClassifiedDiscrepancy classified : classifiedDiscrepancies) {
            if (!classified.processed()) {
                continue;
            }
            DiscrepancyRow row = classified.row();
            refundLines.add(new FulfillmentFacts.RefundLine(row, SupplierRefundLedger.refundAmountFor(row)));
            if (classified.shortType()) {
                processedShortQuantity += row.quantity();
            } else if (classified.damagedType()) {
                processedDamagedQuantity += row.quantity();
            }
        }
        int receivedNotAccepted = Math.max(0, receivedTotal - acceptedQualifiedTotal - defectiveTotal);
        int pendingListing = Math.max(0, acceptedQualifiedTotal - listedTotal);
        int platformPaidQuantity = baseFacts.platformOrder() != null
                && PLATFORM_ORDER_STATUS_PAID.equals(baseFacts.platformOrder().status())
                ? order.totalQuantity() : 0;
        int inTransitQuantity = Math.max(0, declaredShippedTotal - receivedTotal);
        int orderUnshippedQuantity = Math.max(0,
                order.totalQuantity() - declaredShippedTotal - cancelledTotal);
        String stageCode = stageCode(order, baseFacts.platformOrder(), refund.pendingDiscrepancyCount(),
                refund.outstandingAmount(), declaredShippedTotal);
        boolean closed = order.closedAt() != null;
        FulfillmentFacts.OrderQuantityChain quantityChain = new FulfillmentFacts.OrderQuantityChain(
                order.totalQuantity(),
                platformPaidQuantity,
                declaredShippedTotal,
                inTransitQuantity,
                orderUnshippedQuantity,
                receivedTotal,
                receivedNotAccepted,
                acceptedQualifiedTotal,
                pendingListing,
                listedTotal,
                defectiveTotal,
                cancelledTotal,
                refund.arrivedQuantity());

        CloseReadinessView closeReadiness = closeReadiness(new CloseReadinessInput(order, declaredShippedTotal,
                receivedTotal, cancelledTotal, receivableRemainingTotal, unshippedRemainingTotal, acceptedTotal,
                acceptedQualifiedTotal, defectiveTotal, listedTotal, refund, !arrivals.isEmpty(), closed));

        return new FulfillmentFacts(
                order,
                baseFacts,
                List.copyOf(lineFacts),
                List.copyOf(allocationFacts),
                List.copyOf(batchFacts),
                declaredShippedTotal,
                receivedTotal,
                receivableRemainingTotal,
                unshippedRemainingTotal,
                cancelledTotal,
                acceptedQualifiedTotal,
                defectiveTotal,
                listedTotal,
                receivedNotAccepted,
                pendingListing,
                pendingShortTotal,
                availableAfterShortReservationTotal,
                new FulfillmentFacts.PendingReceipt(pendingReceiptBatchCount, pendingReceiptQuantity),
                baseFacts.shipmentBatches().size(),
                acceptedCostTotal,
                List.copyOf(acceptedCostLines),
                processedShortQuantity,
                processedDamagedQuantity,
                List.copyOf(refundLines),
                refund,
                refundStatus,
                new FulfillmentFacts.PendingDiscrepancySummary(pendingDiscrepancyQuantity, pendingDiscrepancyAmount,
                        List.copyOf(pendingDiscrepancies)),
                stageCode,
                platformPaidQuantity,
                quantityChain,
                closed,
                closeReadiness);
    }

    /** 单条差异的状态与类型分类：采购单履约内的状态/类型判定只保留这一处。 */
    private static ClassifiedDiscrepancy classify(DiscrepancyRow discrepancy) {
        return new ClassifiedDiscrepancy(
                discrepancy,
                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(discrepancy.status()),
                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(discrepancy.status()),
                WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT.equals(discrepancy.discrepancyType()),
                WarehouseAcceptanceViews.DISCREPANCY_TYPE_DAMAGED.equals(discrepancy.discrepancyType()));
    }

    private record ClassifiedDiscrepancy(
            DiscrepancyRow row,
            boolean processed,
            boolean pending,
            boolean shortType,
            boolean damagedType) {
    }

    /** 关闭就绪评估的输入聚合，避免十几个原始聚合值在方法间裸传；退款汇总直接复用同一份摘要。 */
    private record CloseReadinessInput(
            OrderRow order,
            int declaredShippedTotal,
            int receivedTotal,
            int cancelledTotal,
            int receivableRemainingTotal,
            int unshippedRemainingTotal,
            int acceptedTotal,
            int acceptedQualified,
            int defective,
            int listed,
            SupplierRefundLedger.RefundSummary refund,
            boolean hasRefundArrivals,
            boolean closed) {
    }

    private CloseReadinessView closeReadiness(CloseReadinessInput input) {
        OrderRow order = input.order();
        int declaredShippedTotal = input.declaredShippedTotal();
        int receivedTotal = input.receivedTotal();
        int cancelledTotal = input.cancelledTotal();
        int receivableRemainingTotal = input.receivableRemainingTotal();
        int unshippedRemainingTotal = input.unshippedRemainingTotal();
        int acceptedTotal = input.acceptedTotal();
        int acceptedQualified = input.acceptedQualified();
        int defective = input.defective();
        int listed = input.listed();
        SupplierRefundLedger.RefundSummary refund = input.refund();
        boolean hasRefundArrivals = input.hasRefundArrivals();
        boolean closed = input.closed();
        int pendingDiscrepancyCount = refund.pendingDiscrepancyCount();
        int processedDiscrepancyCount = refund.processedDiscrepancyCount();
        BigDecimal supplierPendingRefund = refund.pendingAmount();
        int supplierPendingRefundQuantity = refund.pendingQuantity();
        BigDecimal refundArrivedAmount = refund.arrivedAmount();
        int refundArrivedQuantity = refund.arrivedQuantity();
        BigDecimal outstanding = refund.outstandingAmount();
        int outstandingQuantity = refund.outstandingQuantity();
        List<CloseConditionView> conditions = new ArrayList<>();
        conditions.add(new CloseConditionView(
                CONDITION_RECEIVABLE_ZERO,
                "所有采购行可收余量为 0",
                receivableRemainingTotal == 0,
                "采购行可收余量合计 = Σ max(0, 下单数量 − 累计实收 − 已取消未发) = " + receivableRemainingTotal
                        + " 个（下单 " + order.totalQuantity() + "、实收 " + receivedTotal + "、已取消未发 "
                        + cancelledTotal + "）；要求所有采购行为 0。"));
        conditions.add(new CloseConditionView(
                CONDITION_UNSHIPPED_CANCELLED,
                "未发余量全部取消",
                unshippedRemainingTotal == 0,
                "未发余量合计 = Σ max(0, 下单数量 − 已声明发货 − 已取消未发) = " + unshippedRemainingTotal
                        + " 个（下单 " + order.totalQuantity() + "、已声明发货 " + declaredShippedTotal
                        + "、已取消未发 " + cancelledTotal + "）；要求所有采购行未发余量为 0（全部发货或已取消）。"));
        conditions.add(new CloseConditionView(
                CONDITION_RECEIVED_ACCEPTED,
                "全部仓库实收量完成验收",
                receivedTotal == acceptedTotal,
                "仓库实收 " + receivedTotal + " 个，已验收 " + acceptedTotal + " 个（验收合格 " + acceptedQualified
                        + " + 残次 " + defective + "），待验收 " + Math.max(0, receivedTotal - acceptedTotal)
                        + " 个；要求两者相等。"));
        conditions.add(new CloseConditionView(
                CONDITION_QUALIFIED_LISTED,
                "全部验收合格量完成上架",
                acceptedQualified == listed,
                "验收合格 " + acceptedQualified + " 个，已上架可卖 " + listed + " 个，待上架 "
                        + Math.max(0, acceptedQualified - listed) + " 个；要求两者相等。"));
        conditions.add(new CloseConditionView(
                CONDITION_NO_PENDING_DISCREPANCY,
                "没有待处理差异",
                pendingDiscrepancyCount == 0,
                "待处理（PENDING）差异 " + pendingDiscrepancyCount + " 条；要求全部由采购处理为退款、不补发。"));
        boolean refundSettled = refundArrivedAmount.compareTo(supplierPendingRefund) >= 0
                && refundArrivedQuantity >= supplierPendingRefundQuantity
                && (processedDiscrepancyCount == 0 || hasRefundArrivals);
        conditions.add(new CloseConditionView(
                CONDITION_REFUND_ARRIVED,
                "供应商待退全部退款到账",
                refundSettled,
                "供应商待退 ¥" + formatMoney(supplierPendingRefund) + "（" + supplierPendingRefundQuantity
                        + " 个），已退款到账 ¥" + formatMoney(refundArrivedAmount) + "（" + refundArrivedQuantity
                        + " 个），待退余额 ¥" + formatMoney(outstanding) + "（" + outstandingQuantity
                        + " 个）；要求本单待退全部到账"
                        + (processedDiscrepancyCount == 0 ? "（本单无待退，视为满足）" : "") + "。"));
        boolean allSatisfied = conditions.stream().allMatch(CloseConditionView::satisfied);
        List<String> blockingReasons = new ArrayList<>();
        for (CloseConditionView condition : conditions) {
            if (!condition.satisfied()) {
                blockingReasons.add(condition.label() + "（未满足）：" + condition.detail());
            }
        }
        return new CloseReadinessView(closed, allSatisfied, conditions, blockingReasons);
    }

    private static String refundStatus(int processedCount, BigDecimal outstanding, int outstandingQuantity) {
        if (processedCount == 0) {
            return REFUND_STATUS_NONE;
        }
        return outstanding.signum() > 0 || outstandingQuantity > 0
                ? REFUND_STATUS_PENDING_ARRIVAL : REFUND_STATUS_ARRIVED;
    }

    private static String stageCode(OrderRow order, PurchaseOrderRepository.PlatformOrderRow platformOrder,
                                    int pendingDiscrepancyCount, BigDecimal refundOutstandingAmount,
                                    int declaredShippedQuantity) {
        if (order.closedAt() != null) {
            return STAGE_CLOSED;
        }
        if (platformOrder == null) {
            return STAGE_PENDING_SIMULATED_ORDER;
        }
        if (!PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status())) {
            return STAGE_PENDING_ORDER_PULL;
        }
        if (pendingDiscrepancyCount > 0) {
            return STAGE_PENDING_DISCREPANCY;
        }
        if (refundOutstandingAmount.signum() > 0) {
            return STAGE_PENDING_REFUND_ARRIVAL;
        }
        return declaredShippedQuantity > 0 ? STAGE_PERFORMANCE_IN_PROGRESS : STAGE_PENDING_SHIPMENT;
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
