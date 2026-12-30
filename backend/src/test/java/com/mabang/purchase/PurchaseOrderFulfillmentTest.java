package com.mabang.purchase;

import com.mabang.purchase.PurchaseOrderDtos.CloseConditionView;
import com.mabang.purchase.PurchaseOrderDtos.CloseReadinessView;
import com.mabang.purchase.PurchaseOrderRepository.LineRow;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.PurchaseOrderRepository.PlatformOrderRow;
import com.mabang.purchase.PurchaseOrderRepository.ShipmentBatchRow;
import com.mabang.purchase.SupplierRefundArrivalRepository.RefundArrivalRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.AcceptanceQuantityRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseAcceptanceViews;
import com.mabang.warehouse.WarehouseListingRepository.ListingQuantityRow;
import com.mabang.warehouse.WarehouseReceiptRepository.ReceiptQuantityRow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T16 采购单履约事实拥有者接口测试：用内存 {@link FulfillmentFactSource} adapter 构造与真实 adapter
 * 同一形状的基础事实快照，经同一个 {@code facts(OrderRow)} 接口验证关闭评估所需的派生口径。
 */
class PurchaseOrderFulfillmentTest {

    private static final OffsetDateTime T0 = OffsetDateTime.parse("2026-12-30T10:00:00+08:00");

    /** 内存基础事实 adapter：直接返回给定快照，并记录调用方持有的采购单头。 */
    private static final class InMemoryFactSource implements FulfillmentFactSource {
        private FulfillmentFactSnapshot snapshot;
        private OrderRow loadedOrder;

        InMemoryFactSource(FulfillmentFactSnapshot snapshot) {
            this.snapshot = snapshot;
        }

        @Override
        public FulfillmentFactSnapshot load(OrderRow order) {
            this.loadedOrder = order;
            return snapshot;
        }
    }

    private PurchaseOrderFulfillment fulfillment(FulfillmentFactSnapshot snapshot) {
        return new PurchaseOrderFulfillment(new InMemoryFactSource(snapshot));
    }

    private OrderRow order(int totalQuantity, OffsetDateTime closedAt) {
        return new OrderRow(
                1L, "PO-0001", "SUP-0001", "供应商", "CNY", totalQuantity, new BigDecimal("1000.00"), 1,
                "op-purchaser", "林采购", "PURCHASER", T0, "PURCHASE_ORDER_CREATION",
                closedAt, closedAt == null ? null : "op-purchaser",
                closedAt == null ? null : "林采购", closedAt == null ? null : "PURCHASER");
    }

    private LineRow line(long lineId, int lineNo, int orderedQuantity) {
        return line(lineId, lineNo, orderedQuantity, "19.32");
    }

    private LineRow line(long lineId, int lineNo, int orderedQuantity, String unitPrice) {
        return new LineRow(
                lineId, "PO-0001", lineNo, "SKU-0001", "主杯", "OFFER-1", "优惠标题", "1688",
                "SUP-0001", "供应商", new BigDecimal(unitPrice), "CNY", orderedQuantity,
                new BigDecimal("1000.00"), null, null, null, null, false, false, null, null, null,
                false, "SNAP-1", "2026-12-01", "raw.json", "sha", "keyword", "https://example.test",
                "extraction", "REAL_1688", "MANUAL", null, null, null, null, null, T0);
    }

    private ShipmentBatchRow batch(long lineId, String batchId, String warehouseId, int declaredQuantity) {
        return new ShipmentBatchRow(
                lineId, batchId, batchId, "PO-0001", lineId, 1, "SKU-0001", "主杯",
                warehouseId, "深圳仓", declaredQuantity, "DECLARED", true, "INTERNAL_SIMULATION",
                "模拟承运商", "SIM-TRACK-1", null, T0, "op-purchaser", "林采购", "PURCHASER", 1L);
    }

    private ReceiptQuantityRow receipt(long lineId, String batchId, int quantity) {
        return new ReceiptQuantityRow(batchId, lineId, quantity);
    }

    private AcceptanceQuantityRow acceptance(long lineId, String batchId, int qualified, int defective) {
        return new AcceptanceQuantityRow(lineId, batchId, qualified, defective);
    }

    private ListingQuantityRow listing(long lineId, String batchId, int quantity) {
        return new ListingQuantityRow(lineId, batchId, quantity);
    }

    private DiscrepancyRow discrepancy(long lineId, long id, String batchId, String type, String status,
                                      int quantity, String unitPrice, String storedRefund) {
        boolean processed = WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(status);
        return new DiscrepancyRow(
                id, "DIFF-000" + id, "DIFF-NO-" + id, "PO-0001", lineId, 1, "SKU-0001", "主杯",
                batchId, batchId, "WH-SZ", "深圳仓", type, quantity,
                new BigDecimal(unitPrice), "CNY", status, null, "INTERNAL_SIMULATION", T0,
                "op-purchaser", "林采购", "PURCHASER", 1L,
                processed ? WarehouseAcceptanceViews.PROCESSING_TYPE_REFUND_NO_REPLACEMENT : null,
                storedRefund == null ? null : new BigDecimal(storedRefund),
                processed ? T0 : null,
                processed ? "op-purchaser" : null,
                processed ? "林采购" : null,
                processed ? "PURCHASER" : null,
                processed ? 2L : null);
    }

    private RefundArrivalRow arrival(String amount, int quantity) {
        return new RefundArrivalRow(
                1L, "REFARR-0001", "PO-0001", "SUP-0001", new BigDecimal(amount), quantity, "CNY",
                "ARRIVED", true, "FINANCE_REFUND_ACTION", T0, "op-finance", "周财务", "FINANCE", 3L);
    }

