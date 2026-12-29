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
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderDetailView;
import com.mabang.purchase.PurchaseOrderCloseService;
import com.mabang.purchase.PurchaseOrderRepository;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.PurchaseOrderService;
import com.mabang.store.StoreDtos.StoreEventView;
import com.mabang.store.StoreRepository;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseListingActionResult;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseListingView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseReceiptBatchView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseReceiptWorklistView;
import com.mabang.warehouse.WarehouseReceiptRepository.BatchRow;
import com.mabang.warehouse.WarehouseReceiptRepository.WarehouseRow;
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
 * T10 仓库上架与店铺恢复。
 * <ul>
 *   <li>只有仓库角色可以在当前仓库上下文内，对本仓批次已验收合格且尚未上架的数量分批上架；其他角色 403，
 *       错误仓库上下文 403 并写入越权审计，未知批次 404、未知仓库 422、非法数量 422。</li>
 *   <li>上架数量不得超过该批次验收合格且未上架的数量；未验收、残次品、跨仓及超过待上架数量的请求
 *       按 409 拒绝且不改变库存余额、流水、店铺恢复事件或审计。</li>
 *   <li>上架只在同一仓库把 PENDING_LISTING 转为 SELLABLE，各写一条不可变库存流水；残次品、
 *       已验收成本、预付款与补货公式的 incomingNotAccepted 都不因上架改变。</li>
 *   <li>首次上架使主推 SKU 全仓可卖库存由 0 变正时写入一条 store_events.INVENTORY_RECOVERED；
 *       后续上架不重复写入（唯一约束 + 服务端检查）。店铺不占用、不扣减库存。</li>
 * </ul>
 */
@Service
public class WarehouseListingService {

    public static final int MAX_QUANTITY = 1_000_000;
    public static final String ACTION_WAREHOUSE_LISTING_RECORDED = "WAREHOUSE_LISTING_RECORDED";
    public static final String STORE_EVENT_INVENTORY_RECOVERED = "INVENTORY_RECOVERED";
    public static final String STORE_EVENT_SOURCE = "WAREHOUSE_LISTING";

    private final WarehouseReceiptRepository receiptRepository;
    private final WarehouseAcceptanceRepository acceptanceRepository;
    private final WarehouseListingRepository listingRepository;
    private final WarehouseReceiptService receiptService;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderService purchaseOrderService;
    private final PurchaseOrderCloseService closeService;
    private final StoreRepository storeRepository;
    private final AuditService auditService;
    private final DemoClock clock;
    private final TransactionTemplate transactionTemplate;

