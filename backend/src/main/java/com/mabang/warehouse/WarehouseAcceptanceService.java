package com.mabang.warehouse;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.audit.AuditService;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.common.DemoClock;
import com.mabang.common.ErrorCategory;
import com.mabang.identity.OperatorContext;
import com.mabang.identity.Role;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderDetailView;
import com.mabang.purchase.PurchaseOrderCloseService;
import com.mabang.purchase.PurchaseOrderRepository;
import com.mabang.purchase.PurchaseOrderRepository.LineRow;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.PurchaseOrderService;
import com.mabang.warehouse.WarehouseAcceptanceRepository.AcceptanceRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseReceiptDtos.DiscrepancyItemView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseAcceptanceActionResult;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseAcceptanceView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseReceiptBatchView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseReceiptWorklistView;
import com.mabang.warehouse.WarehouseReceiptRepository.BatchRow;
import com.mabang.warehouse.WarehouseReceiptRepository.WarehouseRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * T9 仓库验收、残次与已验收成本。
 * <ul>
 *   <li>只有仓库角色可以在当前仓库上下文内验收发往本仓的实收批次；其他角色 403，错误仓库上下文 403。</li>
 *   <li>每次验收录入本次验收合格量与残次品量，二者均为非负整数、合计为正，且不得超过该批次尚未验收的实收量；
 *       非法输入 422、超出待验收量/错误状态 409，失败请求不产生任何副作用。</li>
 *   <li>验收合格只进入本仓 PENDING_LISTING 库存桶，残次只进入本仓 DEFECTIVE 库存桶，各写一条不可变库存流水；
 *       不写 SELLABLE，不触发店铺恢复事件，不改变预付款。</li>
 *   <li>残次自动生成一条待处理（PENDING）的 DAMAGED 差异，数量 = 本次残次品量；T9 不退款、不取消、不补发、不关闭。</li>
 *   <li>已验收成本只按验收合格量 × 采购行冻结单价确认，由服务端派生，不接受客户端提交。</li>
 * </ul>
 */
@Service
public class WarehouseAcceptanceService {

    public static final int MAX_QUANTITY = 1_000_000;
    public static final String ACTION_ACCEPTANCE_RECORDED = "WAREHOUSE_ACCEPTANCE_RECORDED";
    public static final String ACTION_DAMAGED_DISCREPANCY_CREATED = "DAMAGED_DISCREPANCY_CREATED";
    public static final String ACCEPTANCE_STATUS_ACCEPTED = "ACCEPTED";

    private final WarehouseReceiptRepository receiptRepository;
    private final WarehouseAcceptanceRepository acceptanceRepository;
    private final WarehouseReceiptService receiptService;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderService purchaseOrderService;
    private final PurchaseOrderCloseService closeService;
    private final AuditService auditService;
    private final DemoClock clock;
    private final TransactionTemplate transactionTemplate;

