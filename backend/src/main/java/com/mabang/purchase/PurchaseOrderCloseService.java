package com.mabang.purchase;

import com.mabang.audit.AuditService;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.common.DemoClock;
import com.mabang.identity.OperatorContext;
import com.mabang.purchase.PurchaseOrderDtos.CloseConditionView;
import com.mabang.purchase.PurchaseOrderDtos.CloseReadinessView;
import com.mabang.purchase.PurchaseOrderRepository.LineRow;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.SupplierRefundArrivalRepository.RefundArrivalRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseAcceptanceViews;
import com.mabang.warehouse.WarehouseListingRepository;
import com.mabang.warehouse.WarehouseReceiptRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T12 采购单关闭派生：关闭条件全部由真实事实表计算，不依赖客户端提交或额外“关闭”按钮。
 * 关闭条件（全部满足才关闭）：
 * <ul>
 *   <li>所有采购行的采购行可收余量为 0：下单数量 − 累计实收 − 已取消未发；</li>
 *   <li>所有采购行的未发余量为 0：下单数量 − 已声明发货 − 已取消未发；</li>
 *   <li>全部仓库实收量都完成验收：实收 = 验收合格 + 残次；</li>
 *   <li>全部验收合格量都完成上架：验收合格 = 已上架可卖；</li>
 *   <li>没有待处理（PENDING）差异事项；</li>
 *   <li>本单供应商待退全部退款到账：已到账金额/数量不少于已处理差异形成的待退（无待退时自然满足）。</li>
 * </ul>
 * 最后一个满足条件的写入动作在同一事务内触发关闭：写入 closed_at 与触发动作的操作人，
 * 并追加一条 PURCHASE_ORDER_CLOSED 审计事件。关闭是终态，closed_at 一旦写入不再更新。
 */
@Service
public class PurchaseOrderCloseService {

    public static final String ACTION_PURCHASE_ORDER_CLOSED = "PURCHASE_ORDER_CLOSED";

    public static final String CONDITION_RECEIVABLE_ZERO = "RECEIVABLE_REMAINING_ZERO";
    public static final String CONDITION_UNSHIPPED_CANCELLED = "UNSHIPPED_ALL_CANCELLED";
    public static final String CONDITION_RECEIVED_ACCEPTED = "RECEIVED_ALL_ACCEPTED";
    public static final String CONDITION_QUALIFIED_LISTED = "QUALIFIED_ALL_LISTED";
    public static final String CONDITION_NO_PENDING_DISCREPANCY = "PENDING_DISCREPANCIES_NONE";
    public static final String CONDITION_REFUND_ARRIVED = "SUPPLIER_REFUND_ALL_ARRIVED";

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final WarehouseReceiptRepository receiptRepository;
    private final WarehouseAcceptanceRepository acceptanceRepository;
    private final WarehouseListingRepository listingRepository;
    private final SupplierRefundArrivalRepository refundArrivalRepository;
    private final AuditService auditService;
    private final DemoClock clock;

