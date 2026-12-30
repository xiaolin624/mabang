package com.mabang.overview;

import com.mabang.audit.AuditDtos.AuditEventView;
import com.mabang.audit.AuditService;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.DemoClock;
import com.mabang.common.PageResponse;
import com.mabang.common.TimeSupport;
import com.mabang.overview.OverviewDtos.InTransitItemView;
import com.mabang.overview.OverviewDtos.InTransitView;
import com.mabang.overview.OverviewDtos.OrderOverviewItemView;
import com.mabang.overview.OverviewDtos.OverviewView;
import com.mabang.overview.OverviewDtos.PendingDiscrepancyItemView;
import com.mabang.overview.OverviewDtos.PendingDiscrepancyView;
import com.mabang.overview.OverviewDtos.PendingRefundItemView;
import com.mabang.overview.OverviewDtos.PendingRefundView;
import com.mabang.overview.OverviewDtos.PurchaseOrderStageSummaryView;
import com.mabang.overview.OverviewDtos.StageBucketView;
import com.mabang.overview.OverviewDtos.StoreShortageItemView;
import com.mabang.overview.OverviewDtos.StoreStatusView;
import com.mabang.overview.OverviewDtos.TimelineSummaryView;
import com.mabang.purchase.FulfillmentFacts;
import com.mabang.purchase.PurchaseOrderFulfillment;
import com.mabang.purchase.PurchaseOrderRepository;
import com.mabang.purchase.PurchaseOrderRepository.LineRow;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.PurchaseOrderService;
import com.mabang.purchase.SupplierRefundLedger;
import com.mabang.store.StoreDtos.ProductView;
import com.mabang.store.StoreDtos.StoreInventoryView;
import com.mabang.store.StoreDtos.StoreOverviewView;
import com.mabang.store.StoreService;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseAcceptanceViews;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * T13 老板总览：从真实业务事实聚合缺货/店铺状态、在途、待处理差异、供应商待退/待退款、采购单阶段摘要与时间线摘要。
 * 不写入任何业务状态，不修改库存/财务/采购单，也不向客户端暴露可提交的结果字段。
 */
@Service
public class OverviewService {

    private static final List<StageDefinition> STAGES = List.of(
            new StageDefinition(PurchaseOrderService.STAGE_PENDING_SIMULATED_ORDER,
                    PurchaseOrderService.STAGE_PENDING_SIMULATED_ORDER_LABEL),
            new StageDefinition(PurchaseOrderService.STAGE_PENDING_ORDER_PULL,
                    PurchaseOrderService.STAGE_PENDING_ORDER_PULL_LABEL),
            new StageDefinition(PurchaseOrderService.STAGE_PENDING_SHIPMENT,
                    PurchaseOrderService.STAGE_PENDING_SHIPMENT_LABEL),
            new StageDefinition(PurchaseOrderService.STAGE_PERFORMANCE_IN_PROGRESS,
                    PurchaseOrderService.STAGE_PERFORMANCE_IN_PROGRESS_LABEL),
            new StageDefinition(PurchaseOrderService.STAGE_PENDING_DISCREPANCY,
                    PurchaseOrderService.STAGE_PENDING_DISCREPANCY_LABEL),
            new StageDefinition(PurchaseOrderService.STAGE_PENDING_REFUND_ARRIVAL,
                    PurchaseOrderService.STAGE_PENDING_REFUND_ARRIVAL_LABEL),
            new StageDefinition(PurchaseOrderService.STAGE_CLOSED,
                    PurchaseOrderService.STAGE_CLOSED_LABEL));

    private record StageDefinition(String code, String label) {
    }

    private final StoreService storeService;
    private final PurchaseOrderFulfillment fulfillment;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final AuditService auditService;
    private final DemoClock clock;