    public WarehouseAcceptanceService(WarehouseReceiptRepository receiptRepository,
                                      WarehouseAcceptanceRepository acceptanceRepository,
                                      WarehouseReceiptService receiptService,
                                      PurchaseOrderRepository purchaseOrderRepository,
                                      PurchaseOrderService purchaseOrderService,
                                      PurchaseOrderCloseService closeService,
                                      AuditService auditService,
                                      DemoClock clock,
                                      PlatformTransactionManager transactionManager) {
        this.receiptRepository = receiptRepository;
        this.acceptanceRepository = acceptanceRepository;
        this.receiptService = receiptService;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.purchaseOrderService = purchaseOrderService;
        this.closeService = closeService;
        this.auditService = auditService;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public WarehouseAcceptanceActionResult recordAcceptance(OperatorContext context, String shipmentBatchId,
                                                            JsonNode body, String path) {
        requireWarehouseRole(context, path);
        AcceptanceRequest request = parseAcceptanceRequest(body);
        BatchRow batch = receiptRepository.findBatch(shipmentBatchId)
                .orElseThrow(() -> ApiException.notFound("未找到发货批次：" + shipmentBatchId + "，不能录入验收结果。"));
        WarehouseRow warehouse = receiptRepository.findWarehouse(request.warehouseId())
                .orElseThrow(() -> ApiException.input("UNKNOWN_WAREHOUSE",
                        "未找到仓库：" + request.warehouseId() + "，不能作为当前仓库上下文录入验收。",
                        Map.of("warehouseId", request.warehouseId())));
        if (!batch.warehouseId().equals(warehouse.warehouseId())) {
            auditService.recordPermissionDeniedAction(context, "RECORD_WAREHOUSE_ACCEPTANCE", "POST", path,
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
                            + "（" + batch.warehouseId() + "）不一致；当前仓库上下文无权验收其他仓库的批次。"
                            + "请切换到" + batch.warehouseName() + "上下文后再操作。",
                    details);
        }
        WarehouseAcceptanceActionResult result = transactionTemplate.execute(status ->
                recordAcceptanceInTransaction(context, batch, request));
        if (result == null) {
            throw new IllegalStateException("仓库验收事务未返回结果");
        }
        return result;
    }

    private WarehouseAcceptanceActionResult recordAcceptanceInTransaction(OperatorContext context, BatchRow batch,
                                                                          AcceptanceRequest request) {
        // 锁定采购单以串行化同一采购单的并发实收/验收，避免多个请求共同突破批次未验收量。
        OrderRow order = purchaseOrderRepository.lockOrder(batch.purchaseOrderId())
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + batch.purchaseOrderId() + "。"));
        if (order.closedAt() != null) {
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + batch.purchaseOrderId() + " 已关闭，不能录入验收；关闭后所有发货、收货、验收、"
                            + "上架、差异处理和退款写入都拒绝。");
        }

        int batchReceivedBefore = receiptRepository.receivedQuantityByBatch(batch.shipmentBatchId());
        int acceptedBefore = acceptanceRepository.acceptedTotalByBatch(batch.shipmentBatchId());
        int pendingBefore = Math.max(0, batchReceivedBefore - acceptedBefore);
        if (batchReceivedBefore <= 0) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("purchaseOrderId", batch.purchaseOrderId());
            details.put("shipmentBatchId", batch.shipmentBatchId());
            details.put("batchReceivedQuantity", 0);
            details.put("requestedQualifiedQuantity", request.qualifiedQuantity());
            details.put("requestedDefectiveQuantity", request.defectiveQuantity());
            throw new ApiException(HttpStatus.CONFLICT, ErrorCategory.BUSINESS_STATE,
                    "BATCH_NOT_RECEIVED",
                    "批次 " + batch.shipmentBatchId() + "（" + batch.warehouseName()
                            + "）尚未由仓库确认实收，不能验收；请先确认实收，再按实收未验收数量录入验收合格与残次。"
                            + "未写入验收记录，未产生库存、成本或差异副作用。",
                    details);
        }
        if (pendingBefore <= 0) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("purchaseOrderId", batch.purchaseOrderId());
            details.put("shipmentBatchId", batch.shipmentBatchId());
            details.put("batchReceivedQuantity", batchReceivedBefore);
            details.put("batchAcceptedQuantity", acceptedBefore);
            details.put("batchPendingAcceptanceQuantity", 0);
            details.put("requestedQualifiedQuantity", request.qualifiedQuantity());
            details.put("requestedDefectiveQuantity", request.defectiveQuantity());
            throw new ApiException(HttpStatus.CONFLICT, ErrorCategory.BUSINESS_STATE,
                    "BATCH_ALREADY_ACCEPTED",
                    "批次 " + batch.shipmentBatchId() + "（" + batch.warehouseName() + "）实收 "
                            + batchReceivedBefore + " 个已全部验收，待验收数量为 0，不能继续验收；"
                            + "未写入验收记录，未产生库存、成本或差异副作用。",
                    details);
        }
        long requestedTotal = (long) request.qualifiedQuantity() + request.defectiveQuantity();
        if (requestedTotal > pendingBefore) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("purchaseOrderId", batch.purchaseOrderId());
            details.put("shipmentBatchId", batch.shipmentBatchId());
            details.put("batchReceivedQuantity", batchReceivedBefore);
            details.put("batchAcceptedQuantity", acceptedBefore);
            details.put("batchPendingAcceptanceQuantity", pendingBefore);
            details.put("requestedQualifiedQuantity", request.qualifiedQuantity());
            details.put("requestedDefectiveQuantity", request.defectiveQuantity());
            details.put("requestedTotalQuantity", requestedTotal);
            throw new ApiException(HttpStatus.CONFLICT, ErrorCategory.BUSINESS_STATE,
                    "BATCH_ACCEPTANCE_EXCEEDED",
                    "仓库验收被拒绝：批次 " + batch.shipmentBatchId() + "（" + batch.warehouseName()
                            + "）已实收 " + batchReceivedBefore + " 个，已验收 " + acceptedBefore
                            + " 个，待验收 " + pendingBefore + " 个；本次验收合格 " + request.qualifiedQuantity()
                            + " 个 + 残次 " + request.defectiveQuantity() + " 个 = " + requestedTotal
                            + " 个超过该批次未验收量。未写入验收记录，未增加库存、已验收成本或差异。",
                    details);
        }

        LineRow line = purchaseOrderRepository.findLines(batch.purchaseOrderId()).stream()
                .filter(item -> item.lineId() == batch.lineId())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("验收批次缺少采购行：" + batch.lineId()));
        BigDecimal unitPrice = line.unitPrice();
        BigDecimal acceptedCostDelta = unitPrice.multiply(BigDecimal.valueOf(request.qualifiedQuantity()))
                .setScale(2, RoundingMode.HALF_UP);
        int acceptedTotal = (int) requestedTotal;
        int acceptedAfter = acceptedBefore + acceptedTotal;
        int pendingAfter = Math.max(0, batchReceivedBefore - acceptedAfter);
        long sequence = acceptanceRepository.nextAcceptanceSequence();
        String acceptanceId = String.format("ACC-%04d", sequence);
        String discrepancyId = null;
        String damagedDiscrepancyId = null;
        if (request.defectiveQuantity() > 0) {
            long discrepancySequence = acceptanceRepository.nextDiscrepancySequence();
            discrepancyId = String.format("DIFF-%04d", discrepancySequence);
            damagedDiscrepancyId = discrepancyId;
        }
        OffsetDateTime now = clock.now();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", batch.purchaseOrderId());
        details.put("acceptanceId", acceptanceId);
        details.put("acceptanceNo", acceptanceId);
        details.put("shipmentBatchId", batch.shipmentBatchId());
        details.put("shipmentBatchNo", batch.shipmentBatchNo());
        details.put("lineId", batch.lineId());
        details.put("lineNo", batch.lineNo());
        details.put("skuCode", batch.skuCode());
        details.put("warehouseId", batch.warehouseId());
        details.put("warehouseName", batch.warehouseName());
        details.put("acceptedQualifiedQuantity", request.qualifiedQuantity());
        details.put("defectiveQuantity", request.defectiveQuantity());
        details.put("acceptedQuantity", acceptedTotal);
        details.put("batchReceivedQuantity", batchReceivedBefore);
        details.put("batchAcceptedBeforeQuantity", acceptedBefore);
        details.put("batchAcceptedAfterQuantity", acceptedAfter);
        details.put("batchPendingAcceptanceAfterQuantity", pendingAfter);
        details.put("unitPrice", WarehouseAcceptanceViews.formatMoney(unitPrice));
        details.put("acceptedCostDelta", WarehouseAcceptanceViews.formatMoney(acceptedCostDelta));
        details.put("acceptedCostBasis", "验收合格量 " + request.qualifiedQuantity() + " × 冻结单价 ¥"
                + WarehouseAcceptanceViews.formatMoney(unitPrice) + "；残次品与未验收不计入成本");
        if (damagedDiscrepancyId != null) {
            details.put("damagedDiscrepancyId", damagedDiscrepancyId);
            details.put("damagedDiscrepancyQuantity", request.defectiveQuantity());
            details.put("damagedDiscrepancyStatus", WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING);
        }
        details.put("status", ACCEPTANCE_STATUS_ACCEPTED);
        details.put("statusLabel", WarehouseAcceptanceViews.ACCEPTANCE_STATUS_LABEL);
        details.put("operatorId", context.operator().id());
        details.put("operatorName", context.operator().name());
        details.put("operatorRole", context.role().name());
        details.put("dataSource", DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION));
        details.put("doesNotWrite", List.of("SELLABLE_INVENTORY", "STORE_RECOVERY_EVENT", "PREPAYMENT", "REFUND",
                "PURCHASE_ORDER_CLOSED"));
        String summary = "仓库 " + context.operator().name() + "（" + context.role().getLabel()
                + "）在" + batch.warehouseName() + "录入验收：验收单 " + acceptanceId + "，采购单 "
                + batch.purchaseOrderId() + "，批次 " + batch.shipmentBatchId() + "，本次验收合格 "
                + request.qualifiedQuantity() + " 个、残次 " + request.defectiveQuantity() + " 个；批次已验收 "
                + acceptedAfter + " 个、待验收 " + pendingAfter + " 个；验收合格进入待上架库存桶，残次进入残次品库存桶"
                + (damagedDiscrepancyId == null ? "" : "并生成待处理到货破损差异 " + damagedDiscrepancyId + "（"
                + request.defectiveQuantity() + " 个）")
                + "；不写可卖库存、不触发店铺恢复、不改变预付款。";
        long auditEventId = auditService.record(context, ACTION_ACCEPTANCE_RECORDED, "SHIPMENT_BATCH",
                batch.shipmentBatchId(), summary, details, DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION);

        AcceptanceRow acceptanceRow = new AcceptanceRow(
                0L,
                acceptanceId,
                acceptanceId,
                batch.purchaseOrderId(),
                batch.lineId(),
                batch.lineNo(),
                batch.skuCode(),
                batch.skuName(),
                batch.shipmentBatchId(),
                batch.shipmentBatchNo(),
                batch.warehouseId(),
                batch.warehouseName(),
                request.qualifiedQuantity(),
                request.defectiveQuantity(),
                ACCEPTANCE_STATUS_ACCEPTED,
                DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION,
                now,
                context.operator().id(),
                context.operator().name(),
                context.role().name(),
                auditEventId);
        acceptanceRepository.insertAcceptance(acceptanceRow);

        if (request.qualifiedQuantity() > 0) {
            acceptanceRepository.addInventoryBalance(batch.skuCode(), batch.warehouseId(), "PENDING_LISTING",
                    request.qualifiedQuantity(), now, DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION);
            acceptanceRepository.insertInventoryMovement(now, batch.skuCode(), batch.warehouseId(),
                    "PENDING_LISTING", request.qualifiedQuantity(),
                    WarehouseAcceptanceViews.REASON_ACCEPTED_QUALIFIED,
                    WarehouseAcceptanceViews.RELATED_OBJECT_TYPE, acceptanceId,
                    "验收合格 " + request.qualifiedQuantity() + " 个进入" + batch.warehouseName()
                            + "验收合格待上架库存桶（上架由仓库在本仓转为可卖库存）",
                    context.operator().id(), WarehouseAcceptanceViews.MOVEMENT_SOURCE,
                    DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION);
        }
        if (request.defectiveQuantity() > 0) {
            acceptanceRepository.addInventoryBalance(batch.skuCode(), batch.warehouseId(), "DEFECTIVE",
                    request.defectiveQuantity(), now, DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION);
            acceptanceRepository.insertInventoryMovement(now, batch.skuCode(), batch.warehouseId(),
                    "DEFECTIVE", request.defectiveQuantity(),
                    WarehouseAcceptanceViews.REASON_ACCEPTED_DEFECTIVE,
                    WarehouseAcceptanceViews.RELATED_OBJECT_TYPE, acceptanceId,
                    "验收残次 " + request.defectiveQuantity() + " 个进入" + batch.warehouseName()
                            + "残次品库存桶，并生成待处理到货破损差异 " + damagedDiscrepancyId,
                    context.operator().id(), WarehouseAcceptanceViews.MOVEMENT_SOURCE,
                    DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION);

            Map<String, Object> discrepancyDetails = new LinkedHashMap<>();
            discrepancyDetails.put("purchaseOrderId", batch.purchaseOrderId());
            discrepancyDetails.put("discrepancyId", damagedDiscrepancyId);
            discrepancyDetails.put("discrepancyType", WarehouseAcceptanceViews.DISCREPANCY_TYPE_DAMAGED);
            discrepancyDetails.put("quantity", request.defectiveQuantity());
            discrepancyDetails.put("unitPrice", WarehouseAcceptanceViews.formatMoney(unitPrice));
            discrepancyDetails.put("amount", WarehouseAcceptanceViews.formatMoney(
                    unitPrice.multiply(BigDecimal.valueOf(request.defectiveQuantity()))
                            .setScale(2, RoundingMode.HALF_UP)));
            discrepancyDetails.put("warehouseId", batch.warehouseId());
            discrepancyDetails.put("warehouseName", batch.warehouseName());
            discrepancyDetails.put("shipmentBatchId", batch.shipmentBatchId());
            discrepancyDetails.put("sourceAcceptanceId", acceptanceId);
            discrepancyDetails.put("status", WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING);
            discrepancyDetails.put("createdAutomatically", true);
            discrepancyDetails.put("operatorId", context.operator().id());
            discrepancyDetails.put("operatorName", context.operator().name());
            discrepancyDetails.put("operatorRole", context.role().name());
            discrepancyDetails.put("dataSource", DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION);
            discrepancyDetails.put("dataSourceLabel",
                    DataSourceKinds.label(DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION));
            String discrepancySummary = "验收残次自动生成待处理到货破损差异 " + damagedDiscrepancyId + "：采购单 "
                    + batch.purchaseOrderId() + "，批次 " + batch.shipmentBatchId() + "，" + batch.warehouseName()
                    + "，数量 " + request.defectiveQuantity() + " 个，来源验收 " + acceptanceId
                    + "；仅创建待处理记录，不退款、不取消、不补发；待采购在采购单详情处理为「退款、不补发」（T11）。";
            long discrepancyAuditEventId = auditService.record(context, ACTION_DAMAGED_DISCREPANCY_CREATED,
                    "DISCREPANCY_ITEM", damagedDiscrepancyId, discrepancySummary, discrepancyDetails,
                    DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION);
            DiscrepancyRow discrepancyRow = new DiscrepancyRow(
                    0L,
                    damagedDiscrepancyId,
                    damagedDiscrepancyId,
                    batch.purchaseOrderId(),
                    batch.lineId(),
                    batch.lineNo(),
                    batch.skuCode(),
                    batch.skuName(),
                    batch.shipmentBatchId(),
                    batch.shipmentBatchNo(),
                    batch.warehouseId(),
                    batch.warehouseName(),
                    WarehouseAcceptanceViews.DISCREPANCY_TYPE_DAMAGED,
                    request.defectiveQuantity(),
                    unitPrice,
                    "CNY",
                    WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING,
                    acceptanceId,
                    DataSourceKinds.WAREHOUSE_ACCEPTANCE_ACTION,
                    now,
                    context.operator().id(),
                    context.operator().name(),
                    context.role().name(),
                    discrepancyAuditEventId,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
            acceptanceRepository.insertDiscrepancy(discrepancyRow);
        }

        // T12：统一评估关闭条件（验收通常不会直接满足，但最后动作也可能由任何受支持写入触发）。
        closeService.closeIfEligible(context, batch.purchaseOrderId(), "RECORD_WAREHOUSE_ACCEPTANCE");
        PurchaseOrderDetailView purchaseOrder = purchaseOrderService.detail(batch.purchaseOrderId());
        WarehouseReceiptWorklistView worklist = receiptService.worklist(batch.warehouseId());
        WarehouseReceiptBatchView batchView = worklist.batches().stream()
                .filter(item -> batch.shipmentBatchId().equals(item.shipmentBatchId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("验收后无法读取批次：" + batch.shipmentBatchId()));
        AcceptanceRow savedAcceptance = acceptanceRepository.findAcceptance(acceptanceId)
                .orElseThrow(() -> new IllegalStateException("验收后无法读取验收记录：" + acceptanceId));
        WarehouseAcceptanceView acceptanceView = WarehouseAcceptanceViews.toAcceptanceView(savedAcceptance);
        DiscrepancyItemView createdDiscrepancy = null;
        if (damagedDiscrepancyId != null) {
            String finalDiscrepancyId = damagedDiscrepancyId;
            createdDiscrepancy = worklist.discrepancies().stream()
                    .filter(item -> finalDiscrepancyId.equals(item.discrepancyId()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException(
                            "验收后无法读取自动生成的破损差异：" + finalDiscrepancyId));
        }

        String message = "已确认验收：验收单 " + acceptanceId + "，批次 " + batch.shipmentBatchId() + "，"
                + batch.warehouseName() + "，本次验收合格 " + request.qualifiedQuantity() + " 个、残次 "
                + request.defectiveQuantity() + " 个；批次累计已验收 " + acceptedAfter + " 个、待验收 "
                + pendingAfter + " 个；验收合格进入待上架库存桶、残次进入残次品库存桶"
                + (damagedDiscrepancyId == null ? "" : "，并自动生成待处理到货破损差异 " + damagedDiscrepancyId
                + "（" + request.defectiveQuantity() + " 个）")
                + "；已验收成本按合格 " + request.qualifiedQuantity() + " × ¥"
                + WarehouseAcceptanceViews.formatMoney(unitPrice) + " 增加 ¥"
                + WarehouseAcceptanceViews.formatMoney(acceptedCostDelta)
                + "；不写可卖库存、不触发店铺恢复、不改变预付款；上架由仓库在本仓按待上架数量另行完成，"
                + "差异由采购在采购单详情处理为「退款、不补发」（T11），退款到账由财务确认（T12），"
                + "全部关闭条件满足后采购单自动关闭。";
        return new WarehouseAcceptanceActionResult(purchaseOrder, batchView, acceptanceView, createdDiscrepancy,
                worklist, auditEventId, message);
    }

    private void requireWarehouseRole(OperatorContext context, String path) {
        if (context.role() != Role.WAREHOUSE) {
            auditService.recordPermissionDeniedAction(context, "RECORD_WAREHOUSE_ACCEPTANCE", "POST", path,
                    "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden("仓库验收只能由仓库角色录入；当前角色「" + context.role().getLabel()
                    + "」无权操作。老板和店铺为只读角色，采购与财务不能代替仓库验收，只能只读查看验收记录与数量链。");
        }
    }

    /**
     * 解析验收请求：只接受当前仓库上下文 warehouseId、本次验收合格量 qualifiedQuantity 与残次品量 defectiveQuantity；
     * 验收合格/残次累计、库存、成本、预付款、退款、阶段等结果字段一律拒绝（422）。
     */
    private AcceptanceRequest parseAcceptanceRequest(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ApiException.input("INVALID_REQUEST_BODY", "请求体必须是 JSON 对象。", null);
        }
        Set<String> allowed = Set.of("warehouseId", "qualifiedQuantity", "defectiveQuantity");
        for (String field : fieldNames(body)) {
            if (!allowed.contains(field)) {
                throw ApiException.input("CLIENT_RESULT_NOT_ACCEPTED",
                        "验收累计量、待验收/待上架/残次库存、已验收成本、预付款、退款、阶段与差异结果由服务端按事实计算，"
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
        int qualified = optionalNonNegativeQuantity(body.get("qualifiedQuantity"), "qualifiedQuantity");
        int defective = optionalNonNegativeQuantity(body.get("defectiveQuantity"), "defectiveQuantity");
        long total = (long) qualified + defective;
        if (total <= 0) {
            throw ApiException.input("ACCEPTANCE_QUANTITY_REQUIRED",
                    "本次验收的合格数量 qualifiedQuantity 与残次品数量 defectiveQuantity 之和必须大于 0；"
                            + "二者均为非负整数，服务端不接受累计量或结果字段。",
                    Map.of("field", "qualifiedQuantity+defectiveQuantity"));
        }
        if (total > MAX_QUANTITY) {
            throw ApiException.input("INVALID_ACCEPTANCE_QUANTITY",
                    "本次验收合格数量与残次品数量之和必须是 1 到 " + MAX_QUANTITY + " 之间的整数。",
                    Map.of("min", 1, "max", MAX_QUANTITY));
        }
        return new AcceptanceRequest(warehouseId, qualified, defective);
    }

    private int optionalNonNegativeQuantity(JsonNode node, String field) {
        if (node == null || node.isNull()) {
            return 0;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw ApiException.input("INVALID_ACCEPTANCE_QUANTITY",
                    "字段 " + field + " 必须是 0 到 " + MAX_QUANTITY + " 之间的整数（不能为小数或负数）。",
                    Map.of("field", field, "min", 0, "max", MAX_QUANTITY));
        }
        int value = node.intValue();
        if (value < 0 || value > MAX_QUANTITY) {
            throw ApiException.input("INVALID_ACCEPTANCE_QUANTITY",
                    "字段 " + field + " 必须是 0 到 " + MAX_QUANTITY + " 之间的整数（不能为负数或超过上限）。",
                    Map.of("field", field, "min", 0, "max", MAX_QUANTITY, "value", value));
        }
        return value;
    }

    private static List<String> fieldNames(JsonNode body) {
        List<String> fields = new ArrayList<>();
        body.fieldNames().forEachRemaining(fields::add);
        return fields;
    }

    private record AcceptanceRequest(String warehouseId, int qualifiedQuantity, int defectiveQuantity) {
    }
}
