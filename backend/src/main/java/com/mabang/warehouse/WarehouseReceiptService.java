package com.mabang.warehouse;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.audit.AuditService;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.common.DemoClock;
import com.mabang.common.ErrorCategory;
import com.mabang.common.TimeSupport;
import com.mabang.identity.OperatorContext;
import com.mabang.identity.Role;
import com.mabang.purchase.PurchaseOrderDtos.OperatorView;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderDetailView;
import com.mabang.purchase.PurchaseOrderCloseService;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.PurchaseOrderRepository;
import com.mabang.purchase.PurchaseOrderService;
import com.mabang.warehouse.WarehouseReceiptDtos.GoodsReceiptView;
import com.mabang.warehouse.WarehouseReceiptDtos.InventoryBucketView;
import com.mabang.warehouse.WarehouseReceiptDtos.InventoryMovementView;
import com.mabang.warehouse.WarehouseReceiptDtos.DiscrepancyItemView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseAcceptanceView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseListingView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseContextListView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseContextView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseReceiptActionResult;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseReceiptBatchView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseReceiptWorklistView;
import com.mabang.warehouse.WarehouseReceiptRepository.BatchListRow;
import com.mabang.warehouse.WarehouseReceiptRepository.BatchRow;
import com.mabang.warehouse.WarehouseReceiptRepository.GoodsReceiptRow;
import com.mabang.warehouse.WarehouseReceiptRepository.ReceiptQuantityRow;
import com.mabang.warehouse.WarehouseReceiptRepository.WarehouseRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.AcceptanceQuantityRow;
import com.mabang.warehouse.WarehouseListingRepository.ListingRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * T8 仓库实收与收货边界。
 * <ul>
 *   <li>仓库角色按当前仓库上下文只看到发往该仓的待收批次；服务端对查询与动作都按上下文校验。</li>
 *   <li>实收只由仓库角色确认；某批累计实收不得超过供应商声明发货量，采购行累计实收不得超过可收余量
 *       （下单数量 - 累计实收 - 已取消未发；已取消未发来自已处理为退款、不补发的 SHORT 差异）。</li>
 *   <li>允许在批次剩余量内分批实收；剩余未收数量继续保留为在途。</li>
 *   <li>实收只记录「已实收未验收」：不写库存余额/流水、已验收成本、预付款或退款，不使店铺恢复。</li>
 *   <li>每次实收与审计同事务提交；失败请求不产生实收、库存、成本、预付款、退款或审计副作用。</li>
 * </ul>
 */
@Service
public class WarehouseReceiptService {

    public static final int MAX_QUANTITY = 1_000_000;

    public static final String ACTION_WAREHOUSE_RECEIPT_CONFIRMED = "WAREHOUSE_RECEIPT_CONFIRMED";
    public static final String RECEIPT_STATUS_RECEIVED_NOT_ACCEPTED = "RECEIVED_NOT_ACCEPTED";

    public static final String BATCH_STATUS_PENDING = "PENDING_RECEIPT";
    public static final String BATCH_STATUS_PARTIALLY_RECEIVED = "PARTIALLY_RECEIVED";
    public static final String BATCH_STATUS_RECEIVED = "RECEIVED";

    private final WarehouseReceiptRepository repository;
    private final WarehouseAcceptanceRepository acceptanceRepository;
    private final WarehouseListingRepository listingRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderService purchaseOrderService;
    private final PurchaseOrderCloseService closeService;
    private final AuditService auditService;
    private final DemoClock clock;
    private final TransactionTemplate transactionTemplate;

