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
import com.mabang.purchase.PurchaseOrderDtos.ConfirmedSourceOptionView;
import com.mabang.purchase.PurchaseOrderDtos.CreationOptionsView;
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
import com.mabang.purchase.PurchaseOrderDtos.ReplenishmentContextView;
import com.mabang.purchase.PurchaseOrderDtos.ReplenishmentOptionView;
import com.mabang.purchase.PurchaseOrderDtos.SourceSnapshotView;
import com.mabang.purchase.PurchaseOrderDtos.StageView;
import com.mabang.purchase.PurchaseOrderDtos.WarehouseView;
import com.mabang.purchase.PurchaseOrderRepository.AllocationRow;
import com.mabang.purchase.PurchaseOrderRepository.LineRow;
import com.mabang.purchase.PurchaseOrderRepository.OfferMetaRow;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.purchase.PurchaseOrderRepository.PlatformOrderRow;
import com.mabang.purchase.PurchaseOrderRepository.PrepaymentRow;
import com.mabang.purchase.PurchaseOrderRepository.WarehouseRow;
import com.mabang.replenishment.ReplenishmentDtos.OverrideView;
import com.mabang.replenishment.ReplenishmentDtos.SuggestionView;
import com.mabang.replenishment.ReplenishmentService;
import com.mabang.sourcing.SourcingRepository;
import com.mabang.sourcing.SourcingRepository.ConfirmationRow;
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

    public static final String PLATFORM_ORDER_STATUS_PENDING_PULL = "PENDING_PULL";
    public static final String PLATFORM_ORDER_STATUS_PAID = "PAID";
    public static final String PREPAYMENT_STATUS_RECORDED = "RECORDED";
    public static final String PREPAYMENT_STATUS_NOT_RECORDED = "NOT_RECORDED";
    public static final String ACTION_SIMULATED_ORDER_PLACED = "SIMULATED_PLATFORM_ORDER_PLACED";
    public static final String ACTION_SIMULATED_ORDER_PULLED = "SIMULATED_PLATFORM_ORDER_PULLED";
    public static final String SIMULATION_LABEL = "模拟";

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
    private final AuditService auditService;
    private final DemoClock clock;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public PurchaseOrderService(PurchaseOrderRepository repository, CatalogRepository catalogRepository,
                                SourcingRepository sourcingRepository, ReplenishmentService replenishmentService,
                                AuditService auditService, DemoClock clock, ObjectMapper objectMapper,
                                PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.catalogRepository = catalogRepository;
        this.sourcingRepository = sourcingRepository;
        this.replenishmentService = replenishmentService;
        this.auditService = auditService;
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ---------------------------------------------------------------- reads

    public PageResponse<PurchaseOrderListItemView> list(int page, int size) {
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
        repository.lockOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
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
        PlatformOrderRow platformOrder = repository.findPlatformOrder(order.purchaseOrderId()).orElse(null);
        PrepaymentRow prepayment = repository.findPrepayment(order.purchaseOrderId()).orElse(null);
        boolean orderPaid = platformOrder != null && PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status());
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("prepayment", "财务只读视图：预付款在订单拉取时生成且只生成一笔，金额等于平台订单整单金额，平台已付数量等于整单数量；"
                + "预付款为系统内的模拟平台动作，不代表真实付款，也不代表货物已验收或可卖。");
        notes.put("scope", "当前仅展示预付款与平台已付数量；已验收成本、供应商待退与退款到账由后续流程交付，当前不提供。");
        notes.put("roles", "五个角色均可只读查看财务预付款视图；模拟下单与订单拉取仅采购可执行，财务不能执行模拟下单或订单拉取。");
        return new FinancePurchaseOrderView(
                order.purchaseOrderId(),
                order.supplierId(),
                order.supplierName(),
                order.currency(),
                formatMoney(order.totalAmount()),
                order.totalQuantity(),
                stageFor(platformOrder),
                platformOrderView(platformOrder),
                prepaymentView(prepayment, platformOrder),
                orderPaid ? order.totalQuantity() : 0,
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
        StageView stage = stageFor(platformOrder);
        List<PurchaseOrderLineView> lineViews = lines.stream()
                .map(line -> toLineView(line, allocationsByLine.getOrDefault(line.lineId(), List.of()),
                        platformOrder))
                .toList();

        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("order", "采购单由采购人工创建；一张采购单只对应一个供应商，可包含一个或多个采购行；所有采购行货源的供应商必须与采购单一致。");
        notes.put("price", "采购行单价冻结创建时的 1688 列表展示价，总额 = Σ(冻结单价 × 下单数量)，使用十进制两位小数计算；客户端不能提交或改写单价与总额。");
        notes.put("quantityChain", "下单量、平台已付量、供应商声明发货量、在途、仓库实收、验收合格、上架可卖、残次、已取消未发、已结算各自独立、互不覆盖；"
                + "平台已付量仅在完成订单拉取（模拟平台订单视为已支付）后等于下单数量，未拉取为 0；其余未发生口径显示 0。");
        notes.put("stage", "阶段由服务端从采购单与模拟平台订单、后续发货、收货、验收、上架、差异、退款事实派生；当前阶段为「"
                + stage.label() + "」。");
        notes.put("boundary", "创建采购单只写采购单、采购行、仓库分配与审计事件；模拟下单只生成待拉取的模拟平台订单，不生成预付款、库存或财务记录；"
                + "未完成订单拉取不可视为已支付，不可发货或收货；只有完成拉取的采购单才允许后续发货（发货由 T7 交付）。");
        notes.put("simulatedPlatform", "1688 平台订单与预付款均为系统内的模拟平台动作，不代表真实交易、真实付款或真实物流；"
                + "订单拉取仅将模拟平台订单视为已支付并只生成一笔预付款，金额等于整单总额。");
        notes.put("replenishment", "从补货建议创建的采购行保留创建时的 T4 建议数量与最新采购覆盖原因；覆盖数量只用于本次采购，不修改销量、库存或既有采购单。");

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
                fulfillmentBoundary(platformOrder),
                lineViews,
                quantityChain(order.totalQuantity(), platformOrder),
                DataSourceKinds.legend(),
                notes);
    }

    private PurchaseOrderListItemView toListItem(OrderRow order) {
        List<String> skuCodes = repository.findLines(order.purchaseOrderId()).stream()
                .map(LineRow::skuCode).toList();
        PlatformOrderRow platformOrder = repository.findPlatformOrder(order.purchaseOrderId()).orElse(null);
        PrepaymentRow prepayment = repository.findPrepayment(order.purchaseOrderId()).orElse(null);
        return new PurchaseOrderListItemView(
                order.purchaseOrderId(),
                order.supplierId(),
                order.supplierName(),
                stageFor(platformOrder),
                order.currency(),
                formatMoney(order.totalAmount()),
                order.totalQuantity(),
                order.lineCount(),
                quantityChain(order.totalQuantity(), platformOrder),
                platformOrderView(platformOrder),
                prepaymentView(prepayment, platformOrder),
                skuCodes,
                formatTime(order.createdAt()),
                operatorView(order.createdByOperatorId(), order.createdByOperatorName(), order.createdByRoleCode()),
                order.creationDataSource(),
                DataSourceKinds.label(order.creationDataSource()));
    }

    private PurchaseOrderLineView toLineView(LineRow line, List<AllocationRow> allocations,
                                             PlatformOrderRow platformOrder) {
        List<AllocationView> allocationViews = allocations.stream()
                .map(allocation -> new AllocationView(
                        allocation.warehouseId(), allocation.warehouseName(), allocation.quantity()))
                .toList();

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
        notes.put("quantityChain", "本行独立数量口径：下单量 " + line.orderedQuantity() + "，平台已付量 "
                + platformPaidQuantity + "（" + (orderPaid ? "订单已拉取，平台订单视为已支付（模拟）"
                : platformOrder != null ? "模拟下单后尚未拉取订单" : "尚未模拟下单") + "），其余口径尚未发生为 0。");
        notes.put("boundary", "创建采购单不创建平台订单、预付款、库存、验收或财务记录；未完成订单拉取不可视为已支付，不可发货或收货。");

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
                moq,
                line.moqMissingAcknowledged(),
                snapshot,
                line.creationQuantitySource(),
                quantitySourceLabel(line.creationQuantitySource()),
                readReplenishment(line),
                allocationViews,
                quantityChain(line.orderedQuantity(), platformOrder),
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

    private StageView stageFor(PlatformOrderRow platformOrder) {
        if (platformOrder == null) {
            return pendingStage();
        }
        if (PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status())) {
            return new StageView(
                    STAGE_PENDING_SHIPMENT,
                    STAGE_PENDING_SHIPMENT_LABEL,
                    DataSourceKinds.SERVER_DERIVED,
                    DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                    "阶段由服务端从事实派生：订单拉取已完成，模拟平台订单视为已支付，预付款已生成；付款后等待发货。"
                            + "不表示已发货、已收货、已验收或可卖。");
        }
        return new StageView(
                STAGE_PENDING_ORDER_PULL,
                STAGE_PENDING_ORDER_PULL_LABEL,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "阶段由服务端从事实派生：已模拟下单并生成待拉取平台订单；尚未视为已支付，未生成预付款，不允许发货或收货。");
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

    private FulfillmentBoundaryView fulfillmentBoundary(PlatformOrderRow platformOrder) {
        if (platformOrder == null) {
            return new FulfillmentBoundaryView(
                    false, false, false,
                    "尚未模拟下单：采购单没有 1688 平台订单，不能发货或收货。",
                    "只有完成订单拉取（模拟平台订单视为已支付）的采购单才允许后续发货；发货接口由 T7 交付，本票不提供发货或收货写入接口。");
        }
        if (PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status())) {
            return new FulfillmentBoundaryView(
                    true, true, false,
                    "模拟平台订单已拉取并视为已支付：允许进入后续发货（发货接口由 T7 交付）。",
                    "发货接口由 T7 交付；收货需在供应商发货批次之后由仓库按批次确认（T8 交付）；本票不提供发货或收货写入接口，预付款不代表已发货、已收货或已验收。");
        }
        return new FulfillmentBoundaryView(
                false, false, false,
                "模拟平台订单待拉取（尚未视为已支付）：不能发货或收货。",
                "只有完成订单拉取（模拟平台订单视为已支付）的采购单才允许后续发货；发货接口由 T7 交付。");
    }

    private QuantityChainView quantityChain(int orderedQuantity, PlatformOrderRow platformOrder) {
        boolean orderPaid = platformOrder != null
                && PLATFORM_ORDER_STATUS_PAID.equals(platformOrder.status());
        int platformPaidQuantity = orderPaid ? orderedQuantity : 0;
        String platformNote;
        if (platformOrder == null) {
            platformNote = "尚未模拟下单，平台已付量为 0";
        } else if (orderPaid) {
            platformNote = "订单已拉取，平台订单视为已支付（模拟），平台已付量等于下单量";
        } else {
            platformNote = "已模拟下单但尚未拉取订单，未视为已支付，平台已付量为 0";
        }
        return new QuantityChainView(
                orderedQuantity,
                platformPaidQuantity,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                DataSourceKinds.SERVER_DERIVED,
                DataSourceKinds.label(DataSourceKinds.SERVER_DERIVED),
                "独立数量口径由服务端按事实派生：下单量 " + orderedQuantity + "，平台已付量 " + platformPaidQuantity
                        + "（" + platformNote + "）；供应商声明发货、在途、仓库实收、验收合格、上架可卖、残次、已取消未发与已结算尚未发生，均为 0。");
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
}