    public PurchaseOrderCloseService(PurchaseOrderRepository purchaseOrderRepository,
                                     WarehouseReceiptRepository receiptRepository,
                                     WarehouseAcceptanceRepository acceptanceRepository,
                                     WarehouseListingRepository listingRepository,
                                     SupplierRefundArrivalRepository refundArrivalRepository,
                                     AuditService auditService,
                                     DemoClock clock) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.receiptRepository = receiptRepository;
        this.acceptanceRepository = acceptanceRepository;
        this.listingRepository = listingRepository;
        this.refundArrivalRepository = refundArrivalRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** 只读派生：返回当前关闭条件逐项结果与阻塞原因（供采购单详情、财务视图与关闭判定共用）。 */
    public CloseReadinessView assess(OrderRow order) {
        String purchaseOrderId = order.purchaseOrderId();
        List<LineRow> lines = purchaseOrderRepository.findLines(purchaseOrderId);
        int declaredShippedTotal = 0;
        int receivedTotal = 0;
        int cancelledTotal = 0;
        int receivableRemainingTotal = 0;
        int unshippedRemainingTotal = 0;
        for (LineRow line : lines) {
            int received = receiptRepository.receivedQuantityByLine(line.lineId());
            int declared = purchaseOrderRepository.declaredQuantityByLine(line.lineId());
            int cancelled = acceptanceRepository.processedShortQuantityByLine(line.lineId());
            int receivable = Math.max(0, line.orderedQuantity() - received - cancelled);
            int unshipped = Math.max(0, line.orderedQuantity() - declared - cancelled);
            receivedTotal += received;
            declaredShippedTotal += declared;
            cancelledTotal += cancelled;
            receivableRemainingTotal += receivable;
            unshippedRemainingTotal += unshipped;
        }
        int acceptedQualified = acceptanceRepository.acceptedQualifiedByOrder(purchaseOrderId);
        int defective = acceptanceRepository.defectiveByOrder(purchaseOrderId);
        int acceptedTotal = acceptedQualified + defective;
        int listed = listingRepository.listedQuantityByOrder(purchaseOrderId);
        int receivedOrder = receiptRepository.receivedQuantityByOrder(purchaseOrderId);

        List<DiscrepancyRow> discrepancies = acceptanceRepository.findDiscrepancyItemsByOrder(purchaseOrderId);
        int pendingDiscrepancyCount = 0;
        int processedDiscrepancyCount = 0;
        BigDecimal supplierPendingRefund = BigDecimal.ZERO;
        int supplierPendingRefundQuantity = 0;
        for (DiscrepancyRow row : discrepancies) {
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(row.status())) {
                pendingDiscrepancyCount += 1;
            }
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(row.status())) {
                processedDiscrepancyCount += 1;
                BigDecimal amount = row.refundAmount() == null
                        ? row.unitPrice().multiply(BigDecimal.valueOf(row.quantity()))
                                .setScale(2, RoundingMode.HALF_UP)
                        : row.refundAmount().setScale(2, RoundingMode.HALF_UP);
                supplierPendingRefund = supplierPendingRefund.add(amount);
                supplierPendingRefundQuantity += row.quantity();
            }
        }
        supplierPendingRefund = supplierPendingRefund.setScale(2, RoundingMode.HALF_UP);

        List<RefundArrivalRow> arrivals = refundArrivalRepository.findByOrder(purchaseOrderId);
        BigDecimal refundArrivedAmount = BigDecimal.ZERO;
        int refundArrivedQuantity = 0;
        for (RefundArrivalRow arrival : arrivals) {
            refundArrivedAmount = refundArrivedAmount.add(arrival.amount());
            refundArrivedQuantity += arrival.refundQuantity();
        }
        refundArrivedAmount = refundArrivedAmount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal outstanding = supplierPendingRefund.subtract(refundArrivedAmount).max(BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
        int outstandingQuantity = Math.max(0, supplierPendingRefundQuantity - refundArrivedQuantity);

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
                receivedOrder == acceptedTotal,
                "仓库实收 " + receivedOrder + " 个，已验收 " + acceptedTotal + " 个（验收合格 " + acceptedQualified
                        + " + 残次 " + defective + "），待验收 " + Math.max(0, receivedOrder - acceptedTotal)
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
                && (processedDiscrepancyCount == 0 || !arrivals.isEmpty());
        conditions.add(new CloseConditionView(
                CONDITION_REFUND_ARRIVED,
                "供应商待退全部退款到账",
                refundSettled,
                "供应商待退 ¥" + formatMoney(supplierPendingRefund) + "（" + supplierPendingRefundQuantity
                        + " 个），已退款到账 ¥" + formatMoney(refundArrivedAmount) + "（" + refundArrivedQuantity
                        + " 个），待退余额 ¥" + formatMoney(outstanding) + "（" + outstandingQuantity
                        + " 个）；要求本单待退全部到账" + (processedDiscrepancyCount == 0 ? "（本单无待退，视为满足）" : "")
                        + "。"));

        boolean allSatisfied = conditions.stream().allMatch(CloseConditionView::satisfied);
        List<String> blockingReasons = new ArrayList<>();
        for (CloseConditionView condition : conditions) {
            if (!condition.satisfied()) {
                blockingReasons.add(condition.label() + "（未满足）：" + condition.detail());
            }
        }
        return new CloseReadinessView(order.closedAt() != null, allSatisfied, conditions, blockingReasons);
    }

    public CloseReadinessView assess(String purchaseOrderId) {
        OrderRow order = purchaseOrderRepository.findOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        return assess(order);
    }

    /**
     * 在写入动作的事务内调用：锁定采购单行、重新按真实事实评估全部关闭条件；
     * 全部满足且尚未关闭时写入 closed_at/closed_by 并追加 PURCHASE_ORDER_CLOSED 审计事件。
     * 返回是否本次触发了关闭。已在事务中的调用方必须已持有同一采购单行锁或由本方法获取。
     */
    public boolean closeIfEligible(OperatorContext context, String purchaseOrderId, String triggerAction) {
        OrderRow order = purchaseOrderRepository.lockOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        if (order.closedAt() != null) {
            return false;
        }
        CloseReadinessView readiness = assess(order);
        if (!readiness.allSatisfied()) {
            return false;
        }
        OffsetDateTime now = clock.now();
        int updated = purchaseOrderRepository.markOrderClosed(purchaseOrderId, now, context.operator().id(),
                context.operator().name(), context.role().name());
        if (updated != 1) {
            return false;
        }

        List<Map<String, Object>> conditionDetails = new ArrayList<>();
        for (CloseConditionView condition : readiness.conditions()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", condition.code());
            item.put("label", condition.label());
            item.put("satisfied", condition.satisfied());
            item.put("detail", condition.detail());
            conditionDetails.add(item);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", purchaseOrderId);
        // T13：追加关闭时的最终金额/数量与关闭条件计数，供统一时间线展示关键数量与金额依据；
        // 仅追加审计字段，不改变关闭条件、业务状态或既有语义。
        details.put("totalQuantity", order.totalQuantity());
        details.put("totalAmount", formatMoney(order.totalAmount()));
        details.put("conditionsSatisfied",
                (int) readiness.conditions().stream().filter(CloseConditionView::satisfied).count());
        details.put("conditionsTotal", readiness.conditions().size());
        details.put("closedAt", formatTime(now));
        details.put("triggerAction", triggerAction);
        details.put("closedByOperatorId", context.operator().id());
        details.put("closedByName", context.operator().name());
        details.put("closedByRole", context.role().name());
        details.put("conditions", conditionDetails);
        details.put("blockingReasons", readiness.blockingReasons());
        details.put("dataSource", DataSourceKinds.SERVER_DERIVED);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED));
        details.put("terminalState", true);
        details.put("closedOrderRejectsActions", List.of("SIMULATE_PLATFORM_ORDER", "PULL_PLATFORM_ORDER",
                "CREATE_SHIPMENT_BATCH", "CONFIRM_WAREHOUSE_RECEIPT", "RECORD_WAREHOUSE_ACCEPTANCE",
                "RECORD_WAREHOUSE_LISTING", "CREATE_SHORT_DISCREPANCY", "PROCESS_DISCREPANCY",
                "WITHDRAW_DISCREPANCY", "CONFIRM_REFUND_ARRIVAL"));
        String summary = "系统在「" + triggerAction + "」完成后自动关闭采购单 " + purchaseOrderId
                + "（触发操作人 " + context.operator().name() + " · " + context.role().getLabel() + "）："
                + "全部关闭条件均满足（所有采购行可收余量 0、未发余量全部取消、全部仓库实收完成验收、"
                + "全部验收合格量完成上架、无待处理差异、供应商待退全部退款到账）；关闭为终态，"
                + "关闭后所有发货、收货、验收、上架、差异处理和退款写入都拒绝。";
        auditService.record(context, ACTION_PURCHASE_ORDER_CLOSED, "PURCHASE_ORDER", purchaseOrderId,
                summary, details, DataSourceKinds.SERVER_DERIVED);
        return true;
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String formatTime(OffsetDateTime value) {
        return value == null ? null : com.mabang.common.TimeSupport.format(
                value.atZoneSameInstant(com.mabang.common.TimeSupport.SHANGHAI).toOffsetDateTime());
    }
}
