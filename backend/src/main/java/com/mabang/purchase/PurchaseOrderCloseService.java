package com.mabang.purchase;

import com.mabang.audit.AuditService;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.common.DemoClock;
import com.mabang.identity.OperatorContext;
import com.mabang.purchase.PurchaseOrderDtos.CloseConditionView;
import com.mabang.purchase.PurchaseOrderDtos.CloseReadinessView;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T12/T17 采购单关闭写入侧：只负责加锁、终态拒绝、closeIfEligible 流程、标记关闭与关闭审计。
 * 逐项关闭条件、标签、说明与阻塞原因全部来自 {@link PurchaseOrderFulfillment} 的关闭就绪结果，
 * 本类不再自行读取或计算履约数量、退款余额与关闭条件。
 * 最后一个满足条件的写入动作在同一事务内触发关闭：写入 closed_at 与触发动作的操作人，
 * 并追加一条 PURCHASE_ORDER_CLOSED 审计事件。关闭是终态，closed_at 一旦写入不再更新。
 */
@Service
public class PurchaseOrderCloseService {

    public static final String ACTION_PURCHASE_ORDER_CLOSED = "PURCHASE_ORDER_CLOSED";

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderFulfillment fulfillment;
    private final AuditService auditService;
    private final DemoClock clock;

    public PurchaseOrderCloseService(PurchaseOrderRepository purchaseOrderRepository,
                                     PurchaseOrderFulfillment fulfillment,
                                     AuditService auditService,
                                     DemoClock clock) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.fulfillment = fulfillment;
        this.auditService = auditService;
        this.clock = clock;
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
        // 关闭条件只由履约事实拥有者产出，基于已锁定的同一采购单头与同一事务视图评估。
        CloseReadinessView readiness = fulfillment.facts(order).closeReadiness();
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
