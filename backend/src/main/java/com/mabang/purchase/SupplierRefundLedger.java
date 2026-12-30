package com.mabang.purchase;

import com.mabang.purchase.SupplierRefundArrivalRepository.RefundArrivalRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseAcceptanceViews;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * T11/T12 供应商待退/退款到账的唯一计算口径。采购单详情、财务视图、差异处理审计、
 * 退款到账确认与采购单关闭条件全部通过这里计算，避免各路径分别用“已保存 refund_amount”
 * 或“数量 × 冻结单价”造成未来分叉。
 *
 * 规则：
 * <ul>
 *   <li>只有状态为 PROCESSED（已处理为退款、不补发）的差异形成待退；</li>
 *   <li>单条待退金额优先使用差异处理时由服务端保存的 refund_amount，缺失时按数量 × 采购行冻结单价
 *       （两位小数 HALF_UP）计算；两种来源都来自服务端冻结事实；</li>
 *   <li>已到账金额/数量来自 supplier_refund_arrivals；待退余额 = max(0, 待退 − 已到账)，数量同理；</li>
 *   <li>所有金额输出两位小数。</li>
 * </ul>
 */
public final class SupplierRefundLedger {

    private SupplierRefundLedger() {
    }

    public record RefundSummary(
            int pendingDiscrepancyCount,
            int processedDiscrepancyCount,
            int pendingQuantity,
            BigDecimal pendingAmount,
            BigDecimal arrivedAmount,
            int arrivedQuantity,
            BigDecimal outstandingAmount,
            int outstandingQuantity) {
    }

    public static RefundSummary summarize(List<DiscrepancyRow> discrepancies, List<RefundArrivalRow> arrivals) {
        int pendingCount = 0;
        int processedCount = 0;
        int pendingQuantity = 0;
        BigDecimal pendingAmount = BigDecimal.ZERO;
        for (DiscrepancyRow row : discrepancies) {
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(row.status())) {
                pendingCount += 1;
            }
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(row.status())) {
                processedCount += 1;
                pendingQuantity += row.quantity();
                pendingAmount = pendingAmount.add(refundAmountFor(row));
            }
        }
        pendingAmount = pendingAmount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal arrivedAmount = arrivedAmount(arrivals);
        int arrivedQuantity = arrivedQuantity(arrivals);
        BigDecimal outstandingAmount = pendingAmount.subtract(arrivedAmount).max(BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
        int outstandingQuantity = Math.max(0, pendingQuantity - arrivedQuantity);
        return new RefundSummary(
                pendingCount,
                processedCount,
                pendingQuantity,
                pendingAmount,
                arrivedAmount,
                arrivedQuantity,
                outstandingAmount,
                outstandingQuantity);
    }

    /** 单条已处理差异的供应商待退金额：优先保存的 refund_amount，缺失时数量 × 冻结单价。 */
    public static BigDecimal refundAmountFor(DiscrepancyRow row) {
        if (row.refundAmount() != null) {
            return row.refundAmount().setScale(2, RoundingMode.HALF_UP);
        }
        return computedRefundAmount(row.unitPrice(), row.quantity());
    }

    /** 数量 × 采购行冻结单价，两位小数 HALF_UP。 */
    public static BigDecimal computedRefundAmount(BigDecimal unitPrice, int quantity) {
        return unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal pendingRefundAmount(List<DiscrepancyRow> rows) {
        BigDecimal total = BigDecimal.ZERO;
        for (DiscrepancyRow row : rows) {
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(row.status())) {
                total = total.add(refundAmountFor(row));
            }
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    public static int pendingRefundQuantity(List<DiscrepancyRow> rows) {
        int total = 0;
        for (DiscrepancyRow row : rows) {
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(row.status())) {
                total += row.quantity();
            }
        }
        return total;
    }

    public static BigDecimal arrivedAmount(List<RefundArrivalRow> rows) {
        BigDecimal total = BigDecimal.ZERO;
        for (RefundArrivalRow row : rows) {
            total = total.add(row.amount());
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    public static int arrivedQuantity(List<RefundArrivalRow> rows) {
        int total = 0;
        for (RefundArrivalRow row : rows) {
            total += row.refundQuantity();
        }
        return total;
    }
}