    public OverviewService(StoreService storeService, PurchaseOrderFulfillment fulfillment,
                           PurchaseOrderRepository purchaseOrderRepository, AuditService auditService,
                           DemoClock clock) {
        this.storeService = storeService;
        this.fulfillment = fulfillment;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    public OverviewView overview() {
        StoreOverviewView storeOverview = storeService.overview();
        StoreStatusView store = storeStatus(storeOverview);

        long totalOrders = purchaseOrderRepository.countOrders();
        List<FulfillmentFacts> orders = new ArrayList<>();
        if (totalOrders > 0) {
            int limit = (int) Math.min(totalOrders, Integer.MAX_VALUE);
            for (OrderRow row : purchaseOrderRepository.findOrderPage(limit, 0)) {
                orders.add(fulfillment.facts(row));
            }
        }

        InTransitView inTransit = inTransit(orders);
        PendingDiscrepancyView pendingDiscrepancies = pendingDiscrepancies(orders);
        PendingRefundView pendingRefunds = pendingRefunds(orders);
        PurchaseOrderStageSummaryView purchaseOrders = purchaseOrders(orders);
        TimelineSummaryView timeline = timeline();

        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("store", "缺货/店铺状态由全仓可卖库存派生（只统计 SELLABLE 库存桶）；在途、实收、验收合格待上架与残次品都不计入可卖库存；"
                + "点击店铺或 SKU 可下钻。");
        notes.put("inTransit", "在途库存 = 供应商已声明发货量 − 仓库实收量，按发货批次汇总；在途不等于仓库实收、验收合格或可卖库存，"
                + "不计入可卖库存。");
        notes.put("pendingDiscrepancies", "待处理差异为仍处于 PENDING 的未发（SHORT）与到货破损（DAMAGED）事项；"
                + "待处理期间尚未取消未发数量、尚未形成供应商待退，差异金额 = 数量 × 采购行冻结单价。");
        notes.put("pendingRefunds", "供应商待退只来自已处理为「退款、不补发」的差异；待退余额 = 已处理差异金额 − 财务确认的模拟退款到账金额；"
                + "退款到账是财务确认的模拟记录，不代表真实银行流水。");
        notes.put("purchaseOrders", "采购单阶段由服务端从真实事实派生（待模拟下单/待拉取订单/待发货/履约中/待处理差异/待退款到账/已关闭）；"
                + "每个阶段可下钻到采购单列表，每张采购单可下钻到详情与时间线。");
        notes.put("timeline", "统一时间线读取同一张审计事件表；采购单详情内与全局时间线使用同一组审计事件，按操作人、角色、时间、对象、"
                + "关键数量、金额依据与来源展示。");
        notes.put("dataSources", "总览数值由服务端从真实业务事实派生；货源、供应商与单价来自真实 1688 快照，补货与店铺销量为内部模拟数据，"
                + "模拟下单/订单拉取/供应商发货为模拟平台动作，以图找货为 AI 建议。");

        return new OverviewView(
                TimeSupport.format(clock.now()),
                StoreService.TIME_ZONE,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                store,
                inTransit,
                pendingDiscrepancies,
                pendingRefunds,
                purchaseOrders,
                timeline,
                DataSourceKinds.legend(),
                notes);
    }

    private StoreStatusView storeStatus(StoreOverviewView storeOverview) {
        StoreInventoryView inventory = storeOverview.inventory();
        ProductView product = storeOverview.product();
        List<StoreShortageItemView> outOfStockItems = new ArrayList<>();
        if (StoreService.STATUS_OUT_OF_STOCK.equals(inventory.status())) {
            outOfStockItems.add(new StoreShortageItemView(
                    product.skuCode(),
                    product.skuName(),
                    inventory.status(),
                    inventory.statusLabel(),
                    inventory.sellableStock(),
                    inventory.outOfStockDays(),
                    product.imagePath(),
                    product.imageCached(),
                    "/store",
                    "/catalog/skus/" + product.skuCode()));
        }
        int onSaleCount = StoreService.STATUS_ON_SALE.equals(inventory.status()) ? 1 : 0;
        return new StoreStatusView(
                inventory.status(),
                inventory.statusLabel(),
                inventory.sellableStock(),
                inventory.outOfStockDays(),
                outOfStockItems.size(),
                onSaleCount,
                outOfStockItems,
                inventory.statusNote(),
                inventory.outOfStockNote(),
                "/store");
    }

    private InTransitView inTransit(List<FulfillmentFacts> orders) {
        int totalQuantity = 0;
        Set<String> orderIds = new LinkedHashSet<>();
        List<InTransitItemView> items = new ArrayList<>();
        for (FulfillmentFacts facts : orders) {
            OrderRow order = facts.order();
            String stageCode = facts.stageCode();
            String stageLabel = stageLabel(stageCode);
            for (FulfillmentFacts.BatchFulfillment batch : facts.batches()) {
                if (batch.remainingReceivableQuantity() <= 0) {
                    continue;
                }
                totalQuantity += batch.remainingReceivableQuantity();
                orderIds.add(order.purchaseOrderId());
                items.add(new InTransitItemView(
                        order.purchaseOrderId(),
                        "/purchase-orders/" + order.purchaseOrderId(),
                        order.supplierName(),
                        stageCode,
                        stageLabel,
                        batch.batch().shipmentBatchId(),
                        batch.batch().shipmentBatchNo(),
                        batch.batch().lineNo(),
                        batch.batch().skuCode(),
                        batch.batch().skuName(),
                        batch.batch().warehouseId(),
                        batch.batch().warehouseName(),
                        batch.batch().supplierDeclaredQuantity(),
                        batch.receivedQuantity(),
                        batch.remainingReceivableQuantity(),
                        "/purchase-orders/" + order.purchaseOrderId() + "#batch-"
                                + batch.batch().shipmentBatchId()));
            }
        }
        String note = "在途库存合计 " + totalQuantity + " 个，来自 " + orderIds.size() + " 张采购单、" + items.size()
                + " 个尚未收完的模拟发货批次；在途 = 供应商声明发货量 − 仓库实收量，不等于仓库实收、验收合格或可卖库存，不计入可卖库存。";
        return new InTransitView(totalQuantity, orderIds.size(), items.size(), items, note);
    }

    private PendingDiscrepancyView pendingDiscrepancies(List<FulfillmentFacts> orders) {
        int count = 0;
        int totalQuantity = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        List<PendingDiscrepancyItemView> items = new ArrayList<>();
        for (FulfillmentFacts facts : orders) {
            OrderRow order = facts.order();
            for (DiscrepancyRow row : facts.baseFacts().discrepancies()) {
                if (!WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(row.status())) {
                    continue;
                }
                count += 1;
                totalQuantity += row.quantity();
                BigDecimal amount = SupplierRefundLedger.computedRefundAmount(row.unitPrice(), row.quantity());
                totalAmount = totalAmount.add(amount);
                String unitPrice = formatMoney(row.unitPrice());
                items.add(new PendingDiscrepancyItemView(
                        row.discrepancyId(),
                        order.purchaseOrderId(),
                        "/purchase-orders/" + order.purchaseOrderId(),
                        order.supplierName(),
                        row.lineNo(),
                        row.skuCode(),
                        row.skuName(),
                        row.discrepancyType(),
                        WarehouseAcceptanceViews.discrepancyTypeLabel(row.discrepancyType()),
                        row.quantity(),
                        unitPrice,
                        formatMoney(amount),
                        row.quantity() + " 个 × ¥" + unitPrice
                                + "（采购行冻结单价，待处理尚未形成供应商待退）",
                        row.status(),
                        WarehouseAcceptanceViews.discrepancyStatusLabel(row.status()),
                        WarehouseAcceptanceViews.formatTime(row.createdAt()),
                        "/purchase-orders/" + order.purchaseOrderId() + "#discrepancy-"
                                + row.discrepancyId()));
            }
        }
        String note = "待处理差异 " + count + " 条、共 " + totalQuantity + " 个，差异金额合计 ¥" + formatMoney(totalAmount)
                + "；待处理期间不形成供应商待退，需由采购处理为「退款、不补发」。";
        return new PendingDiscrepancyView(count, totalQuantity, formatMoney(totalAmount), items, note);
    }

    private PendingRefundView pendingRefunds(List<FulfillmentFacts> orders) {
        int orderCount = 0;
        int outstandingQuantity = 0;
        BigDecimal processedTotal = BigDecimal.ZERO;
        BigDecimal arrivedTotal = BigDecimal.ZERO;
        BigDecimal outstandingTotal = BigDecimal.ZERO;
        List<PendingRefundItemView> items = new ArrayList<>();
        for (FulfillmentFacts facts : orders) {
            OrderRow order = facts.order();
            BigDecimal processed = facts.supplierPendingRefundAmount();
            BigDecimal arrived = facts.refundArrivedAmount();
            BigDecimal outstanding = facts.refundOutstandingAmount();
            processedTotal = processedTotal.add(processed);
            arrivedTotal = arrivedTotal.add(arrived);
            if (outstanding.signum() <= 0) {
                continue;
            }
            int outstandingQty = facts.refundOutstandingQuantity();
            orderCount += 1;
            outstandingQuantity += outstandingQty;
            outstandingTotal = outstandingTotal.add(outstanding);
            String stageCode = facts.stageCode();
            items.add(new PendingRefundItemView(
                    order.purchaseOrderId(),
                    "/purchase-orders/" + order.purchaseOrderId(),
                    order.supplierId(),
                    order.supplierName(),
                    formatMoney(outstanding),
                    outstandingQty,
                    formatMoney(processed),
                    formatMoney(arrived),
                    facts.refundArrivedQuantity(),
                    facts.refundStatus(),
                    PurchaseOrderService.refundStatusLabel(facts.refundStatus()),
                    stageCode,
                    stageLabel(stageCode),
                    "/purchase-orders/" + order.purchaseOrderId() + "#purchase-order-closing",
                    "/finance"));
        }
        String note = "供应商待退（已处理差异形成）合计 ¥" + formatMoney(processedTotal) + "，已确认退款到账 ¥"
                + formatMoney(arrivedTotal) + "，待退款余额 ¥" + formatMoney(outstandingTotal)
                + "（" + outstandingQuantity + " 个，涉及 " + orderCount + " 张采购单）；退款到账由财务确认，为模拟记录。";
        return new PendingRefundView(orderCount, formatMoney(outstandingTotal), outstandingQuantity,
                formatMoney(processedTotal), formatMoney(arrivedTotal), items, note);
    }

    private PurchaseOrderStageSummaryView purchaseOrders(List<FulfillmentFacts> orders) {
        int openOrders = 0;
        int closedOrders = 0;
        int totalQuantity = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        Map<String, List<FulfillmentFacts>> byStage = new LinkedHashMap<>();
        STAGES.forEach(stage -> byStage.put(stage.code(), new ArrayList<>()));
        List<OrderOverviewItemView> orderItems = new ArrayList<>();
        for (FulfillmentFacts facts : orders) {
            OrderRow order = facts.order();
            boolean closed = facts.closed();
            if (closed) {
                closedOrders += 1;
            } else {
                openOrders += 1;
            }
            totalQuantity += order.totalQuantity();
            totalAmount = totalAmount.add(order.totalAmount().setScale(2, RoundingMode.HALF_UP));
            String stageCode = facts.stageCode();
            byStage.computeIfAbsent(stageCode, key -> new ArrayList<>()).add(facts);
            FulfillmentFacts.OrderQuantityChain chain = facts.quantityChain();
            orderItems.add(new OrderOverviewItemView(
                    order.purchaseOrderId(),
                    order.supplierName(),
                    facts.baseFacts().lines().stream().map(LineRow::skuCode).distinct().toList(),
                    stageCode,
                    stageLabel(stageCode),
                    formatMoney(order.totalAmount()),
                    order.totalQuantity(),
                    chain.platformPaidQuantity(),
                    chain.declaredShippedQuantity(),
                    chain.inTransitQuantity(),
                    chain.receivedQuantity(),
                    chain.acceptedQualifiedQuantity(),
                    chain.listedSellableQuantity(),
                    chain.defectiveQuantity(),
                    chain.cancelledUnshippedQuantity(),
                    chain.settledQuantity(),
                    facts.pendingDiscrepancyCount(),
                    formatMoney(facts.acceptedCostAmount()),
                    formatMoney(facts.supplierPendingRefundAmount()),
                    formatMoney(facts.refundArrivedAmount()),
                    formatMoney(facts.refundOutstandingAmount()),
                    closed,
                    WarehouseAcceptanceViews.formatTime(order.createdAt()),
                    "/purchase-orders/" + order.purchaseOrderId()));
        }
        List<StageBucketView> stageBuckets = new ArrayList<>();
        for (StageDefinition stage : STAGES) {
            List<FulfillmentFacts> bucket = byStage.getOrDefault(stage.code(), List.of());
            int quantity = bucket.stream().mapToInt(item -> item.order().totalQuantity()).sum();
            BigDecimal amount = bucket.stream()
                    .map(item -> item.order().totalAmount().setScale(2, RoundingMode.HALF_UP))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            stageBuckets.add(new StageBucketView(
                    stage.code(),
                    stage.label(),
                    bucket.size(),
                    quantity,
                    formatMoney(amount),
                    bucket.stream().map(item -> item.order().purchaseOrderId()).toList(),
                    "/purchase-orders?stage=" + stage.code()));
        }
        String note = "采购单共 " + orders.size() + " 张（未关闭 " + openOrders + "、已关闭 " + closedOrders
                + "），下单合计 " + totalQuantity + " 个，冻结总金额 ¥" + formatMoney(totalAmount)
                + "；阶段是事实派生摘要，不是覆盖数量的唯一状态。";
        return new PurchaseOrderStageSummaryView(orders.size(), openOrders, closedOrders,
                formatMoney(totalAmount), totalQuantity, stageBuckets, orderItems, note);
    }

    private TimelineSummaryView timeline() {
        PageResponse<AuditEventView> latest = auditService.page(1, 1);
        String latestOccurredAt = latest.items().isEmpty() ? null : latest.items().get(0).occurredAt();
        String note = "统一时间线共 " + latest.total() + " 条审计事件，采购单详情内与全局时间线使用同一组审计事件；"
                + "可按角色和对象过滤，默认展示全部核心事实。";
        return new TimelineSummaryView(latest.total(), latestOccurredAt, "/timeline", note);
    }

    private static String stageLabel(String stageCode) {
        return STAGES.stream()
                .filter(stage -> stage.code().equals(stageCode))
                .map(StageDefinition::label)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("未知阶段代码：" + stageCode));
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