    public WarehouseReceiptService(WarehouseReceiptRepository repository,
                                   WarehouseAcceptanceRepository acceptanceRepository,
                                   WarehouseListingRepository listingRepository,
                                   PurchaseOrderRepository purchaseOrderRepository,
                                   PurchaseOrderService purchaseOrderService,
                                   PurchaseOrderCloseService closeService,
                                   AuditService auditService,
                                   DemoClock clock,
                                   PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.acceptanceRepository = acceptanceRepository;
        this.listingRepository = listingRepository;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.purchaseOrderService = purchaseOrderService;
        this.closeService = closeService;
        this.auditService = auditService;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ---------------------------------------------------------------- reads

    public WarehouseContextListView contexts() {
        List<WarehouseContextView> items = repository.findWarehouses().stream()
                .map(row -> new WarehouseContextView(row.warehouseId(), row.warehouseName()))
                .toList();
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("context", "当前仓库上下文决定仓库作业页与接口可见的发货批次范围：切换上下文后只显示发往所选仓库的批次。"
                + "两个仓库分别记录实收，不互相合并；仓库、老板、采购、财务与店铺角色仍为既有五类，不新增角色。");
        notes.put("scope", "仓库角色只能对当前上下文仓库的批次确认实收；错误仓库上下文会被服务端拒绝并写入越权审计。");
        return new WarehouseContextListView(formatTime(clock.now()), items, notes);
    }

    public WarehouseReceiptWorklistView worklist(String warehouseId) {
        WarehouseRow warehouse = requireWarehouseContext(warehouseId);
        return buildWorklist(warehouse);
    }

    private WarehouseRow requireWarehouseContext(String warehouseId) {
        if (warehouseId == null || warehouseId.isBlank()) {
            throw ApiException.input("WAREHOUSE_CONTEXT_REQUIRED",
                    "必须提供当前仓库上下文 warehouseId（例如 WH-SZ 深圳仓或 WH-YW 义乌仓），"
                            + "才能查看该仓待收货批次与实收记录。");
        }
        String normalized = warehouseId.trim();
        return repository.findWarehouse(normalized)
                .orElseThrow(() -> ApiException.input("UNKNOWN_WAREHOUSE",
                        "未找到仓库：" + normalized + "，不能作为当前仓库上下文；请选择深圳仓或义乌仓。",
                        Map.of("warehouseId", normalized)));
    }

    private WarehouseReceiptWorklistView buildWorklist(WarehouseRow warehouse) {
        List<BatchListRow> rows = repository.findBatchesByWarehouse(warehouse.warehouseId());
        List<GoodsReceiptRow> receiptRows = repository.findReceiptsByWarehouse(warehouse.warehouseId());
        List<AcceptanceQuantityRow> acceptanceRows =
                acceptanceRepository.findAcceptanceQuantitiesByWarehouse(warehouse.warehouseId());
        List<ListingRow> listingRows = listingRepository.findListingsByWarehouse(warehouse.warehouseId());
        Map<String, Integer> qualifiedByBatch = new LinkedHashMap<>();
        Map<String, Integer> defectiveByBatch = new LinkedHashMap<>();
        Map<String, Integer> listedByBatch = new LinkedHashMap<>();
        int listedSellable = 0;
        int acceptedQualified = 0;
        int acceptedDefective = 0;
        for (AcceptanceQuantityRow row : acceptanceRows) {
            qualifiedByBatch.merge(row.shipmentBatchId(), row.acceptedQualifiedQuantity(), Integer::sum);
            defectiveByBatch.merge(row.shipmentBatchId(), row.defectiveQuantity(), Integer::sum);
            acceptedQualified += row.acceptedQualifiedQuantity();
            acceptedDefective += row.defectiveQuantity();
        }
        for (ListingRow row : listingRows) {
            listedByBatch.merge(row.shipmentBatchId(), row.listedQuantity(), Integer::sum);
            listedSellable += row.listedQuantity();
        }
        int acceptedTotal = acceptedQualified + acceptedDefective;
        List<WarehouseReceiptBatchView> batches = rows.stream()
                .map(row -> toBatchView(row,
                        qualifiedByBatch.getOrDefault(row.batch().shipmentBatchId(), 0),
                        defectiveByBatch.getOrDefault(row.batch().shipmentBatchId(), 0),
                        listedByBatch.getOrDefault(row.batch().shipmentBatchId(), 0)))
                .toList();
        List<GoodsReceiptView> receipts = receiptRows.stream()
                .map(this::toReceiptView)
                .toList();
        List<WarehouseAcceptanceView> acceptances = acceptanceRepository
                .findAcceptancesByWarehouse(warehouse.warehouseId()).stream()
                .map(WarehouseAcceptanceViews::toAcceptanceView)
                .toList();
        List<WarehouseListingView> listings = listingRows.stream()
                .map(WarehouseAcceptanceViews::toListingView)
                .toList();
        List<DiscrepancyItemView> discrepancies = acceptanceRepository
                .findDiscrepancyItemsByWarehouse(warehouse.warehouseId()).stream()
                .map(WarehouseAcceptanceViews::toDiscrepancyView)
                .toList();
        List<InventoryBucketView> inventoryBuckets = acceptanceRepository
                .findInventoryBucketsByWarehouse(warehouse.warehouseId()).stream()
                .map(WarehouseAcceptanceViews::toBucketView)
                .toList();
        List<InventoryMovementView> inventoryMovements = acceptanceRepository
                .findInventoryMovementsByWarehouse(warehouse.warehouseId()).stream()
                .map(WarehouseAcceptanceViews::toMovementView)
                .toList();

        int pendingBatchCount = 0;
        int pendingReceivableQuantity = 0;
        Map<Long, Integer> cancelledByLine = new LinkedHashMap<>();
        for (BatchListRow row : rows) {
            int remaining = Math.max(0, row.batch().supplierDeclaredQuantity() - row.batchReceivedQuantity());
            int lineReceivable = Math.max(0, row.batch().orderedQuantity()
                    - row.lineReceivedQuantity()
                    - cancelledByLine.computeIfAbsent(row.batch().lineId(),
                    this::cancelledUnshippedQuantity));
            int receivable = Math.min(remaining, lineReceivable);
            boolean closed = row.batch().closedAt() != null;
            if (receivable > 0 && !closed) {
                pendingBatchCount += 1;
                pendingReceivableQuantity += receivable;
            }
        }
        int receivedTotal = receipts.stream().mapToInt(GoodsReceiptView::receivedQuantity).sum();
        int receivedNotAccepted = Math.max(0, receivedTotal - acceptedTotal);
        int pendingListing = acceptanceRepository.pendingListingByWarehouse(warehouse.warehouseId());
        int defectiveInventory = acceptanceRepository.defectiveInventoryByWarehouse(warehouse.warehouseId());
        int pendingDiscrepancyCount = (int) discrepancies.stream()
                .filter(item -> WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(item.status()))
                .count();

        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("context", "当前仓库上下文：" + warehouse.warehouseName() + "（" + warehouse.warehouseId()
                + "）。本工作台只返回发往该仓库的发货批次与该仓的实收记录；另一仓库的批次与实收不可见。");
        notes.put("pending", "待收批次按批次剩余量（供应商声明发货量 - 该批累计实收）与采购行可收余量"
                + "（下单数量 - 累计实收 - 已取消未发；已取消未发来自已处理为退款、不补发的 SHORT 差异）双重校验；"
                + "超收请求由服务端 409 拒绝且无副作用。");
        notes.put("notAccepted", "未验收数量 = 本仓累计实收 - 该仓已验收数量（合格 + 残次）。未验收数量只属于实收事实，"
                + "不进入待上架或可卖库存，不形成已验收成本，也不改变预付款或退款。");
        notes.put("acceptance", "仓库验收（T9）：仓库在实收批次未验收数量内分次录入验收合格量与残次品量，二者之和不得超过"
                + "该批次未验收量；验收合格进入本仓验收合格待上架库存桶，残次进入残次品库存桶并自动生成待处理到货破损差异；"
                + "验收不写可卖库存、不触发店铺恢复、不改变预付款。待处理的到货破损差异不退款、不取消、不补发，"
                + "由采购在采购单详情处理为「退款、不补发」（T11）；上架由仓库在本仓把待上架转为可卖库存，"
                + "退款到账由财务确认（T12），全部关闭条件满足后采购单自动关闭。");
        notes.put("listing", "仓库上架（T10）：只有仓库角色可以在当前仓库上下文内，把本仓已验收合格且未上架的数量分批上架；"
                + "上架在同一仓库把 PENDING_LISTING 转为 SELLABLE，未验收、残次品、跨仓与超过待上架数量的请求被 409 拒绝。"
                + "待上架数量来自本仓 PENDING_LISTING 库存桶，已上架可卖来自本仓上架记录合计，可卖库存只统计 SELLABLE 桶；"
                + "首次上架使主推 SKU 全仓可卖库存由 0 变正时，写入一条店铺库存恢复事件，不重复写入。"
                + "上架不改变已验收成本或预付款，店铺不占用、不扣减库存。");
        notes.put("cost", "已验收成本只按验收合格数量 × 采购行冻结单价确认；残次品、未验收与未发数量不计入成本。");
        notes.put("roles", "只有仓库角色可以确认实收；老板与店铺为只读角色，采购与财务可以只读查看但必须由仓库在仓库上下文内确认。");
        notes.put("source", "批次与模拟物流信息来自 T7 的模拟供应商发货声明，带「模拟」标识，不代表真实物流；"
                + "本仓实收是仓库对发往本仓批次的点收事实，数据来源标识为仓库实收动作。");

        return new WarehouseReceiptWorklistView(
                warehouse.warehouseId(),
                warehouse.warehouseName(),
                formatTime(clock.now()),
                pendingBatchCount,
                pendingReceivableQuantity,
                receivedNotAccepted,
                acceptedQualified,
                pendingListing,
                listedSellable,
                defectiveInventory,
                WarehouseAcceptanceViews.formatMoney(
                        acceptanceRepository.acceptedCostByWarehouse(warehouse.warehouseId())),
                receipts.size(),
                acceptances.size(),
                listings.size(),
                pendingDiscrepancyCount,
                batches,
                receipts,
                acceptances,
                listings,
                discrepancies,
                inventoryBuckets,
                inventoryMovements,
                notes);
    }

    // ---------------------------------------------------------------- confirm receipt

    public WarehouseReceiptActionResult confirmReceipt(OperatorContext context, String shipmentBatchId, JsonNode body,
                                                       String path) {
        requireWarehouseRole(context, path);
        ReceiptRequest request = parseReceiptRequest(body);
        BatchRow batch = repository.findBatch(shipmentBatchId)
                .orElseThrow(() -> ApiException.notFound("未找到发货批次：" + shipmentBatchId + "，不能确认仓库实收。"));
        WarehouseRow warehouse = repository.findWarehouse(request.warehouseId())
                .orElseThrow(() -> ApiException.input("UNKNOWN_WAREHOUSE",
                        "未找到仓库：" + request.warehouseId() + "，不能作为当前仓库上下文确认实收。",
                        Map.of("warehouseId", request.warehouseId())));
        if (!batch.warehouseId().equals(warehouse.warehouseId())) {
            auditService.recordPermissionDeniedAction(context, "CONFIRM_WAREHOUSE_RECEIPT", "POST", path,
                    "WAREHOUSE_CONTEXT_MISMATCH");
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("shipmentBatchId", batch.shipmentBatchId());
            details.put("batchWarehouseId", batch.warehouseId());
            details.put("batchWarehouseName", batch.warehouseName());
            details.put("contextWarehouseId", warehouse.warehouseId());
            details.put("contextWarehouseName", warehouse.warehouseName());
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCategory.PERMISSION,
                    "WAREHOUSE_CONTEXT_MISMATCH",
                    "所选仓库上下文为" + warehouse.warehouseName() + "（" + warehouse.warehouseId()
                            + "），与发货批次 " + batch.shipmentBatchId() + " 的目的仓" + batch.warehouseName()
                            + "（" + batch.warehouseId() + "）不一致；当前仓库上下文无权实收其他仓库的批次。"
                            + "请切换到" + batch.warehouseName() + "上下文后再操作。",
                    details);
        }
        WarehouseReceiptActionResult result = transactionTemplate.execute(status ->
                confirmReceiptInTransaction(context, batch, request));
        if (result == null) {
            throw new IllegalStateException("仓库实收事务未返回结果");
        }
        return result;
    }