    public WarehouseListingService(WarehouseReceiptRepository receiptRepository,
                                   WarehouseAcceptanceRepository acceptanceRepository,
                                   WarehouseListingRepository listingRepository,
                                   WarehouseReceiptService receiptService,
                                   PurchaseOrderRepository purchaseOrderRepository,
                                   PurchaseOrderService purchaseOrderService,
                                   PurchaseOrderCloseService closeService,
                                   StoreRepository storeRepository,
                                   AuditService auditService,
                                   DemoClock clock,
                                   PlatformTransactionManager transactionManager) {
        this.receiptRepository = receiptRepository;
        this.acceptanceRepository = acceptanceRepository;
        this.listingRepository = listingRepository;
        this.receiptService = receiptService;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.purchaseOrderService = purchaseOrderService;
        this.closeService = closeService;
        this.storeRepository = storeRepository;
        this.auditService = auditService;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ---------------------------------------------------------------- write

    public WarehouseListingActionResult recordListing(OperatorContext context, String shipmentBatchId,
                                                      JsonNode body, String path) {
        requireWarehouseRole(context, path);
        ListingRequest request = parseListingRequest(body);
        BatchRow batch = receiptRepository.findBatch(shipmentBatchId)
                .orElseThrow(() -> ApiException.notFound("未找到发货批次：" + shipmentBatchId + "，不能上架。"));
        WarehouseRow warehouse = receiptRepository.findWarehouse(request.warehouseId())
                .orElseThrow(() -> ApiException.input("UNKNOWN_WAREHOUSE",
                        "未找到仓库：" + request.warehouseId() + "，不能作为当前仓库上下文上架。",
                        Map.of("warehouseId", request.warehouseId())));
        if (!batch.warehouseId().equals(warehouse.warehouseId())) {
            auditService.recordPermissionDeniedAction(context, "RECORD_WAREHOUSE_LISTING", "POST", path,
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
                            + "（" + batch.warehouseId() + "）不一致；当前仓库上下文无权上架其他仓库的批次。"
                            + "上架只能在货物所在仓库内把验收合格待上架转为可卖库存，跨仓请求已被拒绝且未写库存。",
                    details);
        }
        WarehouseListingActionResult result = transactionTemplate.execute(status ->
                recordListingInTransaction(context, batch, request));
        if (result == null) {
            throw new IllegalStateException("仓库上架事务未返回结果");
        }
        return result;
    }

    private WarehouseListingActionResult recordListingInTransaction(OperatorContext context, BatchRow batch,
                                                                    ListingRequest request) {
        // 锁定采购单以串行化同一采购单的验收/上架，避免并发请求共同突破待上架数量或重复写店铺恢复事件。
        OrderRow order = purchaseOrderRepository.lockOrder(batch.purchaseOrderId())
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + batch.purchaseOrderId() + "。"));
        if (order.closedAt() != null) {
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + batch.purchaseOrderId() + " 已关闭，不能上架；关闭后所有发货、收货、验收、上架、"
                            + "差异处理和退款写入都拒绝。");
        }

        int batchReceived = receiptRepository.receivedQuantityByBatch(batch.shipmentBatchId());
        int acceptedTotal = acceptanceRepository.acceptedTotalByBatch(batch.shipmentBatchId());
        int acceptedQualified = acceptanceRepository.acceptedQualifiedByBatch(batch.shipmentBatchId());
        int defectiveTotal = Math.max(0, acceptedTotal - acceptedQualified);
        int listedBefore = listingRepository.listedQuantityByBatch(batch.shipmentBatchId());
        int pendingListingBefore = Math.max(0, acceptedQualified - listedBefore);

        if (acceptedTotal <= 0) {
            throw listingError("BATCH_NOT_ACCEPTED",
                    "批次 " + batch.shipmentBatchId() + "（" + batch.warehouseName() + "）尚未验收，未验收数量不能上架；"
                            + "当前验收合格 0 个，待上架 0 个。未写入上架记录，未改变库存余额或流水。请先由仓库完成验收。",
                    batch, batchReceived, acceptedQualified, defectiveTotal, listedBefore, pendingListingBefore,
                    request.quantity(), "未验收数量不计入验收合格待上架库存，不能上架");
        }
        if (acceptedQualified <= 0) {
            throw listingError("BATCH_NO_QUALIFIED_GOODS",
                    "批次 " + batch.shipmentBatchId() + "（" + batch.warehouseName() + "）已验收合格 0 个、残次 "
                            + defectiveTotal + " 个、待上架 0 个；残次品不能上架，只保留在残次品库存桶。"
                            + "未写入上架记录，未改变库存余额或流水。",
                    batch, batchReceived, acceptedQualified, defectiveTotal, listedBefore, pendingListingBefore,
                    request.quantity(), "残次品不能上架");
        }
        if (pendingListingBefore <= 0) {
            throw listingError("BATCH_ALREADY_LISTED",
                    "批次 " + batch.shipmentBatchId() + "（" + batch.warehouseName() + "）验收合格 " + acceptedQualified
                            + " 个已全部上架（已上架 " + listedBefore + " 个），待上架 0 个，不能重复上架；"
                            + "未写入上架记录，未改变库存余额或流水。残次 " + defectiveTotal + " 个仍在残次品库存桶。",
                    batch, batchReceived, acceptedQualified, defectiveTotal, listedBefore, pendingListingBefore,
                    request.quantity(), "待上架为 0");
        }
        if (request.quantity() > pendingListingBefore) {
            throw listingError("BATCH_LISTING_EXCEEDED",
                    "仓库上架被拒绝：批次 " + batch.shipmentBatchId() + "（" + batch.warehouseName() + "）验收合格 "
                            + acceptedQualified + " 个，已上架 " + listedBefore + " 个，待上架 " + pendingListingBefore
                            + " 个（其中残次 " + defectiveTotal + " 个不能上架）；本次请求 " + request.quantity()
                            + " 个超过可上架数量。未写入上架记录，未改变库存余额或流水、店铺状态或已验收成本。",
                    batch, batchReceived, acceptedQualified, defectiveTotal, listedBefore, pendingListingBefore,
                    request.quantity(), "超过待上架数量或试图上架残次品");
        }
        int pendingListingBalance = listingRepository.pendingListingBalanceBySkuAndWarehouse(
                batch.skuCode(), batch.warehouseId());
        if (request.quantity() > pendingListingBalance) {
            throw listingError("PENDING_LISTING_BALANCE_EXCEEDED",
                    "仓库 " + batch.warehouseName() + " 的 " + batch.skuCode() + " 验收合格待上架库存桶余额为 "
                            + pendingListingBalance + " 个，本次请求 " + request.quantity()
                            + " 个超过本仓待上架余额；未写入上架记录，未改变库存余额或流水。",
                    batch, batchReceived, acceptedQualified, defectiveTotal, listedBefore, pendingListingBefore,
                    request.quantity(), "超过本仓待上架库存桶余额");
        }

        OffsetDateTime now = clock.now();
        long sequence = listingRepository.nextListingSequence();
        String listingId = String.format("LST-%04d", sequence);
        int sellableBefore = storeRepository.sumSellable(batch.skuCode());
        int sellableAfter = sellableBefore + request.quantity();
        int pendingListingAfter = pendingListingBefore - request.quantity();
        int listedAfter = listedBefore + request.quantity();

        // 首次上架使主推 SKU 全仓可卖库存由 0 变正：写入一条 INVENTORY_RECOVERED，后续不重复。
        StoreRepository.StoreRow primaryStore = storeRepository.findPrimaryStore().orElse(null);
        Long storeRecoveryEventId = null;
        StoreEventView storeRecoveryEvent = null;
        if (primaryStore != null && primaryStore.mainSkuCode().equals(batch.skuCode())
                && sellableBefore == 0 && sellableAfter > 0
                && !listingRepository.recoveryEventExists(primaryStore.storeId(), batch.skuCode())) {
            String eventNote = "首次上架恢复可售：仓库 " + batch.warehouseName() + " 把采购单 "
                    + batch.purchaseOrderId() + " 的验收合格 " + request.quantity() + " 个上架（上架单 " + listingId
                    + "），全仓可卖库存由 0 变为 " + sellableAfter + " 个；店铺只读展示，不占用、不扣减库存。";
            long eventId = listingRepository.insertRecoveryEvent(primaryStore.storeId(), batch.skuCode(),
                    STORE_EVENT_INVENTORY_RECOVERED, now, sellableAfter, STORE_EVENT_SOURCE,
                    DataSourceKinds.WAREHOUSE_LISTING_ACTION, eventNote);
            storeRecoveryEventId = eventId;
            storeRecoveryEvent = new StoreEventView(
                    eventId,
                    STORE_EVENT_INVENTORY_RECOVERED,
                    "库存恢复",
                    formatTime(now),
                    sellableAfter,
                    STORE_EVENT_SOURCE,
                    DataSourceKinds.WAREHOUSE_LISTING_ACTION,
                    DataSourceKinds.label(DataSourceKinds.WAREHOUSE_LISTING_ACTION),
                    eventNote);
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", batch.purchaseOrderId());
        details.put("listingId", listingId);
        details.put("listingNo", listingId);
        details.put("shipmentBatchId", batch.shipmentBatchId());
        details.put("shipmentBatchNo", batch.shipmentBatchNo());
        details.put("lineId", batch.lineId());
        details.put("lineNo", batch.lineNo());
        details.put("skuCode", batch.skuCode());
        details.put("skuName", batch.skuName());
        details.put("warehouseId", batch.warehouseId());
        details.put("warehouseName", batch.warehouseName());
        details.put("listedQuantity", request.quantity());
        details.put("batchAcceptedQualifiedQuantity", acceptedQualified);
        details.put("batchDefectiveQuantity", defectiveTotal);
        details.put("batchListedBeforeQuantity", listedBefore);
        details.put("batchListedAfterQuantity", listedAfter);
        details.put("batchPendingListingBeforeQuantity", pendingListingBefore);
        details.put("batchPendingListingAfterQuantity", pendingListingAfter);
        details.put("sellableBeforeQuantity", sellableBefore);
        details.put("sellableAfterQuantity", sellableAfter);
        details.put("storeRecoveryEventId", storeRecoveryEventId);
        details.put("status", WarehouseAcceptanceViews.LISTING_STATUS_LISTED);
        details.put("statusLabel", WarehouseAcceptanceViews.LISTING_STATUS_LABEL);
        details.put("operatorId", context.operator().id());
        details.put("operatorName", context.operator().name());
        details.put("operatorRole", context.role().name());
        details.put("dataSource", DataSourceKinds.WAREHOUSE_LISTING_ACTION);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.WAREHOUSE_LISTING_ACTION));
        details.put("doesNotWrite", List.of("DEFECTIVE_INVENTORY", "ACCEPTED_COST", "PREPAYMENT", "REFUND",
                "PURCHASE_ORDER_CLOSED", "STORE_OCCUPATION"));
        String summary = "仓库 " + context.operator().name() + "（" + context.role().getLabel() + "）在"
                + batch.warehouseName() + "上架：上架单 " + listingId + "，采购单 " + batch.purchaseOrderId()
                + "，批次 " + batch.shipmentBatchId() + "，把验收合格待上架 " + request.quantity()
                + " 个转为同仓可卖库存（PENDING_LISTING → SELLABLE）；批次已上架 " + listedAfter + " 个、待上架 "
                + pendingListingAfter + " 个；本 SKU 全仓可卖库存 " + sellableBefore + " → " + sellableAfter + " 个"
                + (storeRecoveryEventId == null ? "，不重复写店铺恢复事件" : "，首次触发店铺库存恢复事件 #" + storeRecoveryEventId)
                + "；不改变残次品、已验收成本或预付款，店铺不占用、不扣减库存。";
        long auditEventId = auditService.record(context, ACTION_WAREHOUSE_LISTING_RECORDED, "SHIPMENT_BATCH",
                batch.shipmentBatchId(), summary, details, DataSourceKinds.WAREHOUSE_LISTING_ACTION);

        // T13：店铺恢复是独立主线事实，追加一条只读审计事件（与现有店铺恢复事件同事务、同来源），
        // 供采购单详情与全局统一时间线完整展示；不改变任何业务状态或既有语义。
        if (storeRecoveryEventId != null && primaryStore != null) {
            Map<String, Object> recoveryDetails = new LinkedHashMap<>();
            recoveryDetails.put("storeId", primaryStore.storeId());
            recoveryDetails.put("storeName", primaryStore.name());
            recoveryDetails.put("purchaseOrderId", batch.purchaseOrderId());
            recoveryDetails.put("skuCode", batch.skuCode());
            recoveryDetails.put("skuName", batch.skuName());
            recoveryDetails.put("listingId", listingId);
            recoveryDetails.put("listingNo", listingId);
            recoveryDetails.put("shipmentBatchId", batch.shipmentBatchId());
            recoveryDetails.put("lineId", batch.lineId());
            recoveryDetails.put("lineNo", batch.lineNo());
            recoveryDetails.put("warehouseId", batch.warehouseId());
            recoveryDetails.put("warehouseName", batch.warehouseName());
            recoveryDetails.put("storeRecoveryEventId", storeRecoveryEventId);
            recoveryDetails.put("storeEventType", STORE_EVENT_INVENTORY_RECOVERED);
            recoveryDetails.put("statusBefore", "OUT_OF_STOCK");
            recoveryDetails.put("statusBeforeLabel", "断货");
            recoveryDetails.put("statusAfter", "ON_SALE");
            recoveryDetails.put("statusAfterLabel", "在售");
            recoveryDetails.put("sellableBeforeQuantity", sellableBefore);
            recoveryDetails.put("sellableAfterQuantity", sellableAfter);
            recoveryDetails.put("listedQuantity", request.quantity());
            recoveryDetails.put("operatorId", context.operator().id());
            recoveryDetails.put("operatorName", context.operator().name());
            recoveryDetails.put("operatorRole", context.role().name());
            recoveryDetails.put("dataSource", DataSourceKinds.WAREHOUSE_LISTING_ACTION);
            recoveryDetails.put("dataSourceLabel",
                    DataSourceKinds.label(DataSourceKinds.WAREHOUSE_LISTING_ACTION));
            recoveryDetails.put("doesNotWrite", List.of("STORE_OCCUPATION", "STOCK_DEDUCTION",
                    "ACCEPTED_COST", "PREPAYMENT", "REFUND"));
            String recoverySummary = "仓库 " + context.operator().name() + "（" + context.role().getLabel() + "）在"
                    + batch.warehouseName() + "上架（上架单 " + listingId + "），首次使模拟店铺 "
                    + primaryStore.storeId() + " 主推 SKU " + batch.skuCode() + " 全仓可卖库存由 " + sellableBefore
                    + " 变为 " + sellableAfter + " 个，店铺由断货变为在售；写入店铺库存恢复事件 #"
                    + storeRecoveryEventId + "（来源 " + STORE_EVENT_SOURCE
                    + "）；店铺只读展示，不占用、不扣减库存，不改变已验收成本或预付款。";
            auditService.record(context, "STORE_INVENTORY_RECOVERED", "STORE", primaryStore.storeId(),
                    recoverySummary, recoveryDetails, DataSourceKinds.WAREHOUSE_LISTING_ACTION);
        }

        WarehouseListingRepository.ListingRow listingRow = new WarehouseListingRepository.ListingRow(
                0L,
                listingId,
                listingId,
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
                WarehouseAcceptanceViews.LISTING_STATUS_LISTED,
                DataSourceKinds.WAREHOUSE_LISTING_ACTION,
                now,
                context.operator().id(),
                context.operator().name(),
                context.role().name(),
                auditEventId,
                storeRecoveryEventId);
        listingRepository.insertListing(listingRow);

        listingRepository.addInventoryBalance(batch.skuCode(), batch.warehouseId(), "PENDING_LISTING",
                -request.quantity(), now, DataSourceKinds.WAREHOUSE_LISTING_ACTION);
        listingRepository.insertInventoryMovement(now, batch.skuCode(), batch.warehouseId(),
                "PENDING_LISTING", -request.quantity(),
                WarehouseAcceptanceViews.REASON_LISTED_OUT_OF_PENDING,
                WarehouseAcceptanceViews.LISTING_RELATED_OBJECT_TYPE, listingId,
                "上架单 " + listingId + "：" + batch.warehouseName() + "把验收合格待上架 " + request.quantity()
                        + " 个转出（同一仓库转为可卖库存）",
                context.operator().id(), WarehouseAcceptanceViews.LISTING_MOVEMENT_SOURCE,
                DataSourceKinds.WAREHOUSE_LISTING_ACTION);
        listingRepository.addInventoryBalance(batch.skuCode(), batch.warehouseId(), "SELLABLE",
                request.quantity(), now, DataSourceKinds.WAREHOUSE_LISTING_ACTION);
        listingRepository.insertInventoryMovement(now, batch.skuCode(), batch.warehouseId(),
                "SELLABLE", request.quantity(),
                WarehouseAcceptanceViews.REASON_LISTED_SELLABLE,
                WarehouseAcceptanceViews.LISTING_RELATED_OBJECT_TYPE, listingId,
                "上架单 " + listingId + "：" + batch.warehouseName() + "可卖库存增加 " + request.quantity()
                        + " 个（来自验收合格待上架，同一仓库内转移）；店铺只读展示，不占用、不扣减库存",
                context.operator().id(), WarehouseAcceptanceViews.LISTING_MOVEMENT_SOURCE,
                DataSourceKinds.WAREHOUSE_LISTING_ACTION);

        // T12：上架常是最后一个关闭条件（全部验收合格量完成上架）；统一在同一事务内评估并自动关闭。
        closeService.closeIfEligible(context, batch.purchaseOrderId(), "RECORD_WAREHOUSE_LISTING");
        PurchaseOrderDetailView purchaseOrder = purchaseOrderService.detail(batch.purchaseOrderId());
        WarehouseReceiptWorklistView worklist = receiptService.worklist(batch.warehouseId());
        WarehouseReceiptBatchView batchView = worklist.batches().stream()
                .filter(item -> batch.shipmentBatchId().equals(item.shipmentBatchId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("上架后无法读取批次：" + batch.shipmentBatchId()));
        WarehouseListingView listingView = worklist.listings().stream()
                .filter(item -> listingId.equals(item.listingId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("上架后无法读取上架记录：" + listingId));

        String message = "已确认上架：上架单 " + listingId + "，批次 " + batch.shipmentBatchId() + "，"
                + batch.warehouseName() + "，本次上架 " + request.quantity() + " 个（验收合格待上架转为同仓可卖库存）；"
                + "批次累计已上架 " + listedAfter + " 个、待上架 " + pendingListingAfter + " 个；全仓可卖库存 "
                + sellableBefore + " → " + sellableAfter + " 个"
                + (storeRecoveryEventId == null
                ? "；店铺已在此前恢复，本次不重复写恢复事件"
                : "；首次触发店铺库存恢复事件（可卖 " + sellableAfter + " 个），店铺由断货变为在售")
                + "；未改变残次品、已验收成本或预付款，店铺不占用、不扣减库存。"
                + (purchaseOrder.closed()
                ? "本次上架后全部关闭条件均已满足，采购单 " + batch.purchaseOrderId()
                + " 已自动关闭（终态），关闭后所有写入拒绝。"
                : "");
        return new WarehouseListingActionResult(purchaseOrder, batchView, listingView, storeRecoveryEvent,
                worklist, auditEventId, message);
    }

    private ApiException listingError(String code, String message, BatchRow batch, int batchReceived,
                                      int acceptedQualified, int defective, int listedBefore, int pendingBefore,
                                      int requestedQuantity, String reason) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", batch.purchaseOrderId());
        details.put("shipmentBatchId", batch.shipmentBatchId());
        details.put("warehouseId", batch.warehouseId());
        details.put("warehouseName", batch.warehouseName());
        details.put("batchReceivedQuantity", batchReceived);
        details.put("batchAcceptedQualifiedQuantity", acceptedQualified);
        details.put("batchDefectiveQuantity", defective);
        details.put("batchListedBeforeQuantity", listedBefore);
        details.put("batchPendingListingQuantity", pendingBefore);
        details.put("requestedQuantity", requestedQuantity);
        details.put("reason", reason);
        return new ApiException(HttpStatus.CONFLICT, ErrorCategory.BUSINESS_STATE, code, message, details);
    }

    private void requireWarehouseRole(OperatorContext context, String path) {
        if (context.role() != Role.WAREHOUSE) {
            auditService.recordPermissionDeniedAction(context, "RECORD_WAREHOUSE_LISTING", "POST", path,
                    "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden("仓库上架只能由仓库角色在当前仓库上下文执行；当前角色「"
                    + context.role().getLabel() + "」无权操作。老板和店铺为只读角色，采购与财务不能代替仓库上架，"
                    + "只能只读查看待上架、上架可卖与残次品数量。");
        }
    }

    /**
     * 解析上架请求：只接受当前仓库上下文 warehouseId 与本次上架数量 quantity；
     * 库存余额、累计量、可卖/待上架结果、店铺恢复事件等字段一律拒绝（422）。
     */
    private ListingRequest parseListingRequest(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ApiException.input("INVALID_REQUEST_BODY", "请求体必须是 JSON 对象。", null);
        }
        Set<String> allowed = Set.of("warehouseId", "quantity");
        for (String field : fieldNames(body)) {
            if (!allowed.contains(field)) {
                throw ApiException.input("CLIENT_RESULT_NOT_ACCEPTED",
                        "库存余额、累计数量、可卖/待上架结果、店铺恢复事件与阶段由服务端按事实计算，"
                                + "不接受客户端提交（字段 " + field + "）。",
                        Map.of("field", field));
            }
        }
        if (!body.has("warehouseId") || body.get("warehouseId").isNull()
                || !body.get("warehouseId").isTextual()) {
            throw ApiException.input("WAREHOUSE_CONTEXT_REQUIRED",
                    "必须提供当前仓库上下文 warehouseId（例如 WH-SZ 或 WH-YW），且必须是字符串。",
                    Map.of("field", "warehouseId"));
        }
        String warehouseId = body.get("warehouseId").asText().trim();
        if (warehouseId.isEmpty() || warehouseId.length() > 40) {
            throw ApiException.input("INVALID_WAREHOUSE_CONTEXT",
                    "当前仓库上下文 warehouseId 不能为空且不能超过 40 个字符。",
                    Map.of("field", "warehouseId"));
        }
        JsonNode quantityNode = body.get("quantity");
        if (quantityNode == null || quantityNode.isNull() || !quantityNode.isIntegralNumber()
                || !quantityNode.canConvertToInt()) {
            throw ApiException.input("INVALID_LISTING_QUANTITY",
                    "本次上架数量 quantity 必须是 1 到 " + MAX_QUANTITY + " 之间的正整数（不能为小数、字符串或负数）。",
                    Map.of("field", "quantity", "min", 1, "max", MAX_QUANTITY));
        }
        int quantity = quantityNode.intValue();
        if (quantity < 1 || quantity > MAX_QUANTITY) {
            throw ApiException.input("INVALID_LISTING_QUANTITY",
                    "本次上架数量 quantity 必须是 1 到 " + MAX_QUANTITY + " 之间的正整数（不能为负数或超过上限）。",
                    Map.of("field", "quantity", "min", 1, "max", MAX_QUANTITY, "value", quantity));
        }
        return new ListingRequest(warehouseId, quantity);
    }

    private static List<String> fieldNames(JsonNode body) {
        List<String> fields = new ArrayList<>();
        body.fieldNames().forEachRemaining(fields::add);
        return fields;
    }

    private static String formatTime(OffsetDateTime value) {
        return TimeSupport.format(value.atZoneSameInstant(TimeSupport.SHANGHAI).toOffsetDateTime());
    }

    private record ListingRequest(String warehouseId, int quantity) {
    }
}
