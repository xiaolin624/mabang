package com.mabang.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mabang.audit.AuditService;
import com.mabang.catalog.CatalogDtos.OfferView;
import com.mabang.catalog.CatalogRepository;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.common.DemoClock;
import com.mabang.common.PageResponse;
import com.mabang.common.TimeSupport;
import com.mabang.identity.OperatorContext;
import com.mabang.identity.Role;
import com.mabang.purchase.PurchaseOrderDtos.AllocationView;
import com.mabang.purchase.PurchaseOrderDtos.AcceptedCostLineView;
import com.mabang.purchase.PurchaseOrderDtos.CloseReadinessView;
import com.mabang.purchase.PurchaseOrderDtos.ConfirmedSourceOptionView;
import com.mabang.purchase.PurchaseOrderDtos.CreationOptionsView;
import com.mabang.purchase.PurchaseOrderDtos.DiscrepancyActionResult;
import com.mabang.purchase.PurchaseOrderDtos.FinancePurchaseOrderView;
import com.mabang.purchase.PurchaseOrderDtos.FulfillmentBoundaryView;
import com.mabang.purchase.PurchaseOrderDtos.MoqView;
import com.mabang.purchase.PurchaseOrderDtos.OperatorView;
import com.mabang.purchase.PurchaseOrderDtos.PlatformOrderActionResult;
import com.mabang.purchase.PurchaseOrderDtos.PlatformOrderView;
import com.mabang.purchase.PurchaseOrderDtos.PrepaymentView;
import com.mabang.purchase.PurchaseOrderDtos.OverrideSnapshotView;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderCreationResult;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderDetailView;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderLineView;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderListItemView;
import com.mabang.purchase.PurchaseOrderDtos.QuantityChainView;
import com.mabang.purchase.PurchaseOrderDtos.RefundArrivalActionResult;
import com.mabang.purchase.PurchaseOrderDtos.RefundArrivalView;
import com.mabang.purchase.PurchaseOrderDtos.ReplenishmentContextView;
import com.mabang.purchase.PurchaseOrderDtos.ReplenishmentOptionView;
import com.mabang.purchase.PurchaseOrderDtos.ShipmentActionResult;
import com.mabang.purchase.PurchaseOrderDtos.ShipmentBatchView;
import com.mabang.purchase.PurchaseOrderDtos.ShipmentSummaryView;
import com.mabang.purchase.PurchaseOrderDtos.ShortReservationView;
import com.mabang.purchase.PurchaseOrderDtos.SourceSnapshotView;
import com.mabang.purchase.PurchaseOrderDtos.StageView;
import com.mabang.purchase.PurchaseOrderDtos.SupplierRefundLineView;
import com.mabang.purchase.PurchaseOrderDtos.WarehouseView;
import com.mabang.purchase.PurchaseOrderRepository.AllocationRow;
import com.mabang.purchase.PurchaseOrderRepository.LineRow;
import com.mabang.purchase.PurchaseOrderRepository.OfferMetaRow;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.PurchaseOrderRepository.PlatformOrderRow;
import com.mabang.purchase.PurchaseOrderRepository.PrepaymentRow;
import com.mabang.purchase.PurchaseOrderRepository.ShipmentBatchRow;
import com.mabang.purchase.PurchaseOrderRepository.WarehouseRow;
import com.mabang.purchase.SupplierRefundArrivalRepository.RefundArrivalRow;
import com.mabang.replenishment.ReplenishmentDtos.OverrideView;
import com.mabang.replenishment.ReplenishmentDtos.SuggestionView;
import com.mabang.replenishment.ReplenishmentService;
import com.mabang.sourcing.SourcingRepository;
import com.mabang.sourcing.SourcingRepository.ConfirmationRow;
import com.mabang.warehouse.WarehouseReceiptRepository;
import com.mabang.warehouse.WarehouseReceiptRepository.ReceiptQuantityRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository;
import com.mabang.warehouse.WarehouseAcceptanceRepository.AcceptanceQuantityRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseAcceptanceViews;
import com.mabang.warehouse.WarehouseListingRepository;
import com.mabang.warehouse.WarehouseListingRepository.ListingQuantityRow;
import com.mabang.warehouse.WarehouseReceiptDtos.DiscrepancyItemView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * T5 采购单创建与独立数量链。
 * <ul>
 *   <li>采购单只对应一个供应商；所有采购行的货源供应商必须一致；每行仓库分配合计必须等于下单数量。</li>
 *   <li>只允许使用采购在 T3 人工确认且当前仍绑定、可用于新采购的真实 1688 货源；系统不会自动选源。</li>
 *   <li>单价与标题、供应商、来源快照在创建时冻结，客户端提交的单价/总额/数量结果一律拒绝。</li>
 *   <li>数量必须为正整数并满足已知起订量；起订量缺失时必须显式确认「列表未展示起订量」。</li>
 *   <li>监控中的内部 SKU 使用 T4 当前补货建议/最新采购覆盖数量；覆盖原因随采购行保留并进入审计。</li>
 *   <li>创建只写采购单、采购行、仓库分配与审计；不创建平台订单、预付款、库存、验收或财务记录。</li>
 * </ul>
 */
@Service
public class PurchaseOrderService {

    public static final int MAX_PAGE_SIZE = 100;
    public static final int MAX_LINES = 50;
    public static final int MAX_ALLOCATIONS_PER_LINE = 20;
    public static final int MAX_QUANTITY = 1_000_000;
    public static final int MAX_SKU_CODE_LENGTH = 30;
    public static final int MAX_OFFER_ID_LENGTH = 30;
    public static final int MAX_WAREHOUSE_ID_LENGTH = 40;
    public static final int MAX_SUPPLIER_ID_LENGTH = 40;

    public static final String STAGE_PENDING_SIMULATED_ORDER = "PENDING_SIMULATED_ORDER";
    public static final String STAGE_PENDING_SIMULATED_ORDER_LABEL = "待模拟下单";
    public static final String STAGE_PENDING_ORDER_PULL = "PENDING_ORDER_PULL";
    public static final String STAGE_PENDING_ORDER_PULL_LABEL = "待拉取订单";
    public static final String STAGE_PENDING_SHIPMENT = "PENDING_SHIPMENT";
    public static final String STAGE_PENDING_SHIPMENT_LABEL = "待发货";
    public static final String STAGE_PERFORMANCE_IN_PROGRESS = "PERFORMANCE_IN_PROGRESS";
    public static final String STAGE_PERFORMANCE_IN_PROGRESS_LABEL = "履约中";
    public static final String STAGE_PENDING_DISCREPANCY = "PENDING_DISCREPANCY";
    public static final String STAGE_PENDING_DISCREPANCY_LABEL = "待处理差异";
    public static final String STAGE_PENDING_REFUND_ARRIVAL = "PENDING_REFUND_ARRIVAL";
    public static final String STAGE_PENDING_REFUND_ARRIVAL_LABEL = "待退款到账";
    public static final String STAGE_CLOSED = "CLOSED";
    public static final String STAGE_CLOSED_LABEL = "已关闭";

    public static final String PLATFORM_ORDER_STATUS_PENDING_PULL = "PENDING_PULL";
    public static final String PLATFORM_ORDER_STATUS_PAID = "PAID";
    public static final String PREPAYMENT_STATUS_RECORDED = "RECORDED";
    public static final String PREPAYMENT_STATUS_NOT_RECORDED = "NOT_RECORDED";
    public static final String ACTION_SIMULATED_ORDER_PLACED = "SIMULATED_PLATFORM_ORDER_PLACED";
    public static final String ACTION_SIMULATED_ORDER_PULLED = "SIMULATED_PLATFORM_ORDER_PULLED";
    public static final String ACTION_SIMULATED_SHIPMENT_DECLARED = "SIMULATED_SUPPLIER_SHIPMENT_DECLARED";
    public static final String ACTION_SHORT_DISCREPANCY_CREATED = "SHORT_DISCREPANCY_CREATED";
    public static final String ACTION_DISCREPANCY_REFUND_CONFIRMED =
            "DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED";
    public static final String ACTION_REFUND_ARRIVAL_CONFIRMED = "SUPPLIER_REFUND_ARRIVAL_CONFIRMED";
    public static final String ACTION_PURCHASE_ORDER_CLOSED = PurchaseOrderCloseService.ACTION_PURCHASE_ORDER_CLOSED;
    public static final String REFUND_ARRIVAL_STATUS_ARRIVED = "ARRIVED";
    public static final String REFUND_STATUS_NONE = "NONE";
    public static final String REFUND_STATUS_PENDING_ARRIVAL = "PENDING_ARRIVAL";
    public static final String REFUND_STATUS_ARRIVED = "ARRIVED";
    public static final String SIMULATION_LABEL = "模拟";
    public static final String SHIPMENT_BATCH_STATUS_DECLARED = "DECLARED";
    public static final String SIMULATED_CARRIER = "模拟物流（演示）";
    public static final int MAX_SHIPMENT_NOTE_LENGTH = 200;

    public static final String QUANTITY_SOURCE_REPLENISHMENT_SUGGESTION = "REPLENISHMENT_SUGGESTION";
    public static final String QUANTITY_SOURCE_REPLENISHMENT_OVERRIDE = "REPLENISHMENT_OVERRIDE";
    public static final String QUANTITY_SOURCE_MANUAL = "MANUAL";

    private static final Set<String> PRICE_KEYS = Set.of(
            "unitPrice", "unit_price", "listPrice", "list_price", "price");
    private static final Set<String> AMOUNT_KEYS = Set.of(
            "totalAmount", "total_amount", "lineAmount", "line_amount", "amount", "total",
            "subtotal", "lineTotal", "line_total", "totalPrice", "total_price");
    private static final Set<String> CLIENT_RESULT_KEYS = Set.of(
            "quantityChain", "quantity_chain", "platformPaidQuantity", "platform_paid_quantity",
            "supplierDeclaredShippedQuantity", "supplier_declared_shipped_quantity",
            "inTransitQuantity", "in_transit_quantity", "warehouseReceivedQuantity",
            "warehouse_received_quantity", "acceptedQualifiedQuantity", "accepted_qualified_quantity",
            "listedSellableQuantity", "listed_sellable_quantity", "defectiveQuantity", "defective_quantity",
            "cancelledUnshippedQuantity", "cancelled_unshipped_quantity", "settledQuantity",
            "settled_quantity", "incomingNotAccepted", "incoming_not_accepted",
            "totalQuantity", "total_quantity", "lineCount", "line_count", "stage",
            "closed", "closedAt", "closed_at", "replenishment", "overrideId", "override_id",
            "overrideReason", "override_reason", "suggestedQuantity", "suggested_quantity",
            "effectiveQuantity", "effective_quantity", "platformOrder", "platform_order",
            "prepayment", "inventory", "acceptance", "finance");