    private WarehouseReceiptActionResult confirmReceiptInTransaction(OperatorContext context, BatchRow batch,
                                                                      ReceiptRequest request) {
        // 锁定采购单行以串行化同一采购单的并发实收，避免并发请求共同突破批次剩余量或采购行可收余量。
        OrderRow order = purchaseOrderRepository.lockOrder(batch.purchaseOrderId())
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + batch.purchaseOrderId() + "。"));
        if (order.closedAt() != null) {
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + batch.purchaseOrderId() + " 已关闭，不能确认仓库实收；关闭后所有发货、收货、验收、"
                            + "上架、差异处理和退款写入都拒绝。");
        }

        int batchReceivedBefore = repository.receivedQuantityByBatch(batch.shipmentBatchId());
        int lineReceivedBefore = repository.receivedQuantityByLine(batch.lineId());
        int batchRemainingBefore = Math.max(0, batch.supplierDeclaredQuantity() - batchReceivedBefore);
        int cancelledUnshipped = cancelledUnshippedQuantity(batch.lineId());
        int lineReceivableRemainingBefore = Math.max(0,
                batch.orderedQuantity() - lineReceivedBefore - cancelledUnshipped);

        // 双重限制：先校验采购行可收余量，再校验批次剩余量；两者任一不足都拒绝且不产生实收。
        if (request.quantity() > lineReceivableRemainingBefore) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("purchaseOrderId", batch.purchaseOrderId());
            details.put("lineId", batch.lineId());
            details.put("lineNo", batch.lineNo());
            details.put("orderedQuantity", batch.orderedQuantity());
            details.put("lineReceivedQuantity", lineReceivedBefore);
            details.put("cancelledUnshippedQuantity", cancelledUnshipped);
            details.put("lineReceivableRemainingQuantity", lineReceivableRemainingBefore);
            details.put("batchRemainingQuantity", batchRemainingBefore);
            details.put("requestedQuantity", request.quantity());
            throw new ApiException(HttpStatus.CONFLICT, ErrorCategory.BUSINESS_STATE,
                    "PURCHASE_LINE_RECEIVABLE_EXCEEDED",
                    "仓库实收被拒绝：采购行 #" + batch.lineNo() + " 下单数量 " + batch.orderedQuantity()
                            + " 个，累计已实收 " + lineReceivedBefore + " 个，已取消未发 " + cancelledUnshipped
                            + " 个，采购行可收余量 " + lineReceivableRemainingBefore + " 个；本次请求 "
                            + request.quantity() + " 个超过采购行可收余量（当前批次剩余 " + batchRemainingBefore
                            + " 个）。未写入实收记录，未增加库存、已验收成本、预付款或退款。",
                    details);
        }
        if (request.quantity() > batchRemainingBefore) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("purchaseOrderId", batch.purchaseOrderId());
            details.put("shipmentBatchId", batch.shipmentBatchId());
            details.put("supplierDeclaredQuantity", batch.supplierDeclaredQuantity());
            details.put("batchReceivedQuantity", batchReceivedBefore);
            details.put("batchRemainingQuantity", batchRemainingBefore);
            details.put("lineReceivableRemainingQuantity", lineReceivableRemainingBefore);
            details.put("requestedQuantity", request.quantity());
            throw new ApiException(HttpStatus.CONFLICT, ErrorCategory.BUSINESS_STATE,
                    "BATCH_RECEIPT_EXCEEDED",
                    "仓库实收被拒绝：批次 " + batch.shipmentBatchId() + "（" + batch.warehouseName()
                            + "）的供应商声明发货量 "
                            + batch.supplierDeclaredQuantity() + " 个，已实收 " + batchReceivedBefore
                            + " 个，批次剩余 " + batchRemainingBefore + " 个；本次请求 " + request.quantity()
                            + " 个超过批次剩余量。未写入实收记录，未增加库存、已验收成本、预付款或退款。",
                    details);
        }

        int receivedAfter = batchReceivedBefore + request.quantity();
        int batchRemainingAfter = batch.supplierDeclaredQuantity() - receivedAfter;
        int lineReceivedAfter = lineReceivedBefore + request.quantity();
        int lineReceivableRemainingAfter = Math.max(0,
                batch.orderedQuantity() - lineReceivedAfter - cancelledUnshipped);
        long sequence = repository.nextReceiptSequence();
        String receiptId = String.format("RCPT-%04d", sequence);
        OffsetDateTime now = clock.now();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", batch.purchaseOrderId());
        details.put("receiptId", receiptId);
        details.put("receiptNo", receiptId);
        details.put("shipmentBatchId", batch.shipmentBatchId());
        details.put("shipmentBatchNo", batch.shipmentBatchNo());
        details.put("lineId", batch.lineId());
        details.put("lineNo", batch.lineNo());
        details.put("skuCode", batch.skuCode());
        details.put("warehouseId", batch.warehouseId());
        details.put("warehouseName", batch.warehouseName());
        details.put("receivedQuantity", request.quantity());
        details.put("cumulativeBatchReceivedQuantity", receivedAfter);
        details.put("supplierDeclaredQuantity", batch.supplierDeclaredQuantity());
        details.put("remainingReceivableQuantity", batchRemainingAfter);
        details.put("batchRemainingBeforeQuantity", batchRemainingBefore);
        details.put("orderedQuantity", batch.orderedQuantity());
        details.put("lineReceivedQuantity", lineReceivedAfter);
        details.put("lineReceivedBeforeQuantity", lineReceivedBefore);
        details.put("lineReceivableRemainingQuantity", lineReceivableRemainingAfter);
        details.put("cancelledUnshippedQuantity", cancelledUnshipped);
        details.put("status", RECEIPT_STATUS_RECEIVED_NOT_ACCEPTED);
        details.put("statusLabel", "已实收未验收");
        details.put("operatorId", context.operator().id());
        details.put("operatorName", context.operator().name());
        details.put("operatorRole", context.role().name());
        details.put("dataSource", DataSourceKinds.WAREHOUSE_ACTION);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.WAREHOUSE_ACTION));
        details.put("doesNotWrite", List.of("INVENTORY", "INVENTORY_MOVEMENT", "ACCEPTED_COST", "PREPAYMENT",
                "REFUND", "STORE_RECOVERY"));

        String summary = "仓库 " + context.operator().name() + "（" + context.role().getLabel()
                + "）在" + batch.warehouseName() + "确认仓库实收：实收单 " + receiptId + "，采购单 "
                + batch.purchaseOrderId() + "，批次 " + batch.shipmentBatchId() + "，本次实收 "
                + request.quantity() + " 个；批次累计实收 " + receivedAfter + " 个、剩余 " + batchRemainingAfter
                + " 个；采购行累计实收 " + lineReceivedAfter + " 个、可收余量 " + lineReceivableRemainingAfter
                + " 个；状态为已实收未验收。只记录实收/未验收，不增加可卖库存、已验收成本、预付款或退款。";
        long auditEventId = auditService.record(context, ACTION_WAREHOUSE_RECEIPT_CONFIRMED, "SHIPMENT_BATCH",
                batch.shipmentBatchId(), summary, details, DataSourceKinds.WAREHOUSE_ACTION);

        GoodsReceiptRow receiptRow = new GoodsReceiptRow(
                receiptId,
                receiptId,
                batch.purchaseOrderId(),
                batch.lineId(),
                batch.lineNo(),
                batch.skuCode(),
                batch.skuName(),
                batch.shipmentBatchId(),
                batch.shipmentBatchNo(),
                batch.warehouseId(),
                batch.warehouseName(),
                request.quantity(),
                RECEIPT_STATUS_RECEIVED_NOT_ACCEPTED,
                DataSourceKinds.WAREHOUSE_ACTION,
                now,
                context.operator().id(),
                context.operator().name(),
                context.role().name(),
                auditEventId);
        repository.insertReceipt(receiptRow, auditEventId);
        // T12：统一评估关闭条件（实收通常不会直接满足，但最后动作也可能由任何受支持写入触发）。
        closeService.closeIfEligible(context, batch.purchaseOrderId(), "CONFIRM_WAREHOUSE_RECEIPT");

        PurchaseOrderDetailView purchaseOrder = purchaseOrderService.detail(batch.purchaseOrderId());
        WarehouseRow warehouse = repository.findWarehouse(batch.warehouseId())
                .orElseThrow(() -> new IllegalStateException("仓库不存在：" + batch.warehouseId()));
        WarehouseReceiptWorklistView worklist = buildWorklist(warehouse);
        WarehouseReceiptBatchView batchView = worklist.batches().stream()
                .filter(item -> batch.shipmentBatchId().equals(item.shipmentBatchId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("实收后无法读取批次：" + batch.shipmentBatchId()));
        GoodsReceiptView receiptView = worklist.receipts().stream()
                .filter(item -> receiptId.equals(item.receiptId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("实收后无法读取实收记录：" + receiptId));

        String message = "已确认仓库实收：实收单 " + receiptId + "，批次 " + batch.shipmentBatchId() + "，"
                + batch.warehouseName() + "，本次实收 " + request.quantity() + " 个；批次累计实收 " + receivedAfter
                + " 个、剩余可收 " + batchRemainingAfter + " 个；采购行可收余量 " + lineReceivableRemainingAfter
                + " 个；状态为已实收未验收；未增加可卖库存、已验收成本、预付款或退款，剩余未收数量继续保留为在途。";
        return new WarehouseReceiptActionResult(purchaseOrder, batchView, receiptView, worklist,
                auditEventId, message);
    }

    /**
     * 已取消未发数量：只统计已处理为「退款、不补发」的 SHORT 差异；待处理 SHORT 不计入。
     * 采购行可收余量 = 下单数量 - 累计实收 - 已取消未发数量。
     */
    private int cancelledUnshippedQuantity(long lineId) {
        return acceptanceRepository.processedShortQuantityByLine(lineId);
    }

    private void requireWarehouseRole(OperatorContext context, String path) {
        if (context.role() != Role.WAREHOUSE) {
            auditService.recordPermissionDeniedAction(context, "CONFIRM_WAREHOUSE_RECEIPT", "POST", path,
                    "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden("仓库实收只能由仓库角色确认；当前角色「" + context.role().getLabel()
                    + "」无权操作。老板和店铺为只读角色，采购与财务不能代替收货，只能只读查看待收批次与实收记录。");
        }
    }

    /** 解析实收请求：只接受当前仓库上下文与正整数实收数量；累计量、库存、成本、预付款、退款等结果字段一律拒绝。 */
    private ReceiptRequest parseReceiptRequest(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ApiException.input("INVALID_REQUEST_BODY", "请求体必须是 JSON 对象。", null);
        }
        Set<String> allowed = Set.of("warehouseId", "quantity");
        for (String field : fieldNames(body)) {
            if (!allowed.contains(field)) {
                throw ApiException.input("CLIENT_RESULT_NOT_ACCEPTED",
                        "实收累计量、未验收数量、库存、成本、预付款、退款、状态与单据编号由服务端按事实计算，"
                                + "不接受客户端提交（字段 " + field + "）。",
                        Map.of("field", field));
            }
        }
        if (!body.has("warehouseId") || body.get("warehouseId").isNull()) {
            throw ApiException.input("WAREHOUSE_CONTEXT_REQUIRED",
                    "必须提供当前仓库上下文 warehouseId（例如 WH-SZ 或 WH-YW）。",
                    Map.of("field", "warehouseId"));
        }
        JsonNode warehouseNode = body.get("warehouseId");
        if (!warehouseNode.isTextual()) {
            throw ApiException.input("INVALID_WAREHOUSE_CONTEXT", "当前仓库上下文 warehouseId 必须是字符串。",
                    Map.of("field", "warehouseId"));
        }
        String warehouseId = warehouseNode.asText().trim();
        if (warehouseId.isEmpty() || warehouseId.length() > 40) {
            throw ApiException.input("INVALID_WAREHOUSE_CONTEXT",
                    "当前仓库上下文 warehouseId 不能为空且不能超过 40 个字符。",
                    Map.of("field", "warehouseId"));
        }
        JsonNode quantityNode = body.get("quantity");
        if (quantityNode == null || quantityNode.isNull() || !quantityNode.isIntegralNumber()
                || !quantityNode.canConvertToInt()) {
            throw ApiException.input("INVALID_RECEIPT_QUANTITY",
                    "本次实收数量 quantity 必须是 1 到 " + MAX_QUANTITY + " 之间的正整数。",
                    Map.of("field", "quantity", "min", 1, "max", MAX_QUANTITY));
        }
        int quantity = quantityNode.intValue();
        if (quantity < 1 || quantity > MAX_QUANTITY) {
            throw ApiException.input("INVALID_RECEIPT_QUANTITY",
                    "本次实收数量 quantity 必须是 1 到 " + MAX_QUANTITY + " 之间的正整数。",
                    Map.of("field", "quantity", "min", 1, "max", MAX_QUANTITY));
        }
        return new ReceiptRequest(warehouseId, quantity);
    }

    private static List<String> fieldNames(JsonNode body) {
        List<String> fields = new ArrayList<>();
        body.fieldNames().forEachRemaining(fields::add);
        return fields;
    }

    // ---------------------------------------------------------------- views

    private WarehouseReceiptBatchView toBatchView(BatchListRow row, int acceptedQualified, int defective,
                                                   int listedQuantity) {
        BatchRow batch = row.batch();
        int batchReceived = row.batchReceivedQuantity();
        int lineReceived = row.lineReceivedQuantity();
        int batchRemaining = Math.max(0, batch.supplierDeclaredQuantity() - batchReceived);
        int lineReceivableRemaining = Math.max(0,
                batch.orderedQuantity() - lineReceived - cancelledUnshippedQuantity(batch.lineId()));
        int acceptedTotal = acceptedQualified + defective;
        int pendingAcceptance = Math.max(0, batchReceived - acceptedTotal);
        int pendingListing = Math.max(0, acceptedQualified - listedQuantity);
        String acceptanceStatus = batchAcceptanceStatus(batchReceived, acceptedTotal, pendingAcceptance);
        String acceptanceStatusLabel = batchAcceptanceStatusLabel(acceptanceStatus, pendingAcceptance);
        String receiptStatus = batchReceiptStatus(batchReceived, batch.supplierDeclaredQuantity());
        String receiptStatusLabel = batchReceiptStatusLabel(receiptStatus);
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("receipt", "批次状态由实收事实派生：供应商声明发货量 " + batch.supplierDeclaredQuantity()
                + " 个，本批已实收 " + batchReceived + " 个，批次剩余 " + batchRemaining + " 个；采购行下单数量 "
                + batch.orderedQuantity() + " 个，累计已实收 " + lineReceived + " 个，采购行可收余量 "
                + lineReceivableRemaining + " 个。");
        notes.put("notAccepted", "本批已验收 " + acceptedTotal + " 个（验收合格 " + acceptedQualified + " 个、残次 "
                + defective + " 个），待验收 " + pendingAcceptance + " 个；待验收数量不计入待上架或可卖库存，"
                + "不形成已验收成本。验收合格进入待上架库存桶，残次进入残次品库存桶并自动生成待处理到货破损差异。");
        notes.put("listing", "本批验收合格 " + acceptedQualified + " 个，已上架可卖 " + listedQuantity
                + " 个，待上架 " + pendingListing + " 个；上架只能在当前仓库把验收合格待上架转为可卖库存，"
                + "残次品与未验收数量不能上架。");
        return new WarehouseReceiptBatchView(
                batch.shipmentBatchId(),
                batch.shipmentBatchNo(),
                batch.purchaseOrderId(),
                batch.lineId(),
                batch.lineNo(),
                batch.skuCode(),
                batch.skuName(),
                batch.warehouseId(),
                batch.warehouseName(),
                batch.supplierDeclaredQuantity(),
                batchReceived,
                batchRemaining,
                batch.orderedQuantity(),
                lineReceived,
                lineReceivableRemaining,
                pendingAcceptance,
                acceptedQualified,
                defective,
                acceptedTotal,
                pendingAcceptance,
                listedQuantity,
                pendingListing,
                acceptanceStatus,
                acceptanceStatusLabel,
                receiptStatus,
                receiptStatusLabel,
                batch.closedAt() != null,
                batch.simulated(),
                "模拟",
                batch.simulatedCarrier(),
                batch.simulatedTrackingNo(),
                batch.logisticsNote(),
                formatTime(batch.declaredAt()),
                operatorView(batch.declaredByOperatorId(), batch.declaredByOperatorName(),
                        batch.declaredByRoleCode()),
                batch.dataSource(),
                DataSourceKinds.label(batch.dataSource()),
                "当前仓库上下文中的模拟供应商发货批次：目的仓 " + batch.warehouseName() + "；供应商声明发货量 "
                        + batch.supplierDeclaredQuantity() + " 个，本批累计实收 " + batchReceived + " 个、剩余可收 "
                        + batchRemaining + " 个，状态「" + receiptStatusLabel + "」。模拟物流 "
                        + batch.simulatedCarrier() + " / " + batch.simulatedTrackingNo()
                        + " 不代表真实物流；实收只记录点收/未验收，不增加可卖库存或已验收成本。");
    }

    private GoodsReceiptView toReceiptView(GoodsReceiptRow row) {
        return new GoodsReceiptView(
                row.receiptId(),
                row.receiptNo(),
                row.purchaseOrderId(),
                row.lineId(),
                row.lineNo(),
                row.skuCode(),
                row.skuName(),
                row.shipmentBatchId(),
                row.shipmentBatchNo(),
                row.warehouseId(),
                row.warehouseName(),
                row.receivedQuantity(),
                row.status(),
                "已实收未验收",
                formatTime(row.receivedAt()),
                operatorView(row.receivedByOperatorId(), row.receivedByOperatorName(), row.receivedByRoleCode()),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                "仓库实收记录：只记录该批次在本仓的点收数量，状态为已实收未验收；不增加可卖库存、已验收成本、"
                        + "预付款或退款，未验收数量需由 T9 验收后才可能进入后续上架与可卖库存。");
    }

    private static String batchReceiptStatus(int received, int declared) {
        if (received <= 0) {
            return BATCH_STATUS_PENDING;
        }
        return received < declared ? BATCH_STATUS_PARTIALLY_RECEIVED : BATCH_STATUS_RECEIVED;
    }

    private static String batchReceiptStatusLabel(String status) {
        return switch (status) {
            case BATCH_STATUS_PENDING -> "待实收";
            case BATCH_STATUS_PARTIALLY_RECEIVED -> "部分实收（未验收）";
            case BATCH_STATUS_RECEIVED -> "已全部实收（未验收）";
            default -> status;
        };
    }

    private static String batchAcceptanceStatus(int received, int accepted, int pendingAcceptance) {
        if (received <= 0) {
            return "PENDING_RECEIPT";
        }
        if (pendingAcceptance > 0) {
            return accepted > 0 ? "PARTIALLY_ACCEPTED" : "PENDING_ACCEPTANCE";
        }
        return "ACCEPTED";
    }

    private static String batchAcceptanceStatusLabel(String status, int pendingAcceptance) {
        return switch (status) {
            case "PENDING_RECEIPT" -> "待实收";
            case "PARTIALLY_ACCEPTED" -> "部分验收（待验收 " + pendingAcceptance + " 个）";
            case "PENDING_ACCEPTANCE" -> "待验收";
            case "ACCEPTED" -> "已验收";
            default -> status;
        };
    }

    private static OperatorView operatorView(String operatorId, String operatorName, String roleCode) {
        Role role = Role.fromCode(roleCode);
        return new OperatorView(operatorId, operatorName, role.name(), role.getLabel());
    }

    private static String formatTime(OffsetDateTime value) {
        if (value == null) {
            return null;
        }
        return TimeSupport.format(value.atZoneSameInstant(TimeSupport.SHANGHAI).toOffsetDateTime());
    }

    private record ReceiptRequest(String warehouseId, int quantity) {
    }
}
