package com.mabang.purchase;

import com.mabang.purchase.SupplierRefundArrivalRepository.RefundArrivalRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseAcceptanceViews;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 供应商待退/退款到账单一计算来源回归：已保存的 refund_amount 优先、缺失时用数量 × 冻结单价，
 * 已到账、待退余额与数量统一由 SupplierRefundLedger 计算，供详情/财务/关闭条件/确认到账共用。
 */
class SupplierRefundLedgerTest {

    private DiscrepancyRow discrepancy(long id, String status, int quantity, String unitPrice, String storedRefund) {
        return new DiscrepancyRow(
                id, "DISC-" + id, "DISC-" + id, "PO-0001", 1L, 1, "SKU-0001", "主杯", "BATCH-1", "BATCH-1",
                "WH-SZ", "深圳仓", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT, quantity,
                new BigDecimal(unitPrice), "CNY", status, null, "INTERNAL_SIMULATION",
                OffsetDateTime.parse("2026-12-30T10:00:00+08:00"), "op-purchaser", "林采购", "PURCHASER", 1L,
                status.equals(WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED)
                        ? WarehouseAcceptanceViews.PROCESSING_TYPE_REFUND_NO_REPLACEMENT : null,
                storedRefund == null ? null : new BigDecimal(storedRefund),
                status.equals(WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED)
                        ? OffsetDateTime.parse("2026-12-30T10:05:00+08:00") : null,
                status.equals(WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED) ? "op-purchaser" : null,
                status.equals(WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED) ? "林采购" : null,
                status.equals(WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED) ? "PURCHASER" : null,
                status.equals(WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED) ? 2L : null);
    }

    private RefundArrivalRow arrival(String amount, int quantity) {
        return new RefundArrivalRow(
                1L, "REFARR-0001", "PO-0001", "SUP-0001", new BigDecimal(amount), quantity, "CNY", "ARRIVED",
                true, "FINANCE_REFUND_ACTION", OffsetDateTime.parse("2026-12-30T11:00:00+08:00"),
                "op-finance", "周财务", "FINANCE", 3L);
    }

    @Test
    void processed_amount_prefers_saved_refund_amount_and_falls_back_to_frozen_unit_price() {
        DiscrepancyRow saved = discrepancy(1L, WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED,
                2, "10.00", "19.99");
        DiscrepancyRow fallback = discrepancy(2L, WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED,
                3, "10.00", null);
        DiscrepancyRow pending = discrepancy(3L, WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING,
                4, "10.00", null);

        assertThat(SupplierRefundLedger.refundAmountFor(saved)).isEqualByComparingTo("19.99");
        assertThat(SupplierRefundLedger.refundAmountFor(fallback)).isEqualByComparingTo("30.00");
        assertThat(SupplierRefundLedger.computedRefundAmount(new BigDecimal("13.80"), 7))
                .isEqualByComparingTo("96.60");
        assertThat(SupplierRefundLedger.pendingRefundAmount(List.of(saved, fallback, pending)))
                .isEqualByComparingTo("49.99");
        assertThat(SupplierRefundLedger.pendingRefundQuantity(List.of(saved, fallback, pending)))
                .isEqualTo(5);
    }

    @Test
    void summary_unifies_pending_arrived_outstanding_amounts_and_quantities() {
        DiscrepancyRow saved = discrepancy(1L, WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED,
                2, "10.00", "19.99");
        DiscrepancyRow fallback = discrepancy(2L, WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED,
                3, "10.00", null);
        DiscrepancyRow pending = discrepancy(3L, WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING,
                4, "10.00", null);
        List<RefundArrivalRow> arrivals = List.of(arrival("20.00", 2));

        SupplierRefundLedger.RefundSummary summary =
                SupplierRefundLedger.summarize(List.of(saved, fallback, pending), arrivals);

        assertThat(summary.pendingDiscrepancyCount()).isEqualTo(1);
        assertThat(summary.processedDiscrepancyCount()).isEqualTo(2);
        assertThat(summary.pendingAmount()).isEqualByComparingTo("49.99");
        assertThat(summary.pendingQuantity()).isEqualTo(5);
        assertThat(summary.arrivedAmount()).isEqualByComparingTo("20.00");
        assertThat(summary.arrivedQuantity()).isEqualTo(2);
        assertThat(summary.outstandingAmount()).isEqualByComparingTo("29.99");
        assertThat(summary.outstandingQuantity()).isEqualTo(3);
    }

    @Test
    void arrived_cannot_make_outstanding_negative_or_quantity_negative() {
        DiscrepancyRow fallback = discrepancy(1L, WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED,
                1, "10.00", null);
        List<RefundArrivalRow> arrivals = List.of(arrival("15.00", 2));

        SupplierRefundLedger.RefundSummary summary =
                SupplierRefundLedger.summarize(List.of(fallback), arrivals);

        assertThat(summary.pendingAmount()).isEqualByComparingTo("10.00");
        assertThat(summary.arrivedAmount()).isEqualByComparingTo("15.00");
        assertThat(summary.outstandingAmount()).isEqualByComparingTo("0.00");
        assertThat(summary.outstandingQuantity()).isZero();
    }
}