    private final PurchaseOrderRepository repository;
    private final CatalogRepository catalogRepository;
    private final SourcingRepository sourcingRepository;
    private final ReplenishmentService replenishmentService;
    private final WarehouseReceiptRepository warehouseReceiptRepository;
    private final WarehouseAcceptanceRepository warehouseAcceptanceRepository;
    private final WarehouseListingRepository warehouseListingRepository;
    private final SupplierRefundArrivalRepository refundArrivalRepository;
    private final PurchaseOrderCloseService closeService;
    private final PurchaseOrderFulfillment fulfillment;
    private final AuditService auditService;
    private final DemoClock clock;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public PurchaseOrderService(PurchaseOrderRepository repository, CatalogRepository catalogRepository,
                                SourcingRepository sourcingRepository, ReplenishmentService replenishmentService,
                                WarehouseReceiptRepository warehouseReceiptRepository,
                                WarehouseAcceptanceRepository warehouseAcceptanceRepository,
                                WarehouseListingRepository warehouseListingRepository,
                                SupplierRefundArrivalRepository refundArrivalRepository,
                                PurchaseOrderCloseService closeService,
                                PurchaseOrderFulfillment fulfillment,
                                AuditService auditService, DemoClock clock, ObjectMapper objectMapper,
                                PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.catalogRepository = catalogRepository;
        this.sourcingRepository = sourcingRepository;
        this.replenishmentService = replenishmentService;
        this.warehouseReceiptRepository = warehouseReceiptRepository;
        this.warehouseAcceptanceRepository = warehouseAcceptanceRepository;
        this.warehouseListingRepository = warehouseListingRepository;
        this.refundArrivalRepository = refundArrivalRepository;
        this.closeService = closeService;
        this.fulfillment = fulfillment;
        this.auditService = auditService;
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ---------------------------------------------------------------- reads

    public PageResponse<PurchaseOrderListItemView> list(int page, int size) {
        return list(page, size, null);
    }

    /**
     * T13 采购单列表（可选按派生阶段筛选）：stage 为空时行为与既有分页完全一致；
     * stage 必须是七个派生阶段之一，非法值返回 422。阶段筛选只缩小列表范围，不修改任何采购单事实。
     */
    public PageResponse<PurchaseOrderListItemView> list(int page, int size, String stage) {
        if (page < 1) {
            throw ApiException.invalidParameter("参数 page 必须是从 1 开始的正整数。");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.invalidParameter("参数 size 必须在 1 到 " + MAX_PAGE_SIZE + " 之间。");
        }
        String normalizedStage = null;
        if (stage != null && !stage.isBlank()) {
            normalizedStage = stage.trim().toUpperCase(java.util.Locale.ROOT);
            Set<String> stageCodes = Set.of(
                    STAGE_PENDING_SIMULATED_ORDER, STAGE_PENDING_ORDER_PULL, STAGE_PENDING_SHIPMENT,
                    STAGE_PERFORMANCE_IN_PROGRESS, STAGE_PENDING_DISCREPANCY, STAGE_PENDING_REFUND_ARRIVAL,
                    STAGE_CLOSED);
            if (!stageCodes.contains(normalizedStage)) {
                throw ApiException.invalidParameter("参数 stage 必须是待模拟下单、待拉取订单、待发货、履约中、"
                        + "待处理差异、待退款到账、已关闭之一（对应 PENDING_SIMULATED_ORDER、PENDING_ORDER_PULL、"
                        + "PENDING_SHIPMENT、PERFORMANCE_IN_PROGRESS、PENDING_DISCREPANCY、PENDING_REFUND_ARRIVAL、CLOSED）。");
            }
        }
        final String stageFilter = normalizedStage;
        if (stageFilter != null) {
            long allOrders = repository.countOrders();
            int limit = (int) Math.min(allOrders, Integer.MAX_VALUE);
            List<PurchaseOrderListItemView> filtered = allOrders == 0
                    ? List.of()
                    : repository.findOrderPage(limit, 0).stream()
                    .map(this::toListItem)
                    .filter(item -> stageFilter.equals(item.stage().code()))
                    .toList();
            long total = filtered.size();
            int offset = (page - 1) * size;
            List<PurchaseOrderListItemView> items = total == 0 || offset >= total
                    ? List.of()
                    : List.copyOf(filtered.subList(offset, Math.min(offset + size, filtered.size())));
            return PageResponse.of(items, page, size, total);
        }
        long total = repository.countOrders();
        int offset = (page - 1) * size;
        List<OrderRow> rows = total == 0 || offset >= total
                ? List.of() : repository.findOrderPage(size, offset);
        List<PurchaseOrderListItemView> items = rows.stream().map(this::toListItem).toList();
        return PageResponse.of(items, page, size, total);
    }

    public PurchaseOrderDetailView detail(String purchaseOrderId) {
        OrderRow order = repository.findOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        return toDetail(order);
    }

    public CreationOptionsView creationOptions() {
        List<WarehouseView> warehouses = repository.findWarehouses().stream()
                .map(row -> new WarehouseView(row.warehouseId(), row.warehouseName()))
                .toList();
        List<ConfirmedSourceOptionView> sources = new ArrayList<>();
        for (ConfirmationRow confirmation : sourcingRepository.findLatestConfirmations()) {
            sources.add(toSourceOption(confirmation));
        }
        sources.sort(Comparator
                .comparing((ConfirmedSourceOptionView option) -> !option.isMainSku())
                .thenComparing(ConfirmedSourceOptionView::skuCode));

        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("confirmedSources", "只列出每个内部 SKU 由采购人工确认的最新货源；系统不会自动选择货源。"
                + "未人工确认的货源不能用于创建采购单；如需改选请先在供应商比较页人工确认。");
        notes.put("supplier", "一张采购单只对应一个供应商；添加多个采购行时只能选择同一供应商的已确认货源，不同供应商请分别创建采购单。");
        notes.put("price", "采购单价由服务端从货源快照列表展示价冻结，客户端不能修改；采购单总额由服务端按冻结单价 × 下单数量使用十进制两位小数计算。");
        notes.put("allocation", "每个采购行的各仓分配之和必须等于下单数量；深圳仓与义乌仓分别记录，不互相合并。");
        notes.put("replenishment", "监控中的内部 SKU 使用服务端当前补货生效数量（补货建议或最新采购覆盖）；采购覆盖的数量与原因随采购单保留并进入审计。"
                + "如需调整数量，请先在补货建议页覆盖数量并填写原因；补货建议不会自动生成采购单。");
        notes.put("boundary", "创建采购单只写采购单、采购行、仓库分配与审计事件；不会创建 1688 平台订单、预付款、库存、验收或财务记录。");

        return new CreationOptionsView(
                formatTime(clock.now()),
                warehouses,
                sources,
                DataSourceKinds.legend(),
                notes);
    }

    // ---------------------------------------------------------------- create

    public PurchaseOrderCreationResult create(OperatorContext context, JsonNode body, String path) {
        if (context.role() != Role.PURCHASER) {
            auditService.recordPermissionDeniedAction(context, "CREATE_PURCHASE_ORDER", "POST", path,
                    "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden("采购单只能由采购角色创建；当前角色「" + context.role().getLabel()
                    + "」无权操作。");
        }
        if (body == null || !body.isObject()) {
            throw ApiException.input("INVALID_REQUEST_BODY", "请求体必须是 JSON 对象。", null);
        }
        rejectClientControlledFields(body);
        String requestedSupplierId = optionalSupplierId(body);
        List<CreateLine> inputLines = parseLines(body);

        PurchaseOrderCreationResult result = transactionTemplate.execute(status -> createInTransaction(
                context, requestedSupplierId, inputLines));
        if (result == null) {
            throw new IllegalStateException("采购单创建事务未返回结果");
        }
        return result;
    }

    private PurchaseOrderCreationResult createInTransaction(OperatorContext context, String requestedSupplierId,
                                                            List<CreateLine> inputLines) {
        List<WarehouseRow> warehouses = repository.findWarehouses();
        Map<String, WarehouseRow> warehouseById = new LinkedHashMap<>();
        for (WarehouseRow warehouse : warehouses) {
            warehouseById.put(warehouse.warehouseId(), warehouse);
        }

        List<ResolvedLine> resolved = new ArrayList<>();
        Map<String, String> supplierNames = new LinkedHashMap<>();
        for (CreateLine input : inputLines) {
            CatalogRepository.SkuRow sku = catalogRepository.findSkuByCode(input.skuCode());
            if (sku == null) {
                throw ApiException.notFound("未找到内部 SKU：" + input.skuCode() + "。");
            }
            OfferView offer = catalogRepository.findOfferById(input.offerId());
            if (offer == null) {
                throw ApiException.notFound("未找到 1688 货源：" + input.offerId() + "。");
            }
            OfferMetaRow meta = repository.findOfferMeta(input.offerId());
            if (meta == null) {
                throw ApiException.notFound("未找到 1688 货源：" + input.offerId() + "。");
            }
            if (!meta.activeForNewPurchase()) {
                throw ApiException.businessState("OFFER_INACTIVE_FOR_NEW_PURCHASE",
                        "1688 货源 " + input.offerId() + " 已不可用于新采购，不能创建采购单。");
            }
            if (!sourcingRepository.bindingExists(input.skuCode(), input.offerId())) {
                throw ApiException.businessState("OFFER_NOT_BOUND_TO_SKU",
                        "1688 货源 " + input.offerId() + " 未绑定到内部 SKU " + input.skuCode()
                                + "，不能创建采购单；请选择该 SKU 已绑定的货源。");
            }
            ConfirmationRow confirmation = sourcingRepository.findLatestConfirmation(input.skuCode()).orElse(null);
            if (confirmation == null) {
                throw ApiException.businessState("SOURCE_NOT_CONFIRMED",
                        "内部 SKU " + input.skuCode() + " 尚未由采购人工确认货源，不能创建采购单；"
                                + "请先在供应商比较页人工确认货源（系统不会自动选择货源）。");
            }
            if (!confirmation.offerId().equals(input.offerId())) {
                throw ApiException.businessState("SOURCE_NOT_CONFIRMED",
                        "1688 货源 " + input.offerId() + " 不是内部 SKU " + input.skuCode()
                                + " 当前已人工确认的货源（当前确认为 " + confirmation.offerId()
                                + "），不能创建采购单；如需采购该货源请先由采购人工确认改选（系统不会自动选择货源）。");
            }

            validateMoq(input, offer);
            for (CreateAllocation allocation : input.allocations()) {
                if (!warehouseById.containsKey(allocation.warehouseId())) {
                    throw ApiException.notFound("未找到仓库：" + allocation.warehouseId() + "。");
                }
            }
            BigDecimal unitPrice = parsePrice(offer.listPrice());
            if (unitPrice == null) {
                throw ApiException.businessState("OFFER_PRICE_UNAVAILABLE",
                        "1688 货源 " + input.offerId() + " 的列表价缺失，不能冻结采购单价创建采购单。");
            }
            unitPrice = unitPrice.setScale(2, RoundingMode.HALF_UP);
            if (unitPrice.signum() < 0) {
                throw ApiException.businessState("OFFER_PRICE_UNAVAILABLE",
                        "1688 货源 " + input.offerId() + " 的列表价非法，不能冻结采购单价创建采购单。");
            }
            BigDecimal lineAmount = unitPrice.multiply(BigDecimal.valueOf(input.quantity()))
                    .setScale(2, RoundingMode.HALF_UP);
            supplierNames.putIfAbsent(meta.supplierId(), offer.supplier().name());
            resolved.add(new ResolvedLine(input, sku, offer, meta, unitPrice, lineAmount));
        }

        // 一张采购单只对应一个供应商。
        Set<String> supplierIds = new LinkedHashSet<>();
        for (ResolvedLine line : resolved) {
            supplierIds.add(line.meta().supplierId());
        }
        if (supplierIds.size() > 1) {
            List<String> names = supplierIds.stream().map(id -> supplierNames.get(id) + "（" + id + "）").toList();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("supplierIds", List.copyOf(supplierIds));
            details.put("suppliers", names);
            throw ApiException.input("SUPPLIER_MISMATCH",
                    "一张采购单只能对应一个供应商；采购行包含多个供应商：" + String.join("、", names)
                            + "。请按供应商分别创建采购单。", details);
        }
        String supplierId = supplierIds.iterator().next();
        String supplierName = supplierNames.get(supplierId);
        if (requestedSupplierId != null && !requestedSupplierId.equals(supplierId)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("requestedSupplierId", requestedSupplierId);
            details.put("lineSupplierId", supplierId);
            throw ApiException.input("SUPPLIER_MISMATCH",
                    "采购单只能对应一个供应商；请求的供应商 " + requestedSupplierId + " 与采购行货源的供应商 "
                            + supplierId + "（" + supplierName + "）不一致。", details);
        }

        // 补货数量与 T4 覆盖原因：按内部 SKU 校验当前生效数量，并把创建时的建议/覆盖快照冻结到采购行。
        Map<String, Integer> requestedBySku = new LinkedHashMap<>();
        for (ResolvedLine line : resolved) {
            requestedBySku.merge(line.input().skuCode(), line.input().quantity(), Integer::sum);
        }
        Map<String, ReplenishmentContextView> replenishmentBySku = new LinkedHashMap<>();
        for (String skuCode : requestedBySku.keySet()) {
            Optional<SuggestionView> suggestionOpt = replenishmentService.findPurchaseSuggestion(skuCode);
            if (suggestionOpt.isEmpty()) {
                continue;
            }
            SuggestionView suggestion = suggestionOpt.get();
            int effective = suggestion.effectiveQuantity();
            int requested = requestedBySku.get(skuCode);
            if (requested != effective) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("skuCode", skuCode);
                details.put("effectiveQuantity", effective);
                details.put("requestedQuantity", requested);
                details.put("overrideId", suggestion.override() == null ? null : suggestion.override().overrideId());
                throw ApiException.input("REPLENISHMENT_QUANTITY_MISMATCH",
                        "内部 SKU " + skuCode + " 当前补货生效数量为 " + effective + " 个（"
                                + (suggestion.override() == null ? "补货建议" : "采购覆盖")
                                + "）；采购数量合计 " + requested + " 个不一致。如需调整数量，请先在补货建议中覆盖数量并填写原因。",
                        details);
            }
            String quantitySource = suggestion.override() == null
                    ? QUANTITY_SOURCE_REPLENISHMENT_SUGGESTION : QUANTITY_SOURCE_REPLENISHMENT_OVERRIDE;
            replenishmentBySku.put(skuCode, new ReplenishmentContextView(
                    suggestion.skuCode(),
                    suggestion.suggestion(),
                    suggestion.effectiveQuantity(),
                    quantitySource,
                    quantitySourceLabel(quantitySource),
                    toOverrideSnapshot(suggestion.override()),
                    suggestion.inputs(),
                    suggestion.formulaExpanded(),
                    suggestion.asOfDate(),
                    suggestion.dataSource(),
                    suggestion.dataSourceLabel()));
        }

        int totalQuantity = 0;
        BigDecimal totalAmount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (ResolvedLine line : resolved) {
            totalQuantity += line.input().quantity();
            totalAmount = totalAmount.add(line.lineAmount());
        }
        totalAmount = totalAmount.setScale(2, RoundingMode.HALF_UP);

        OffsetDateTime now = clock.now();
        long sequence = repository.nextOrderSequence();
        String purchaseOrderId = String.format("PO-%04d", sequence);

        repository.insertOrder(new OrderRow(
                0L,
                purchaseOrderId,
                supplierId,
                supplierName,
                "CNY",
                totalQuantity,
                totalAmount,
                resolved.size(),
                context.operator().id(),
                context.operator().name(),
                context.operator().role().name(),
                now,
                DataSourceKinds.PURCHASER_DECISION,
                null,
                null,
                null,
                null));

        List<Map<String, Object>> auditLines = new ArrayList<>();
        List<Map<String, Object>> auditOverrides = new ArrayList<>();
        int lineNo = 0;
        for (ResolvedLine resolvedLine : resolved) {
            lineNo += 1;
            ReplenishmentContextView replenishment = replenishmentBySku.get(resolvedLine.input().skuCode());
            String quantitySource = replenishment == null
                    ? QUANTITY_SOURCE_MANUAL : replenishment.quantitySource();
            String replenishmentJson = replenishment == null ? null : writeJson(replenishment);
            OfferView offer = resolvedLine.offer();
            LineRow draft = new LineRow(
                    0L,
                    purchaseOrderId,
                    lineNo,
                    resolvedLine.sku().skuCode(),
                    resolvedLine.sku().name(),
                    offer.offerId(),
                    offer.title(),
                    offer.platform(),
                    resolvedLine.meta().supplierId(),
                    offer.supplier().name(),
                    resolvedLine.unitPrice(),
                    offer.currency(),
                    resolvedLine.input().quantity(),
                    resolvedLine.lineAmount(),
                    offer.moqQuantity(),
                    offer.moqText(),
                    offer.moqUnit(),
                    offer.moqLabel(),
                    offer.moqMissing(),
                    resolvedLine.input().moqMissingAcknowledged(),
                    offer.url(),
                    offer.sourceImageUrl(),
                    offer.imagePath(),
                    offer.imageCached(),
                    offer.provenance().snapshotId(),
                    offer.provenance().capturedAt(),
                    offer.provenance().rawFile(),
                    offer.provenance().rawSha256(),
                    offer.channel().keyword(),
                    offer.channel().url(),
                    offer.provenance().extraction(),
                    offer.dataSource(),
                    quantitySource,
                    replenishment == null ? null : replenishment.suggestedQuantity(),
                    replenishment == null ? null : replenishment.effectiveQuantity(),
                    replenishment == null || replenishment.override() == null
                            ? null : replenishment.override().overrideId(),
                    replenishment == null || replenishment.override() == null
                            ? null : replenishment.override().reason(),
                    replenishmentJson,
                    now);
            long lineId = repository.insertLine(draft);
            List<Map<String, Object>> auditAllocations = new ArrayList<>();
            for (CreateAllocation allocation : resolvedLine.input().allocations()) {
                repository.insertAllocation(lineId, purchaseOrderId, allocation.warehouseId(), allocation.quantity());
                WarehouseRow warehouse = warehouseById.get(allocation.warehouseId());
                Map<String, Object> auditAllocation = new LinkedHashMap<>();
                auditAllocation.put("warehouseId", allocation.warehouseId());
                auditAllocation.put("warehouseName", warehouse.warehouseName());
                auditAllocation.put("quantity", allocation.quantity());
                auditAllocations.add(auditAllocation);
            }

            Map<String, Object> auditLine = new LinkedHashMap<>();
            auditLine.put("lineId", lineId);
            auditLine.put("lineNo", lineNo);
            auditLine.put("skuCode", resolvedLine.sku().skuCode());
            auditLine.put("skuName", resolvedLine.sku().name());
            auditLine.put("offerId", offer.offerId());
            auditLine.put("offerTitle", offer.title());
            auditLine.put("supplierId", resolvedLine.meta().supplierId());
            auditLine.put("supplierName", offer.supplier().name());
            auditLine.put("unitPrice", formatMoney(resolvedLine.unitPrice()));
            auditLine.put("currency", offer.currency());
            auditLine.put("orderedQuantity", resolvedLine.input().quantity());
            auditLine.put("lineAmount", formatMoney(resolvedLine.lineAmount()));
            auditLine.put("priceFrozenFrom", "REAL_1688_SNAPSHOT");
            auditLine.put("priceSourceNote", CatalogRepository.PRICE_NOTE);
            auditLine.put("moqQuantity", offer.moqQuantity());
            auditLine.put("moqLabel", offer.moqLabel());
            auditLine.put("moqMissing", offer.moqMissing());
            auditLine.put("moqMissingAcknowledged", resolvedLine.input().moqMissingAcknowledged());
            auditLine.put("allocations", auditAllocations);
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("snapshotId", offer.provenance().snapshotId());
            snapshot.put("capturedAt", offer.provenance().capturedAt());
            snapshot.put("rawFile", offer.provenance().rawFile());
            snapshot.put("rawSha256", offer.provenance().rawSha256());
            snapshot.put("sourceUrl", offer.url());
            snapshot.put("sourceImageUrl", offer.sourceImageUrl());
            snapshot.put("imagePath", offer.imagePath());
            snapshot.put("imageCached", offer.imageCached());
            snapshot.put("channelKeyword", offer.channel().keyword());
            snapshot.put("channelUrl", offer.channel().url());
            snapshot.put("extraction", offer.provenance().extraction());
            snapshot.put("dataSource", offer.dataSource());
            auditLine.put("sourceSnapshot", snapshot);
            auditLine.put("creationQuantitySource", quantitySource);
            auditLine.put("replenishment", replenishment == null ? null : objectMapper.valueToTree(replenishment));
            auditLines.add(auditLine);

            if (replenishment != null && replenishment.override() != null) {
                Map<String, Object> auditOverride = new LinkedHashMap<>();
                auditOverride.put("skuCode", resolvedLine.sku().skuCode());
                auditOverride.put("overrideId", replenishment.override().overrideId());
                auditOverride.put("originalSuggestion", replenishment.override().originalSuggestion());
                auditOverride.put("overriddenQuantity", replenishment.override().quantity());
                auditOverride.put("currentSuggestion", replenishment.suggestedQuantity());
                auditOverride.put("effectiveQuantity", replenishment.effectiveQuantity());
                auditOverride.put("reason", replenishment.override().reason());
                auditOverride.put("operatorId", replenishment.override().operatorId());
                auditOverride.put("operatorName", replenishment.override().operatorName());
                auditOverride.put("createdAt", replenishment.override().createdAt());
                auditOverrides.add(auditOverride);
            }
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", purchaseOrderId);
        details.put("supplierId", supplierId);
        details.put("supplierName", supplierName);
        details.put("currency", "CNY");
        details.put("totalQuantity", totalQuantity);
        details.put("totalAmount", formatMoney(totalAmount));
        details.put("lineCount", resolved.size());
        details.put("stage", STAGE_PENDING_SIMULATED_ORDER);
        details.put("stageLabel", STAGE_PENDING_SIMULATED_ORDER_LABEL);
        details.put("priceFrozenFrom", "REAL_1688_SNAPSHOT");
        details.put("clientSuppliedPriceAccepted", false);
        details.put("clientSuppliedAmountAccepted", false);
        details.put("lines", auditLines);
        details.put("replenishmentOverrides", auditOverrides);
        details.put("doesNotWrite", List.of("PLATFORM_ORDER", "PREPAYMENT", "INVENTORY", "ACCEPTANCE", "FINANCE"));
        details.put("dataSource", DataSourceKinds.PURCHASER_DECISION);

        StringBuilder summaryBuilder = new StringBuilder("采购创建采购单 " + purchaseOrderId + "：供应商 "
                + supplierName + "；" + resolved.size() + " 个采购行，下单合计 " + totalQuantity + " 个，总金额 ¥"
                + formatMoney(totalAmount) + "；阶段待模拟下单；"
                + "未创建 1688 平台订单、预付款、库存、验收或财务记录。");
        if (!auditOverrides.isEmpty()) {
            List<String> reasons = new ArrayList<>();
            for (Map<String, Object> auditOverride : auditOverrides) {
                String overrideReason = String.valueOf(auditOverride.get("reason"));
                if (!reasons.contains(overrideReason)) {
                    reasons.add(overrideReason);
                }
            }
            summaryBuilder.append("补货覆盖原因：").append(String.join("；", reasons)).append("。");
        }
        String summary = summaryBuilder.toString();
        long auditEventId = auditService.record(context, "PURCHASE_ORDER_CREATED", "PURCHASE_ORDER",
                purchaseOrderId, summary, details, DataSourceKinds.PURCHASER_DECISION);

        PurchaseOrderDetailView detail = repository.findOrder(purchaseOrderId)
                .map(this::toDetail)
                .orElseThrow(() -> new IllegalStateException("采购单创建后无法读取：" + purchaseOrderId));
        String message = "已创建采购单 " + purchaseOrderId + "：供应商 " + supplierName + "；" + resolved.size()
                + " 个采购行，下单合计 " + totalQuantity + " 个，总金额 ¥" + formatMoney(totalAmount)
                + "；阶段为待模拟下单。创建采购单不会生成 1688 平台订单、预付款、库存、验收或财务记录。";
        return new PurchaseOrderCreationResult(detail, auditEventId, message);
    }

    // ------------------------------------------------ T6 simulated platform order & prepayment

    /** 模拟下单：仅采购；为采购单生成一条待拉取的模拟 1688 平台订单，不生成预付款；重复模拟下单返回 409。 */
    public PlatformOrderActionResult simulateOrder(OperatorContext context, String purchaseOrderId, JsonNode body,
                                                   String path) {
        requirePurchaser(context, "SIMULATE_PLATFORM_ORDER", "模拟下单", path);
        rejectActionBody(body);
        PlatformOrderActionResult result = transactionTemplate.execute(status -> simulateOrderInTransaction(
                context, purchaseOrderId));
        if (result == null) {
            throw new IllegalStateException("模拟下单事务未返回结果");
        }
        return result;
    }

    /** 订单拉取：仅采购；同一事务把平台订单标记为已支付（模拟）并只生成一笔预付款；重复拉取幂等。 */
    public PlatformOrderActionResult pullOrder(OperatorContext context, String purchaseOrderId, JsonNode body,
                                               String path) {
        requirePurchaser(context, "PULL_PLATFORM_ORDER", "订单拉取", path);
        rejectActionBody(body);
        PlatformOrderActionResult result = transactionTemplate.execute(status -> pullOrderInTransaction(
                context, purchaseOrderId));
        if (result == null) {
            throw new IllegalStateException("订单拉取事务未返回结果");
        }
        return result;
    }

    private PlatformOrderActionResult simulateOrderInTransaction(OperatorContext context, String purchaseOrderId) {
        // 锁定采购单行以串行化同一采购单的模拟下单/订单拉取，避免并发产生重复平台订单。
        OrderRow order = repository.lockOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        if (order.closedAt() != null) {
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + purchaseOrderId + " 已关闭，不能执行模拟下单；关闭为终态，关闭后所有发货、收货、"
                            + "验收、上架、差异处理和退款写入都拒绝。");
        }
        PlatformOrderRow existing = repository.findPlatformOrder(purchaseOrderId).orElse(null);
        if (existing != null) {
            throw ApiException.businessState("PLATFORM_ORDER_ALREADY_EXISTS",
                    "采购单 " + purchaseOrderId + " 已存在模拟平台订单 " + existing.platformOrderNo()
                            + "，重复模拟下单被拒绝；每张采购单只能模拟下单一次。这是模拟动作，不代表真实交易或真实下单。");
        }
        OffsetDateTime now = clock.now();
        String platformOrderNo = "SIM-1688-" + purchaseOrderId;
        BigDecimal totalAmount = order.totalAmount().setScale(2, RoundingMode.HALF_UP);
        PlatformOrderRow draft = new PlatformOrderRow(
                0L,
                platformOrderNo,
                platformOrderNo,
                purchaseOrderId,
                PLATFORM_ORDER_STATUS_PENDING_PULL,
                order.currency(),
                order.totalQuantity(),
                totalAmount,
                true,
                DataSourceKinds.SIMULATED_PLATFORM_ACTION,
                now,
                context.operator().id(),
                context.operator().name(),
                context.role().name(),
                null,
                null,
                null,
                null,
                null);
        repository.insertPlatformOrder(draft);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", purchaseOrderId);
        details.put("platformOrderId", platformOrderNo);
        details.put("platformOrderNo", platformOrderNo);
        details.put("status", PLATFORM_ORDER_STATUS_PENDING_PULL);
        details.put("statusLabel", platformOrderStatusLabel(PLATFORM_ORDER_STATUS_PENDING_PULL));
        details.put("currency", order.currency());
        details.put("quantity", order.totalQuantity());
        details.put("amount", formatMoney(totalAmount));
        details.put("simulated", true);
        details.put("simulationLabel", SIMULATION_LABEL);
        details.put("realTransaction", false);
        details.put("realPayment", false);
        details.put("dataSource", DataSourceKinds.SIMULATED_PLATFORM_ACTION);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.SIMULATED_PLATFORM_ACTION));
        details.put("stageBefore", STAGE_PENDING_SIMULATED_ORDER);
        details.put("stageAfter", STAGE_PENDING_ORDER_PULL);
        details.put("doesNotWrite", List.of("PREPAYMENT", "INVENTORY", "SHIPMENT", "RECEIPT", "ACCEPTANCE", "FINANCE"));

        String summary = "采购 " + context.operator().name() + "（" + context.role().getLabel()
                + "）在模拟 1688 平台执行模拟下单：采购单 " + purchaseOrderId + "，平台订单 " + platformOrderNo
                + "（待拉取），数量 " + order.totalQuantity() + " 个，整单金额 ¥" + formatMoney(totalAmount)
                + "；未视为已支付，未生成预付款；不代表真实交易或真实下单。";
        long auditEventId = auditService.record(context, ACTION_SIMULATED_ORDER_PLACED, "PURCHASE_ORDER",
                purchaseOrderId, summary, details, DataSourceKinds.SIMULATED_PLATFORM_ACTION);

        PurchaseOrderDetailView detail = detail(purchaseOrderId);
        String message = "已在模拟 1688 平台为采购单 " + purchaseOrderId + " 模拟下单，生成待拉取的平台订单 "
                + platformOrderNo + "（数量 " + order.totalQuantity() + " 个，整单金额 ¥" + formatMoney(totalAmount)
                + "）。这是模拟动作，不代表真实交易或真实下单；尚未视为已支付，未生成预付款，也不能发货或收货。";
        return new PlatformOrderActionResult(detail, auditEventId, false, message);
    }

    private PlatformOrderActionResult pullOrderInTransaction(OperatorContext context, String purchaseOrderId) {
        OrderRow lockedOrder = repository.lockOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        if (lockedOrder.closedAt() != null) {
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + purchaseOrderId + " 已关闭，不能执行订单拉取；关闭为终态，关闭后所有发货、收货、"
                            + "验收、上架、差异处理和退款写入都拒绝。");
        }
        PlatformOrderRow platformOrder = repository.findPlatformOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.businessState("PLATFORM_ORDER_NOT_PLACED",
                        "采购单 " + purchaseOrderId + " 尚未模拟下单，没有可拉取的模拟平台订单；请先由采购点击「模拟下单」。"
                                + "这是模拟动作，不代表真实交易或真实付款。"));

        // 重复订单拉取幂等：已有预付款与审计保持不变，不生成第二笔预付款，也不再追加审计。
        if (PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status())) {
            PrepaymentRow existing = repository.findPrepayment(purchaseOrderId)
                    .orElseThrow(() -> new IllegalStateException("平台订单已支付但缺少预付款：" + purchaseOrderId));
            long originalAuditEventId = platformOrder.pullAuditEventId() == null
                    ? existing.auditEventId() : platformOrder.pullAuditEventId();
            PurchaseOrderDetailView detail = detail(purchaseOrderId);
            String message = "模拟平台订单 " + platformOrder.platformOrderNo()
                    + " 已完成订单拉取；预付款 " + existing.prepaymentId() + " ¥" + formatMoney(existing.amount())
                    + " 已存在，本次未重复生成预付款或审计记录。这是模拟动作，不代表真实交易或真实付款。";
            return new PlatformOrderActionResult(detail, originalAuditEventId, true, message);
        }

        OffsetDateTime now = clock.now();
        String prepaymentId = "PREPAY-" + purchaseOrderId;
        BigDecimal amount = platformOrder.totalAmount().setScale(2, RoundingMode.HALF_UP);
        int paidQuantity = platformOrder.totalQuantity();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", purchaseOrderId);
        details.put("platformOrderId", platformOrder.platformOrderId());
        details.put("platformOrderNo", platformOrder.platformOrderNo());
        details.put("statusBefore", PLATFORM_ORDER_STATUS_PENDING_PULL);
        details.put("statusAfter", PLATFORM_ORDER_STATUS_PAID);
        details.put("statusLabel", platformOrderStatusLabel(PLATFORM_ORDER_STATUS_PAID));
        details.put("prepaymentId", prepaymentId);
        details.put("prepaymentAmount", formatMoney(amount));
        details.put("amount", formatMoney(amount));
        details.put("currency", platformOrder.currency());
        details.put("paidQuantity", paidQuantity);
        details.put("simulated", true);
        details.put("simulationLabel", SIMULATION_LABEL);
        details.put("realTransaction", false);
        details.put("realPayment", false);
        details.put("dataSource", DataSourceKinds.SIMULATED_PLATFORM_ACTION);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.SIMULATED_PLATFORM_ACTION));
        details.put("stageBefore", STAGE_PENDING_ORDER_PULL);
        details.put("stageAfter", STAGE_PENDING_SHIPMENT);
        details.put("doesNotWrite", List.of("INVENTORY", "SHIPMENT", "RECEIPT", "ACCEPTANCE", "REFUND"));

        String summary = "采购 " + context.operator().name() + "（" + context.role().getLabel()
                + "）在模拟 1688 平台拉取订单 " + platformOrder.platformOrderNo() + "：视为已支付（模拟），平台已付数量 "
                + paidQuantity + " 个，记录预付款 " + prepaymentId + " ¥" + formatMoney(amount)
                + "；不代表真实交易或真实付款。";
        long auditEventId = auditService.record(context, ACTION_SIMULATED_ORDER_PULLED, "PURCHASE_ORDER",
                purchaseOrderId, summary, details, DataSourceKinds.SIMULATED_PLATFORM_ACTION);

        // 状态转换带 PENDING_PULL 条件并由采购单行锁串行化；审计、状态与预付款同事务提交/回滚。
        int updated = repository.markPlatformOrderPaid(platformOrder.platformOrderId(), now,
                context.operator().id(), context.operator().name(), context.role().name(), auditEventId);
        if (updated != 1) {
            throw ApiException.businessState("PLATFORM_ORDER_ALREADY_PAID",
                    "模拟平台订单 " + platformOrder.platformOrderNo() + " 已完成订单拉取，本次未重复生成预付款。");
        }
        repository.insertPrepayment(new PrepaymentRow(
                0L,
                prepaymentId,
                purchaseOrderId,
                platformOrder.platformOrderId(),
                amount,
                platformOrder.currency(),
                paidQuantity,
                PREPAYMENT_STATUS_RECORDED,
                true,
                DataSourceKinds.SIMULATED_PLATFORM_ACTION,
                now,
                context.operator().id(),
                context.operator().name(),
                context.role().name(),
                auditEventId));

        PurchaseOrderDetailView detail = detail(purchaseOrderId);
        String message = "已在模拟 1688 平台拉取订单 " + platformOrder.platformOrderNo()
                + "，标记为已支付（模拟）并记录预付款 " + prepaymentId + " ¥" + formatMoney(amount)
                + "（平台已付数量 " + paidQuantity + " 个）。这是模拟动作，不代表真实交易或真实付款；采购单阶段为待发货。";
        return new PlatformOrderActionResult(detail, auditEventId, false, message);
    }

    // ------------------------------------------------ T7 simulated supplier shipment batches

    /**
     * 模拟供应商分批发货：仅采购；仅已完成订单拉取（模拟平台订单视为已支付）且未关闭的采购单可发货。
     * 每批属于一个采购行并指定一个已分配给该行的目的仓库；累计声明发货量不得超过该仓分配量，
     * 也不得超过采购行未发余量（下单数量 - 已声明发货量 - 已取消未发数量）。
     * 只写发货批次与审计：不改变库存、已验收成本或预付款，不自动生成未发差异。
     */
    public ShipmentActionResult createShipmentBatch(OperatorContext context, String purchaseOrderId, JsonNode body,
                                                    String path) {
        requirePurchaserForShipment(context, "CREATE_SHIPMENT_BATCH", path);
        ShipmentRequest request = parseShipmentRequest(body);
        ShipmentActionResult result = transactionTemplate.execute(status ->
                createShipmentBatchInTransaction(context, purchaseOrderId, request));
        if (result == null) {
            throw new IllegalStateException("模拟发货事务未返回结果");
        }
        return result;
    }

    private ShipmentActionResult createShipmentBatchInTransaction(OperatorContext context, String purchaseOrderId,
                                                                  ShipmentRequest request) {
        // 锁定采购单行以串行化同一采购单的并发发货，避免并发请求突破仓配上限或未发余量。
        OrderRow order = repository.lockOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        if (order.closedAt() != null) {
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + purchaseOrderId + " 已关闭，不能创建模拟供应商发货批次；关闭后所有发货、收货、验收、上架、差异处理和退款写入都拒绝。");
        }
        PlatformOrderRow platformOrder = repository.findPlatformOrder(purchaseOrderId).orElse(null);
        if (platformOrder == null) {
            throw ApiException.businessState("PLATFORM_ORDER_NOT_PLACED",
                    "采购单 " + purchaseOrderId + " 尚未模拟下单，没有 1688 平台订单，不能发货（不能创建模拟供应商发货批次）；"
                            + "请先由采购执行「模拟下单」并完成「订单拉取」。这是模拟动作，不代表真实交易或真实物流。");
        }
        if (!PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status())) {
            throw ApiException.businessState("ORDER_NOT_PAID",
                    "采购单 " + purchaseOrderId + " 的模拟平台订单 " + platformOrder.platformOrderNo()
                            + " 尚待拉取，未视为已支付，不能发货（不能创建模拟供应商发货批次）；请先由采购完成「订单拉取」。"
                            + "这是模拟动作，不代表真实交易、真实付款或真实物流。");
        }

        List<LineRow> lines = repository.findLines(purchaseOrderId);
        LineRow line = resolveShipmentLine(lines, request);
        WarehouseRow destination = repository.findWarehouses().stream()
                .filter(row -> row.warehouseId().equals(request.warehouseId()))
                .findFirst().orElse(null);
        if (destination == null) {
            throw ApiException.input("UNKNOWN_WAREHOUSE",
                    "未找到仓库：" + request.warehouseId() + "，不能作为发货目的仓；请选择该采购行已分配的仓库。",
                    Map.of("warehouseId", request.warehouseId()));
        }
        List<AllocationRow> allocations = repository.findLineAllocations(line.lineId());
        AllocationRow allocation = allocations.stream()
                .filter(row -> row.warehouseId().equals(destination.warehouseId()))
                .findFirst().orElse(null);
        if (allocation == null) {
            throw ApiException.input("WAREHOUSE_NOT_ALLOCATED",
                    "仓库 " + destination.warehouseName() + "（" + request.warehouseId() + "）未分配给采购行 #" + line.lineNo()
                            + "，不能作为该采购行的发货目的仓；请选择该采购行已分配的仓库（"
                            + String.join("、", allocations.stream().map(AllocationRow::warehouseName).toList())
                            + "）。",
                    Map.of("warehouseId", request.warehouseId(), "lineId", line.lineId(), "lineNo", line.lineNo()));
        }

        int declaredByWarehouse = repository.declaredQuantityByLineWarehouse(line.lineId(), allocation.warehouseId());
        int warehouseRemainingBefore = allocation.quantity() - declaredByWarehouse;
        int declaredByLine = repository.declaredQuantityByLine(line.lineId());
        int cancelledUnshipped = cancelledUnshippedQuantity(line.lineId());
        int pendingShort = warehouseAcceptanceRepository.pendingShortQuantityByLine(line.lineId());
        int unshippedRemainingBefore = line.orderedQuantity() - declaredByLine - cancelledUnshipped;
        int availableToShipBefore = Math.max(0, unshippedRemainingBefore - pendingShort);

        if (request.quantity() > warehouseRemainingBefore) {
            throw ApiException.businessState("WAREHOUSE_ALLOCATION_EXCEEDED",
                    "模拟发货被拒绝：采购行 #" + line.lineNo() + " 的" + allocation.warehouseName() + "已分配 "
                            + allocation.quantity() + " 个，已声明发货 " + declaredByWarehouse + " 个，仓配余量 "
                            + warehouseRemainingBefore + " 个；本次请求 " + request.quantity()
                            + " 个超过该仓仓配上限。未创建发货批次，未改变任何数量。");
        }
        if (request.quantity() > unshippedRemainingBefore) {
            throw ApiException.businessState("UNSHIPPED_QUANTITY_EXCEEDED",
                    "模拟发货被拒绝：采购行 #" + line.lineNo() + " 未发余量 " + unshippedRemainingBefore
                            + " 个（下单数量 " + line.orderedQuantity() + " - 已声明发货 " + declaredByLine
                            + " - 已取消未发 " + cancelledUnshipped + "）；本次请求 " + request.quantity()
                            + " 个超过未发余量。未创建发货批次，未改变任何数量。");
        }
        if (request.quantity() > availableToShipBefore) {
            throw ApiException.businessState("UNSHIPPED_QUANTITY_RESERVED_BY_PENDING_SHORT",
                    "模拟发货被拒绝：采购行 #" + line.lineNo() + " 未发余量 " + unshippedRemainingBefore
                            + " 个，其中待处理（PENDING）未发差异预占 " + pendingShort
                            + " 个（尚未取消，不是已取消未发），可继续发货余量 " + availableToShipBefore
                            + " 个；本次请求 " + request.quantity()
                            + " 个超过可继续发货余量。待处理 SHORT 预占的数量不得再次声明发货；"
                            + "请先由采购处理待处理未发差异（退款、不补发）。未创建发货批次，未改变任何数量。");
        }

        int newDeclaredByLine = declaredByLine + request.quantity();
        int newDeclaredByWarehouse = declaredByWarehouse + request.quantity();
        int warehouseRemainingAfter = allocation.quantity() - newDeclaredByWarehouse;
        int unshippedRemainingAfter = line.orderedQuantity() - newDeclaredByLine - cancelledUnshipped;
        int availableToShipAfter = Math.max(0, unshippedRemainingAfter - pendingShort);
        long sequence = repository.nextShipmentBatchSequence();
        String batchId = String.format("SHIP-%04d", sequence);
        String trackingNo = "SIM-TRACK-" + batchId;
        OffsetDateTime now = clock.now();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", purchaseOrderId);
        details.put("shipmentBatchId", batchId);
        details.put("shipmentBatchNo", batchId);
        details.put("lineId", line.lineId());
        details.put("lineNo", line.lineNo());
        details.put("skuCode", line.skuCode());
        details.put("warehouseId", allocation.warehouseId());
        details.put("warehouseName", allocation.warehouseName());
        details.put("supplierDeclaredQuantity", request.quantity());
        details.put("cumulativeDeclaredQuantity", newDeclaredByLine);
        details.put("warehouseAllocatedQuantity", allocation.quantity());
        details.put("warehouseDeclaredBefore", declaredByWarehouse);
        details.put("warehouseRemainingQuantity", warehouseRemainingAfter);
        details.put("warehouseRemainingBeforeQuantity", warehouseRemainingBefore);
        details.put("unshippedRemainingQuantity", unshippedRemainingAfter);
        details.put("unshippedRemainingBeforeQuantity", unshippedRemainingBefore);
        details.put("cancelledUnshippedQuantity", cancelledUnshipped);
        details.put("pendingShortReservedQuantity", pendingShort);
        details.put("availableToShipBeforeQuantity", availableToShipBefore);
        details.put("availableToShipAfterQuantity", availableToShipAfter);
        details.put("simulated", true);
        details.put("simulationLabel", SIMULATION_LABEL);
        details.put("realLogistics", false);
        details.put("simulatedCarrier", SIMULATED_CARRIER);
        details.put("simulatedTrackingNo", trackingNo);
        details.put("logisticsNote", request.logisticsNote());
        details.put("status", SHIPMENT_BATCH_STATUS_DECLARED);
        details.put("statusLabel", shipmentBatchStatusLabel(SHIPMENT_BATCH_STATUS_DECLARED));
        details.put("dataSource", DataSourceKinds.SIMULATED_PLATFORM_ACTION);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.SIMULATED_PLATFORM_ACTION));
        details.put("stageBefore", shipmentStageCode(newDeclaredByLine - request.quantity()));
        details.put("stageAfter", shipmentStageCode(newDeclaredByLine));
        details.put("doesNotWrite", List.of("INVENTORY", "INVENTORY_MOVEMENT", "ACCEPTED_COST", "PREPAYMENT",
                "SHORT_DIFFERENCE"));

        String summary = "采购 " + context.operator().name() + "（" + context.role().getLabel()
                + "）创建模拟供应商发货批次 " + batchId + "：采购单 " + purchaseOrderId + "，采购行 #" + line.lineNo()
                + "（" + line.skuCode() + "），目的仓 " + allocation.warehouseName() + "，供应商声明发货量 "
                + request.quantity() + " 个，模拟物流 " + SIMULATED_CARRIER + " / " + trackingNo
                + "；累计声明发货 " + newDeclaredByLine + " 个、在途 " + newDeclaredByLine + " 个、未发余量 "
                + unshippedRemainingAfter + " 个，" + allocation.warehouseName() + "仓配余量 " + warehouseRemainingAfter
                + " 个；待处理（PENDING）未发差异预占 " + pendingShort + " 个（尚未取消，不是已取消未发），"
                + "可继续发货余量 " + availableToShipAfter + " 个；"
                + "仅产生模拟声明发货与在途，不增加库存、已验收成本或预付款，不自动生成未发差异；不代表真实物流。";
        long auditEventId = auditService.record(context, ACTION_SIMULATED_SHIPMENT_DECLARED, "PURCHASE_ORDER",
                purchaseOrderId, summary, details, DataSourceKinds.SIMULATED_PLATFORM_ACTION);

        ShipmentBatchRow draft = new ShipmentBatchRow(
                0L,
                batchId,
                batchId,
                purchaseOrderId,
                line.lineId(),
                line.lineNo(),
                line.skuCode(),
                line.skuName(),
                allocation.warehouseId(),
                allocation.warehouseName(),
                request.quantity(),
                SHIPMENT_BATCH_STATUS_DECLARED,
                true,
                DataSourceKinds.SIMULATED_PLATFORM_ACTION,
                SIMULATED_CARRIER,
                trackingNo,
                request.logisticsNote(),
                now,
                context.operator().id(),
                context.operator().name(),
                context.role().name(),
                auditEventId);
        repository.insertShipmentBatch(draft);
        // T12：发货声明本身通常不会满足全部关闭条件，但最后一个动作可能是补足未发/可收余量的发货；
        // 统一在同一事务内重新评估关闭条件，满足则自动关闭。
        closeService.closeIfEligible(context, purchaseOrderId, "CREATE_SHIPMENT_BATCH");

        PurchaseOrderDetailView detail = detail(purchaseOrderId);
        ShipmentBatchView batchView = detail.shipmentBatches().stream()
                .filter(item -> batchId.equals(item.shipmentBatchId()))
                .findFirst()
                .orElseGet(() -> shipmentBatchView(draft));
        String message = "已创建模拟供应商发货批次 " + batchId + "：采购单 " + purchaseOrderId + "，采购行 #"
                + line.lineNo() + "，目的仓 " + allocation.warehouseName() + "，供应商声明发货量 "
                + request.quantity() + " 个；累计声明发货 " + newDeclaredByLine + " 个、在途 " + newDeclaredByLine
                + " 个、未发余量 " + unshippedRemainingAfter + " 个，" + allocation.warehouseName() + "仓配余量 "
                + warehouseRemainingAfter + " 个；待处理（PENDING）未发差异预占 " + pendingShort
                + " 个（尚未取消，不是已取消未发），可继续发货余量 " + availableToShipAfter + " 个。"
                + "这是模拟发货声明（模拟物流 " + trackingNo
                + "），不代表真实物流，也未发生仓库实收；不增加库存、已验收成本或预付款，不自动生成未发差异。";
        return new ShipmentActionResult(detail, batchView, auditEventId, message);
    }

    private void requirePurchaserForShipment(OperatorContext context, String action, String path) {
        if (context.role() != Role.PURCHASER) {
            auditService.recordPermissionDeniedAction(context, action, "POST", path, "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden("模拟供应商发货只能由采购角色执行；当前角色「" + context.role().getLabel()
                    + "」无权创建发货批次。仓库与财务只能只读查看发货批次与仓配余量，不能创建发货。");
        }
    }

    /** 解析模拟发货请求：只接受采购行标识、目的仓、正整数发货量与可选模拟物流备注；结果字段一律拒绝。 */
    private ShipmentRequest parseShipmentRequest(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ApiException.input("INVALID_REQUEST_BODY", "请求体必须是 JSON 对象。", null);
        }
        Set<String> allowed = Set.of("lineId", "lineNo", "warehouseId", "destinationWarehouseId", "quantity",
                "declaredQuantity", "supplierDeclaredShippedQuantity", "logisticsNote");
        for (String field : iterable(body.fieldNames())) {
            if (!allowed.contains(field)) {
                throw ApiException.input("CLIENT_RESULT_NOT_ACCEPTED",
                        "批次编号、累计发货量、仓配余量、状态、库存或财务结果由服务端按事实计算，不接受客户端提交（字段 "
                                + field + "）。",
                        Map.of("field", field));
            }
        }

        Long lineId = null;
        Integer lineNo = null;
        if (body.has("lineId")) {
            JsonNode node = body.get("lineId");
            if (!node.isIntegralNumber() || !node.canConvertToLong() || node.asLong() <= 0) {
                throw ApiException.input("INVALID_PURCHASE_LINE", "lineId 必须是正整数。", Map.of("field", "lineId"));
            }
            lineId = node.asLong();
        }
        if (body.has("lineNo")) {
            JsonNode node = body.get("lineNo");
            if (!node.isIntegralNumber() || !node.canConvertToInt() || node.asInt() <= 0) {
                throw ApiException.input("INVALID_PURCHASE_LINE", "lineNo 必须是正整数。", Map.of("field", "lineNo"));
            }
            lineNo = node.asInt();
        }
        if (lineId == null && lineNo == null) {
            throw ApiException.input("INVALID_PURCHASE_LINE", "必须提供采购行标识 lineId 或 lineNo，发货批次只能属于一个采购行。",
                    Map.of("field", "lineId"));
        }

        String warehouseId = null;
        for (String key : List.of("warehouseId", "destinationWarehouseId")) {
            if (body.has(key)) {
                JsonNode node = body.get(key);
                if (!node.isTextual()) {
                    throw ApiException.input("INVALID_WAREHOUSE",
                            "发货目的仓 " + key + " 必须是字符串。", Map.of("field", key));
                }
                String value = node.asText().trim();
                if (value.isEmpty() || value.length() > MAX_WAREHOUSE_ID_LENGTH) {
                    throw ApiException.input("INVALID_WAREHOUSE",
                            "发货目的仓不能为空且不能超过 " + MAX_WAREHOUSE_ID_LENGTH + " 个字符。", Map.of("field", key));
                }
                if (warehouseId != null && !warehouseId.equals(value)) {
                    throw ApiException.input("INVALID_WAREHOUSE", "warehouseId 与 destinationWarehouseId 不一致。",
                            Map.of("field", key));
                }
                warehouseId = value;
            }
        }
        if (warehouseId == null) {
            throw ApiException.input("INVALID_WAREHOUSE", "必须提供发货目的仓 warehouseId。", Map.of("field", "warehouseId"));
        }

        Integer quantity = null;
        for (String key : List.of("quantity", "declaredQuantity", "supplierDeclaredShippedQuantity")) {
            if (!body.has(key)) {
                continue;
            }
            int value = requirePositiveQuantity(body.get(key), "INVALID_SHIPMENT_QUANTITY",
                    "供应商声明发货量（" + key + "）");
            if (quantity != null && quantity != value) {
                throw ApiException.input("INVALID_SHIPMENT_QUANTITY", "一次请求只能提交一个供应商声明发货量。",
                        Map.of("field", key));
            }
            quantity = value;
        }
        if (quantity == null) {
            throw ApiException.input("INVALID_SHIPMENT_QUANTITY",
                    "必须提供供应商声明发货量 quantity（1 到 " + MAX_QUANTITY + " 之间的正整数）。",
                    Map.of("min", 1, "max", MAX_QUANTITY));
        }

        String logisticsNote = null;
        if (body.has("logisticsNote") && !body.get("logisticsNote").isNull()) {
            JsonNode node = body.get("logisticsNote");
            if (!node.isTextual()) {
                throw ApiException.input("INVALID_LOGISTICS_NOTE", "模拟物流备注必须是字符串。",
                        Map.of("field", "logisticsNote"));
            }
            String value = node.asText().trim();
            if (value.length() > MAX_SHIPMENT_NOTE_LENGTH) {
                throw ApiException.input("INVALID_LOGISTICS_NOTE",
                        "模拟物流备注不能超过 " + MAX_SHIPMENT_NOTE_LENGTH + " 个字符。",
                        Map.of("field", "logisticsNote"));
            }
            logisticsNote = value.isEmpty() ? null : value;
        }
        return new ShipmentRequest(lineId, lineNo, warehouseId, quantity, logisticsNote);
    }

    private LineRow resolveShipmentLine(List<LineRow> lines, ShipmentRequest request) {
        for (LineRow line : lines) {
            boolean idMatches = request.lineId() != null && line.lineId() == request.lineId();
            boolean noMatches = request.lineNo() != null && line.lineNo() == request.lineNo();
            boolean idGiven = request.lineId() != null;
            boolean noGiven = request.lineNo() != null;
            if ((!idGiven || idMatches) && (!noGiven || noMatches)) {
                return line;
            }
        }
        throw ApiException.input("PURCHASE_LINE_NOT_IN_ORDER",
                "指定的采购行不属于当前采购单：lineId=" + request.lineId() + "，lineNo=" + request.lineNo()
                        + "。发货批次只能属于该采购单的一个采购行。",
                Map.of("lineId", request.lineId() == null ? "" : request.lineId(),
                        "lineNo", request.lineNo() == null ? "" : request.lineNo()));
    }

    private static Iterable<String> iterable(java.util.Iterator<String> iterator) {
        List<String> fields = new ArrayList<>();
        iterator.forEachRemaining(fields::add);
        return fields;
    }

    // ------------------------------------------------ T11 short / damaged discrepancies: refund, no replacement

    /**
     * 创建未发（SHORT）差异：仅采购；只对未发余量（下单数量 - 已声明发货量 - 已取消未发数量）创建，
     * 且必须在订单拉取（模拟视为已支付）且该采购行已有供应商声明发货之后；发货前、未支付、非正数或
     * 超过未发余量的请求被拒绝且无副作用。只写差异与审计，不立即取消、不形成待退、不写库存。
     */
    public DiscrepancyActionResult createShortDiscrepancy(OperatorContext context, String purchaseOrderId,
                                                          JsonNode body, String path) {
        requirePurchaserForDiscrepancy(context, "CREATE_SHORT_DISCREPANCY", path);
        ShortDiscrepancyRequest request = parseShortDiscrepancyRequest(body);
        DiscrepancyActionResult result = transactionTemplate.execute(status ->
                createShortDiscrepancyInTransaction(context, purchaseOrderId, request));
        if (result == null) {
            throw new IllegalStateException("未发差异创建事务未返回结果");
        }
        return result;
    }

    private DiscrepancyActionResult createShortDiscrepancyInTransaction(OperatorContext context,
                                                                         String purchaseOrderId,
                                                                         ShortDiscrepancyRequest request) {
        OrderRow order = repository.lockOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        if (order.closedAt() != null) {
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + purchaseOrderId + " 已关闭，不能创建未发差异；关闭后所有发货、收货、验收、上架、"
                            + "差异处理和退款写入都拒绝。");
        }
        PlatformOrderRow platformOrder = repository.findPlatformOrder(purchaseOrderId).orElse(null);
        if (platformOrder == null) {
            throw ApiException.businessState("PLATFORM_ORDER_NOT_PLACED",
                    "采购单 " + purchaseOrderId + " 尚未模拟下单，没有 1688 平台订单，不能创建未发差异；"
                            + "请先由采购执行「模拟下单」并完成「订单拉取」。");
        }
        if (!PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status())) {
            throw ApiException.businessState("ORDER_NOT_PAID",
                    "采购单 " + purchaseOrderId + " 的模拟平台订单 " + platformOrder.platformOrderNo()
                            + " 尚待拉取，未视为已支付，不能创建未发差异；请先由采购完成「订单拉取」。");
        }
        List<LineRow> lines = repository.findLines(purchaseOrderId);
        LineRow line = resolveDiscrepancyLine(lines, request);
        int declaredByLine = repository.declaredQuantityByLine(line.lineId());
        int cancelledUnshipped = cancelledUnshippedQuantity(line.lineId());
        if (declaredByLine <= 0) {
            throw ApiException.businessState("SHORT_BEFORE_SHIPMENT_NOT_ALLOWED",
                    "采购行 #" + line.lineNo() + " 尚无供应商声明发货，不能在发货前创建未发差异；"
                            + "未发差异只能在供应商声明发货后就未发余量创建（发货前创建被拒绝）。"
                            + "未创建差异，未改变任何数量。");
        }
        int pendingShortBefore = warehouseAcceptanceRepository.pendingShortQuantityByLine(line.lineId());
        int unshippedRemainingBefore = line.orderedQuantity() - declaredByLine - cancelledUnshipped;
        int availableToCreateBefore = Math.max(0, unshippedRemainingBefore - pendingShortBefore);
        if (request.quantity() > unshippedRemainingBefore) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("purchaseOrderId", purchaseOrderId);
            details.put("lineId", line.lineId());
            details.put("lineNo", line.lineNo());
            details.put("orderedQuantity", line.orderedQuantity());
            details.put("declaredShippedQuantity", declaredByLine);
            details.put("cancelledUnshippedQuantity", cancelledUnshipped);
            details.put("unshippedRemainingQuantity", unshippedRemainingBefore);
            details.put("requestedQuantity", request.quantity());
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,
                    com.mabang.common.ErrorCategory.BUSINESS_STATE, "UNSHIPPED_QUANTITY_EXCEEDED",
                    "未发差异创建被拒绝：采购行 #" + line.lineNo() + " 下单数量 " + line.orderedQuantity()
                            + " 个，累计已声明发货 " + declaredByLine + " 个，已取消未发 " + cancelledUnshipped
                            + " 个，未发余量 " + unshippedRemainingBefore + " 个；本次请求 " + request.quantity()
                            + " 个超过未发余量。未创建差异，未改变任何数量。", details);
        }
        if (request.quantity() > availableToCreateBefore) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("purchaseOrderId", purchaseOrderId);
            details.put("lineId", line.lineId());
            details.put("lineNo", line.lineNo());
            details.put("orderedQuantity", line.orderedQuantity());
            details.put("declaredShippedQuantity", declaredByLine);
            details.put("cancelledUnshippedQuantity", cancelledUnshipped);
            details.put("unshippedRemainingQuantity", unshippedRemainingBefore);
            details.put("pendingShortReservedQuantity", pendingShortBefore);
            details.put("availableToCreateShortQuantity", availableToCreateBefore);
            details.put("requestedQuantity", request.quantity());
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,
                    com.mabang.common.ErrorCategory.BUSINESS_STATE,
                    "UNSHIPPED_QUANTITY_RESERVED_BY_PENDING_SHORT",
                    "未发差异创建被拒绝：采购行 #" + line.lineNo() + " 下单数量 " + line.orderedQuantity()
                            + " 个，累计已声明发货 " + declaredByLine + " 个，已取消未发 " + cancelledUnshipped
                            + " 个，未发余量 " + unshippedRemainingBefore + " 个；其中待处理（PENDING）未发差异预占 "
                            + pendingShortBefore + " 个（尚未取消，不是已取消未发），可创建未发差异余量 "
                            + availableToCreateBefore + " 个；本次请求 " + request.quantity()
                            + " 个超过可创建未发差异余量。待处理 SHORT 预占不得重复创建；"
                            + "未创建差异，未改变任何数量，未写入审计。", details);
        }
        int pendingShortAfter = pendingShortBefore + request.quantity();
        int availableToCreateAfter = Math.max(0, unshippedRemainingBefore - pendingShortAfter);
        OffsetDateTime now = clock.now();
        long sequence = warehouseAcceptanceRepository.nextDiscrepancySequence();
        String discrepancyId = String.format("DIFF-%04d", sequence);
        BigDecimal unitPrice = line.unitPrice();
        BigDecimal amount = unitPrice.multiply(BigDecimal.valueOf(request.quantity()))
                .setScale(2, RoundingMode.HALF_UP);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", purchaseOrderId);
        details.put("discrepancyId", discrepancyId);
        details.put("discrepancyNo", discrepancyId);
        details.put("discrepancyType", WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT);
        details.put("discrepancyTypeLabel", WarehouseAcceptanceViews.discrepancyTypeLabel(
                WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT));
        details.put("lineId", line.lineId());
        details.put("lineNo", line.lineNo());
        details.put("skuCode", line.skuCode());
        details.put("quantity", request.quantity());
        details.put("unitPrice", formatMoney(unitPrice));
        details.put("amount", formatMoney(amount));
        details.put("currency", line.currency());
        details.put("declaredShippedQuantity", declaredByLine);
        details.put("cancelledUnshippedQuantity", cancelledUnshipped);
        details.put("unshippedRemainingBeforeQuantity", unshippedRemainingBefore);
        details.put("unshippedRemainingAfterQuantity", unshippedRemainingBefore);
        details.put("pendingShortReservedBeforeQuantity", pendingShortBefore);
        details.put("pendingShortReservedAfterQuantity", pendingShortAfter);
        details.put("availableToCreateShortBeforeQuantity", availableToCreateBefore);
        details.put("availableToCreateShortAfterQuantity", availableToCreateAfter);
        details.put("processingConstraint", WarehouseAcceptanceViews.PROCESSING_TYPE_REFUND_NO_REPLACEMENT);
        details.put("processingConstraintLabel",
                WarehouseAcceptanceViews.PROCESSING_TYPE_REFUND_NO_REPLACEMENT_LABEL);
        details.put("status", WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING);
        details.put("statusLabel", WarehouseAcceptanceViews.discrepancyStatusLabel(
                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING));
        details.put("operatorId", context.operator().id());
        details.put("operatorName", context.operator().name());
        details.put("operatorRole", context.role().name());
        details.put("dataSource", DataSourceKinds.PURCHASER_DISCREPANCY_ACTION);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.PURCHASER_DISCREPANCY_ACTION));
        details.put("doesNotWrite", List.of("CANCELLED_UNSHIPPED", "INVENTORY", "ACCEPTED_COST", "PREPAYMENT",
                "REFUND", "RESHIPMENT", "PURCHASE_ORDER_CLOSED"));
        String summary = "采购 " + context.operator().name() + "（" + context.role().getLabel()
                + "）为采购单 " + purchaseOrderId + " 采购行 #" + line.lineNo() + " 创建未发差异 " + discrepancyId
                + "：数量 " + request.quantity() + " 个，冻结单价 ¥" + formatMoney(unitPrice) + "，差异金额 ¥"
                + formatMoney(amount) + "；未发余量 " + unshippedRemainingBefore + " 个，当前待处理（不立即取消、不形成待退）；"
                + "待处理（PENDING）未发差异预占 " + pendingShortAfter + " 个（尚未取消，不是已取消未发），"
                + "可创建未发差异余量 " + availableToCreateAfter + " 个；只能处理为退款、不补发。";
        long auditEventId = auditService.record(context, ACTION_SHORT_DISCREPANCY_CREATED, "DISCREPANCY_ITEM",
                discrepancyId, summary, details, DataSourceKinds.PURCHASER_DISCREPANCY_ACTION);
        DiscrepancyRow discrepancy = new DiscrepancyRow(
                0L,
                discrepancyId,
                discrepancyId,
                purchaseOrderId,
                line.lineId(),
                line.lineNo(),
                line.skuCode(),
                line.skuName(),
                null,
                null,
                null,
                null,
                WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                request.quantity(),
                unitPrice,
                line.currency(),
                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING,
                null,
                DataSourceKinds.PURCHASER_DISCREPANCY_ACTION,
                now,
                context.operator().id(),
                context.operator().name(),
                context.role().name(),
                auditEventId,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        warehouseAcceptanceRepository.insertDiscrepancy(discrepancy);
        // T12：创建待处理差异后不可能满足“无待处理差异”，仍统一评估（不满足时保持打开、无副作用）。
        closeService.closeIfEligible(context, purchaseOrderId, "CREATE_SHORT_DISCREPANCY");

        PurchaseOrderDetailView detail = detail(purchaseOrderId);
        DiscrepancyItemView view = detail.discrepancyItems().stream()
                .filter(item -> discrepancyId.equals(item.discrepancyId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("创建后无法读取未发差异：" + discrepancyId));
        String message = "已创建未发差异 " + discrepancyId + "：采购单 " + purchaseOrderId + "，采购行 #"
                + line.lineNo() + "，数量 " + request.quantity() + " 个 × ¥" + formatMoney(unitPrice) + " = ¥"
                + formatMoney(amount) + "；当前待处理，不会自动取消或补发；只能由采购处理为「退款、不补发」。";
        return new DiscrepancyActionResult(detail, view, auditEventId, message);
    }

    /**
     * 处理差异为「退款、不补发」：仅采购；两类差异都只有这一种处理方式。
     * SHORT 确认后对应数量记为已取消未发并形成供应商待退；DAMAGED 确认后保留残次品库存并形成供应商待退。
     * 确认后不能撤回、不能重复处理；不写库存、不补发、不退货、不换货、不人工改金额、不确认退款到账。
     */
    public DiscrepancyActionResult processDiscrepancy(OperatorContext context, String purchaseOrderId,
                                                      String discrepancyId, JsonNode body, String path) {
        requirePurchaserForDiscrepancy(context, "PROCESS_DISCREPANCY", path);
        parseProcessDiscrepancyRequest(body);
        DiscrepancyActionResult result = transactionTemplate.execute(status ->
                processDiscrepancyInTransaction(context, purchaseOrderId, discrepancyId));
        if (result == null) {
            throw new IllegalStateException("差异处理事务未返回结果");
        }
        return result;
    }

    private DiscrepancyActionResult processDiscrepancyInTransaction(OperatorContext context, String purchaseOrderId,
                                                                    String discrepancyId) {
        OrderRow order = repository.lockOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        if (order.closedAt() != null) {
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + purchaseOrderId + " 已关闭，不能处理差异；关闭后所有发货、收货、验收、上架、"
                            + "差异处理和退款写入都拒绝。");
        }
        DiscrepancyRow discrepancy = warehouseAcceptanceRepository.findDiscrepancy(purchaseOrderId, discrepancyId)
                .orElseThrow(() -> ApiException.notFound(
                        "采购单 " + purchaseOrderId + " 下未找到差异事项：" + discrepancyId + "。"));
        if (!WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(discrepancy.status())) {
            throw ApiException.businessState("DISCREPANCY_ALREADY_PROCESSED",
                    "差异 " + discrepancyId + " 已处理为「"
                            + WarehouseAcceptanceViews.discrepancyStatusLabel(discrepancy.status())
                            + "」，不能重复处理也不能撤回；未产生重复待退、未重复取消未发、未改变库存。");
        }
        LineRow line = repository.findLines(purchaseOrderId).stream()
                .filter(item -> item.lineId() == discrepancy.lineId())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("差异缺少采购行：" + discrepancy.lineId()));
        int declaredByLine = repository.declaredQuantityByLine(line.lineId());
        int cancelledBefore = cancelledUnshippedQuantity(line.lineId());
        int unshippedBefore = line.orderedQuantity() - declaredByLine - cancelledBefore;
        boolean shortType = WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT.equals(discrepancy.discrepancyType());
        int pendingShortBefore = warehouseAcceptanceRepository.pendingShortQuantityByLine(line.lineId());
        int pendingShortAfter = shortType
                ? Math.max(0, pendingShortBefore - discrepancy.quantity()) : pendingShortBefore;
        int cancelledAfter = cancelledBefore;
        int unshippedAfter = unshippedBefore;
        if (shortType) {
            if (discrepancy.quantity() > unshippedBefore) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("purchaseOrderId", purchaseOrderId);
                details.put("discrepancyId", discrepancyId);
                details.put("lineId", line.lineId());
                details.put("lineNo", line.lineNo());
                details.put("orderedQuantity", line.orderedQuantity());
                details.put("declaredShippedQuantity", declaredByLine);
                details.put("cancelledUnshippedQuantity", cancelledBefore);
                details.put("unshippedRemainingQuantity", unshippedBefore);
                details.put("discrepancyQuantity", discrepancy.quantity());
                throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,
                        com.mabang.common.ErrorCategory.BUSINESS_STATE, "UNSHIPPED_QUANTITY_EXCEEDED",
                        "未发差异 " + discrepancyId + " 处理被拒绝：采购行 #" + line.lineNo() + " 下单数量 "
                                + line.orderedQuantity() + " 个，累计已声明发货 " + declaredByLine + " 个，已取消未发 "
                                + cancelledBefore + " 个，未发余量 " + unshippedBefore + " 个；差异数量 "
                                + discrepancy.quantity() + " 个超过当前未发余量。未处理差异，未新增取消或待退。",
                        details);
            }
            cancelledAfter = cancelledBefore + discrepancy.quantity();
            unshippedAfter = unshippedBefore - discrepancy.quantity();
        }
        BigDecimal refundAmount = SupplierRefundLedger.computedRefundAmount(
                discrepancy.unitPrice(), discrepancy.quantity());
        List<DiscrepancyRow> beforeRows = warehouseAcceptanceRepository.findDiscrepancyItemsByOrder(purchaseOrderId);
        BigDecimal refundBefore = processedRefundTotal(beforeRows);
        int refundQuantityBefore = processedRefundQuantity(beforeRows);
        BigDecimal refundAfter = refundBefore.add(refundAmount);
        int refundQuantityAfter = refundQuantityBefore + discrepancy.quantity();
        OffsetDateTime now = clock.now();
        String processingType = WarehouseAcceptanceViews.PROCESSING_TYPE_REFUND_NO_REPLACEMENT;
        String processingTypeLabel = WarehouseAcceptanceViews.PROCESSING_TYPE_REFUND_NO_REPLACEMENT_LABEL;
        String inventoryEffect = shortType ? "NO_INVENTORY_CHANGE" : "DEFECTIVE_RETAINED";
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", purchaseOrderId);
        details.put("discrepancyId", discrepancyId);
        details.put("discrepancyNo", discrepancy.discrepancyNo());
        details.put("discrepancyType", discrepancy.discrepancyType());
        details.put("discrepancyTypeLabel",
                WarehouseAcceptanceViews.discrepancyTypeLabel(discrepancy.discrepancyType()));
        details.put("lineId", line.lineId());
        details.put("lineNo", line.lineNo());
        details.put("skuCode", line.skuCode());
        if (discrepancy.warehouseId() != null) {
            details.put("warehouseId", discrepancy.warehouseId());
            details.put("warehouseName", discrepancy.warehouseName());
        }
        if (discrepancy.shipmentBatchId() != null) {
            details.put("shipmentBatchId", discrepancy.shipmentBatchId());
        }
        if (discrepancy.sourceAcceptanceId() != null) {
            details.put("sourceAcceptanceId", discrepancy.sourceAcceptanceId());
        }
        details.put("quantity", discrepancy.quantity());
        details.put("unitPrice", formatMoney(discrepancy.unitPrice()));
        details.put("amount", formatMoney(refundAmount));
        details.put("currency", discrepancy.currency());
        details.put("processingType", processingType);
        details.put("processingTypeLabel", processingTypeLabel);
        details.put("statusBefore", WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING);
        details.put("statusAfter", WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED);
        details.put("statusLabel", WarehouseAcceptanceViews.discrepancyStatusLabel(
                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED));
        details.put("declaredShippedQuantity", declaredByLine);
        details.put("cancelledUnshippedBeforeQuantity", cancelledBefore);
        details.put("cancelledUnshippedAfterQuantity", cancelledAfter);
        details.put("unshippedRemainingBeforeQuantity", unshippedBefore);
        details.put("unshippedRemainingAfterQuantity", unshippedAfter);
        details.put("pendingShortReservedBeforeQuantity", pendingShortBefore);
        details.put("pendingShortReservedAfterQuantity", pendingShortAfter);
        details.put("supplierPendingRefundBeforeAmount", formatMoney(refundBefore));
        details.put("supplierPendingRefundAfterAmount", formatMoney(refundAfter));
        details.put("supplierPendingRefundQuantityAfter", refundQuantityAfter);
        details.put("inventoryEffect", inventoryEffect);
        details.put("withdrawable", false);
        details.put("operatorId", context.operator().id());
        details.put("operatorName", context.operator().name());
        details.put("operatorRole", context.role().name());
        details.put("dataSource", DataSourceKinds.PURCHASER_DISCREPANCY_ACTION);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.PURCHASER_DISCREPANCY_ACTION));
        details.put("doesNotWrite", List.of("RESHIPMENT", "RETURN_LOGISTICS", "REPLACEMENT", "INVENTORY",
                "INVENTORY_MOVEMENT", "ACCEPTED_COST", "PREPAYMENT", "REFUND_ARRIVAL", "PURCHASE_ORDER_CLOSED"));
        String summary = "采购 " + context.operator().name() + "（" + context.role().getLabel()
                + "）把采购单 " + purchaseOrderId + " 的" + WarehouseAcceptanceViews.discrepancyTypeLabel(
                        discrepancy.discrepancyType()) + "差异 " + discrepancyId + " 处理为「退款、不补发」：数量 "
                + discrepancy.quantity() + " 个 × ¥" + formatMoney(discrepancy.unitPrice()) + " = ¥"
                + formatMoney(refundAmount) + "；"
                + (shortType ? "对应数量记为已取消未发，已取消未发 " + cancelledAfter + " 个、未发余量 "
                        + unshippedAfter + " 个" : "残次品仍保留在残次品库存桶，不写库存")
                + "；供应商待退合计 ¥" + formatMoney(refundAfter) + "；确认后不能撤回或重复处理，不补发、不退货、不换货。";
        long auditEventId = auditService.record(context, ACTION_DISCREPANCY_REFUND_CONFIRMED, "DISCREPANCY_ITEM",
                discrepancyId, summary, details, DataSourceKinds.PURCHASER_DISCREPANCY_ACTION);
        int updated = warehouseAcceptanceRepository.markDiscrepancyProcessed(discrepancyId, processingType,
                refundAmount, now, context.operator().id(), context.operator().name(), context.role().name(),
                auditEventId);
        if (updated != 1) {
            throw ApiException.businessState("DISCREPANCY_ALREADY_PROCESSED",
                    "差异 " + discrepancyId + " 已处理，不能重复处理也不能撤回；未产生重复待退或重复取消。");
        }
        // T12：处理差异可能同时完成“未发全部取消 / 供应商待退到账”等条件，统一评估关闭。
        closeService.closeIfEligible(context, purchaseOrderId, "PROCESS_DISCREPANCY");

        PurchaseOrderDetailView detail = detail(purchaseOrderId);
        DiscrepancyItemView view = detail.discrepancyItems().stream()
                .filter(item -> discrepancyId.equals(item.discrepancyId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("处理后无法读取差异：" + discrepancyId));
        String message = "已将" + WarehouseAcceptanceViews.discrepancyTypeLabel(discrepancy.discrepancyType())
                + "差异 " + discrepancyId + " 处理为「退款、不补发」：数量 " + discrepancy.quantity() + " 个 × ¥"
                + formatMoney(discrepancy.unitPrice()) + " = ¥" + formatMoney(refundAmount) + "；"
                + (shortType ? "对应数量已记为已取消未发，未发余量 " + unshippedAfter + " 个" : "残次品仍保留在残次品库存桶")
                + "；供应商待退合计 ¥" + formatMoney(refundAfter)
                + "。确认后不能撤回或重复处理；不补发、不退货、不换货，未人工改金额，尚未确认退款到账（由财务在财务对账页确认，T12）。";
        if (detail.closed()) {
            message += "全部关闭条件均已满足，采购单已自动关闭（终态）。";
        }
        return new DiscrepancyActionResult(detail, view, auditEventId, message);
    }

    /** 首版不支持撤回差异（待处理也不能撤回，已处理更不能撤回）；仅用于返回明确的 409。 */
    public DiscrepancyActionResult withdrawDiscrepancy(OperatorContext context, String purchaseOrderId,
                                                       String discrepancyId, String path) {
        requirePurchaserForDiscrepancy(context, "WITHDRAW_DISCREPANCY", path);
        OrderRow order = repository.findOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        if (order.closedAt() != null) {
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + purchaseOrderId + " 已关闭，不能撤回差异；关闭为终态，关闭后所有发货、收货、验收、"
                            + "上架、差异处理和退款写入都拒绝。");
        }
        DiscrepancyRow discrepancy = warehouseAcceptanceRepository.findDiscrepancy(purchaseOrderId, discrepancyId)
                .orElseThrow(() -> ApiException.notFound(
                        "采购单 " + purchaseOrderId + " 下未找到差异事项：" + discrepancyId + "。"));
        boolean processed = !WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(discrepancy.status());
        throw ApiException.businessState("DISCREPANCY_WITHDRAW_NOT_ALLOWED",
                "差异 " + discrepancyId + (processed ? " 已处理为「退款、不补发」，不能撤回；"
                        : " 尚未处理，但首版不支持撤回差异；")
                        + "未改变差异状态、未改变已取消未发、未改变供应商待退或库存。");
    }

    private void requirePurchaserForDiscrepancy(OperatorContext context, String action, String path) {
        if (context.role() != Role.PURCHASER) {
            auditService.recordPermissionDeniedAction(context, action, "POST", path, "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden("未发差异创建与差异处理只能由采购角色执行；当前角色「"
                    + context.role().getLabel() + "」无权操作。仓库、财务、老板和店铺只能只读查看差异与供应商待退。");
        }
    }

    /** 解析未发差异创建请求：只接受采购行、正整数数量与可选 discrepancyType=SHORT；结果字段一律拒绝。 */
    private ShortDiscrepancyRequest parseShortDiscrepancyRequest(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ApiException.input("INVALID_REQUEST_BODY", "请求体必须是 JSON 对象。", null);
        }
        Set<String> allowed = Set.of("lineId", "lineNo", "quantity", "discrepancyType");
        for (String field : iterable(body.fieldNames())) {
            if (!allowed.contains(field)) {
                throw ApiException.input("CLIENT_RESULT_NOT_ACCEPTED",
                        "差异编号、差异金额、状态、处理结果、库存与财务结果由服务端按规则计算，不接受客户端提交（字段 "
                                + field + "）。",
                        Map.of("field", field));
            }
        }
        Long lineId = null;
        Integer lineNo = null;
        if (body.has("lineId")) {
            JsonNode node = body.get("lineId");
            if (!node.isIntegralNumber() || !node.canConvertToLong() || node.asLong() <= 0) {
                throw ApiException.input("INVALID_PURCHASE_LINE", "lineId 必须是正整数。", Map.of("field", "lineId"));
            }
            lineId = node.asLong();
        }
        if (body.has("lineNo")) {
            JsonNode node = body.get("lineNo");
            if (!node.isIntegralNumber() || !node.canConvertToInt() || node.asInt() <= 0) {
                throw ApiException.input("INVALID_PURCHASE_LINE", "lineNo 必须是正整数。", Map.of("field", "lineNo"));
            }
            lineNo = node.asInt();
        }
        if (lineId == null && lineNo == null) {
            throw ApiException.input("INVALID_PURCHASE_LINE",
                    "必须提供采购行标识 lineId 或 lineNo，未发差异只能属于一个采购行。", Map.of("field", "lineId"));
        }
        int quantity = requirePositiveQuantity(body.get("quantity"), "INVALID_SHORT_QUANTITY", "未发差异数量");
        String type = WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT;
        if (body.has("discrepancyType") && !body.get("discrepancyType").isNull()) {
            JsonNode node = body.get("discrepancyType");
            if (!node.isTextual() || !WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT.equals(node.asText().trim())) {
                throw ApiException.input("UNSUPPORTED_DISCREPANCY_TYPE",
                        "采购只能为未发余量创建 SHORT（未发）差异；到货破损（DAMAGED）由仓库验收残次自动生成，"
                                + "不能通过本接口创建。",
                        Map.of("field", "discrepancyType"));
            }
        }
        return new ShortDiscrepancyRequest(lineId, lineNo, quantity, type);
    }

    /** 解析差异处理请求：只接受（可选的）processingType=REFUND_NO_REPLACEMENT；金额等结果字段一律拒绝。 */
    private void parseProcessDiscrepancyRequest(JsonNode body) {
        if (body == null || body.isNull()) {
            return;
        }
        if (!body.isObject()) {
            throw ApiException.input("INVALID_REQUEST_BODY", "请求体必须是 JSON 对象或留空。", null);
        }
        for (String field : iterable(body.fieldNames())) {
            if (!"processingType".equals(field)) {
                throw ApiException.input("CLIENT_RESULT_NOT_ACCEPTED",
                        "差异状态、退款金额与处理结果由服务端按差异数量 × 采购行冻结单价计算，不接受客户端提交或人工改金额（字段 "
                                + field + "）。",
                        Map.of("field", field));
            }
        }
        if (body.has("processingType") && !body.get("processingType").isNull()) {
            JsonNode node = body.get("processingType");
            if (!node.isTextual() || !WarehouseAcceptanceViews.PROCESSING_TYPE_REFUND_NO_REPLACEMENT
                    .equals(node.asText().trim())) {
                throw ApiException.input("UNSUPPORTED_PROCESSING_TYPE",
                        "首版差异处理只支持「退款、不补发」（processingType="
                                + WarehouseAcceptanceViews.PROCESSING_TYPE_REFUND_NO_REPLACEMENT
                                + "）；不支持补发、换货、退货或人工改金额。",
                        Map.of("field", "processingType"));
            }
        }
    }

    private LineRow resolveDiscrepancyLine(List<LineRow> lines, ShortDiscrepancyRequest request) {
        for (LineRow line : lines) {
            boolean idMatches = request.lineId() != null && line.lineId() == request.lineId();
            boolean noMatches = request.lineNo() != null && line.lineNo() == request.lineNo();
            boolean idGiven = request.lineId() != null;
            boolean noGiven = request.lineNo() != null;
            if ((!idGiven || idMatches) && (!noGiven || noMatches)) {
                return line;
            }
        }
        throw ApiException.input("PURCHASE_LINE_NOT_IN_ORDER",
                "指定的采购行不属于当前采购单：lineId=" + request.lineId() + "，lineNo=" + request.lineNo()
                        + "。未发差异只能属于该采购单的一个采购行。",
                Map.of("lineId", request.lineId() == null ? "" : request.lineId(),
                        "lineNo", request.lineNo() == null ? "" : request.lineNo()));
    }

    /** 供应商待退金额：只来自已处理为退款、不补发的差异（统一由 SupplierRefundLedger 计算）。 */
    private static BigDecimal processedRefundTotal(List<DiscrepancyRow> rows) {
        return SupplierRefundLedger.pendingRefundAmount(rows);
    }

    private static int processedRefundQuantity(List<DiscrepancyRow> rows) {
        return SupplierRefundLedger.pendingRefundQuantity(rows);
    }

    private static int pendingDiscrepancyCount(List<DiscrepancyRow> rows) {
        int count = 0;
        for (DiscrepancyRow row : rows) {
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(row.status())) {
                count += 1;
            }
        }
        return count;
    }

    private List<SupplierRefundLineView> supplierRefundLines(List<DiscrepancyRow> rows) {
        List<SupplierRefundLineView> lines = new ArrayList<>();
        for (DiscrepancyRow row : rows) {
            if (!WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(row.status())) {
                continue;
            }
            lines.add(supplierRefundLineView(row, SupplierRefundLedger.refundAmountFor(row)));
        }
        return lines;
    }

    private List<SupplierRefundLineView> financeSupplierRefundLines(List<FulfillmentFacts.RefundLine> refundLines) {
        List<SupplierRefundLineView> lines = new ArrayList<>();
        for (FulfillmentFacts.RefundLine refundLine : refundLines) {
            lines.add(supplierRefundLineView(refundLine.discrepancy(), refundLine.refundAmount()));
        }
        return lines;
    }

    private SupplierRefundLineView supplierRefundLineView(DiscrepancyRow row, BigDecimal refund) {
        String typeLabel = WarehouseAcceptanceViews.discrepancyTypeLabel(row.discrepancyType());
        return new SupplierRefundLineView(
                row.discrepancyId(),
                row.discrepancyType(),
                typeLabel,
                row.lineId(),
                row.lineNo(),
                row.skuCode(),
                row.skuName(),
                row.quantity(),
                formatMoney(row.unitPrice()),
                row.currency(),
                formatMoney(refund),
                row.quantity() + " × ¥" + formatMoney(row.unitPrice()) + " = ¥" + formatMoney(refund),
                row.processingType(),
                row.processingType() == null ? null
                        : WarehouseAcceptanceViews.processingTypeLabel(row.processingType()),
                formatTime(row.processedAt()),
                row.processedByOperatorId() == null ? null
                        : operatorView(row.processedByOperatorId(), row.processedByOperatorName(),
                        row.processedByRoleCode()),
                row.sourceAcceptanceId(),
                "已处理为「" + WarehouseAcceptanceViews.PROCESSING_TYPE_REFUND_NO_REPLACEMENT_LABEL + "」："
                        + (WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT.equals(row.discrepancyType())
                                ? "对应数量已记为已取消未发" : "残次品仍保留在残次品库存桶")
                        + "；计入供应商待退，由财务确认退款到账后结清（T12）。");
    }

    private String supplierPendingRefundNote(List<DiscrepancyRow> rows, BigDecimal total, BigDecimal arrived,
                                              BigDecimal outstanding, boolean closed) {
        int shortQuantity = 0;
        int damagedQuantity = 0;
        for (DiscrepancyRow row : rows) {
            if (!WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(row.status())) {
                continue;
            }
            if (WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT.equals(row.discrepancyType())) {
                shortQuantity += row.quantity();
            } else if (WarehouseAcceptanceViews.DISCREPANCY_TYPE_DAMAGED.equals(row.discrepancyType())) {
                damagedQuantity += row.quantity();
            }
        }
        return supplierPendingRefundNote(shortQuantity, damagedQuantity, total, arrived, outstanding, closed);
    }

    private String supplierPendingRefundNote(int shortQuantity, int damagedQuantity, BigDecimal total,
                                              BigDecimal arrived, BigDecimal outstanding, boolean closed) {
        return "供应商待退只来自已处理为「退款、不补发」的差异：未发 " + shortQuantity + " 个、到货破损 "
                + damagedQuantity + " 个，合计 " + (shortQuantity + damagedQuantity)
                + " 个 × 对应采购行冻结单价 = ¥" + formatMoney(total)
                + "；已确认退款到账 ¥" + formatMoney(arrived) + "，待退余额 ¥" + formatMoney(outstanding)
                + "；"
                + (closed
                ? "采购单已关闭（终态），关闭后所有写入拒绝。"
                : outstanding.signum() > 0
                ? "本单尚未确认退款到账（T12：由财务确认退款到账，确认前须无待处理差异），采购单保持打开"
                        + "（全部关闭条件满足后自动关闭）。"
                : "供应商待退已全部退款到账（T12），但其他关闭条件尚未全部满足，采购单保持打开"
                        + "（全部关闭条件满足后自动关闭）。");
    }

    /**
     * 已取消未发数量：只统计已处理为「退款、不补发」的 SHORT 差异；待处理 SHORT 不计入。
     * 未发余量 = 下单数量 - 已声明发货量 - 已取消未发数量；所有发货上限、可收余量、在途、数量链与补货查询共用本事实。
     */
    private int cancelledUnshippedQuantity(long lineId) {
        return warehouseAcceptanceRepository.processedShortQuantityByLine(lineId);
    }

    /** 采购行可收余量合计 = Σ max(0, 下单数量 - 累计实收 - 已取消未发)，所有采购行口径一致。 */
    private int receivableRemainingQuantity(List<LineRow> lines) {
        int total = 0;
        for (LineRow line : lines) {
            int received = warehouseReceiptRepository.receivedQuantityByLine(line.lineId());
            int cancelled = cancelledUnshippedQuantity(line.lineId());
            total += Math.max(0, line.orderedQuantity() - received - cancelled);
        }
        return total;
    }

    /** 未发余量合计 = Σ max(0, 下单数量 - 已声明发货 - 已取消未发)。 */
    private int unshippedRemainingQuantity(List<LineRow> lines) {
        int total = 0;
        for (LineRow line : lines) {
            int declared = repository.declaredQuantityByLine(line.lineId());
            int cancelled = cancelledUnshippedQuantity(line.lineId());
            total += Math.max(0, line.orderedQuantity() - declared - cancelled);
        }
        return total;
    }

    private void requirePurchaser(OperatorContext context, String action, String actionLabel, String path) {
        if (context.role() != Role.PURCHASER) {
            auditService.recordPermissionDeniedAction(context, action, "POST", path, "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden(actionLabel + "只能由采购角色执行；当前角色「" + context.role().getLabel()
                    + "」无权操作。财务等非采购角色只能只读查看预付款，不能执行模拟下单或订单拉取。");
        }
    }

    /** 模拟平台动作不接受客户端提交状态、数量或金额结果；空请求体或空 JSON 对象可以接受。 */
    private void rejectActionBody(JsonNode body) {
        if (body == null || body.isNull()) {
            return;
        }
        if (!body.isObject()) {
            throw ApiException.input("INVALID_REQUEST_BODY", "请求体必须是 JSON 对象或留空。", null);
        }
        if (!body.isEmpty()) {
            String field = body.fieldNames().next();
            throw ApiException.input("CLIENT_RESULT_NOT_ACCEPTED",
                    "模拟平台动作的结果（平台订单状态、平台已付数量、预付款金额等）由服务端按规则计算，不接受客户端提交（字段 "
                            + field + "）。",
                    Map.of("field", field));
        }
    }

    // ------------------------------------------------ T12 refund arrival & purchase order closing

    /**
     * 财务确认退款到账：仅 FINANCE；确认前本单所有差异事项必须都已处理为退款（无 PENDING 差异），
     * 且存在已处理差异形成的供应商待退。一次确认结清截至当时的全部未到账待退金额，
     * 重复确认（没有新增待退）幂等：不新增记录、不重复记账、不追加审计。
     * 确认本身只结清待退，不等于无条件关闭采购单：其他关闭条件不满足时采购单保持打开；
     * 全部关闭条件满足时由同一事务自动关闭。
     */
    public RefundArrivalActionResult confirmRefundArrival(OperatorContext context, String purchaseOrderId,
                                                          JsonNode body, String path) {
        if (context.role() != Role.FINANCE) {
            auditService.recordPermissionDeniedAction(context, "CONFIRM_REFUND_ARRIVAL", "POST", path,
                    "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden("确认退款到账只能由财务角色执行；当前角色「" + context.role().getLabel()
                    + "」无权操作。采购、仓库、老板和店铺只能只读查看供应商待退与退款到账，"
                    + "不能确认退款到账。");
        }
        parseRefundArrivalRequest(body);
        RefundArrivalActionResult result = transactionTemplate.execute(status ->
                confirmRefundArrivalInTransaction(context, purchaseOrderId));
        if (result == null) {
            throw new IllegalStateException("退款到账确认事务未返回结果");
        }
        return result;
    }

    private RefundArrivalActionResult confirmRefundArrivalInTransaction(OperatorContext context,
                                                                         String purchaseOrderId) {
        OrderRow order = repository.lockOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        List<DiscrepancyRow> discrepancies = warehouseAcceptanceRepository
                .findDiscrepancyItemsByOrder(purchaseOrderId);
        int pendingCount = pendingDiscrepancyCount(discrepancies);
        int processedCount = processedDiscrepancyCount(discrepancies);
        BigDecimal pendingTotal = processedRefundTotal(discrepancies);
        int pendingQuantity = processedRefundQuantity(discrepancies);
        List<RefundArrivalRow> arrivals = refundArrivalRepository.findByOrder(purchaseOrderId);
        BigDecimal arrivedTotal = refundArrivedAmount(arrivals);
        int arrivedQuantity = refundArrivedQuantity(arrivals);
        BigDecimal outstanding = pendingTotal.subtract(arrivedTotal).max(BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
        int outstandingQuantity = Math.max(0, pendingQuantity - arrivedQuantity);

        if (order.closedAt() != null) {
            // 已到账且无新增待退的重复确认按幂等返回（不写入、不记账、不追加审计）；否则关闭后拒绝。
            if (!arrivals.isEmpty() && outstanding.signum() <= 0 && outstandingQuantity <= 0) {
                RefundArrivalRow latest = arrivals.get(arrivals.size() - 1);
                FinancePurchaseOrderView finance = toFinanceView(order);
                return new RefundArrivalActionResult(finance, refundArrivalView(latest), latest.auditEventId(),
                        true, "采购单 " + purchaseOrderId + " 已关闭，供应商待退已全部退款到账（到账记录 "
                        + latest.refundArrivalId() + " 已存在）；本次未重复生成到账记录、未重复记账、未追加审计，"
                        + "采购单保持已关闭终态。");
            }
            throw ApiException.businessState("PURCHASE_ORDER_CLOSED",
                    "采购单 " + purchaseOrderId + " 已关闭，不能确认退款到账；关闭为终态，关闭后所有发货、收货、"
                            + "验收、上架、差异处理和退款写入都拒绝。");
        }
        if (pendingCount > 0) {
            List<String> pendingIds = discrepancies.stream()
                    .filter(row -> WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(row.status()))
                    .map(DiscrepancyRow::discrepancyId).toList();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("purchaseOrderId", purchaseOrderId);
            details.put("pendingDiscrepancyCount", pendingCount);
            details.put("pendingDiscrepancyIds", pendingIds);
            details.put("supplierPendingRefund", formatMoney(pendingTotal));
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,
                    com.mabang.common.ErrorCategory.BUSINESS_STATE,
                    "REFUND_CONFIRMATION_BLOCKED_BY_PENDING_DISCREPANCIES",
                    "退款到账确认被拒绝：采购单 " + purchaseOrderId + " 仍有 " + pendingCount
                            + " 条待处理（PENDING）差异事项" + (pendingIds.isEmpty() ? "" : "（"
                            + String.join("、", pendingIds) + "）")
                            + "；全部差异事项都必须由采购处理为「退款、不补发」后才能由财务确认退款到账。"
                            + "未生成退款到账记录，未重复记账，采购单保持打开。", details);
        }
        if (processedCount == 0) {
            throw ApiException.businessState("NO_SUPPLIER_REFUND_TO_CONFIRM",
                    "退款到账确认被拒绝：采购单 " + purchaseOrderId
                            + " 尚无已处理为「退款、不补发」的差异形成的供应商待退，无需确认退款到账；"
                            + "未生成退款到账记录，采购单保持打开。");
        }
        if (outstanding.signum() <= 0 && outstandingQuantity <= 0) {
            if (arrivals.isEmpty()) {
                throw new IllegalStateException("采购单存在已处理差异但缺少退款到账记录：" + purchaseOrderId);
            }
            RefundArrivalRow latest = arrivals.get(arrivals.size() - 1);
            FinancePurchaseOrderView finance = toFinanceView(order);
            return new RefundArrivalActionResult(finance, refundArrivalView(latest), latest.auditEventId(), true,
                    "采购单 " + purchaseOrderId + " 的供应商待退已全部退款到账（到账记录 " + latest.refundArrivalId()
                            + " 已存在），本次未重复生成到账记录、未重复记账、未追加审计。");
        }

        OffsetDateTime now = clock.now();
        long sequence = refundArrivalRepository.nextRefundArrivalSequence();
        String refundArrivalId = String.format("REFARR-%04d", sequence);
        BigDecimal arrivalAmount = outstanding.setScale(2, RoundingMode.HALF_UP);
        String status = REFUND_ARRIVAL_STATUS_ARRIVED;
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("purchaseOrderId", purchaseOrderId);
        details.put("refundArrivalId", refundArrivalId);
        details.put("supplierId", order.supplierId());
        details.put("amount", formatMoney(arrivalAmount));
        details.put("currency", order.currency());
        details.put("refundQuantity", outstandingQuantity);
        details.put("status", status);
        details.put("statusLabel", refundArrivalStatusLabel(status));
        details.put("simulated", true);
        details.put("simulationLabel", SIMULATION_LABEL);
        details.put("realBankTransfer", false);
        details.put("supplierPendingRefundTotalAmount", formatMoney(pendingTotal));
        details.put("supplierPendingRefundTotalQuantity", pendingQuantity);
        details.put("supplierPendingRefundBeforeAmount", formatMoney(outstanding));
        details.put("supplierPendingRefundAfterAmount", "0.00");
        details.put("supplierPendingRefundAfterQuantity", 0);
        details.put("supplierRefundArrivedBeforeAmount", formatMoney(arrivedTotal));
        details.put("supplierRefundArrivedAfterAmount", formatMoney(arrivedTotal.add(arrivalAmount)));
        details.put("processedDiscrepancyCount", processedCount);
        details.put("pendingDiscrepancyCount", 0);
        details.put("operatorId", context.operator().id());
        details.put("operatorName", context.operator().name());
        details.put("operatorRole", context.role().name());
        details.put("dataSource", DataSourceKinds.FINANCE_REFUND_ACTION);
        details.put("dataSourceLabel", DataSourceKinds.label(DataSourceKinds.FINANCE_REFUND_ACTION));
        details.put("doesNotWrite", List.of("INVENTORY", "INVENTORY_MOVEMENT", "ACCEPTED_COST", "PREPAYMENT",
                "DISCREPANCY_STATUS", "CANCELLED_UNSHIPPED", "IMPLIED_ORDER_CLOSE"));
        details.put("note", "退款到账是财务确认的模拟记录，不代表真实银行流水；到账只结清本单供应商待退，"
                + "是否关闭采购单仍由全部关闭条件派生。");
        String summary = "财务 " + context.operator().name() + "（" + context.role().getLabel()
                + "）确认采购单 " + purchaseOrderId + " 供应商待退退款到账：到账记录 " + refundArrivalId
                + "，金额 ¥" + formatMoney(arrivalAmount) + "（" + outstandingQuantity + " 个），"
                + "供应商待退合计 ¥" + formatMoney(pendingTotal) + "，累计已到账 ¥"
                + formatMoney(arrivedTotal.add(arrivalAmount)) + "，待退余额 ¥0.00；"
                + "本单无待处理差异；到账为模拟财务记录，不代表真实银行流水，不改变已验收成本、预付款或库存。";
        long auditEventId = auditService.record(context, ACTION_REFUND_ARRIVAL_CONFIRMED, "PURCHASE_ORDER",
                purchaseOrderId, summary, details, DataSourceKinds.FINANCE_REFUND_ACTION);
        refundArrivalRepository.insert(new RefundArrivalRow(
                0L,
                refundArrivalId,
                purchaseOrderId,
                order.supplierId(),
                arrivalAmount,
                outstandingQuantity,
                order.currency(),
                status,
                true,
                DataSourceKinds.FINANCE_REFUND_ACTION,
                now,
                context.operator().id(),
                context.operator().name(),
                context.role().name(),
                auditEventId));

        boolean closedNow = closeService.closeIfEligible(context, purchaseOrderId, "CONFIRM_REFUND_ARRIVAL");
        OrderRow refreshed = repository.findOrder(purchaseOrderId)
                .orElseThrow(() -> new IllegalStateException("退款到账后无法读取采购单：" + purchaseOrderId));
        RefundArrivalRow saved = refundArrivalRepository.findByOrder(purchaseOrderId).stream()
                .filter(row -> refundArrivalId.equals(row.refundArrivalId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("退款到账后无法读取到账记录：" + refundArrivalId));
        FinancePurchaseOrderView finance = toFinanceView(refreshed);
        String message = "已确认采购单 " + purchaseOrderId + " 供应商待退退款到账：到账记录 " + refundArrivalId
                + "，金额 ¥" + formatMoney(arrivalAmount) + "（" + outstandingQuantity + " 个），"
                + "累计已到账 ¥" + formatMoney(arrivedTotal.add(arrivalAmount)) + "，待退余额 ¥0.00。"
                + "这是模拟财务记录，不代表真实银行流水；"
                + (closedNow
                ? "全部关闭条件均已满足，采购单已自动关闭（终态）。"
                : "其他关闭条件尚未全部满足，采购单保持打开（" + String.join("；", finance.closeReadiness()
                        .blockingReasons()) + "）。");
        return new RefundArrivalActionResult(finance, refundArrivalView(saved), auditEventId, false, message);
    }

    /** 解析退款到账请求：只接受空请求体或空 JSON 对象；金额、数量、状态等结果字段一律拒绝。 */
    private void parseRefundArrivalRequest(JsonNode body) {
        if (body == null || body.isNull()) {
            return;
        }
        if (!body.isObject()) {
            throw ApiException.input("INVALID_REQUEST_BODY", "请求体必须是 JSON 对象或留空。", null);
        }
        if (!body.isEmpty()) {
            String field = body.fieldNames().next();
            throw ApiException.input("CLIENT_RESULT_NOT_ACCEPTED",
                    "退款到账金额、数量、状态与记录由服务端按已处理差异和采购行冻结单价计算，"
                            + "不接受客户端提交（字段 " + field + "）。",
                    Map.of("field", field));
        }
    }

    private static int processedDiscrepancyCount(List<DiscrepancyRow> rows) {
        int count = 0;
        for (DiscrepancyRow row : rows) {
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(row.status())) {
                count += 1;
            }
        }
        return count;
    }

    private static BigDecimal refundArrivedAmount(List<RefundArrivalRow> rows) {
        return SupplierRefundLedger.arrivedAmount(rows);
    }

    private static int refundArrivedQuantity(List<RefundArrivalRow> rows) {
        return SupplierRefundLedger.arrivedQuantity(rows);
    }

    private static String refundArrivalStatusLabel(String status) {
        return REFUND_ARRIVAL_STATUS_ARRIVED.equals(status) ? "已到账（模拟）" : status;
    }

    private RefundArrivalView refundArrivalView(RefundArrivalRow row) {
        if (row == null) {
            return null;
        }
        return new RefundArrivalView(
                row.refundArrivalId(),
                row.purchaseOrderId(),
                formatMoney(row.amount()),
                row.currency(),
                row.refundQuantity(),
                row.status(),
                refundArrivalStatusLabel(row.status()),
                row.simulated(),
                SIMULATION_LABEL,
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                formatTime(row.recordedAt()),
                operatorView(row.recordedByOperatorId(), row.recordedByOperatorName(), row.recordedByRoleCode()),
                "财务确认的模拟退款到账记录：结清截至确认时本单全部未到账供应商待退；不代表真实银行流水，"
                        + "不改变已验收成本、预付款或库存；重复确认幂等，不新增记录。");
    }

    private List<RefundArrivalView> refundArrivalViews(List<RefundArrivalRow> rows) {
        return rows.stream().map(this::refundArrivalView).toList();
    }

    private static String refundStatus(int processedCount, BigDecimal outstanding, int outstandingQuantity) {
        if (processedCount == 0) {
            return REFUND_STATUS_NONE;
        }
        return outstanding.signum() > 0 || outstandingQuantity > 0
                ? REFUND_STATUS_PENDING_ARRIVAL : REFUND_STATUS_ARRIVED;
    }

    private static String refundStatusLabel(String status) {
        return switch (status) {
            case REFUND_STATUS_NONE -> "无供应商待退";
            case REFUND_STATUS_PENDING_ARRIVAL -> "待退款到账";
            case REFUND_STATUS_ARRIVED -> "退款已到账";
            default -> status;
        };
    }

    private List<String> refundConfirmationBlockedReasons(OrderRow order, int pendingCount, int processedCount,
                                                          BigDecimal outstanding, int outstandingQuantity) {
        List<String> reasons = new ArrayList<>();
        if (order.closedAt() != null) {
            reasons.add("采购单已关闭，不能再确认退款到账。");
        }
        if (pendingCount > 0) {
            reasons.add("仍有 " + pendingCount + " 条待处理差异，须全部由采购处理为「退款、不补发」后才能确认退款到账。");
        }
        if (processedCount == 0) {
            reasons.add("尚无已处理为「退款、不补发」的差异形成的供应商待退，无需确认退款到账。");
        } else if (outstanding.signum() <= 0 && outstandingQuantity <= 0) {
            reasons.add("本单供应商待退已全部到账，无需重复确认（重复确认幂等且不新增记录）。");
        }
        return reasons;
    }

    // ---------------------------------------------------------------- finance (T6 prepayment view)

    /** 财务只读视图列表：五个角色均可读取；仅展示预付款与平台已付数量，不提供任何写操作。 */
    public PageResponse<FinancePurchaseOrderView> financeList(int page, int size) {
        if (page < 1) {
            throw ApiException.invalidParameter("参数 page 必须是从 1 开始的正整数。");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.invalidParameter("参数 size 必须在 1 到 " + MAX_PAGE_SIZE + " 之间。");
        }
        long total = repository.countOrders();
        int offset = (page - 1) * size;
        List<OrderRow> rows = total == 0 || offset >= total
                ? List.of() : repository.findOrderPage(size, offset);
        List<FinancePurchaseOrderView> items = rows.stream().map(this::toFinanceView).toList();
        return PageResponse.of(items, page, size, total);
    }

    public FinancePurchaseOrderView financeDetail(String purchaseOrderId) {
        OrderRow order = repository.findOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        return toFinanceView(order);
    }

    private FinancePurchaseOrderView toFinanceView(OrderRow order) {
        FulfillmentFacts facts = fulfillment.facts(order);
        FulfillmentFactSnapshot baseFacts = facts.baseFacts();
        PlatformOrderRow platformOrder = baseFacts.platformOrder();
        PrepaymentRow prepayment = baseFacts.prepayment();
        List<RefundArrivalRow> refundArrivalRows = baseFacts.refundArrivals();
        int pendingDiscrepancyCount = facts.pendingDiscrepancyCount();
        int processedDiscrepancyCount = facts.processedDiscrepancyCount();
        BigDecimal supplierPendingRefund = facts.supplierPendingRefundAmount();
        int supplierPendingRefundQuantity = facts.supplierPendingRefundQuantity();
        BigDecimal refundArrivedAmount = facts.refundArrivedAmount();
        int refundArrivedQuantity = facts.refundArrivedQuantity();
        BigDecimal refundOutstanding = facts.refundOutstandingAmount();
        int refundOutstandingQuantity = facts.refundOutstandingQuantity();
        String refundStatus = facts.refundStatus();
        boolean canConfirmRefundArrival = !facts.closed() && pendingDiscrepancyCount == 0
                && processedDiscrepancyCount > 0
                && (refundOutstanding.signum() > 0 || refundOutstandingQuantity > 0);
        List<String> refundBlockedReasons = refundConfirmationBlockedReasons(order, pendingDiscrepancyCount,
                processedDiscrepancyCount, refundOutstanding, refundOutstandingQuantity);
        CloseReadinessView closeReadiness = facts.closeReadiness();
        List<SupplierRefundLineView> supplierRefundLines = financeSupplierRefundLines(facts.refundLines());
        String supplierPendingRefundNote = supplierPendingRefundNote(facts.processedShortQuantity(),
                facts.processedDamagedQuantity(), supplierPendingRefund, refundArrivedAmount, refundOutstanding,
                facts.closed());
        List<AcceptedCostLineView> acceptedCostLines = new ArrayList<>();
        for (FulfillmentFacts.AcceptedCostLine costLine : facts.acceptedCostLines()) {
            acceptedCostLines.add(new AcceptedCostLineView(
                    costLine.lineId(),
                    costLine.lineNo(),
                    costLine.skuCode(),
                    costLine.skuName(),
                    formatMoney(costLine.unitPrice()),
                    costLine.acceptedQualifiedQuantity(),
                    formatMoney(costLine.acceptedCostAmount()),
                    costLine.acceptedQualifiedQuantity() + " × ¥" + formatMoney(costLine.unitPrice())
                            + " = ¥" + formatMoney(costLine.acceptedCostAmount()),
                    "只按验收合格量确认已验收成本；残次品、未验收与未发数量不计入成本。"));
        }
        int receivedNotAccepted = facts.receivedNotAcceptedQuantity();
        int acceptedQualified = facts.acceptedQualifiedQuantity();
        int defective = facts.defectiveQuantity();
        int listedSellable = facts.listedSellableQuantity();
        int pendingListing = facts.pendingListingQuantity();
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("prepayment", "财务只读视图：预付款在订单拉取时生成且只生成一笔，金额等于平台订单整单金额，平台已付数量等于整单数量；"
                + "预付款为系统内的模拟平台动作，不代表真实付款，也不代表货物已验收或可卖。");
        notes.put("scope", "T9 起在预付款基础上展示由验收事实派生的已验收成本及合格/残次数量；"
                + "T10 起展示由上架事实派生的已上架可卖与待上架数量；"
                + "T11 起展示由已处理为「退款、不补发」的差异事实派生的供应商待退与明细；"
                + "T12 起财务可确认本单供应商待退退款到账（仅 FINANCE 可写、重复确认幂等），"
                + "并根据全部关闭条件自动关闭采购单；关闭后所有写入拒绝。");
        notes.put("refundArrival", "退款到账只结清本单供应商待退，不改变已验收成本、预付款或库存；"
                + "确认前本单不能有待处理差异；每次确认结清截至当时的全部未到账待退，重复确认不新增记录。"
                + "退款到账为模拟财务记录，不代表真实银行流水。");
        notes.put("closing", "采购单自动关闭条件必须全部满足：所有采购行可收余量为 0、未发余量全部取消、"
                + "全部仓库实收完成验收、全部验收合格量完成上架、无待处理差异、供应商待退全部退款到账。"
                + "关闭是终态，关闭后所有发货、收货、验收、上架、差异处理和退款写入都拒绝。");
        notes.put("listing", "已上架可卖来自仓库上下文内的上架记录，待上架 = 验收合格 - 已上架可卖；"
                + "上架只在同一仓库把验收合格待上架转为可卖库存，不改变已验收成本、预付款或残次品数量。");
        notes.put("acceptedCost", "已验收成本只按验收合格数量 × 采购行冻结单价确认，使用十进制两位小数；"
                + "残次品、未验收与未发数量不计入成本；仓库实收本身不形成已验收成本。预付款是整单已付，"
                + "不因验收数量变化而改变。");
        notes.put("roles", "五个角色均可只读查看财务预付款视图；模拟下单与订单拉取仅采购可执行，财务不能执行模拟下单或订单拉取，"
                + "也不能录入验收或修改数量；确认退款到账仅财务可执行，其他角色（含采购、仓库、老板、店铺）403。");
        return new FinancePurchaseOrderView(
                order.purchaseOrderId(),
                order.supplierId(),
                order.supplierName(),
                order.currency(),
                formatMoney(order.totalAmount()),
                order.totalQuantity(),
                stageView(facts),
                platformOrderView(platformOrder),
                prepaymentView(prepayment, platformOrder),
                facts.platformPaidQuantity(),
                formatMoney(facts.acceptedCostAmount()),
                "已验收成本 = Σ(验收合格数量 × 采购行冻结单价)；残次品、未验收与未发数量不计入成本，"
                        + "仓库实收本身不形成已验收成本；预付款仍为整单已付，不因验收变化。",
                receivedNotAccepted,
                acceptedQualified,
                defective,
                pendingListing,
                listedSellable,
                facts.receivableRemainingQuantity(),
                facts.unshippedRemainingQuantity(),
                facts.cancelledUnshippedQuantity(),
                acceptedCostLines,
                formatMoney(supplierPendingRefund),
                supplierPendingRefundQuantity,
                supplierRefundLines,
                supplierPendingRefundNote,
                formatMoney(refundArrivedAmount),
                refundArrivedQuantity,
                formatMoney(refundOutstanding),
                refundStatus,
                refundStatusLabel(refundStatus),
                refundArrivalRows.isEmpty() ? null : refundArrivalView(refundArrivalRows.get(refundArrivalRows.size() - 1)),
                refundArrivalViews(refundArrivalRows),
                canConfirmRefundArrival,
                refundBlockedReasons,
                closeReadiness,
                !facts.closed() ? null
                        : operatorView(order.closedByOperatorId(), order.closedByOperatorName(),
                        order.closedByRoleCode()),
                facts.closed(),
                formatTime(order.closedAt()),
                prepayment == null ? PREPAYMENT_STATUS_NOT_RECORDED : prepayment.status(),
                prepayment == null ? "尚未生成" : prepaymentStatusLabel(prepayment.status()),
                DataSourceKinds.legend(),
                notes);
    }

    // ---------------------------------------------------------------- views

    private PurchaseOrderDetailView toDetail(OrderRow order) {
        List<LineRow> lines = repository.findLines(order.purchaseOrderId());
        Map<Long, List<AllocationRow>> allocationsByLine = new LinkedHashMap<>();
        for (AllocationRow allocation : repository.findOrderAllocations(order.purchaseOrderId())) {
            allocationsByLine.computeIfAbsent(allocation.lineId(), key -> new ArrayList<>()).add(allocation);
        }
        PlatformOrderRow platformOrder = repository.findPlatformOrder(order.purchaseOrderId()).orElse(null);
        PrepaymentRow prepayment = repository.findPrepayment(order.purchaseOrderId()).orElse(null);
        List<ShipmentBatchRow> shipmentBatches = repository.findShipmentBatches(order.purchaseOrderId());
        int declaredShipped = shipmentBatches.stream()
                .mapToInt(ShipmentBatchRow::supplierDeclaredQuantity).sum();
        List<DiscrepancyRow> discrepancyRows = warehouseAcceptanceRepository
                .findDiscrepancyItemsByOrder(order.purchaseOrderId());
        Map<Long, Integer> cancelledByLine = new LinkedHashMap<>();
        Map<Long, Integer> pendingShortByLine = new LinkedHashMap<>();
        int cancelledUnshipped = 0;
        int pendingShortQuantity = 0;
        for (DiscrepancyRow discrepancy : discrepancyRows) {
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED.equals(discrepancy.status())
                    && WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT.equals(discrepancy.discrepancyType())) {
                cancelledByLine.merge(discrepancy.lineId(), discrepancy.quantity(), Integer::sum);
                cancelledUnshipped += discrepancy.quantity();
            }
            if (WarehouseAcceptanceViews.DISCREPANCY_STATUS_PENDING.equals(discrepancy.status())
                    && WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT.equals(discrepancy.discrepancyType())) {
                pendingShortByLine.merge(discrepancy.lineId(), discrepancy.quantity(), Integer::sum);
                pendingShortQuantity += discrepancy.quantity();
            }
        }
        List<ReceiptQuantityRow> receiptRows = warehouseReceiptRepository
                .findReceiptQuantitiesByOrder(order.purchaseOrderId());
        Map<String, Integer> receivedByBatch = new LinkedHashMap<>();
        Map<Long, Integer> receivedByLine = new LinkedHashMap<>();
        int receivedQuantity = 0;
        for (ReceiptQuantityRow receipt : receiptRows) {
            receivedByBatch.merge(receipt.shipmentBatchId(), receipt.receivedQuantity(), Integer::sum);
            receivedByLine.merge(receipt.lineId(), receipt.receivedQuantity(), Integer::sum);
            receivedQuantity += receipt.receivedQuantity();
        }
        List<AcceptanceQuantityRow> acceptanceRows = warehouseAcceptanceRepository
                .findAcceptanceQuantitiesByOrder(order.purchaseOrderId());
        Map<String, Integer> acceptedQualifiedByBatch = new LinkedHashMap<>();
        Map<String, Integer> defectiveByBatch = new LinkedHashMap<>();
        Map<Long, Integer> acceptedQualifiedByLine = new LinkedHashMap<>();
        Map<Long, Integer> defectiveByLine = new LinkedHashMap<>();
        int acceptedQualifiedQuantity = 0;
        int defectiveQuantity = 0;
        for (AcceptanceQuantityRow acceptance : acceptanceRows) {
            acceptedQualifiedByBatch.merge(acceptance.shipmentBatchId(),
                    acceptance.acceptedQualifiedQuantity(), Integer::sum);
            defectiveByBatch.merge(acceptance.shipmentBatchId(), acceptance.defectiveQuantity(), Integer::sum);
            acceptedQualifiedByLine.merge(acceptance.lineId(), acceptance.acceptedQualifiedQuantity(), Integer::sum);
            defectiveByLine.merge(acceptance.lineId(), acceptance.defectiveQuantity(), Integer::sum);
            acceptedQualifiedQuantity += acceptance.acceptedQualifiedQuantity();
            defectiveQuantity += acceptance.defectiveQuantity();
        }
        List<ListingQuantityRow> listingRows = warehouseListingRepository
                .findListingQuantitiesByOrder(order.purchaseOrderId());
        Map<Long, Integer> listedByLine = new LinkedHashMap<>();
        int listedSellableQuantity = 0;
        for (ListingQuantityRow listing : listingRows) {
            listedByLine.merge(listing.lineId(), listing.listedQuantity(), Integer::sum);
            listedSellableQuantity += listing.listedQuantity();
        }
        Map<Long, LineRow> lineById = new LinkedHashMap<>();
        for (LineRow line : lines) {
            lineById.put(line.lineId(), line);
        }
        Map<Long, List<ShipmentBatchRow>> batchesByLine = new LinkedHashMap<>();
        Map<Long, Integer> declaredByLine = new LinkedHashMap<>();
        for (ShipmentBatchRow batch : shipmentBatches) {
            batchesByLine.computeIfAbsent(batch.lineId(), key -> new ArrayList<>()).add(batch);
            declaredByLine.merge(batch.lineId(), batch.supplierDeclaredQuantity(), Integer::sum);
        }
        int availableAfterShortReservation = 0;
        for (LineRow line : lines) {
            int unshippedOnLine = line.orderedQuantity() - declaredByLine.getOrDefault(line.lineId(), 0)
                    - cancelledByLine.getOrDefault(line.lineId(), 0);
            availableAfterShortReservation += Math.max(0,
                    unshippedOnLine - pendingShortByLine.getOrDefault(line.lineId(), 0));
        }
        ShortReservationView shortReservation = new ShortReservationView(
                pendingShortQuantity,
                availableAfterShortReservation,
                availableAfterShortReservation,
                "待处理（PENDING）未发差异预占 " + pendingShortQuantity + " 个（这些数量仍在未发余量中、尚未取消，"
                        + "不是已取消未发）；可创建未发差异余量 / 可继续声明发货余量 = Σ max(0, 各采购行未发余量 - "
                        + "该行待处理 SHORT 预占) = " + availableAfterShortReservation
                        + " 个；声明发货还受各仓仓配余量限制，处理 PENDING SHORT 后预占转为已取消未发。");
        PendingReceipt pendingReceipt = pendingReceipt(shipmentBatches, receivedByBatch, lineById,
                receivedByLine, cancelledByLine);
        List<AcceptedCostLineView> acceptedCostLines = new ArrayList<>();
        BigDecimal acceptedCostTotal = BigDecimal.ZERO;
        for (LineRow line : lines) {
            int qualified = acceptedQualifiedByLine.getOrDefault(line.lineId(), 0);
            BigDecimal lineCost = lineCost(line, qualified);
            acceptedCostTotal = acceptedCostTotal.add(lineCost);
            acceptedCostLines.add(new AcceptedCostLineView(
                    line.lineId(),
                    line.lineNo(),
                    line.skuCode(),
                    line.skuName(),
                    formatMoney(line.unitPrice()),
                    qualified,
                    formatMoney(lineCost),
                    qualified + " × ¥" + formatMoney(line.unitPrice()) + " = ¥" + formatMoney(lineCost),
                    "只按验收合格量确认已验收成本；残次品、未验收与未发数量不计入成本。"));
        }
        int pendingDiscrepancyCount = pendingDiscrepancyCount(discrepancyRows);
        BigDecimal supplierPendingRefund = processedRefundTotal(discrepancyRows);
        int supplierPendingRefundQuantity = processedRefundQuantity(discrepancyRows);
        int processedDiscrepancyCount = processedDiscrepancyCount(discrepancyRows);
        List<RefundArrivalRow> refundArrivalRows = refundArrivalRepository.findByOrder(order.purchaseOrderId());
        BigDecimal refundArrivedAmount = refundArrivedAmount(refundArrivalRows);
        int refundArrivedQuantity = refundArrivedQuantity(refundArrivalRows);
        BigDecimal refundOutstanding = supplierPendingRefund.subtract(refundArrivedAmount)
                .max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        int refundOutstandingQuantity = Math.max(0, supplierPendingRefundQuantity - refundArrivedQuantity);
        String refundStatus = refundStatus(processedDiscrepancyCount, refundOutstanding, refundOutstandingQuantity);
        CloseReadinessView closeReadiness = fulfillment.facts(order).closeReadiness();
        List<SupplierRefundLineView> supplierRefundLines = supplierRefundLines(discrepancyRows);
        String supplierPendingRefundNote = supplierPendingRefundNote(discrepancyRows, supplierPendingRefund,
                refundArrivedAmount, refundOutstanding, order.closedAt() != null);
        StageView stage = stageFor(order, platformOrder, declaredShipped, pendingDiscrepancyCount,
                refundOutstanding);
        List<PurchaseOrderLineView> lineViews = lines.stream()
                .map(line -> toLineView(line, allocationsByLine.getOrDefault(line.lineId(), List.of()),
                        platformOrder, batchesByLine.getOrDefault(line.lineId(), List.of()),
                        cancelledByLine.getOrDefault(line.lineId(), 0),
                        pendingShortByLine.getOrDefault(line.lineId(), 0),
                        receivedByLine.getOrDefault(line.lineId(), 0), receivedByBatch,
                        acceptedQualifiedByLine.getOrDefault(line.lineId(), 0),
                        defectiveByLine.getOrDefault(line.lineId(), 0),
                        acceptedQualifiedByBatch, defectiveByBatch,
                        listedByLine.getOrDefault(line.lineId(), 0)))
                .toList();
        List<ShipmentBatchView> batchViews = shipmentBatches.stream()
                .map(batch -> {
                    LineRow line = lineById.get(batch.lineId());
                    int lineOrdered = line == null ? 0 : line.orderedQuantity();
                    return shipmentBatchView(batch, receivedByBatch.getOrDefault(batch.shipmentBatchId(), 0),
                            lineOrdered, receivedByLine.getOrDefault(batch.lineId(), 0),
                            cancelledByLine.getOrDefault(batch.lineId(), 0),
                            acceptedQualifiedByBatch.getOrDefault(batch.shipmentBatchId(), 0),
                            defectiveByBatch.getOrDefault(batch.shipmentBatchId(), 0));
                })
                .toList();

        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("order", "采购单由采购人工创建；一张采购单只对应一个供应商，可包含一个或多个采购行；所有采购行货源的供应商必须与采购单一致。");
        notes.put("price", "采购行单价冻结创建时的 1688 列表展示价，总额 = Σ(冻结单价 × 下单数量)，使用十进制两位小数计算；客户端不能提交或改写单价与总额。");
        notes.put("quantityChain", "下单量、平台已付量、供应商声明发货量、在途、未发余量、仓库实收、验收合格、上架可卖、残次、已取消未发、已结算各自独立、互不覆盖；"
                + "平台已付量仅在完成订单拉取（模拟平台订单视为已支付）后等于下单数量，未拉取为 0；供应商声明发货量与在途来自模拟发货批次（T7），"
                + "未发余量 = 下单数量 - 已声明发货量 - 已取消未发数量；在途 = 供应商声明发货量 - 仓库实收量；"
                + "仓库实收量来自仓库按上下文确认的实收记录（T8）；未验收数量 = 仓库实收量 - 验收合格量 - 残次品量；"
                + "验收合格与残次来自仓库验收记录（T9），验收合格进入待上架库存桶；上架（T10）在仓库上下文内"
                + "把验收合格待上架转为同仓可卖库存，待上架 = 验收合格 - 已上架可卖，上架可卖来自上架事实；"
                + "残次进入残次品库存桶并自动生成待处理到货破损差异；已取消未发来自已处理为「退款、不补发」的 SHORT 差异"
                + "（待处理 SHORT 不计入）；已结算量（T12）= 已确认退款到账的差异数量，当前为 "
                + refundArrivedQuantity + " 个（供应商待退已全部到账时等于已处理差异数量）。"
                + "已验收成本只按验收合格量 × 采购行冻结单价确认，不计入残次或未验收数量。");
        notes.put("shortReservation", "待处理（PENDING）未发差异预占是尚未取消的未发数量，不是已取消未发；"
                + "未发余量仍按「下单数量 - 已声明发货量 - 已取消未发数量」计算。"
                + "同一采购行创建 SHORT 的累计待处理数量不得超过未发余量；"
                + "可创建未发差异余量与可继续声明发货余量 = max(0, 未发余量 - 该行待处理 SHORT 预占)，"
                + "新增发货声明也不得占用已预留给 PENDING SHORT 的数量。"
                + "处理 PENDING SHORT 为「退款、不补发」成功后，对应数量从待处理预占转为已取消未发；"
                + "PENDING SHORT 处理前不计入已取消未发、不形成供应商待退，也不从已采购未验收入库数量中扣除。");
        notes.put("stage", "阶段由服务端从采购单与模拟平台订单、后续发货、收货、验收、上架、差异、退款事实派生；当前阶段为「"
                + stage.label() + "」。");
        notes.put("boundary", "创建采购单只写采购单、采购行、仓库分配与审计事件；模拟下单只生成待拉取的模拟平台订单，不生成预付款、库存或财务记录；"
                + "未完成订单拉取不可视为已支付，不可发货或收货；只有完成拉取的采购单才允许后续发货：由采购在明确标注「模拟」的操作区创建模拟供应商发货批次（T7），"
                + "只产生供应商声明发货与在途，不代表仓库实收；仓库实收（T8）由仓库在所选仓库上下文内按批次确认，只记录已实收未验收；"
                + "验收（T9）由仓库在实收未验收数量内分批录入合格量与残次品量，合格进入待上架库存桶、残次进入残次品库存桶并自动生成待处理破损差异，"
                + "验收不写可卖库存、不触发店铺恢复、不改变预付款；上架（T10）由仓库在当前仓库上下文内分批把验收合格待上架转为同仓可卖库存，"
                + "首次使主推 SKU 全仓可卖库存由 0 变正时写入一条店铺库存恢复事件，上架不改变残次品、已验收成本或预付款；"
                + "差异由采购创建未发（SHORT）或处理为退款、不补发（T11）；退款到账由财务确认（T12），"
                + "全部关闭条件满足后采购单自动关闭，关闭后所有写入拒绝。");
        notes.put("simulatedPlatform", "1688 平台订单与预付款均为系统内的模拟平台动作，不代表真实交易、真实付款或真实物流；"
                + "订单拉取仅将模拟平台订单视为已支付并只生成一笔预付款，金额等于整单总额。");
        notes.put("shipment", "模拟供应商分批发货（T7）：仅采购可创建发货批次；每批属于一个采购行并指定一个已分配给该行的目的仓库，"
                + "记录供应商声明发货量、模拟物流承运商与模拟物流单号（均标注「模拟」）。每批累计声明发货量不得超过该仓分配量，也不得超过该行未发余量扣除待处理（PENDING）未发差异预占后的可继续发货余量；"
                + "发货只产生平台/物流声明与在途，不增加库存、已验收成本或预付款，不自动生成未发差异；仓库实收由仓库在后续流程按批次确认（T8）。"
                + "模拟物流信息不代表真实物流；未支付（尚未模拟下单或尚未完成订单拉取）或已关闭的采购单拒绝发货。");
        notes.put("replenishment", "从补货建议创建的采购行保留创建时的 T4 建议数量与最新采购覆盖原因；覆盖数量只用于本次采购，不修改销量、库存或既有采购单。");
        notes.put("receipt", "仓库实收（T8）：仅仓库角色可在当前仓库上下文内对发往本仓的批次确认实收；"
                + "某批累计实收不得超过供应商声明发货量，采购行累计实收不得超过可收余量（下单数量 - 累计实收 - 已取消未发；"
                + "已取消未发来自已处理为退款、不补发的 SHORT 差异）。"
                + "实收只记录已实收未验收，不写库存余额/流水、已验收成本、预付款或退款，不使店铺恢复可卖；剩余未收数量继续保留为在途。");
        notes.put("acceptance", "仓库验收（T9）：仅仓库角色可在当前仓库上下文内对发往本仓的批次分批验收；"
                + "每次验收合格量与残次品量之和不得超过该批次未验收的实收量。验收合格进入对应仓库验收合格待上架库存桶，"
                + "残次进入对应仓库残次品库存桶并自动生成一条待处理到货破损差异（数量 = 本次残次品量）；"
                + "验收不写可卖库存、不触发店铺恢复、不改变预付款。上架由仓库在当前仓库上下文内完成，"
                + "差异处理为退款、不补发由 T11 完成，退款到账与采购单自动关闭由 T12 完成。");
        notes.put("listing", "仓库上架（T10）：仅仓库角色可在当前仓库上下文内，把本仓验收合格且未上架的数量分批上架；"
                + "上架只在同一仓库把 PENDING_LISTING 转为 SELLABLE，未验收、残次品、跨仓与超过待上架数量的请求被 409 拒绝。"
                + "本单已上架可卖 " + listedSellableQuantity + " 个，待上架 " + Math.max(0, acceptedQualifiedQuantity
                - listedSellableQuantity) + " 个；上架不改变残次品、已验收成本或预付款，店铺只读展示不占用、不扣减库存。");
        notes.put("discrepancy", "差异事项只有未发（SHORT）与到货破损（DAMAGED）两类；采购只能对未发余量创建 SHORT，"
                + "同一采购行待处理（PENDING）SHORT 的累计数量不得超过未发余量（即每次创建不得超过未发余量扣除该行其他待处理 SHORT 预占后的余量）；"
                + "DAMAGED 由验收残次自动生成。两类差异都只能由采购处理为「退款、不补发」：SHORT 确认后对应数量记为已取消未发，"
                + "DAMAGED 确认后数量仍保留在残次品库存桶；金额 = 差异数量 × 采购行冻结单价，确认后不能撤回或重复处理；"
                + "本版没有补发、退货物流、换货或人工改金额；退款到账由财务确认，采购单关闭由全部关闭条件自动派生。");
        notes.put("refundArrival", "退款到账（T12）：仅财务可确认本单当前全部供应商待退退款到账；"
                + "确认前本单所有差异事项必须都已处理为退款（无 PENDING 差异）。每次确认结清截至当时的全部未到账待退，"
                + "金额由服务端按已处理差异计算；重复确认幂等且不新增记录、不重复记账。"
                + "本单供应商待退 ¥" + formatMoney(supplierPendingRefund) + "，已退款到账 ¥"
                + formatMoney(refundArrivedAmount) + "，待退余额 ¥" + formatMoney(refundOutstanding) + "。"
                + "退款到账为模拟财务记录，不代表真实银行流水，不改变已验收成本、预付款或库存。");
        notes.put("closing", "采购单关闭（T12）条件必须全部满足：所有采购行可收余量为 0、未发余量全部取消、"
                + "全部仓库实收完成验收、全部验收合格量完成上架、无待处理差异、供应商待退全部退款到账。"
                + "全部满足后由最后一个动作自动关闭（无需额外“关闭”按钮），并写入关闭时间与触发操作人；"
                + "关闭是终态，关闭后所有发货、收货、验收、上架、差异处理和退款写入都返回 409。"
                + "当前关闭条件是否全部满足：" + (closeReadiness.allSatisfied() ? "是" : "否")
                + (order.closedAt() != null ? "（采购单已关闭）" : "（采购单保持打开）") + "。");
        notes.put("acceptedCost", "已验收成本 = Σ(验收合格量 × 采购行冻结单价)，十进制两位小数；"
                + "实收、残次与未验收数量不计入成本；本单当前已验收成本 ¥" + formatMoney(acceptedCostTotal) + "。");

        return new PurchaseOrderDetailView(
                order.purchaseOrderId(),
                order.supplierId(),
                order.supplierName(),
                stage,
                order.currency(),
                formatMoney(order.totalAmount()),
                order.totalQuantity(),
                order.lineCount(),
                formatTime(order.createdAt()),
                operatorView(order.createdByOperatorId(), order.createdByOperatorName(), order.createdByRoleCode()),
                order.creationDataSource(),
                DataSourceKinds.label(order.creationDataSource()),
                order.closedAt() != null,
                formatTime(order.closedAt()),
                platformOrderView(platformOrder),
                prepaymentView(prepayment, platformOrder),
                fulfillmentBoundary(order, platformOrder, order.totalQuantity(), declaredShipped, cancelledUnshipped,
                        pendingShortQuantity, availableAfterShortReservation,
                        pendingReceipt.batchCount(), pendingReceipt.quantity()),
                batchViews,
                shipmentSummary(order.totalQuantity(), declaredShipped, cancelledUnshipped, shipmentBatches.size(),
                        receivedQuantity, acceptedQualifiedQuantity, defectiveQuantity),
                shortReservation,
                receivableRemainingQuantity(lines),
                formatMoney(acceptedCostTotal),
                "已验收成本 = Σ(验收合格量 × 采购行冻结单价)；残次品、未验收与未发数量不计入成本。"
                        + "预付款是整单已付，不因验收变化。",
                acceptedCostLines,
                warehouseAcceptanceRepository.findAcceptancesByOrder(order.purchaseOrderId()).stream()
                        .map(WarehouseAcceptanceViews::toAcceptanceView)
                        .toList(),
                discrepancyRows.stream()
                        .map(WarehouseAcceptanceViews::toDiscrepancyView)
                        .toList(),
                warehouseListingRepository.findListingsByOrder(order.purchaseOrderId()).stream()
                        .map(WarehouseAcceptanceViews::toListingView)
                        .toList(),
                pendingDiscrepancyCount,
                formatMoney(supplierPendingRefund),
                supplierPendingRefundQuantity,
                supplierRefundLines,
                supplierPendingRefundNote,
                formatMoney(refundArrivedAmount),
                refundArrivedQuantity,
                formatMoney(refundOutstanding),
                refundStatus,
                refundStatusLabel(refundStatus),
                refundArrivalRows.isEmpty() ? null : refundArrivalView(refundArrivalRows.get(refundArrivalRows.size() - 1)),
                refundArrivalViews(refundArrivalRows),
                closeReadiness,
                order.closedAt() == null ? null
                        : operatorView(order.closedByOperatorId(), order.closedByOperatorName(),
                        order.closedByRoleCode()),
                lineViews,
                quantityChain(order.totalQuantity(), platformOrder, declaredShipped, receivedQuantity,
                        acceptedQualifiedQuantity, defectiveQuantity, cancelledUnshipped, listedSellableQuantity,
                        refundArrivedQuantity),
                DataSourceKinds.legend(),
                notes);
    }

    private PurchaseOrderListItemView toListItem(OrderRow order) {
        FulfillmentFacts facts = fulfillment.facts(order);
        FulfillmentFactSnapshot baseFacts = facts.baseFacts();
        PlatformOrderRow platformOrder = baseFacts.platformOrder();
        PrepaymentRow prepayment = baseFacts.prepayment();
        List<String> skuCodes = baseFacts.lines().stream()
                .map(LineRow::skuCode).toList();
        return new PurchaseOrderListItemView(
                order.purchaseOrderId(),
                order.supplierId(),
                order.supplierName(),
                stageView(facts),
                order.currency(),
                formatMoney(order.totalAmount()),
                order.totalQuantity(),
                order.lineCount(),
                quantityChainView(facts),
                platformOrderView(platformOrder),
                prepaymentView(prepayment, platformOrder),
                skuCodes,
                formatTime(order.createdAt()),
                operatorView(order.createdByOperatorId(), order.createdByOperatorName(), order.createdByRoleCode()),
                order.creationDataSource(),
                DataSourceKinds.label(order.creationDataSource()));
    }

    private PurchaseOrderLineView toLineView(LineRow line, List<AllocationRow> allocations,
                                             PlatformOrderRow platformOrder, List<ShipmentBatchRow> lineBatches,
                                             int cancelledUnshipped, int pendingShortQuantity,
                                             int receivedQuantity,
                                             Map<String, Integer> receivedByBatch,
                                             int acceptedQualifiedQuantity, int defectiveQuantity,
                                             Map<String, Integer> acceptedQualifiedByBatch,
                                             Map<String, Integer> defectiveByBatch,
                                             int listedSellableQuantity) {
        Map<String, Integer> declaredByWarehouse = new LinkedHashMap<>();
        for (ShipmentBatchRow batch : lineBatches) {
            declaredByWarehouse.merge(batch.warehouseId(), batch.supplierDeclaredQuantity(), Integer::sum);
        }
        List<AllocationView> allocationViews = allocations.stream()
                .map(allocation -> {
                    int declared = declaredByWarehouse.getOrDefault(allocation.warehouseId(), 0);
                    return new AllocationView(
                            allocation.warehouseId(), allocation.warehouseName(), allocation.quantity(),
                            declared, allocation.quantity() - declared);
                })
                .toList();
        int declaredShipped = lineBatches.stream().mapToInt(ShipmentBatchRow::supplierDeclaredQuantity).sum();

        MoqView moq = new MoqView(
                line.moqQuantity(),
                line.moqText(),
                line.moqUnit(),
                line.moqLabel(),
                line.moqMissing(),
                line.moqMissing()
                        ? "平台列表未展示起订量（原始文案：" + (line.moqText() == null ? "—" : line.moqText())
                        + "）；采购已显式确认「列表未展示起订量」后继续，不推定数字、不用价格补齐。"
                        : "起订量 " + line.moqLabel() + "；采购数量 " + line.orderedQuantity() + " 满足起订量要求。");

        SourceSnapshotView snapshot = new SourceSnapshotView(
                line.snapshotId(),
                line.capturedAt(),
                line.rawFile(),
                line.rawSha256(),
                line.channelKeyword(),
                line.channelUrl(),
                line.extraction(),
                line.sourceUrl(),
                line.sourceImageUrl(),
                line.imagePath(),
                line.imageCached(),
                line.offerPlatform(),
                line.offerDataSource(),
                DataSourceKinds.label(line.offerDataSource()),
                "LIST_PRICE",
                CatalogRepository.PRICE_NOTE);

        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("price", "单价冻结创建时的 1688 列表展示价 ¥" + formatMoney(line.unitPrice())
                + "；列表价未在详情页复核，不等于阶梯价、成交价或当前有效报价；客户端不能修改单价或总额。");
        notes.put("moq", moq.note());
        notes.put("source", "货源标识、标题、供应商、单价与来源快照信息冻结于采购单创建时；后续快照刷新不改写历史采购单。");
        boolean orderPaid = platformOrder != null && PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status());
        int platformPaidQuantity = orderPaid ? line.orderedQuantity() : 0;
        int unshippedRemaining = line.orderedQuantity() - declaredShipped - cancelledUnshipped;
        int availableAfterShortReservation = Math.max(0, unshippedRemaining - pendingShortQuantity);
        ShortReservationView shortReservation = new ShortReservationView(
                pendingShortQuantity,
                availableAfterShortReservation,
                availableAfterShortReservation,
                "本行待处理（PENDING）未发差异预占 " + pendingShortQuantity + " 个（这些数量仍在未发余量中、尚未取消，"
                        + "不是已取消未发）；可创建未发差异余量 / 可继续声明发货余量 = max(0, 未发余量 "
                        + unshippedRemaining + " - 待处理 SHORT 预占 " + pendingShortQuantity + ") = "
                        + availableAfterShortReservation + " 个；声明发货还受本行各仓仓配余量限制。");
        int inTransitRemaining = Math.max(0, declaredShipped - receivedQuantity);
        int lineReceivableRemaining = Math.max(0,
                line.orderedQuantity() - receivedQuantity - cancelledUnshipped);
        int receivedNotAccepted = Math.max(0, receivedQuantity - acceptedQualifiedQuantity - defectiveQuantity);
        int pendingListingQuantity = Math.max(0, acceptedQualifiedQuantity - listedSellableQuantity);
        notes.put("quantityChain", "本行独立数量口径：下单量 " + line.orderedQuantity() + "，平台已付量 "
                + platformPaidQuantity + "（" + (orderPaid ? "订单已拉取，平台订单视为已支付（模拟）"
                : platformOrder != null ? "模拟下单后尚未拉取订单" : "尚未模拟下单") + "），供应商声明发货量 "
                + declaredShipped + "、在途 " + inTransitRemaining + "（供应商声明发货量 - 仓库实收量 "
                + receivedQuantity + "），未发余量 "
                + unshippedRemaining + "（下单数量 - 已声明发货量 - 已取消未发 " + cancelledUnshipped
                + "）；仓库实收量 " + receivedQuantity + "，未验收 " + receivedNotAccepted
                + "（实收 - 验收合格 - 残次），采购行可收余量 " + lineReceivableRemaining
                + "；验收合格 " + acceptedQualifiedQuantity + "、残次 " + defectiveQuantity
                + "（来自仓库验收记录），待上架 " + pendingListingQuantity
                + "（验收合格 - 已上架可卖），上架可卖 " + listedSellableQuantity
                + "（仓库上下文内上架事实），已取消未发 " + cancelledUnshipped
                + "（来自已处理为退款、不补发的 SHORT 差异），已结算量按采购单级退款到账事实汇总、不在行级拆分；"
                + "待处理 SHORT 预占 " + pendingShortQuantity + " 个（尚未取消，不是已取消未发），"
                + "可创建未发差异/可继续声明发货余量 " + availableAfterShortReservation + " 个；"
                + "本行已验收成本 = 验收合格 " + acceptedQualifiedQuantity + " × ¥"
                + formatMoney(line.unitPrice()) + " = ¥" + formatMoney(lineCost(line, acceptedQualifiedQuantity))
                + "，残次与未验收不计入成本。");
        notes.put("shipment", "模拟供应商发货由采购按采购行创建批次并指定目的仓（T7）；"
                + "每批累计声明发货量不得超过该仓分配量与采购行未发余量；只产生供应商声明发货与在途，"
                + "不增加库存、已验收成本或预付款，不自动生成未发差异。");
        notes.put("receipt", "仓库实收（T8）由仓库在当前仓库上下文内按批次确认；某批累计实收不得超过供应商声明发货量，"
                + "采购行累计实收不得超过可收余量（下单数量 - 累计实收 - 已取消未发 " + cancelledUnshipped
                + "）；实收只记录已实收未验收，不增加可卖库存或已验收成本。");
        notes.put("boundary", "创建采购单不创建平台订单、预付款、库存、验收或财务记录；未完成订单拉取不可视为已支付，不可发货或收货；"
                + "已支付后由采购创建模拟供应商发货批次，发货不等于仓库实收。");

        return new PurchaseOrderLineView(
                line.lineId(),
                line.lineNo(),
                line.skuCode(),
                line.skuName(),
                line.offerId(),
                line.offerTitle(),
                line.supplierId(),
                line.supplierName(),
                formatMoney(line.unitPrice()),
                line.currency(),
                line.orderedQuantity(),
                formatMoney(line.lineAmount()),
                formatMoney(lineCost(line, acceptedQualifiedQuantity)),
                moq,
                line.moqMissingAcknowledged(),
                snapshot,
                line.creationQuantitySource(),
                quantitySourceLabel(line.creationQuantitySource()),
                readReplenishment(line),
                allocationViews,
                shipmentSummary(line.orderedQuantity(), declaredShipped, cancelledUnshipped, lineBatches.size(),
                        receivedQuantity, acceptedQualifiedQuantity, defectiveQuantity),
                shortReservation,
                lineBatches.stream()
                        .map(batch -> shipmentBatchView(batch,
                                receivedByBatch.getOrDefault(batch.shipmentBatchId(), 0),
                                line.orderedQuantity(), receivedQuantity, cancelledUnshipped,
                                acceptedQualifiedByBatch.getOrDefault(batch.shipmentBatchId(), 0),
                                defectiveByBatch.getOrDefault(batch.shipmentBatchId(), 0)))
                        .toList(),
                quantityChain(line.orderedQuantity(), platformOrder, declaredShipped, receivedQuantity,
                        acceptedQualifiedQuantity, defectiveQuantity, cancelledUnshipped, listedSellableQuantity, 0),
                notes);
    }

    private ConfirmedSourceOptionView toSourceOption(ConfirmationRow confirmation) {
        CatalogRepository.SkuRow sku = catalogRepository.findSkuByCode(confirmation.skuCode());
        OfferView offer = catalogRepository.findOfferById(confirmation.offerId());
        OfferMetaRow meta = repository.findOfferMeta(confirmation.offerId());
        boolean bound = sourcingRepository.bindingExists(confirmation.skuCode(), confirmation.offerId());
        boolean active = meta != null && meta.activeForNewPurchase();
        ReplenishmentOptionView replenishment = replenishmentService.findPurchaseSuggestion(confirmation.skuCode())
                .map(this::toReplenishmentOption)
                .orElseGet(PurchaseOrderService::unmonitoredOption);

        String unavailableReason = null;
        if (sku == null) {
            unavailableReason = "内部 SKU 不存在";
        } else if (offer == null) {
            unavailableReason = "货源不存在";
        } else if (!bound) {
            unavailableReason = "货源未绑定到该内部 SKU";
        } else if (!active) {
            unavailableReason = "货源已不可用于新采购";
        } else if (offer.listPrice() == null || offer.listPrice().isBlank()) {
            unavailableReason = "货源快照列表价缺失";
        } else if (replenishment.monitored() && replenishment.effectiveQuantity() <= 0) {
            unavailableReason = "当前补货生效数量为 0；如需采购请先在补货建议中覆盖数量并填写原因。";
        }
        boolean eligible = unavailableReason == null;

        String supplierId = meta == null ? null : meta.supplierId();
        String supplierName = offer == null ? null : offer.supplier().name();
        String unitPrice = offer == null ? null : offer.listPrice();
        MoqView moq = offer == null ? null : new MoqView(
                offer.moqQuantity(),
                offer.moqText(),
                offer.moqUnit(),
                offer.moqLabel(),
                offer.moqMissing(),
                offer.moqMissing()
                        ? "平台列表未展示起订量（原始文案：" + (offer.moqText() == null ? "—" : offer.moqText())
                        + "）；创建采购单前必须显式确认「列表未展示起订量」，不推定数字、不用价格补齐。"
                        : "起订量 " + offer.moqLabel() + "；采购数量不得低于起订量。");
        SourceSnapshotView snapshot = offer == null ? null : new SourceSnapshotView(
                offer.provenance().snapshotId(),
                offer.provenance().capturedAt(),
                offer.provenance().rawFile(),
                offer.provenance().rawSha256(),
                offer.channel().keyword(),
                offer.channel().url(),
                offer.provenance().extraction(),
                offer.url(),
                offer.sourceImageUrl(),
                offer.imagePath(),
                offer.imageCached(),
                offer.platform(),
                offer.dataSource(),
                DataSourceKinds.label(offer.dataSource()),
                "LIST_PRICE",
                CatalogRepository.PRICE_NOTE);

        return new ConfirmedSourceOptionView(
                confirmation.skuCode(),
                sku == null ? null : sku.name(),
                sku != null && sku.isMainSku(),
                confirmation.offerId(),
                offer == null ? null : offer.title(),
                supplierId,
                supplierName,
                unitPrice,
                offer == null ? "CNY" : offer.currency(),
                moq,
                offer == null ? null : offer.url(),
                offer == null ? null : offer.sourceImageUrl(),
                offer == null ? null : offer.imagePath(),
                offer != null && offer.imageCached(),
                snapshot,
                formatTime(confirmation.confirmedAt()),
                confirmation.operatorName(),
                active,
                bound,
                eligible,
                unavailableReason,
                replenishment);
    }

    private ReplenishmentOptionView toReplenishmentOption(SuggestionView suggestion) {
        return new ReplenishmentOptionView(
                true,
                suggestion.suggestion(),
                suggestion.effectiveQuantity(),
                suggestion.needsReplenishment(),
                suggestion.alertLabel(),
                toOverrideSnapshot(suggestion.override()),
                suggestion.inputs(),
                suggestion.formulaExpanded(),
                suggestion.asOfDate(),
                suggestion.dataSource(),
                suggestion.dataSourceLabel(),
                "创建采购单使用服务端当前补货生效数量（补货建议或最新采购覆盖）；覆盖原因随采购单保留并进入审计。");
    }

    private static ReplenishmentOptionView unmonitoredOption() {
        return new ReplenishmentOptionView(
                false,
                0,
                0,
                false,
                "未纳入补货告警",
                null,
                null,
                null,
                null,
                DataSourceKinds.INTERNAL_SIMULATION,
                DataSourceKinds.label(DataSourceKinds.INTERNAL_SIMULATION),
                "该内部 SKU 未配置启用补货策略，不提供补货建议；按手工采购数量创建，数量仍须为正整数并满足起订量。");
    }

    private ReplenishmentContextView readReplenishment(LineRow line) {
        String json = line.replenishmentContextJson();
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, ReplenishmentContextView.class);
        } catch (Exception error) {
            throw new IllegalStateException("无法解析采购行补货快照：" + line.lineId(), error);
        }
    }

    private static OverrideSnapshotView toOverrideSnapshot(OverrideView override) {
        if (override == null) {
            return null;
        }
        return new OverrideSnapshotView(
                override.overrideId(),
                override.quantity(),
                override.originalSuggestion(),
                override.reason(),
                override.createdAt(),
                override.operatorId(),
                override.operatorName(),
                override.role(),
                override.roleLabel(),
                override.dataSource(),
                override.dataSourceLabel());
    }

    private StageView pendingStage() {
        return new StageView(
                STAGE_PENDING_SIMULATED_ORDER,
                STAGE_PENDING_SIMULATED_ORDER_LABEL,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "阶段由服务端从事实派生：尚未创建 1688 平台订单，阶段为待模拟下单；不表示已发货、已收货、已验收或可卖。");
    }

    private StageView closedStage() {
        return new StageView(
                STAGE_CLOSED,
                STAGE_CLOSED_LABEL,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "阶段由服务端从事实派生：采购单已关闭（终态）；全部关闭条件均满足（所有采购行可收余量为 0、"
                        + "未发余量全部取消、全部仓库实收完成验收、全部验收合格量完成上架、无待处理差异、"
                        + "供应商待退全部退款到账）；关闭后所有发货、收货、验收、上架、差异处理和退款写入都拒绝。");
    }

    private StageView pendingDiscrepancyStage(int pendingDiscrepancyCount) {
        return new StageView(
                STAGE_PENDING_DISCREPANCY,
                STAGE_PENDING_DISCREPANCY_LABEL,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "阶段由服务端从事实派生：模拟平台订单视为已支付，当前有 " + pendingDiscrepancyCount
                        + " 条差异事项待处理；差异须由采购处理为退款、不补发（未发确认后取消对应未发数量，"
                        + "到货破损确认后保留残次品库存），不补发、不退货、不换货；待处理期间不形成供应商待退。");
    }

    private StageView pendingRefundArrivalStage(BigDecimal supplierRefundOutstanding) {
        return new StageView(
                STAGE_PENDING_REFUND_ARRIVAL,
                STAGE_PENDING_REFUND_ARRIVAL_LABEL,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "阶段由服务端从事实派生：差异已全部处理为退款、不补发，供应商待退尚有 ¥"
                        + formatMoney(supplierRefundOutstanding)
                        + " 未确认退款到账；待财务确认退款到账，且全部关闭条件满足后采购单自动关闭；"
                        + "当前采购单仍未关闭。");
    }

    private StageView performanceInProgressStage() {
        return new StageView(
                STAGE_PERFORMANCE_IN_PROGRESS,
                STAGE_PERFORMANCE_IN_PROGRESS_LABEL,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "阶段由服务端从事实派生：订单拉取已完成（模拟平台订单视为已支付），且已有模拟供应商发货声明，阶段为履约中；"
                        + "在途不等于仓库实收、验收合格或可卖，未发余量仍按事实单独显示。");
    }

    private StageView pendingShipmentStage() {
        return new StageView(
                STAGE_PENDING_SHIPMENT,
                STAGE_PENDING_SHIPMENT_LABEL,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "阶段由服务端从事实派生：订单拉取已完成，模拟平台订单视为已支付，预付款已生成；付款后等待发货。"
                        + "不表示已发货、已收货、已验收或可卖。");
    }

    private StageView pendingOrderPullStage() {
        return new StageView(
                STAGE_PENDING_ORDER_PULL,
                STAGE_PENDING_ORDER_PULL_LABEL,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "阶段由服务端从事实派生：已模拟下单并生成待拉取平台订单；尚未视为已支付，未生成预付款，不允许发货或收货。");
    }

    private StageView stageView(FulfillmentFacts facts) {
        return switch (facts.stageCode()) {
            case STAGE_CLOSED -> closedStage();
            case STAGE_PENDING_SIMULATED_ORDER -> pendingStage();
            case STAGE_PENDING_DISCREPANCY -> pendingDiscrepancyStage(facts.pendingDiscrepancyCount());
            case STAGE_PENDING_REFUND_ARRIVAL -> pendingRefundArrivalStage(facts.refundOutstandingAmount());
            case STAGE_PERFORMANCE_IN_PROGRESS -> performanceInProgressStage();
            case STAGE_PENDING_SHIPMENT -> pendingShipmentStage();
            case STAGE_PENDING_ORDER_PULL -> pendingOrderPullStage();
            default -> throw new IllegalStateException("未知阶段代码：" + facts.stageCode());
        };
    }

    private StageView stageFor(OrderRow order, PlatformOrderRow platformOrder, int declaredShipped,
                               int pendingDiscrepancyCount, BigDecimal supplierRefundOutstanding) {
        if (order.closedAt() != null) {
            return closedStage();
        }
        if (platformOrder == null) {
            return pendingStage();
        }
        if (PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status())) {
            if (pendingDiscrepancyCount > 0) {
                return pendingDiscrepancyStage(pendingDiscrepancyCount);
            }
            if (supplierRefundOutstanding.signum() > 0) {
                return pendingRefundArrivalStage(supplierRefundOutstanding);
            }
            if (declaredShipped > 0) {
                return performanceInProgressStage();
            }
            return pendingShipmentStage();
        }
        return pendingOrderPullStage();
    }

    private static String shipmentStageCode(int declaredShipped) {
        return declaredShipped > 0 ? STAGE_PERFORMANCE_IN_PROGRESS : STAGE_PENDING_SHIPMENT;
    }

    private static String platformOrderStatusLabel(String status) {
        return switch (status) {
            case PLATFORM_ORDER_STATUS_PENDING_PULL -> "待拉取（尚未视为已支付）";
            case PLATFORM_ORDER_STATUS_PAID -> "已支付（模拟）";
            default -> status;
        };
    }

    private static String prepaymentStatusLabel(String status) {
        return switch (status) {
            case PREPAYMENT_STATUS_RECORDED -> "已记录（模拟）";
            case PREPAYMENT_STATUS_NOT_RECORDED -> "尚未生成";
            default -> status;
        };
    }

    private PlatformOrderView platformOrderView(PlatformOrderRow row) {
        if (row == null) {
            return null;
        }
        boolean paid = PLATFORM_ORDER_STATUS_PAID.equals(row.status());
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("simulation", "系统内的 1688 模拟平台订单，不对应真实交易、真实下单、真实付款或真实物流。");
        notes.put("status", paid
                ? "订单拉取已完成：平台订单视为已支付（模拟），不代表真实付款；预付款已生成且只生成一笔。"
                : "待拉取：尚未视为已支付，不生成预付款；不允许发货或收货。");
        notes.put("prepayment", "预付款仅在订单拉取时生成一笔，金额等于平台订单整单金额；不代表货物已验收、已上架可卖或已结算。");
        return new PlatformOrderView(
                row.platformOrderId(),
                row.platformOrderNo(),
                row.purchaseOrderId(),
                row.status(),
                platformOrderStatusLabel(row.status()),
                row.simulated(),
                SIMULATION_LABEL,
                paid,
                paid ? row.totalQuantity() : 0,
                row.currency(),
                row.totalQuantity(),
                formatMoney(row.totalAmount()),
                formatTime(row.placedAt()),
                operatorView(row.placedByOperatorId(), row.placedByOperatorName(), row.placedByRoleCode()),
                formatTime(row.pulledAt()),
                row.pulledByOperatorId() == null
                        ? null : operatorView(row.pulledByOperatorId(), row.pulledByOperatorName(),
                        row.pulledByRoleCode()),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                notes);
    }

    private PrepaymentView prepaymentView(PrepaymentRow row, PlatformOrderRow platformOrder) {
        if (row == null) {
            return null;
        }
        String platformOrderNo = platformOrder == null
                ? row.platformOrderId() : platformOrder.platformOrderNo();
        return new PrepaymentView(
                row.prepaymentId(),
                row.purchaseOrderId(),
                row.platformOrderId(),
                platformOrderNo,
                formatMoney(row.amount()),
                row.currency(),
                row.paidQuantity(),
                row.status(),
                prepaymentStatusLabel(row.status()),
                row.simulated(),
                SIMULATION_LABEL,
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                formatTime(row.recordedAt()),
                operatorView(row.recordedByOperatorId(), row.recordedByOperatorName(), row.recordedByRoleCode()),
                "系统内的模拟预付款记录：订单拉取后记为已支付的整单金额，只生成一笔；不代表真实付款，"
                        + "也不代表已验收成本、供应商待退或已退款。");
    }

    private FulfillmentBoundaryView fulfillmentBoundary(OrderRow order, PlatformOrderRow platformOrder,
                                                        int orderedQuantity, int declaredShipped,
                                                        int cancelledUnshipped, int pendingShortQuantity,
                                                        int availableToShipQuantity, int pendingReceiptBatchCount,
                                                        int pendingReceiptQuantity) {
        boolean orderPulled = platformOrder != null
                && PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status());
        if (order.closedAt() != null) {
            return new FulfillmentBoundaryView(
                    orderPulled, false, false,
                    "采购单已关闭（终态）：不能发货、收货、验收、上架、创建或处理差异，也不能确认退款到账。",
                    "采购单在全部关闭条件满足后自动关闭；关闭后所有发货、收货、验收、上架、差异处理和退款写入都返回 409，已关闭的采购单不能重新发货或重开。");
        }
        if (platformOrder == null) {
            return new FulfillmentBoundaryView(
                    false, false, false,
                    "尚未模拟下单：采购单没有 1688 平台订单，不能发货或收货。",
                    "只有完成订单拉取（模拟平台订单视为已支付）的采购单才允许后续发货：由采购创建模拟供应商发货批次（T7）；收货由仓库按批次确认（T8）。");
        }
        if (PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status())) {
            int unshippedRemaining = orderedQuantity - declaredShipped - cancelledUnshipped;
            boolean shipmentAllowed = availableToShipQuantity > 0;
            boolean receiptAllowed = pendingReceiptBatchCount > 0;
            String reason;
            if (shipmentAllowed) {
                reason = "模拟平台订单已拉取并视为已支付（模拟）：允许后续发货，由采购创建模拟供应商发货批次（T7）；当前未发余量 "
                        + unshippedRemaining + " 个"
                        + (pendingShortQuantity > 0
                                ? "，其中待处理（PENDING）未发差异预占 " + pendingShortQuantity
                                + " 个（尚未取消，不是已取消未发），可继续发货余量 " + availableToShipQuantity + " 个"
                                : "")
                        + "。";
            } else if (unshippedRemaining > 0 && pendingShortQuantity > 0) {
                reason = "模拟平台订单已拉取并视为已支付（模拟）：当前未发余量 " + unshippedRemaining
                        + " 个，其中待处理（PENDING）未发差异预占 " + pendingShortQuantity
                        + " 个（尚未取消，不是已取消未发），可继续发货余量 " + availableToShipQuantity
                        + " 个；已预留给 PENDING SHORT 的数量不得再次声明发货，不能再创建模拟供应商发货批次（T7）；"
                        + "请先由采购处理待处理未发差异（退款、不补发）；";
            } else {
                reason = "模拟平台订单已拉取并视为已支付（模拟）：未发余量为 0，不能再创建模拟供应商发货批次（T7）；";
            }
            if (receiptAllowed) {
                reason += "当前有 " + pendingReceiptBatchCount + " 个待收批次（尚未收完的发货批次），待收 "
                        + pendingReceiptQuantity + " 个，允许仓库在当前仓库上下文内按批次确认实收（T8）。";
            } else {
                reason += "当前没有尚未收完的发货批次（尚未创建发货批次或已全部实收），收货暂不可用（T8）。";
            }
            String note = "模拟供应商发货是采购执行的演示平台动作（T7），只产生供应商声明发货与在途，不代表仓库实收；"
                    + "收货由仓库在仓库作业页按当前仓库上下文对发往本仓的批次确认（T8），受批次剩余量与采购行可收余量双重限制；"
                    + "待处理（PENDING）未发差异预占的数量尚未取消、不是已取消未发，但已预留给 PENDING SHORT，"
                    + "不得再次声明发货；可继续发货余量 = max(0, 未发余量 - 待处理 SHORT 预占)，"
                    + "且仍受各仓仓配余量限制；"
                    + "receiptAllowed 仅在订单已拉取（视为已支付）、未关闭且存在尚未收完的批次时为 true；"
                    + "全部实收后为 false（未支付或采购单关闭时同样为 false）；发货与收货都不等于验收合格、可卖或已验收成本，"
                    + "预付款不代表已收货或已验收。";
            return new FulfillmentBoundaryView(true, shipmentAllowed, receiptAllowed, reason, note);
        }
        return new FulfillmentBoundaryView(
                false, false, false,
                "模拟平台订单待拉取（尚未视为已支付）：不能发货或收货。",
                "只有完成订单拉取（模拟平台订单视为已支付）的采购单才允许后续发货：由采购创建模拟供应商发货批次（T7）。");
    }

    /**
     * 尚未收完的可收批次汇总：批次剩余量（供应商声明发货量 - 该批累计实收）> 0 且采购行可收余量
     * （下单数量 - 累计实收 - 已取消未发）> 0 的批次才计入；数量按采购行可收余量与批次剩余合计取较小值。
     */
    private PendingReceipt pendingReceipt(List<ShipmentBatchRow> shipmentBatches,
                                          Map<String, Integer> receivedByBatch,
                                          Map<Long, LineRow> lineById,
                                          Map<Long, Integer> receivedByLine,
                                          Map<Long, Integer> cancelledByLine) {
        Map<Long, Integer> batchRemainingByLine = new LinkedHashMap<>();
        int batchCount = 0;
        for (ShipmentBatchRow batch : shipmentBatches) {
            int batchRemaining = Math.max(0, batch.supplierDeclaredQuantity()
                    - receivedByBatch.getOrDefault(batch.shipmentBatchId(), 0));
            if (batchRemaining <= 0) {
                continue;
            }
            LineRow line = lineById.get(batch.lineId());
            if (line == null) {
                continue;
            }
            int lineRemaining = Math.max(0, line.orderedQuantity()
                    - receivedByLine.getOrDefault(batch.lineId(), 0)
                    - cancelledByLine.getOrDefault(batch.lineId(), 0));
            if (lineRemaining <= 0) {
                continue;
            }
            batchCount += 1;
            batchRemainingByLine.merge(batch.lineId(), batchRemaining, Integer::sum);
        }
        int quantity = 0;
        for (Map.Entry<Long, Integer> entry : batchRemainingByLine.entrySet()) {
            LineRow line = lineById.get(entry.getKey());
            int lineRemaining = Math.max(0, line.orderedQuantity()
                    - receivedByLine.getOrDefault(entry.getKey(), 0)
                    - cancelledByLine.getOrDefault(entry.getKey(), 0));
            quantity += Math.min(lineRemaining, entry.getValue());
        }
        return new PendingReceipt(batchCount, quantity);
    }

    /** 列表数量链视图：只映射拥有者已派生的订单级数量链，不自行计算任何数量。 */
    private QuantityChainView quantityChainView(FulfillmentFacts facts) {
        FulfillmentFacts.OrderQuantityChain chain = facts.quantityChain();
        PlatformOrderRow platformOrder = facts.baseFacts().platformOrder();
        boolean orderPaid = platformOrder != null
                && PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status());
        String platformNote = platformPaidNote(platformOrder, orderPaid);
        return new QuantityChainView(
                chain.orderedQuantity(),
                chain.platformPaidQuantity(),
                chain.declaredShippedQuantity(),
                chain.inTransitQuantity(),
                chain.unshippedQuantity(),
                chain.receivedQuantity(),
                chain.receivedNotAcceptedQuantity(),
                chain.acceptedQualifiedQuantity(),
                chain.pendingListingQuantity(),
                chain.listedSellableQuantity(),
                chain.defectiveQuantity(),
                chain.cancelledUnshippedQuantity(),
                chain.settledQuantity(),
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "独立数量口径由服务端按事实派生：下单量 " + chain.orderedQuantity() + "，平台已付量 "
                        + chain.platformPaidQuantity()
                        + "（" + platformNote + "），供应商声明发货量 " + chain.declaredShippedQuantity()
                        + "，在途 " + chain.inTransitQuantity()
                        + "（供应商声明发货量 - 仓库实收量 " + chain.receivedQuantity() + "），未发余量 "
                        + chain.unshippedQuantity()
                        + "（下单数量 - 已声明发货量 - 已取消未发 " + chain.cancelledUnshippedQuantity()
                        + "）；仓库实收量 " + chain.receivedQuantity() + "，未验收 "
                        + chain.receivedNotAcceptedQuantity()
                        + "（实收 - 验收合格 - 残次），验收合格 " + chain.acceptedQualifiedQuantity() + "、待上架 "
                        + chain.pendingListingQuantity() + "、残次 " + chain.defectiveQuantity() + "、上架可卖 "
                        + chain.listedSellableQuantity() + "、已结算 " + chain.settledQuantity()
                        + "（已确认退款到账的差异数量，T12）。验收合格进入待上架库存桶，残次进入残次品库存桶"
                        + "并自动生成待处理破损差异；上架只由仓库在当前仓库上下文把验收合格待上架转为同仓可卖库存，"
                        + "待上架 = 验收合格 - 已上架可卖；已取消未发只来自已处理为退款、不补发的 SHORT 差异；"
                        + "已验收成本另由验收合格量 × "
                        + "采购行冻结单价派生，残次、未验收与未发不计入成本。"
                        + "供应商声明发货与在途仅为模拟平台/物流声明；收货与验收都不增加可卖库存或改变预付款。");
    }

    private QuantityChainView quantityChain(int orderedQuantity, PlatformOrderRow platformOrder,
                                            int declaredShipped, int receivedQuantity,
                                            int acceptedQualifiedQuantity, int defectiveQuantity,
                                            int cancelledUnshipped, int listedSellableQuantity,
                                            int settledQuantity) {
        boolean orderPaid = platformOrder != null
                && PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status());
        int platformPaidQuantity = orderPaid ? orderedQuantity : 0;
        int inTransitQuantity = Math.max(0, declaredShipped - receivedQuantity);
        int receivedNotAcceptedQuantity = Math.max(0, receivedQuantity - acceptedQualifiedQuantity
                - defectiveQuantity);
        // 待上架 = 验收合格累计量 - 已上架可卖（上架事实来自 T10 goods_listings）。
        int pendingListingQuantity = Math.max(0, acceptedQualifiedQuantity - listedSellableQuantity);
        int unshippedQuantity = Math.max(0, orderedQuantity - declaredShipped - cancelledUnshipped);
        String platformNote = platformPaidNote(platformOrder, orderPaid);
        return new QuantityChainView(
                orderedQuantity,
                platformPaidQuantity,
                declaredShipped,
                inTransitQuantity,
                unshippedQuantity,
                receivedQuantity,
                receivedNotAcceptedQuantity,
                acceptedQualifiedQuantity,
                pendingListingQuantity,
                listedSellableQuantity,
                defectiveQuantity,
                cancelledUnshipped,
                settledQuantity,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "独立数量口径由服务端按事实派生：下单量 " + orderedQuantity + "，平台已付量 " + platformPaidQuantity
                        + "（" + platformNote + "），供应商声明发货量 " + declaredShipped + "，在途 " + inTransitQuantity
                        + "（供应商声明发货量 - 仓库实收量 " + receivedQuantity + "），未发余量 " + unshippedQuantity
                        + "（下单数量 - 已声明发货量 - 已取消未发 " + cancelledUnshipped
                        + "）；仓库实收量 " + receivedQuantity + "，未验收 " + receivedNotAcceptedQuantity
                        + "（实收 - 验收合格 - 残次），验收合格 " + acceptedQualifiedQuantity + "、待上架 "
                        + pendingListingQuantity + "、残次 " + defectiveQuantity + "、上架可卖 "
                        + listedSellableQuantity + "、已结算 " + settledQuantity
                        + "（已确认退款到账的差异数量，T12）。验收合格进入待上架库存桶，残次进入残次品库存桶"
                        + "并自动生成待处理破损差异；上架只由仓库在当前仓库上下文把验收合格待上架转为同仓可卖库存，"
                        + "待上架 = 验收合格 - 已上架可卖；已取消未发只来自已处理为退款、不补发的 SHORT 差异；"
                        + "已验收成本另由验收合格量 × "
                        + "采购行冻结单价派生，残次、未验收与未发不计入成本。"
                        + "供应商声明发货与在途仅为模拟平台/物流声明；收货与验收都不增加可卖库存或改变预付款。");
    }

    private static String platformPaidNote(PlatformOrderRow platformOrder, boolean orderPaid) {
        if (platformOrder == null) {
            return "尚未模拟下单，平台已付量为 0";
        }
        if (orderPaid) {
            return "订单已拉取，平台订单视为已支付（模拟），平台已付量等于下单量";
        }
        return "已模拟下单但尚未拉取订单，未视为已支付，平台已付量为 0";
    }

    private ShipmentSummaryView shipmentSummary(int orderedQuantity, int declaredShipped, int cancelledUnshipped,
                                                int batchCount, int receivedQuantity,
                                                int acceptedQualifiedQuantity, int defectiveQuantity) {
        int unshippedRemaining = Math.max(0, orderedQuantity - declaredShipped - cancelledUnshipped);
        int inTransitQuantity = Math.max(0, declaredShipped - receivedQuantity);
        int receivedNotAcceptedQuantity = Math.max(0, receivedQuantity - acceptedQualifiedQuantity
                - defectiveQuantity);
        return new ShipmentSummaryView(
                declaredShipped,
                inTransitQuantity,
                unshippedRemaining,
                batchCount,
                receivedQuantity,
                receivedNotAcceptedQuantity,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "发货汇总由服务端按模拟发货批次与仓库实收事实计算：供应商声明发货量 " + declaredShipped + "，在途 "
                        + inTransitQuantity + "（供应商声明发货量 - 仓库实收量 " + receivedQuantity + "），未发余量 "
                        + unshippedRemaining + "（下单数量 - 已声明发货量 - 已取消未发 "
                        + cancelledUnshipped + "），批次 " + batchCount + " 个；只产生模拟声明发货与在途，"
                        + "仓库实收 " + receivedQuantity + " 个，其中已验收合格 " + acceptedQualifiedQuantity
                        + " 个、残次 " + defectiveQuantity + " 个、未验收 " + receivedNotAcceptedQuantity
                        + " 个；未验收不进入待上架或可卖库存，不增加已验收成本或预付款，不自动生成未发差异。");
    }

    private ShipmentBatchView shipmentBatchView(ShipmentBatchRow row) {
        return shipmentBatchView(row, 0, 0, 0, 0, 0, 0);
    }

    private ShipmentBatchView shipmentBatchView(ShipmentBatchRow row, int receivedQuantity, int lineOrderedQuantity,
                                                int lineReceivedQuantity, int cancelledUnshipped,
                                                int acceptedQualifiedQuantity, int defectiveQuantity) {
        int remainingReceivable = Math.max(0, row.supplierDeclaredQuantity() - receivedQuantity);
        int lineReceivableRemaining = Math.max(0,
                lineOrderedQuantity - lineReceivedQuantity - cancelledUnshipped);
        int receivedNotAcceptedQuantity = Math.max(0, receivedQuantity - acceptedQualifiedQuantity
                - defectiveQuantity);
        String receiptStatus;
        String receiptStatusLabel;
        if (receivedQuantity <= 0) {
            receiptStatus = "PENDING_RECEIPT";
            receiptStatusLabel = "待实收";
        } else if (receivedQuantity < row.supplierDeclaredQuantity()) {
            receiptStatus = "PARTIALLY_RECEIVED";
            receiptStatusLabel = "部分实收（未验收）";
        } else {
            receiptStatus = "RECEIVED";
            receiptStatusLabel = "已全部实收（未验收）";
        }
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("simulation", "系统内的模拟供应商发货声明：模拟物流承运商与模拟物流单号均为演示数据，不代表真实物流、真实发货或仓库实收。");
        notes.put("status", "已声明发货（模拟）：只表示供应商通过模拟平台声明发货的数量进入在途；"
                + "实收由仓库按批次确认（T8），本批已实收 " + receivedQuantity + " 个、批次剩余 " + remainingReceivable
                + " 个，状态「" + receiptStatusLabel + "」；验收（T9）后本批验收合格 " + acceptedQualifiedQuantity
                + " 个、残次 " + defectiveQuantity + " 个、未验收 " + receivedNotAcceptedQuantity
                + " 个；未验收不等于验收合格、可卖或已验收成本。");
        notes.put("boundary", "发货批次只增加供应商声明发货量与在途；不增加库存、已验收成本或预付款，不自动生成未发差异（未发差异由采购在 T11 明确创建并处理）。");
        return new ShipmentBatchView(
                row.shipmentBatchId(),
                row.shipmentBatchNo(),
                row.purchaseOrderId(),
                row.lineId(),
                row.lineNo(),
                row.skuCode(),
                row.skuName(),
                row.warehouseId(),
                row.warehouseName(),
                row.supplierDeclaredQuantity(),
                row.status(),
                shipmentBatchStatusLabel(row.status()),
                receivedQuantity,
                remainingReceivable,
                lineReceivableRemaining,
                receivedNotAcceptedQuantity,
                receiptStatus,
                receiptStatusLabel,
                row.simulated(),
                SIMULATION_LABEL,
                row.simulatedCarrier(),
                row.simulatedTrackingNo(),
                row.logisticsNote(),
                formatTime(row.declaredAt()),
                operatorView(row.declaredByOperatorId(), row.declaredByOperatorName(), row.declaredByRoleCode()),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                "模拟发货批次：目的仓 " + row.warehouseName() + "；供应商声明发货量 " + row.supplierDeclaredQuantity()
                        + " 个，已实收 " + receivedQuantity + " 个（未验收 " + receivedNotAcceptedQuantity
                        + " 个、验收合格 " + acceptedQualifiedQuantity + " 个、残次 " + defectiveQuantity
                        + " 个）、剩余 " + remainingReceivable
                        + " 个；模拟物流 " + row.simulatedCarrier() + " / " + row.simulatedTrackingNo()
                        + "。只产生声明发货与在途，不代表真实物流；实收只记录点收/未验收，验收合格只进待上架桶，"
                        + "不增加可卖库存或改变预付款。");
    }

    private static String shipmentBatchStatusLabel(String status) {
        return switch (status) {
            case SHIPMENT_BATCH_STATUS_DECLARED -> "已声明发货（模拟）";
            default -> status;
        };
    }

    private static OperatorView operatorView(String operatorId, String operatorName, String roleCode) {
        Role role = Role.fromCode(roleCode);
        return new OperatorView(operatorId, operatorName, role.name(), role.getLabel());
    }

    private static String quantitySourceLabel(String quantitySource) {
        return switch (quantitySource) {
            case QUANTITY_SOURCE_REPLENISHMENT_SUGGESTION -> "补货建议";
            case QUANTITY_SOURCE_REPLENISHMENT_OVERRIDE -> "采购覆盖";
            case QUANTITY_SOURCE_MANUAL -> "手工数量";
            default -> quantitySource;
        };
    }

    // ---------------------------------------------------------------- request validation

    private void rejectClientControlledFields(JsonNode body) {
        List<JsonNode> scopes = new ArrayList<>();
        scopes.add(body);
        JsonNode linesNode = body.get("lines");
        if (linesNode != null && linesNode.isArray()) {
            for (JsonNode lineNode : linesNode) {
                if (!lineNode.isObject()) {
                    continue;
                }
                scopes.add(lineNode);
                JsonNode allocationsNode = lineNode.get("allocations");
                if (allocationsNode != null && allocationsNode.isArray()) {
                    for (JsonNode allocationNode : allocationsNode) {
                        if (allocationNode.isObject()) {
                            scopes.add(allocationNode);
                        }
                    }
                }
            }
        }
        for (JsonNode scope : scopes) {
            for (String key : PRICE_KEYS) {
                if (scope.has(key)) {
                    Map<String, Object> details = new LinkedHashMap<>();
                    details.put("field", key);
                    throw ApiException.input("UNIT_PRICE_NOT_OVERRIDABLE",
                            "采购单价由货源快照列表展示价冻结，客户端不能提交或改写单价（字段 " + key + "）。", details);
                }
            }
        }
        for (JsonNode scope : scopes) {
            for (String key : AMOUNT_KEYS) {
                if (scope.has(key)) {
                    Map<String, Object> details = new LinkedHashMap<>();
                    details.put("field", key);
                    throw ApiException.input("TOTAL_AMOUNT_NOT_OVERRIDABLE",
                            "采购单总额与采购行金额由服务端按冻结单价与下单数量计算，客户端不能提交或改写金额（字段 "
                                    + key + "）。", details);
                }
            }
        }
        for (JsonNode scope : scopes) {
            for (String key : CLIENT_RESULT_KEYS) {
                if (scope.has(key)) {
                    Map<String, Object> details = new LinkedHashMap<>();
                    details.put("field", key);
                    throw ApiException.input("CLIENT_RESULT_NOT_ACCEPTED",
                            "阶段、数量链口径与补货覆盖结果由服务端按事实派生，不接受客户端提交（字段 " + key + "）。", details);
                }
            }
        }
    }

    private String optionalSupplierId(JsonNode body) {
        if (!body.has("supplierId") || body.get("supplierId").isNull()) {
            return null;
        }
        JsonNode node = body.get("supplierId");
        if (!node.isTextual()) {
            throw ApiException.input("INVALID_SUPPLIER_ID", "supplierId 必须是字符串。", Map.of("field", "supplierId"));
        }
        String supplierId = node.asText().trim();
        if (supplierId.isEmpty() || supplierId.length() > MAX_SUPPLIER_ID_LENGTH) {
            throw ApiException.input("INVALID_SUPPLIER_ID",
                    "supplierId 不能为空且不能超过 " + MAX_SUPPLIER_ID_LENGTH + " 个字符。",
                    Map.of("field", "supplierId"));
        }
        return supplierId;
    }

    private List<CreateLine> parseLines(JsonNode body) {
        JsonNode linesNode = body.get("lines");
        if (linesNode == null || !linesNode.isArray() || linesNode.isEmpty() || linesNode.size() > MAX_LINES) {
            throw ApiException.input("INVALID_PURCHASE_LINES",
                    "采购单必须包含 1 到 " + MAX_LINES + " 个采购行。", Map.of("field", "lines"));
        }
        List<CreateLine> lines = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int lineNo = 0;
        for (JsonNode lineNode : linesNode) {
            lineNo += 1;
            if (!lineNode.isObject()) {
                throw ApiException.input("INVALID_PURCHASE_LINE",
                        "第 " + lineNo + " 个采购行必须是 JSON 对象。", Map.of("lineNo", lineNo));
            }
            String skuCode = requireText(lineNode.get("skuCode"), "INVALID_SKU_CODE",
                    "采购行的 skuCode", MAX_SKU_CODE_LENGTH);
            String offerId = requireText(lineNode.get("offerId"), "INVALID_OFFER_ID",
                    "采购行的 offerId", MAX_OFFER_ID_LENGTH);
            int quantity = requirePositiveQuantity(lineNode.get("quantity"),
                    "INVALID_PURCHASE_QUANTITY", "采购数量");
            boolean moqAcknowledged = parseMoqAcknowledgement(lineNode.get("moqMissingAcknowledged"), lineNo);
            List<CreateAllocation> allocations = parseAllocations(lineNode.get("allocations"), lineNo, quantity);
            String lineKey = skuCode + "\u0000" + offerId;
            if (!seen.add(lineKey)) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("lineNo", lineNo);
                details.put("skuCode", skuCode);
                details.put("offerId", offerId);
                throw ApiException.input("DUPLICATE_PURCHASE_LINE",
                        "采购行重复：内部 SKU " + skuCode + " 与货源 " + offerId + " 在同一张采购单中只能出现一次。",
                        details);
            }
            lines.add(new CreateLine(lineNo, skuCode, offerId, quantity, moqAcknowledged, allocations));
        }
        return lines;
    }

    private List<CreateAllocation> parseAllocations(JsonNode node, int lineNo, int orderedQuantity) {
        if (node == null || !node.isArray() || node.isEmpty()
                || node.size() > MAX_ALLOCATIONS_PER_LINE) {
            throw ApiException.input("ALLOCATIONS_REQUIRED",
                    "第 " + lineNo + " 个采购行必须包含 1 到 " + MAX_ALLOCATIONS_PER_LINE
                            + " 条仓库分配，且各仓分配合计必须等于下单数量。",
                    Map.of("lineNo", lineNo));
        }
        List<CreateAllocation> allocations = new ArrayList<>();
        Set<String> warehouseIds = new LinkedHashSet<>();
        long sum = 0;
        for (JsonNode allocationNode : node) {
            if (!allocationNode.isObject()) {
                throw ApiException.input("INVALID_ALLOCATION",
                        "第 " + lineNo + " 个采购行的仓库分配必须是 JSON 对象。", Map.of("lineNo", lineNo));
            }
            String warehouseId = requireText(allocationNode.get("warehouseId"), "INVALID_ALLOCATION",
                    "仓库分配的 warehouseId", MAX_WAREHOUSE_ID_LENGTH);
            int quantity = requirePositiveQuantity(allocationNode.get("quantity"),
                    "INVALID_ALLOCATION", "仓库分配数量");
            if (!warehouseIds.add(warehouseId)) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("lineNo", lineNo);
                details.put("warehouseId", warehouseId);
                throw ApiException.input("DUPLICATE_WAREHOUSE_ALLOCATION",
                        "第 " + lineNo + " 个采购行中仓库 " + warehouseId
                                + " 出现了多次；同一采购行同一仓库只能填写一条分配，请合并数量。", details);
            }
            sum += quantity;
            allocations.add(new CreateAllocation(warehouseId, quantity));
        }
        if (sum != orderedQuantity) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("lineNo", lineNo);
            details.put("orderedQuantity", orderedQuantity);
            details.put("allocatedQuantity", sum);
            throw ApiException.input("ALLOCATION_SUM_MISMATCH",
                    "第 " + lineNo + " 个采购行的仓库分配合计 " + sum + " 不等于下单数量 " + orderedQuantity
                            + "；每个采购行的仓库分配之和必须等于下单数量。", details);
        }
        return allocations;
    }

    private boolean parseMoqAcknowledgement(JsonNode node, int lineNo) {
        if (node == null || node.isNull()) {
            return false;
        }
        if (!node.isBoolean()) {
            throw ApiException.input("INVALID_MOQ_ACKNOWLEDGEMENT",
                    "第 " + lineNo + " 个采购行的 moqMissingAcknowledged 必须是布尔值。", Map.of("lineNo", lineNo));
        }
        return node.booleanValue();
    }

    private static int requirePositiveQuantity(JsonNode node, String code, String label) {
        if (node == null || node.isNull() || !node.isIntegralNumber() || !node.canConvertToInt()) {
            throw ApiException.input(code, label + "必须是 1 到 " + MAX_QUANTITY + " 之间的正整数。",
                    Map.of("min", 1, "max", MAX_QUANTITY));
        }
        int value = node.intValue();
        if (value < 1 || value > MAX_QUANTITY) {
            throw ApiException.input(code, label + "必须是 1 到 " + MAX_QUANTITY + " 之间的正整数。",
                    Map.of("min", 1, "max", MAX_QUANTITY));
        }
        return value;
    }

    private static String requireText(JsonNode node, String code, String label, int maxLength) {
        if (node == null || node.isNull() || !node.isTextual()) {
            throw ApiException.input(code, label + "必须是字符串，且不能为空。", Map.of("field", label));
        }
        String value = node.asText().trim();
        if (value.isEmpty() || value.length() > maxLength) {
            throw ApiException.input(code,
                    label + "不能为空且不能超过 " + maxLength + " 个字符。", Map.of("field", label));
        }
        return value;
    }

    private void validateMoq(CreateLine input, OfferView offer) {
        if (offer.moqMissing() || offer.moqQuantity() == null) {
            if (!input.moqMissingAcknowledged()) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("lineNo", input.lineNo());
                details.put("offerId", offer.offerId());
                details.put("moqMissing", true);
                details.put("moqText", offer.moqText());
                throw ApiException.input("MOQ_CONFIRMATION_REQUIRED",
                        "1688 货源 " + offer.offerId() + " 的平台列表未展示起订量（原始文案："
                                + (offer.moqText() == null ? "—" : offer.moqText())
                                + "）；必须显式确认「列表未展示起订量」后才能继续，不得自动视为满足。",
                        details);
            }
            return;
        }
        if (input.quantity() < offer.moqQuantity()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("lineNo", input.lineNo());
            details.put("offerId", offer.offerId());
            details.put("quantity", input.quantity());
            details.put("moqQuantity", offer.moqQuantity());
            details.put("moqLabel", offer.moqLabel());
            throw ApiException.input("QUANTITY_BELOW_MOQ",
                    "第 " + input.lineNo() + " 个采购行的采购数量 " + input.quantity() + " 低于货源 "
                            + offer.offerId() + " 的起订量 " + offer.moqQuantity() + "（" + offer.moqLabel()
                            + "），不满足起订量要求。", details);
        }
    }

    // ---------------------------------------------------------------- helpers

    private String writeJson(ReplenishmentContextView context) {
        try {
            return objectMapper.writeValueAsString(context);
        } catch (Exception error) {
            throw new IllegalStateException("无法序列化采购行补货快照", error);
        }
    }

    private static BigDecimal parsePrice(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static String formatMoney(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 已验收成本行金额：只按验收合格量 × 采购行冻结单价确认，使用十进制两位小数。 */
    private static BigDecimal lineCost(LineRow line, int acceptedQualifiedQuantity) {
        return line.unitPrice().multiply(BigDecimal.valueOf(acceptedQualifiedQuantity))
                .setScale(2, RoundingMode.HALF_UP);
    }

    private static String formatTime(OffsetDateTime value) {
        if (value == null) {
            return null;
        }
        return TimeSupport.format(value.atZoneSameInstant(TimeSupport.SHANGHAI).toOffsetDateTime());
    }

    private record CreateAllocation(String warehouseId, int quantity) {
    }

    private record CreateLine(int lineNo, String skuCode, String offerId, int quantity,
                              boolean moqMissingAcknowledged, List<CreateAllocation> allocations) {
    }

    private record ResolvedLine(CreateLine input, CatalogRepository.SkuRow sku, OfferView offer,
                                OfferMetaRow meta, BigDecimal unitPrice, BigDecimal lineAmount) {
    }

    private record ShipmentRequest(Long lineId, Integer lineNo, String warehouseId, int quantity,
                                   String logisticsNote) {
    }

    private record ShortDiscrepancyRequest(Long lineId, Integer lineNo, int quantity, String discrepancyType) {
    }

    private record PendingReceipt(int batchCount, int quantity) {
    }
}