    private PlatformOrderRow platformOrder(String status, int totalQuantity) {
        boolean paid = "PAID".equals(status);
        return new PlatformOrderRow(
                1L, "PLAT-0001", "PLAT-NO-0001", "PO-0001", status, "CNY", totalQuantity,
                new BigDecimal("1000.00"), true, "INTERNAL_SIMULATION", T0,
                "op-purchaser", "林采购", "PURCHASER",
                paid ? T0 : null, paid ? "op-purchaser" : null, paid ? "林采购" : null,
                paid ? "PURCHASER" : null, paid ? 2L : null);
    }

    private FulfillmentFactSnapshot snapshot(List<LineRow> lines,
                                             List<ShipmentBatchRow> batches,
                                             List<ReceiptQuantityRow> receipts,
                                             List<AcceptanceQuantityRow> acceptances,
                                             List<DiscrepancyRow> discrepancies,
                                             List<ListingQuantityRow> listings,
                                             List<RefundArrivalRow> arrivals) {
        return new FulfillmentFactSnapshot(
                lines, List.of(), null, null, batches, receipts, acceptances, List.of(), discrepancies,
                listings, List.of(), arrivals);
    }

    private CloseConditionView condition(CloseReadinessView readiness, String code) {
        return readiness.conditions().stream()
                .filter(item -> code.equals(item.code()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少关闭条件：" + code));
    }

    @Test
    void facts_derives_received_not_accepted_and_pending_listing_with_defensive_max_zero() {
        OrderRow order = order(20, null);
        FulfillmentFactSnapshot snapshot = new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 10), line(2L, 2, 10)),
                List.of(), null, null, List.of(),
                List.of(receipt(1L, "SHIP-1", 7), receipt(2L, "SHIP-2", 3)),
                List.of(acceptance(1L, "SHIP-1", 8, 1), acceptance(2L, "SHIP-2", 4, 0)),
                List.of(), List.of(),
                List.of(listing(1L, "SHIP-1", 5), listing(2L, "SHIP-2", 4)),
                List.of(), List.of());

        FulfillmentFacts facts = fulfillment(snapshot).facts(order);

        // 实收 10 - 合格 12 - 残次 1 = -3 → max(0) = 0。
        assertThat(facts.receivedQuantity()).isEqualTo(10);
        assertThat(facts.acceptedQualifiedQuantity()).isEqualTo(12);
        assertThat(facts.defectiveQuantity()).isEqualTo(1);
        assertThat(facts.receivedNotAcceptedQuantity()).isZero();
        // 待上架 = max(0, 合格 12 - 已上架 9) = 3。
        assertThat(facts.listedSellableQuantity()).isEqualTo(9);
        assertThat(facts.pendingListingQuantity()).isEqualTo(3);

