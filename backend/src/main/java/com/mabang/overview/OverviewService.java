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
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderDetailView;
import com.mabang.purchase.PurchaseOrderDtos.ShipmentBatchView;
import com.mabang.purchase.PurchaseOrderRepository;
import com.mabang.purchase.PurchaseOrderService;
import com.mabang.store.StoreDtos.ProductView;
import com.mabang.store.StoreDtos.StoreInventoryView;
import com.mabang.store.StoreDtos.StoreOverviewView;
import com.mabang.store.StoreService;
import com.mabang.warehouse.WarehouseAcceptanceViews;
import com.mabang.warehouse.WarehouseReceiptDtos.DiscrepancyItemView;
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
    private final PurchaseOrderService purchaseOrderService;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final AuditService auditService;
    private final DemoClock clock;

    public OverviewService(StoreService storeService, PurchaseOrderService purchaseOrderService,
                           PurchaseOrderRepository purchaseOrderRepository, AuditService auditService,
                           DemoClock clock) {
        this.storeService = storeService;
        this.purchaseOrderService = purchaseOrderService;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    public OverviewView overview() {
        StoreOverviewView storeOverview = storeService.overview();
        StoreStatusView store = storeStatus(storeOverview);

        long totalOrders = purchaseOrderRepository.countOrders();
        List<PurchaseOrderDetailView> details = new ArrayList<>();
        if (totalOrders > 0) {
            int limit = (int) Math.min(totalOrders, Integer.MAX_VALUE);
            purchaseOrderRepository.findOrderPage(limit, 0).forEach(
                    row -> details.add(purchaseOrderService.detail(row.purchaseOrderId())));
        }

        InTransitView inTransit = inTransit(details);
        PendingDiscrepancyView pendingDiscrepancies = pendingDiscrepancies(details);
        PendingRefundView pendingRefunds = pendingRefunds(details);
        PurchaseOrderStageSummaryView purchaseOrders = purchaseOrders(details);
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

    private InTransitView inTransit(List<PurchaseOrderDetailView> details) {
        int totalQuantity = 0;
        Set<String> orderIds = new LinkedHashSet<>();
        List<InTransitItemView> items = new ArrayList<>();
        for (PurchaseOrderDetailView detail : details) {
            for (ShipmentBatchView batch : detail.shipmentBatches()) {
                if (batch.remainingReceivableQuantity() <= 0) {
                    continue;
                }
                totalQuantity += batch.remainingReceivableQuantity();
                orderIds.add(detail.purchaseOrderId());
                items.add(new InTransitItemView(
                        detail.purchaseOrderId(),
                        "/purchase-orders/" + detail.purchaseOrderId(),
                        detail.supplierName(),
                        detail.stage().code(),
                        detail.stage().label(),
                        batch.shipmentBatchId(),
                        batch.shipmentBatchNo(),
                        batch.lineNo(),
                        batch.skuCode(),
                        batch.skuName(),
                        batch.warehouseId(),
                        batch.warehouseName(),
                        batch.supplierDeclaredQuantity(),
                        batch.warehouseReceivedQuantity(),
                        batch.remainingReceivableQuantity(),
                        "/purchase-orders/" + detail.purchaseOrderId() + "#batch-" + batch.shipmentBatchId()));
            }
        }
        String note = "在途库存合计 " + totalQuantity + " 个，来自 " + orderIds.size() + " 张采购单、" + items.size()
                + " 个尚未收完的模拟发货批次；在途 = 供应商声明发货量 − 仓库实收量，不等于仓库实收、验收合格或可卖库存，不计入可卖库存。";
        return new InTransitView(totalQuantity, orderIds.size(), items.size(), items, note);
    }

    private PendingDiscrepancyView pendingDiscrepancies(List<PurchaseOrderDetailView> details) {
        int count = 0;
        int totalQuantity = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        List<PendingDiscrepancyItemView> items = new ArrayList<>();
        for (PurchaseOrderDetailView detail : details) {
            for (DiscrepancyItemView item : detail.discrepancyItems()) {
                if (!WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(item.status())) {
                    continue;
                }
                count += 1;
                totalQuantity += item.quantity();
                BigDecimal amount = new BigDecimal(item.amount());
                totalAmount = totalAmount.add(amount);
                items.add(new PendingDiscrepancyItemView(
                        item.discrepancyId(),
                        detail.purchaseOrderId(),
                        "/purchase-orders/" + detail.purchaseOrderId(),
                        detail.supplierName(),
                        item.lineNo(),
                        item.skuCode(),
                        item.skuName(),
                        item.discrepancyType(),
                        item.typeLabel(),
                        item.quantity(),
                        item.unitPrice(),
                        item.amount(),
                        item.quantity() + " 个 × ¥" + item.unitPrice() + "（采购行冻结单价，待处理尚未形成供应商待退）",
                        item.status(),
                        item.statusLabel(),
                        item.createdAt(),
                        "/purchase-orders/" + detail.purchaseOrderId() + "#discrepancy-" + item.discrepancyId()));
            }
        }
        String note = "待处理差异 " + count + " 条、共 " + totalQuantity + " 个，差异金额合计 ¥" + formatMoney(totalAmount)
                + "；待处理期间不形成供应商待退，需由采购处理为「退款、不补发」。";
        return new PendingDiscrepancyView(count, totalQuantity, formatMoney(totalAmount), items, note);
    }

    private PendingRefundView pendingRefunds(List<PurchaseOrderDetailView> details) {
        int orderCount = 0;
        int outstandingQuantity = 0;
        BigDecimal processedTotal = BigDecimal.ZERO;
        BigDecimal arrivedTotal = BigDecimal.ZERO;
        BigDecimal outstandingTotal = BigDecimal.ZERO;
        List<PendingRefundItemView> items = new ArrayList<>();
        for (PurchaseOrderDetailView detail : details) {
            BigDecimal processed = new BigDecimal(detail.supplierPendingRefund());
            BigDecimal arrived = new BigDecimal(detail.refundArrivedAmount());
            BigDecimal outstanding = new BigDecimal(detail.supplierRefundOutstandingAmount());
            processedTotal = processedTotal.add(processed);
            arrivedTotal = arrivedTotal.add(arrived);
            if (outstanding.signum() <= 0) {
                continue;
            }
            int outstandingQty = Math.max(0, detail.supplierPendingRefundQuantity() - detail.refundArrivedQuantity());
            orderCount += 1;
            outstandingQuantity += outstandingQty;
            outstandingTotal = outstandingTotal.add(outstanding);
            items.add(new PendingRefundItemView(
                    detail.purchaseOrderId(),
                    "/purchase-orders/" + detail.purchaseOrderId(),
                    detail.supplierId(),
                    detail.supplierName(),
                    detail.supplierRefundOutstandingAmount(),
                    outstandingQty,
                    detail.supplierPendingRefund(),
                    detail.refundArrivedAmount(),
                    detail.refundArrivedQuantity(),
                    detail.refundStatus(),
                    detail.refundStatusLabel(),
                    detail.stage().code(),
                    detail.stage().label(),
                    "/purchase-orders/" + detail.purchaseOrderId() + "#purchase-order-closing",
                    "/finance"));
        }
        String note = "供应商待退（已处理差异形成）合计 ¥" + formatMoney(processedTotal) + "，已确认退款到账 ¥"
                + formatMoney(arrivedTotal) + "，待退款余额 ¥" + formatMoney(outstandingTotal)
                + "（" + outstandingQuantity + " 个，涉及 " + orderCount + " 张采购单）；退款到账由财务确认，为模拟记录。";
        return new PendingRefundView(orderCount, formatMoney(outstandingTotal), outstandingQuantity,
                formatMoney(processedTotal), formatMoney(arrivedTotal), items, note);
    }

    private PurchaseOrderStageSummaryView purchaseOrders(List<PurchaseOrderDetailView> details) {
        int openOrders = 0;
        int closedOrders = 0;
        int totalQuantity = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;
        Map<String, List<PurchaseOrderDetailView>> byStage = new LinkedHashMap<>();
        STAGES.forEach(stage -> byStage.put(stage.code(), new ArrayList<>()));
        List<OrderOverviewItemView> orderItems = new ArrayList<>();
        for (PurchaseOrderDetailView detail : details) {
            if (detail.closed()) {
                closedOrders += 1;
            } else {
                openOrders += 1;
            }
            totalQuantity += detail.totalQuantity();
            totalAmount = totalAmount.add(new BigDecimal(detail.totalAmount()));
            byStage.computeIfAbsent(detail.stage().code(), key -> new ArrayList<>()).add(detail);
            orderItems.add(new OrderOverviewItemView(
                    detail.purchaseOrderId(),
                    detail.supplierName(),
                    detail.lines().stream().map(line -> line.skuCode()).distinct().toList(),
                    detail.stage().code(),
                    detail.stage().label(),
                    detail.totalAmount(),
                    detail.totalQuantity(),
                    detail.quantityChain().platformPaidQuantity(),
                    detail.quantityChain().supplierDeclaredShippedQuantity(),
                    detail.quantityChain().inTransitQuantity(),
                    detail.quantityChain().warehouseReceivedQuantity(),
                    detail.quantityChain().acceptedQualifiedQuantity(),
                    detail.quantityChain().listedSellableQuantity(),
                    detail.quantityChain().defectiveQuantity(),
                    detail.quantityChain().cancelledUnshippedQuantity(),
                    detail.quantityChain().settledQuantity(),
                    detail.pendingDiscrepancyCount(),
                    detail.acceptedCost(),
                    detail.supplierPendingRefund(),
                    detail.refundArrivedAmount(),
                    detail.supplierRefundOutstandingAmount(),
                    detail.closed(),
                    detail.createdAt(),
                    "/purchase-orders/" + detail.purchaseOrderId()));
        }
        List<StageBucketView> stageBuckets = new ArrayList<>();
        for (StageDefinition stage : STAGES) {
            List<PurchaseOrderDetailView> bucket = byStage.getOrDefault(stage.code(), List.of());
            int quantity = bucket.stream().mapToInt(PurchaseOrderDetailView::totalQuantity).sum();
            BigDecimal amount = bucket.stream()
                    .map(item -> new BigDecimal(item.totalAmount()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            stageBuckets.add(new StageBucketView(
                    stage.code(),
                    stage.label(),
                    bucket.size(),
                    quantity,
                    formatMoney(amount),
                    bucket.stream().map(PurchaseOrderDetailView::purchaseOrderId).toList(),
                    "/purchase-orders?stage=" + stage.code()));
        }
        String note = "采购单共 " + details.size() + " 张（未关闭 " + openOrders + "、已关闭 " + closedOrders
                + "），下单合计 " + totalQuantity + " 个，冻结总金额 ¥" + formatMoney(totalAmount)
                + "；阶段是事实派生摘要，不是覆盖数量的唯一状态。";
        return new PurchaseOrderStageSummaryView(details.size(), openOrders, closedOrders,
                formatMoney(totalAmount), totalQuantity, stageBuckets, orderItems, note);
    }

    private TimelineSummaryView timeline() {
        PageResponse<AuditEventView> latest = auditService.page(1, 1);
        String latestOccurredAt = latest.items().isEmpty() ? null : latest.items().get(0).occurredAt();
        String note = "统一时间线共 " + latest.total() + " 条审计事件，采购单详情内与全局时间线使用同一组审计事件；"
                + "可按角色和对象过滤，默认展示全部核心事实。";
        return new TimelineSummaryView(latest.total(), latestOccurredAt, "/timeline", note);
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