        FulfillmentFactSnapshot overListed = new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 10), line(2L, 2, 10)),
                List.of(), null, null, List.of(),
                List.of(receipt(1L, "SHIP-1", 7), receipt(2L, "SHIP-2", 3)),
                List.of(acceptance(1L, "SHIP-1", 8, 1), acceptance(2L, "SHIP-2", 4, 0)),
                List.of(), List.of(),
                List.of(listing(1L, "SHIP-1", 8), listing(2L, "SHIP-2", 8)),
                List.of(), List.of());

        FulfillmentFacts overListedFacts = fulfillment(overListed).facts(order);

        // 已上架 16 超过合格 12 时待上架取 max(0) = 0。
        assertThat(overListedFacts.listedSellableQuantity()).isEqualTo(16);
        assertThat(overListedFacts.pendingListingQuantity()).isZero();
    }

    @Test
    void facts_derives_order_level_quantity_chain_from_base_facts() {
        OrderRow order = order(100, null);
        PurchaseOrderFulfillment module = fulfillment(new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 60), line(2L, 2, 40)),
                List.of(), platformOrder("PAID", 100), null,
                List.of(batch(1L, "SHIP-1", "WH-SZ", 50), batch(2L, "SHIP-2", "WH-YW", 30)),
                List.of(receipt(1L, "SHIP-1", 45), receipt(2L, "SHIP-2", 25)),
                List.of(acceptance(1L, "SHIP-1", 40, 3), acceptance(2L, "SHIP-2", 20, 1)),
                List.of(),
                List.of(discrepancy(1L, 1L, "SHIP-1", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                        WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 5, "10.00", null)),
                List.of(listing(1L, "SHIP-1", 35), listing(2L, "SHIP-2", 15)),
                List.of(),
                List.of(arrival("50.00", 5))));

        FulfillmentFacts facts = module.facts(order);
        FulfillmentFacts.OrderQuantityChain chain = facts.quantityChain();

        assertThat(chain.orderedQuantity()).isEqualTo(100);
        assertThat(chain.platformPaidQuantity()).isEqualTo(100);
        assertThat(chain.declaredShippedQuantity()).isEqualTo(80);
        // 在途 = max(0, 已声明发货 80 - 仓库实收 70) = 10。
        assertThat(chain.inTransitQuantity()).isEqualTo(10);
        // 未发余量 = max(0, 下单量 100 - 已声明发货 80 - 已取消未发 5) = 15。
        assertThat(chain.unshippedQuantity()).isEqualTo(15);
        assertThat(chain.receivedQuantity()).isEqualTo(70);
        // 未验收 = max(0, 实收 70 - 验收合格 60 - 残次 4) = 6。
        assertThat(chain.receivedNotAcceptedQuantity()).isEqualTo(6);
        assertThat(chain.acceptedQualifiedQuantity()).isEqualTo(60);
        // 待上架 = max(0, 验收合格 60 - 上架可卖 50) = 10。
        assertThat(chain.pendingListingQuantity()).isEqualTo(10);
        assertThat(chain.listedSellableQuantity()).isEqualTo(50);
        assertThat(chain.defectiveQuantity()).isEqualTo(4);
        assertThat(chain.cancelledUnshippedQuantity()).isEqualTo(5);
        // 已结算量 = 已确认退款到账的差异数量。
        assertThat(chain.settledQuantity()).isEqualTo(5);
        assertThat(facts.platformPaidQuantity()).isEqualTo(100);
    }

    @Test
    void facts_order_quantity_chain_uses_order_level_unshipped_and_defensive_max_zero() {
        OrderRow order = order(20, null);
        PurchaseOrderFulfillment module = fulfillment(new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 10), line(2L, 2, 10)),
                List.of(), null, null,
                List.of(batch(1L, "SHIP-1", "WH-SZ", 12)),
                List.of(receipt(1L, "SHIP-1", 14)),
                List.of(),
                List.of(), List.of(),
                List.of(listing(1L, "SHIP-1", 7)),
                List.of(), List.of()));

        FulfillmentFacts facts = module.facts(order);
        FulfillmentFacts.OrderQuantityChain chain = facts.quantityChain();

        // 订单级数量链保留既有口径：未发余量 = max(0, 采购单下单量 20 - 已声明发货 12 - 已取消未发 0) = 8；
        // 关闭评估使用的未发余量合计则是逐行 max(0) 后相加：max(0, 10 - 12) + max(0, 10 - 0) = 10。
        assertThat(chain.unshippedQuantity()).isEqualTo(8);
        assertThat(facts.unshippedRemainingQuantity()).isEqualTo(10);
        // 在途 = max(0, 已声明发货 12 - 仓库实收 14) = 0。
        assertThat(chain.inTransitQuantity()).isZero();
        assertThat(chain.receivedQuantity()).isEqualTo(14);
        assertThat(chain.receivedNotAcceptedQuantity()).isEqualTo(14);
        assertThat(chain.acceptedQualifiedQuantity()).isZero();
        // 待上架 = max(0, 验收合格 0 - 上架可卖 7) = 0。
        assertThat(chain.pendingListingQuantity()).isZero();
        assertThat(chain.listedSellableQuantity()).isEqualTo(7);
        // 尚未模拟下单，平台已付量为 0；没有退款到账记录，已结算量为 0。
        assertThat(chain.platformPaidQuantity()).isZero();
        assertThat(chain.settledQuantity()).isZero();
    }

    @Test
    void facts_exposes_processed_refund_lines_with_stored_or_computed_amount_basis() {
        OrderRow order = order(10, null);
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 10)),
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        discrepancy(1L, 1L, "SHIP-1", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING, 2, "10.00", null),
                        // 已保存 refund_amount 优先：2 × 10.00 本应 20.00，保存值 19.99 生效。
                        discrepancy(1L, 2L, "SHIP-1", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 2, "10.00", "19.99"),
                        // 缺失保存值时按数量 × 冻结单价：3 × 10.00 = 30.00。
                        discrepancy(1L, 3L, "SHIP-1", WarehouseAcceptanceViews.DISCREPANCY_TYPE_DAMAGED,
                                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 3, "10.00", null),
                        // 缺失保存值时按数量 × 冻结单价并两位 HALF_UP：1 × 0.005 = 0.01。
                        discrepancy(1L, 4L, "SHIP-1", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 1, "0.005", null)),
                List.of(),
                List.of()));

        FulfillmentFacts facts = module.facts(order);

        assertThat(facts.refundLines()).hasSize(3);
        FulfillmentFacts.RefundLine stored = facts.refundLines().get(0);
        assertThat(stored.discrepancy().discrepancyId()).isEqualTo("DIFF-0002");
        assertThat(stored.refundAmount()).isEqualByComparingTo("19.99");
        FulfillmentFacts.RefundLine computedDamaged = facts.refundLines().get(1);
        assertThat(computedDamaged.discrepancy().discrepancyId()).isEqualTo("DIFF-0003");
        assertThat(computedDamaged.refundAmount()).isEqualByComparingTo("30.00");
        FulfillmentFacts.RefundLine computedShort = facts.refundLines().get(2);
        assertThat(computedShort.discrepancy().discrepancyId()).isEqualTo("DIFF-0004");
        assertThat(computedShort.refundAmount()).isEqualByComparingTo("0.01");
        // 待处理差异不形成待退明细。
        assertThat(facts.refundLines()).noneMatch(line -> line.discrepancy().discrepancyId().equals("DIFF-0001"));
        assertThat(facts.supplierPendingRefundAmount()).isEqualByComparingTo("50.00");
        assertThat(facts.supplierPendingRefundQuantity()).isEqualTo(6);
        // 已处理差异的待退数量按类型拆分：未发 2 + 1 = 3，破损 3。
        assertThat(facts.processedShortQuantity()).isEqualTo(3);
        assertThat(facts.processedDamagedQuantity()).isEqualTo(3);
    }

    @Test
    void facts_derives_stage_code_by_priority_and_platform_paid_quantity() {
        OrderRow order = order(10, null);

        // 尚未模拟下单。
        FulfillmentFacts noPlatform = fulfillment(snapshot(
                List.of(line(1L, 1, 10)), List.of(), List.of(), List.of(), List.of(), List.of(), List.of())
        ).facts(order);
        assertThat(noPlatform.stageCode()).isEqualTo("PENDING_SIMULATED_ORDER");
        assertThat(noPlatform.platformPaidQuantity()).isZero();

        // 平台订单待拉取（未视为已支付）。
        FulfillmentFacts pendingPull = fulfillment(new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 10)), List.of(), platformOrder("PENDING_PULL", 7), null,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of())
        ).facts(order);
        assertThat(pendingPull.stageCode()).isEqualTo("PENDING_ORDER_PULL");
        assertThat(pendingPull.platformPaidQuantity()).isZero();

        // 已支付但尚未声明发货：待发货；平台已付数量取采购单整单数量。
        FulfillmentFacts pendingShipment = fulfillment(new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 10)), List.of(), platformOrder("PAID", 7), null,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of())
        ).facts(order);
        assertThat(pendingShipment.stageCode()).isEqualTo("PENDING_SHIPMENT");
        assertThat(pendingShipment.platformPaidQuantity()).isEqualTo(10);

        // 已支付且已声明发货：履约中。
        FulfillmentFacts performance = fulfillment(new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 10)), List.of(), platformOrder("PAID", 10), null,
                List.of(batch(1L, "SHIP-1", "WH-SZ", 4)), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of())
        ).facts(order);
        assertThat(performance.stageCode()).isEqualTo("PERFORMANCE_IN_PROGRESS");

        // 待处理差异优先于履约中。
        FulfillmentFacts pendingDiscrepancy = fulfillment(new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 10)), List.of(), platformOrder("PAID", 10), null,
                List.of(batch(1L, "SHIP-1", "WH-SZ", 8)),
                List.of(receipt(1L, "SHIP-1", 8)), List.of(), List.of(),
                List.of(discrepancy(1L, 1L, "SHIP-1", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                        WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING, 2, "10.00", null)),
                List.of(), List.of(), List.of())
        ).facts(order);
        assertThat(pendingDiscrepancy.stageCode()).isEqualTo("PENDING_DISCREPANCY");

        // 已处理差异尚有未到账余额优先于履约中。
        FulfillmentFacts pendingRefund = fulfillment(new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 10)), List.of(), platformOrder("PAID", 10), null,
                List.of(batch(1L, "SHIP-1", "WH-SZ", 8)),
                List.of(receipt(1L, "SHIP-1", 8)), List.of(), List.of(),
                List.of(discrepancy(1L, 1L, "SHIP-1", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                        WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 2, "10.00", null)),
                List.of(), List.of(), List.of())
        ).facts(order);
        assertThat(pendingRefund.stageCode()).isEqualTo("PENDING_REFUND_ARRIVAL");

        // 已关闭优先于其他所有阶段。
        OrderRow closedOrder = order(10, T0.plusHours(2));
        FulfillmentFacts closed = fulfillment(new FulfillmentFactSnapshot(
                List.of(line(1L, 1, 10)), List.of(), platformOrder("PAID", 10), null,
                List.of(), List.of(), List.of(), List.of(),
                List.of(discrepancy(1L, 1L, "SHIP-1", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                        WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING, 2, "10.00", null)),
                List.of(), List.of(), List.of())
        ).facts(closedOrder);
        assertThat(closed.stageCode()).isEqualTo("CLOSED");
    }

    @Test
    void facts_derives_accepted_cost_per_line_from_qualified_quantity_and_frozen_unit_price() {
        OrderRow order = order(5, null);
        PurchaseOrderFulfillment module = fulfillment(new FulfillmentFactSnapshot(
                List.of(
                        line(1L, 1, 5, "0.005"),
                        line(2L, 2, 5, "0.005"),
                        line(3L, 3, 5, "10.005")),
                List.of(), null, null, List.of(),
                List.of(receipt(1L, "SHIP-1", 3), receipt(2L, "SHIP-2", 1), receipt(3L, "SHIP-3", 1)),
                List.of(acceptance(1L, "SHIP-1", 1, 1), acceptance(2L, "SHIP-2", 1, 0),
                        acceptance(3L, "SHIP-3", 1, 0)),
                List.of(), List.of(), List.of(), List.of(), List.of()));

        FulfillmentFacts facts = module.facts(order);

        assertThat(facts.acceptedCostLines()).hasSize(3);
        FulfillmentFacts.AcceptedCostLine first = facts.acceptedCostLines().get(0);
        assertThat(first.lineId()).isEqualTo(1L);
        assertThat(first.lineNo()).isEqualTo(1);
        assertThat(first.skuCode()).isEqualTo("SKU-0001");
        assertThat(first.skuName()).isEqualTo("主杯");
        assertThat(first.unitPrice()).isEqualByComparingTo("0.005");
        assertThat(first.acceptedQualifiedQuantity()).isEqualTo(1);
        // 0.005 × 1 = 0.005，两位小数 HALF_UP → 0.01；残次 1 个不计入成本。
        assertThat(first.acceptedCostAmount()).isEqualByComparingTo("0.01");
        assertThat(facts.acceptedCostLines().get(1).acceptedCostAmount()).isEqualByComparingTo("0.01");
        // 10.005 × 1 = 10.005，两位小数 HALF_UP → 10.01。
        assertThat(facts.acceptedCostLines().get(2).acceptedCostAmount()).isEqualByComparingTo("10.01");
        assertThat(facts.acceptedCostLines().get(2).acceptedQualifiedQuantity()).isEqualTo(1);
        // 行金额先分别两位 HALF_UP 再求和：0.01 + 0.01 + 10.01 = 10.03（不是 10.015 → 10.02）。
        assertThat(facts.acceptedCostAmount()).isEqualByComparingTo("10.03");
    }

    @Test
    void facts_derives_close_ready_quantities_and_refund_summary_from_base_facts() {
        OrderRow order = order(100, null);
        InMemoryFactSource source = new InMemoryFactSource(snapshot(
                List.of(line(1L, 1, 100)),
                List.of(batch(1L, "SHIP-0001", "WH-SZ", 95)),
                List.of(receipt(1L, "SHIP-0001", 95)),
                List.of(acceptance(1L, "SHIP-0001", 93, 2)),
                List.of(discrepancy(1L, 1L, "SHIP-0001", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                        WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 5, "19.32", null)),
                List.of(listing(1L, "SHIP-0001", 93)),
                List.of(arrival("96.60", 5))));
        PurchaseOrderFulfillment module = new PurchaseOrderFulfillment(source);

        FulfillmentFacts facts = module.facts(order);

        // 拥有者基于调用方持有的同一 OrderRow 读取事实，不自行重载采购单头。
        assertThat(source.loadedOrder).isSameAs(order);
        assertThat(facts.order()).isSameAs(order);
        // 采购行可收余量 = 100 - 95 - 5 = 0；未发余量 = 100 - 95 - 5 = 0。
        assertThat(facts.receivableRemainingQuantity()).isZero();
        assertThat(facts.unshippedRemainingQuantity()).isZero();
        assertThat(facts.cancelledUnshippedQuantity()).isEqualTo(5);
        assertThat(facts.declaredShippedQuantity()).isEqualTo(95);
        assertThat(facts.receivedQuantity()).isEqualTo(95);
        assertThat(facts.acceptedQualifiedQuantity()).isEqualTo(93);
        assertThat(facts.defectiveQuantity()).isEqualTo(2);
        assertThat(facts.listedSellableQuantity()).isEqualTo(93);
        assertThat(facts.pendingDiscrepancyCount()).isZero();
        assertThat(facts.processedDiscrepancyCount()).isEqualTo(1);
        // 供应商待退 5 × 19.32 = 96.60，全部到账后余额为 0。
        assertThat(facts.supplierPendingRefundAmount()).isEqualByComparingTo("96.60");
        assertThat(facts.supplierPendingRefundQuantity()).isEqualTo(5);
        assertThat(facts.refundArrivedAmount()).isEqualByComparingTo("96.60");
        assertThat(facts.refundArrivedQuantity()).isEqualTo(5);
        assertThat(facts.refundOutstandingAmount()).isEqualByComparingTo("0.00");
        assertThat(facts.refundOutstandingQuantity()).isZero();
        assertThat(facts.refundStatus()).isEqualTo("ARRIVED");
        assertThat(facts.closed()).isFalse();

        assertThat(facts.lines()).hasSize(1);
        FulfillmentFacts.LineFulfillment line = facts.lines().get(0);
        assertThat(line.lineId()).isEqualTo(1L);
        assertThat(line.orderedQuantity()).isEqualTo(100);
        assertThat(line.declaredShippedQuantity()).isEqualTo(95);
        assertThat(line.receivedQuantity()).isEqualTo(95);
        assertThat(line.cancelledUnshippedQuantity()).isEqualTo(5);
        assertThat(line.receivableRemainingQuantity()).isZero();
        assertThat(line.unshippedRemainingQuantity()).isZero();

        CloseReadinessView readiness = facts.closeReadiness();
        assertThat(readiness.closed()).isFalse();
        assertThat(readiness.allSatisfied()).isTrue();
        assertThat(readiness.blockingReasons()).isEmpty();
        assertThat(readiness.conditions()).extracting(CloseConditionView::code).containsExactly(
                "RECEIVABLE_REMAINING_ZERO", "UNSHIPPED_ALL_CANCELLED", "RECEIVED_ALL_ACCEPTED",
                "QUALIFIED_ALL_LISTED", "PENDING_DISCREPANCIES_NONE", "SUPPLIER_REFUND_ALL_ARRIVED");
        assertThat(readiness.conditions()).allMatch(CloseConditionView::satisfied);
    }

    @Test
    void facts_applies_defensive_max_zero_per_line_and_sums_line_maxima() {
        OrderRow order = order(20, null);
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 10), line(2L, 2, 10)),
                List.of(batch(1L, "SHIP-1", "WH-SZ", 12), batch(2L, "SHIP-2", "WH-SZ", 8)),
                List.of(receipt(1L, "SHIP-1", 12), receipt(2L, "SHIP-2", 5)),
                List.of(),
                List.of(discrepancy(2L, 1L, "SHIP-2", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                        WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 3, "10.00", null)),
                List.of(),
                List.of()));

        FulfillmentFacts facts = module.facts(order);

        // 第 1 行：采购行可收余量 = max(0, 10 - 12 - 0) = 0，未发余量 = max(0, 10 - 12 - 0) = 0。
        // 第 2 行：采购行可收余量 = max(0, 10 - 5 - 3) = 2，未发余量 = max(0, 10 - 8 - 3) = 0。
        FulfillmentFacts.LineFulfillment first = facts.lines().get(0);
        FulfillmentFacts.LineFulfillment second = facts.lines().get(1);
        assertThat(first.receivableRemainingQuantity()).isZero();
        assertThat(first.unshippedRemainingQuantity()).isZero();
        assertThat(second.receivableRemainingQuantity()).isEqualTo(2);
        assertThat(second.unshippedRemainingQuantity()).isZero();
        // 合计按逐行 max(0) 后相加：可收余量 0 + 2 = 2（不是 max(0, 20 - 17 - 3) = 0）。
        assertThat(facts.receivableRemainingQuantity()).isEqualTo(2);
        assertThat(facts.unshippedRemainingQuantity()).isZero();
        assertThat(facts.declaredShippedQuantity()).isEqualTo(20);
        assertThat(facts.receivedQuantity()).isEqualTo(17);
        assertThat(facts.cancelledUnshippedQuantity()).isEqualTo(3);
    }

    @Test
    void facts_keeps_pending_short_out_of_cancelled_unshipped_and_blocks_close() {
        OrderRow order = order(10, null);
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 10)),
                List.of(batch(1L, "SHIP-0001", "WH-SZ", 8)),
                List.of(receipt(1L, "SHIP-0001", 8)),
                List.of(),
                List.of(discrepancy(1L, 1L, "SHIP-0001", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                        WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING, 2, "10.00", null)),
                List.of(),
                List.of()));

        FulfillmentFacts facts = module.facts(order);

        // 待处理 SHORT 尚未取消：不计入已取消未发，仍留在未发余量中。
        assertThat(facts.cancelledUnshippedQuantity()).isZero();
        assertThat(facts.unshippedRemainingQuantity()).isEqualTo(2);
        assertThat(facts.receivableRemainingQuantity()).isEqualTo(2);
        assertThat(facts.lines().get(0).cancelledUnshippedQuantity()).isZero();
        assertThat(facts.lines().get(0).pendingShortQuantity()).isEqualTo(2);
        assertThat(facts.pendingDiscrepancyCount()).isEqualTo(1);
        assertThat(facts.processedDiscrepancyCount()).isZero();
        // 无已处理差异 = 无供应商待退；到账条件视为满足。
        assertThat(facts.supplierPendingRefundAmount()).isEqualByComparingTo("0.00");
        assertThat(facts.supplierPendingRefundQuantity()).isZero();
        assertThat(facts.refundStatus()).isEqualTo("NONE");
        assertThat(facts.closed()).isFalse();

        CloseReadinessView readiness = facts.closeReadiness();
        assertThat(readiness.allSatisfied()).isFalse();
        assertThat(condition(readiness, "PENDING_DISCREPANCIES_NONE").satisfied()).isFalse();
        assertThat(condition(readiness, "PENDING_DISCREPANCIES_NONE").label()).isEqualTo("没有待处理差异");
        assertThat(condition(readiness, "PENDING_DISCREPANCIES_NONE").detail())
                .isEqualTo("待处理（PENDING）差异 1 条；要求全部由采购处理为退款、不补发。");
        assertThat(condition(readiness, "RECEIVABLE_REMAINING_ZERO").satisfied()).isFalse();
        assertThat(condition(readiness, "RECEIVABLE_REMAINING_ZERO").detail())
                .isEqualTo("采购行可收余量合计 = Σ max(0, 下单数量 − 累计实收 − 已取消未发) = 2 个"
                        + "（下单 10、实收 8、已取消未发 0）；要求所有采购行为 0。");
        assertThat(condition(readiness, "UNSHIPPED_ALL_CANCELLED").satisfied()).isFalse();
        assertThat(condition(readiness, "RECEIVED_ALL_ACCEPTED").satisfied()).isFalse();
        assertThat(condition(readiness, "QUALIFIED_ALL_LISTED").satisfied()).isTrue();
        assertThat(condition(readiness, "SUPPLIER_REFUND_ALL_ARRIVED").satisfied()).isTrue();
        assertThat(condition(readiness, "SUPPLIER_REFUND_ALL_ARRIVED").detail())
                .contains("供应商待退 ¥0.00（0 个），已退款到账 ¥0.00（0 个），待退余额 ¥0.00（0 个）")
                .contains("（本单无待退，视为满足）");
        assertThat(readiness.blockingReasons()).containsExactly(
                "所有采购行可收余量为 0（未满足）：" + condition(readiness, "RECEIVABLE_REMAINING_ZERO").detail(),
                "未发余量全部取消（未满足）：" + condition(readiness, "UNSHIPPED_ALL_CANCELLED").detail(),
                "全部仓库实收量完成验收（未满足）：" + condition(readiness, "RECEIVED_ALL_ACCEPTED").detail(),
                "没有待处理差异（未满足）：" + condition(readiness, "PENDING_DISCREPANCIES_NONE").detail());
    }

    @Test
    void facts_only_counts_processed_short_as_cancelled_while_processed_damaged_still_forms_refund() {
        OrderRow order = order(10, null);
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 10)),
                List.of(batch(1L, "SHIP-0001", "WH-SZ", 8)),
                List.of(receipt(1L, "SHIP-0001", 8)),
                List.of(acceptance(1L, "SHIP-0001", 6, 2)),
                List.of(
                        discrepancy(1L, 1L, "SHIP-0001", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 2, "10.00", "20.00"),
                        discrepancy(1L, 2L, "SHIP-0001", WarehouseAcceptanceViews.DISCREPANCY_TYPE_DAMAGED,
                                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 2, "10.00", "20.00")),
                List.of(listing(1L, "SHIP-0001", 6)),
                List.of(arrival("40.00", 4))));

        FulfillmentFacts facts = module.facts(order);

        // 已取消未发只来自已处理的 SHORT（2 个）；已处理的 DAMAGED（2 个）不减少可收/未发余量。
        assertThat(facts.cancelledUnshippedQuantity()).isEqualTo(2);
        assertThat(facts.lines().get(0).cancelledUnshippedQuantity()).isEqualTo(2);
        assertThat(facts.receivableRemainingQuantity()).isZero();
        assertThat(facts.unshippedRemainingQuantity()).isZero();
        // 待处理计数 0、已处理 2；待退数量 4（SHORT 2 + DAMAGED 2），金额 40.00。
        assertThat(facts.pendingDiscrepancyCount()).isZero();
        assertThat(facts.processedDiscrepancyCount()).isEqualTo(2);
        assertThat(facts.supplierPendingRefundQuantity()).isEqualTo(4);
        assertThat(facts.supplierPendingRefundAmount()).isEqualByComparingTo("40.00");
        assertThat(facts.refundArrivedQuantity()).isEqualTo(4);
        assertThat(facts.refundArrivedAmount()).isEqualByComparingTo("40.00");
        assertThat(facts.refundStatus()).isEqualTo("ARRIVED");
        assertThat(facts.closeReadiness().allSatisfied()).isTrue();
    }

    @Test
    void facts_composes_refund_ledger_for_partial_arrival_and_outstanding_balance() {
        OrderRow order = order(100, null);
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 100)),
                List.of(batch(1L, "SHIP-0001", "WH-SZ", 95)),
                List.of(receipt(1L, "SHIP-0001", 95)),
                List.of(acceptance(1L, "SHIP-0001", 93, 2)),
                List.of(
                        // 已保存 refund_amount 优先：2 × 10.00 本应 20.00，保存值 19.99 生效。
                        discrepancy(1L, 1L, "SHIP-0001", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 2, "10.00", "19.99"),
                        // 缺失保存值时按数量 × 冻结单价：3 × 10.00 = 30.00。
                        discrepancy(1L, 2L, "SHIP-0001", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED, 3, "10.00", null)),
                List.of(listing(1L, "SHIP-0001", 93)),
                List.of(arrival("20.00", 2))));

        FulfillmentFacts facts = module.facts(order);

        assertThat(facts.supplierPendingRefundAmount()).isEqualByComparingTo("49.99");
        assertThat(facts.supplierPendingRefundQuantity()).isEqualTo(5);
        assertThat(facts.refundArrivedAmount()).isEqualByComparingTo("20.00");
        assertThat(facts.refundArrivedQuantity()).isEqualTo(2);
        assertThat(facts.refundOutstandingAmount()).isEqualByComparingTo("29.99");
        assertThat(facts.refundOutstandingQuantity()).isEqualTo(3);
        assertThat(facts.refundStatus()).isEqualTo("PENDING_ARRIVAL");
        assertThat(facts.receivableRemainingQuantity()).isZero();
        assertThat(facts.unshippedRemainingQuantity()).isZero();

        CloseReadinessView readiness = facts.closeReadiness();
        assertThat(readiness.allSatisfied()).isFalse();
        for (String code : List.of("RECEIVABLE_REMAINING_ZERO", "UNSHIPPED_ALL_CANCELLED",
                "RECEIVED_ALL_ACCEPTED", "QUALIFIED_ALL_LISTED", "PENDING_DISCREPANCIES_NONE")) {
            assertThat(condition(readiness, code).satisfied()).as("关闭条件 %s 应已满足", code).isTrue();
        }
        CloseConditionView refundCondition = condition(readiness, "SUPPLIER_REFUND_ALL_ARRIVED");
        assertThat(refundCondition.satisfied()).isFalse();
        assertThat(refundCondition.label()).isEqualTo("供应商待退全部退款到账");
        assertThat(refundCondition.detail())
                .contains("供应商待退 ¥49.99（5 个）")
                .contains("已退款到账 ¥20.00（2 个）")
                .contains("待退余额 ¥29.99（3 个）");
        assertThat(readiness.blockingReasons())
                .containsExactly("供应商待退全部退款到账（未满足）：" + refundCondition.detail());
    }

    @Test
    void facts_without_refund_reports_none_status_and_satisfied_refund_condition() {
        OrderRow order = order(10, null);
        FulfillmentFactSnapshot snapshot = snapshot(
                List.of(line(1L, 1, 10)),
                List.of(batch(1L, "SHIP-0001", "WH-SZ", 10)),
                List.of(receipt(1L, "SHIP-0001", 10)),
                List.of(acceptance(1L, "SHIP-0001", 10, 0)),
                List.of(),
                List.of(listing(1L, "SHIP-0001", 10)),
                List.of());
        PurchaseOrderFulfillment module = fulfillment(snapshot);

        FulfillmentFacts facts = module.facts(order);

        assertThat(facts.baseFacts()).isEqualTo(snapshot);
        assertThat(facts.pendingDiscrepancyCount()).isZero();
        assertThat(facts.processedDiscrepancyCount()).isZero();
        assertThat(facts.supplierPendingRefundAmount()).isEqualByComparingTo("0.00");
        assertThat(facts.supplierPendingRefundQuantity()).isZero();
        assertThat(facts.refundArrivedAmount()).isEqualByComparingTo("0.00");
        assertThat(facts.refundArrivedQuantity()).isZero();
        assertThat(facts.refundOutstandingAmount()).isEqualByComparingTo("0.00");
        assertThat(facts.refundOutstandingQuantity()).isZero();
        assertThat(facts.refundStatus()).isEqualTo("NONE");
        assertThat(facts.closed()).isFalse();
        assertThat(facts.closeReadiness().allSatisfied()).isTrue();
        assertThat(facts.closeReadiness().blockingReasons()).isEmpty();
        assertThat(condition(facts.closeReadiness(), "SUPPLIER_REFUND_ALL_ARRIVED").satisfied()).isTrue();
        assertThat(condition(facts.closeReadiness(), "SUPPLIER_REFUND_ALL_ARRIVED").detail())
                .contains("（本单无待退，视为满足）");
    }

    @Test
    void facts_reports_closed_flag_from_order_header_independently_of_condition_results() {
        OrderRow order = order(10, T0.plusHours(2));
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 10)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of()));

        FulfillmentFacts facts = module.facts(order);

        assertThat(facts.closed()).isTrue();
        assertThat(facts.order().closedAt()).isEqualTo(T0.plusHours(2));
        CloseReadinessView readiness = facts.closeReadiness();
        assertThat(readiness.closed()).isTrue();
        assertThat(readiness.allSatisfied()).isFalse();
        assertThat(condition(readiness, "RECEIVABLE_REMAINING_ZERO").satisfied()).isFalse();
        assertThat(condition(readiness, "SUPPLIER_REFUND_ALL_ARRIVED").satisfied()).isTrue();
        assertThat(readiness.blockingReasons()).isNotEmpty();
    }

    @Test
    void facts_blocks_close_when_receivable_remaining_is_not_zero_alone() {
        OrderRow order = order(10, null);
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 10)),
                List.of(batch(1L, "SHIP-0001", "WH-SZ", 10)),
                List.of(receipt(1L, "SHIP-0001", 8)),
                List.of(acceptance(1L, "SHIP-0001", 8, 0)),
                List.of(),
                List.of(listing(1L, "SHIP-0001", 8)),
                List.of()));

        CloseReadinessView readiness = module.facts(order).closeReadiness();

        assertThat(readiness.allSatisfied()).isFalse();
        for (String code : List.of("UNSHIPPED_ALL_CANCELLED", "RECEIVED_ALL_ACCEPTED",
                "QUALIFIED_ALL_LISTED", "PENDING_DISCREPANCIES_NONE", "SUPPLIER_REFUND_ALL_ARRIVED")) {
            assertThat(condition(readiness, code).satisfied()).as("关闭条件 %s 应已满足", code).isTrue();
        }
        CloseConditionView receivable = condition(readiness, "RECEIVABLE_REMAINING_ZERO");
        assertThat(receivable.satisfied()).isFalse();
        assertThat(receivable.label()).isEqualTo("所有采购行可收余量为 0");
        assertThat(receivable.detail())
                .isEqualTo("采购行可收余量合计 = Σ max(0, 下单数量 − 累计实收 − 已取消未发) = 2 个"
                        + "（下单 10、实收 8、已取消未发 0）；要求所有采购行为 0。");
        assertThat(readiness.blockingReasons())
                .containsExactly("所有采购行可收余量为 0（未满足）：" + receivable.detail());
    }

    @Test
    void facts_blocks_close_when_received_quantity_is_not_fully_accepted_alone() {
        OrderRow order = order(10, null);
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 10)),
                List.of(batch(1L, "SHIP-0001", "WH-SZ", 10)),
                List.of(receipt(1L, "SHIP-0001", 10)),
                List.of(acceptance(1L, "SHIP-0001", 8, 0)),
                List.of(),
                List.of(listing(1L, "SHIP-0001", 8)),
                List.of()));

        CloseReadinessView readiness = module.facts(order).closeReadiness();

        assertThat(readiness.allSatisfied()).isFalse();
        for (String code : List.of("RECEIVABLE_REMAINING_ZERO", "UNSHIPPED_ALL_CANCELLED",
                "QUALIFIED_ALL_LISTED", "PENDING_DISCREPANCIES_NONE", "SUPPLIER_REFUND_ALL_ARRIVED")) {
            assertThat(condition(readiness, code).satisfied()).as("关闭条件 %s 应已满足", code).isTrue();
        }
        CloseConditionView receivedAccepted = condition(readiness, "RECEIVED_ALL_ACCEPTED");
        assertThat(receivedAccepted.satisfied()).isFalse();
        assertThat(receivedAccepted.label()).isEqualTo("全部仓库实收量完成验收");
        assertThat(receivedAccepted.detail())
                .isEqualTo("仓库实收 10 个，已验收 8 个（验收合格 8 + 残次 0），待验收 2 个；要求两者相等。");
        assertThat(readiness.blockingReasons())
                .containsExactly("全部仓库实收量完成验收（未满足）：" + receivedAccepted.detail());
    }

    @Test
    void facts_blocks_close_when_qualified_quantity_is_not_fully_listed_alone() {
        OrderRow order = order(10, null);
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 10)),
                List.of(batch(1L, "SHIP-0001", "WH-SZ", 10)),
                List.of(receipt(1L, "SHIP-0001", 10)),
                List.of(acceptance(1L, "SHIP-0001", 10, 0)),
                List.of(),
                List.of(listing(1L, "SHIP-0001", 8)),
                List.of()));

        CloseReadinessView readiness = module.facts(order).closeReadiness();

        assertThat(readiness.allSatisfied()).isFalse();
        for (String code : List.of("RECEIVABLE_REMAINING_ZERO", "UNSHIPPED_ALL_CANCELLED",
                "RECEIVED_ALL_ACCEPTED", "PENDING_DISCREPANCIES_NONE", "SUPPLIER_REFUND_ALL_ARRIVED")) {
            assertThat(condition(readiness, code).satisfied()).as("关闭条件 %s 应已满足", code).isTrue();
        }
        CloseConditionView qualifiedListed = condition(readiness, "QUALIFIED_ALL_LISTED");
        assertThat(qualifiedListed.satisfied()).isFalse();
        assertThat(qualifiedListed.label()).isEqualTo("全部验收合格量完成上架");
        assertThat(qualifiedListed.detail())
                .isEqualTo("验收合格 10 个，已上架可卖 8 个，待上架 2 个；要求两者相等。");
        assertThat(readiness.blockingReasons())
                .containsExactly("全部验收合格量完成上架（未满足）：" + qualifiedListed.detail());
    }

    @Test
    void facts_blocks_close_when_only_a_pending_damaged_discrepancy_remains() {
        OrderRow order = order(10, null);
        PurchaseOrderFulfillment module = fulfillment(snapshot(
                List.of(line(1L, 1, 10)),
                List.of(batch(1L, "SHIP-0001", "WH-SZ", 10)),
                List.of(receipt(1L, "SHIP-0001", 10)),
                List.of(acceptance(1L, "SHIP-0001", 8, 2)),
                List.of(discrepancy(1L, 1L, "SHIP-0001", WarehouseAcceptanceViews.DISCREPANCY_TYPE_DAMAGED,
                        WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING, 2, "10.00", null)),
                List.of(listing(1L, "SHIP-0001", 8)),
                List.of()));

        CloseReadinessView readiness = module.facts(order).closeReadiness();

        assertThat(readiness.allSatisfied()).isFalse();
        for (String code : List.of("RECEIVABLE_REMAINING_ZERO", "UNSHIPPED_ALL_CANCELLED",
                "RECEIVED_ALL_ACCEPTED", "QUALIFIED_ALL_LISTED", "SUPPLIER_REFUND_ALL_ARRIVED")) {
            assertThat(condition(readiness, code).satisfied()).as("关闭条件 %s 应已满足", code).isTrue();
        }
        CloseConditionView pending = condition(readiness, "PENDING_DISCREPANCIES_NONE");
        assertThat(pending.satisfied()).isFalse();
        assertThat(pending.label()).isEqualTo("没有待处理差异");
        assertThat(pending.detail())
                .isEqualTo("待处理（PENDING）差异 1 条；要求全部由采购处理为退款、不补发。");
        assertThat(readiness.blockingReasons())
                .containsExactly("没有待处理差异（未满足）：" + pending.detail());
    }
}
