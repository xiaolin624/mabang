package com.mabang.replenishment;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.audit.AuditService;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.common.DemoClock;
import com.mabang.common.TimeSupport;
import com.mabang.identity.OperatorContext;
import com.mabang.identity.Role;
import com.mabang.purchase.PurchaseOrderRepository;
import com.mabang.replenishment.ReplenishmentDtos.InputsView;
import com.mabang.replenishment.ReplenishmentDtos.OverrideResult;
import com.mabang.replenishment.ReplenishmentDtos.OverrideRequest;
import com.mabang.replenishment.ReplenishmentDtos.OverrideView;
import com.mabang.replenishment.ReplenishmentDtos.SalesWindowView;
import com.mabang.replenishment.ReplenishmentDtos.SuggestionListResponse;
import com.mabang.replenishment.ReplenishmentDtos.SuggestionView;
import com.mabang.replenishment.ReplenishmentRepository.OverrideRow;
import com.mabang.replenishment.ReplenishmentRepository.PolicyRow;
import com.mabang.store.StoreDtos.ProductView;
import com.mabang.store.StoreDtos.SalesHistoryView;
import com.mabang.store.StoreService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 补货建议用例：日均模拟销量、内部模拟交期与覆盖天数，扣除可卖库存与已采购未验收入库数量。
 * 补货建议只是建议，不自动创建采购单，也不修改销量、库存或既有采购单。
 */
@Service
public class ReplenishmentService {

    public static final String FORMULA =
            "max(0, ceil(日均销量 ×（交期天数 + 覆盖天数）− 可卖库存 − 已采购未验收入库数量))";
    public static final String TIME_ZONE = "Asia/Shanghai";
    public static final int MAX_QUANTITY = 1_000_000;
    public static final int MAX_REASON_LENGTH = 300;

    private final ReplenishmentRepository repository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final StoreService storeService;
    private final DemoClock clock;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;

    public ReplenishmentService(ReplenishmentRepository repository, PurchaseOrderRepository purchaseOrderRepository,
                                StoreService storeService, DemoClock clock, AuditService auditService,
                                PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.storeService = storeService;
        this.clock = clock;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public SuggestionListResponse listSuggestions() {
        List<PolicyRow> policies = repository.findMonitoredPolicies();
        List<SuggestionView> items = policies.stream().map(this::toView).toList();

        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("scope", "仅监控配置了启用补货策略的内部 SKU；当前仅主内部 SKU SKU-0001 进入补货告警，"
                + "其余 116 个内部 SKU 的背景库存不制造额外告警。");
        return new SuggestionListResponse(
                clock.today().toString(),
                TIME_ZONE,
                policies.size(),
                items,
                DataSourceKinds.legend(),
                notes);
    }

    public SuggestionView suggestion(String skuCode) {
        PolicyRow policy = requireMonitoredPolicy(skuCode);
        return toView(policy);
    }

    /**
     * 供 T5 创建采购单使用：仅当该内部 SKU 配置了启用补货策略时返回当前建议（含最新采购覆盖）；
     * 未监控的 SKU 返回空，不抛 409。计算与展示接口使用同一服务端逻辑。
     */
    public Optional<SuggestionView> findPurchaseSuggestion(String skuCode) {
        return repository.findPolicy(skuCode)
                .filter(PolicyRow::alertEnabled)
                .map(this::toView);
    }

    /**
     * 采购覆盖补货数量：仅采购角色可写；数量必须为正整数，原因必填；未知 SKU 404、未监控 SKU 409。
     * 覆盖不修改销量、库存或既有采购单，也不自动创建采购单。
     */
    public OverrideResult override(OperatorContext context, String skuCode, OverrideRequest request, String path) {
        if (context.role() != Role.PURCHASER) {
            auditService.recordPermissionDeniedWrite(context, "POST", path);
            throw ApiException.forbidden("只有采购角色可以修改补货数量；当前角色「"
                    + context.role().getLabel() + "」无权操作。");
        }
        int quantity = validateQuantity(request == null ? null : request.quantity());
        String reason = validateReason(request == null ? null : request.reason());
        PolicyRow policy = requireMonitoredPolicy(skuCode);

        OverrideResult result = transactionTemplate.execute(status -> {
            SuggestionView current = toView(policy);
            int originalSuggestion = current.suggestion();
            OffsetDateTime now = clock.now();
            long overrideId = repository.insertOverride(
                    skuCode, originalSuggestion, quantity, reason, context.operator(), now,
                    DataSourceKinds.INTERNAL_SIMULATION);

            Map<String, Object> auditInputs = new LinkedHashMap<>();
            auditInputs.put("salesTotal", current.inputs().salesTotal());
            auditInputs.put("salesWindowDays", current.inputs().salesWindowDays());
            auditInputs.put("averageDailySales", current.inputs().averageDailySales());
            auditInputs.put("leadTimeDays", current.inputs().leadTimeDays());
            auditInputs.put("coverageDays", current.inputs().coverageDays());
            auditInputs.put("sellableStock", current.inputs().sellableStock());
            auditInputs.put("incomingNotAccepted", current.inputs().incomingNotAccepted());
            auditInputs.put("targetInventory", current.inputs().targetInventory());
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("skuCode", skuCode);
            details.put("overrideId", overrideId);
            details.put("originalSuggestion", originalSuggestion);
            details.put("newQuantity", quantity);
            details.put("reason", reason);
            details.put("inputs", auditInputs);
            details.put("formula", current.formula());
            details.put("formulaExpanded", current.formulaExpanded());
            details.put("dataSource", DataSourceKinds.INTERNAL_SIMULATION);
            String summary = "采购覆盖补货建议数量：建议 " + originalSuggestion + " → " + quantity
                    + "；原因：" + reason;
            long auditEventId = auditService.record(context, "REPLENISHMENT_OVERRIDE",
                    "REPLENISHMENT_SUGGESTION", skuCode, summary, details, "PURCHASER_DECISION");

            SuggestionView updated = toView(policy);
            String message = "已记录补货数量覆盖：原建议 " + originalSuggestion + "，新数量 " + quantity
                    + "；原因已进入审计。补货建议不会自动生成采购单。";
            return new OverrideResult(updated, overrideId, auditEventId, message);
        });
        if (result == null) {
            throw new IllegalStateException("补货覆盖事务未返回结果");
        }
        return result;
    }

    private int validateQuantity(JsonNode node) {
        if (node == null || node.isNull() || !node.isIntegralNumber() || !node.canConvertToInt()) {
            throw ApiException.input("INVALID_REPLENISHMENT_QUANTITY",
                    "补货数量必须是 1 到 " + MAX_QUANTITY + " 之间的正整数。",
                    Map.of("field", "quantity", "min", 1, "max", MAX_QUANTITY));
        }
        int quantity = node.intValue();
        if (quantity < 1 || quantity > MAX_QUANTITY) {
            throw ApiException.input("INVALID_REPLENISHMENT_QUANTITY",
                    "补货数量必须是 1 到 " + MAX_QUANTITY + " 之间的正整数。",
                    Map.of("field", "quantity", "min", 1, "max", MAX_QUANTITY));
        }
        return quantity;
    }

    private String validateReason(JsonNode node) {
        if (node == null || node.isNull() || !node.isTextual() || node.asText().trim().isEmpty()) {
            throw ApiException.input("REASON_REQUIRED", "修改补货数量必须填写原因。",
                    Map.of("field", "reason"));
        }
        String reason = node.asText().trim();
        if (reason.length() > MAX_REASON_LENGTH) {
            throw ApiException.input("REASON_TOO_LONG",
                    "补货覆盖原因不能超过 " + MAX_REASON_LENGTH + " 个字符。",
                    Map.of("field", "reason", "maxLength", MAX_REASON_LENGTH));
        }
        return reason;
    }

    private PolicyRow requireMonitoredPolicy(String skuCode) {
        if (!repository.skuExists(skuCode)) {
            throw ApiException.notFound("未找到内部 SKU：" + skuCode + "。");
        }
        return repository.findPolicy(skuCode)
                .filter(PolicyRow::alertEnabled)
                .orElseThrow(() -> ApiException.businessState("REPLENISHMENT_NOT_MONITORED",
                        "内部 SKU " + skuCode + " 不在当前补货告警范围内，不能查看或覆盖补货建议。"));
    }

    private SuggestionView toView(PolicyRow policy) {
        String skuCode = policy.skuCode();
        ProductView product = storeService.productView(skuCode);
        SalesHistoryView sales = storeService.salesHistory(skuCode, policy.salesWindowDays());
        int sellable = storeService.sellableStock(skuCode);
        int incoming = incomingNotAccepted(skuCode);

        int window = policy.salesWindowDays();
        long numerator = (long) sales.total() * (policy.leadTimeDays() + policy.coverageDays());
        long targetLong = (numerator + window - 1) / window;
        int targetInventory = Math.toIntExact(targetLong);
        int suggestion = Math.max(0, targetInventory - sellable - incoming);

        String average = sales.averageDailySales();
        InputsView inputs = new InputsView(
                sales.total(),
                window,
                average,
                sales.total() + " ÷ " + window + " = " + average,
                policy.leadTimeDays(),
                policy.coverageDays(),
                sellable,
                incoming,
                targetInventory,
                "ceil(" + average + " ×（" + policy.leadTimeDays() + " + " + policy.coverageDays()
                        + "）) = " + targetInventory);
        String formulaExpanded = "max(0, ceil(" + average + " ×（" + policy.leadTimeDays() + " + "
                + policy.coverageDays() + "）− " + sellable + " − " + incoming + ")) = " + suggestion;

        OverrideView override = repository.findLatestOverride(skuCode).map(this::toOverrideView).orElse(null);
        int effectiveQuantity = override != null ? override.quantity() : suggestion;
        boolean needsReplenishment = suggestion > 0;

        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("sales", sales.note());
        notes.put("leadTime", "内部模拟交期 " + policy.leadTimeDays() + " 天：内部演示配置，不是 1688 平台字段。");
        notes.put("coverage", "内部模拟覆盖天数 " + policy.coverageDays() + " 天：内部演示配置，不是 1688 平台字段。");
        notes.put("sellable", "可卖库存 = 全仓 SELLABLE 库存桶（已完成上架的合格商品）合计；"
                + "在途、仓库实收、验收合格待上架与残次品均不计入。");
        notes.put("incoming", "已采购未验收入库数量 = 未关闭采购单中尚未验收合格且未被残次或取消扣除的预期入库数量"
                + "（未关闭采购行的下单数量，按服务端事实表扣除验收合格、残次与已取消未发）；只由服务端计算，不接受客户端提交。");
        notes.put("override", "采购覆盖只记录决策与审计，用于后续创建采购单，不修改销量、库存或既有采购单，"
                + "也不自动生成采购单。");

        return new SuggestionView(
                skuCode,
                product.skuName(),
                product.isMainSku(),
                true,
                needsReplenishment,
                needsReplenishment ? "需补货" : "无需补货",
                suggestion,
                effectiveQuantity,
                inputs,
                FORMULA,
                formulaExpanded,
                new SalesWindowView(
                        sales.windowDays(),
                        sales.fromDate(),
                        sales.toDate(),
                        sales.completeDaysOnly(),
                        sales.timeZone()),
                sales.history(),
                override,
                product,
                clock.today().toString(),
                DataSourceKinds.INTERNAL_SIMULATION,
                DataSourceKinds.label(DataSourceKinds.INTERNAL_SIMULATION),
                notes);
    }

    /**
     * 已采购未验收入库数量：未关闭采购单中尚未验收合格且未被残次或取消扣除的预期入库数量。
     * 由服务端从采购单/采购行事实计算，不接受客户端提交；T9/T11 接入验收、残次与取消事实后在同一查询中扣除。
     */
    private int incomingNotAccepted(String skuCode) {
        return purchaseOrderRepository.incomingNotAcceptedQuantity(skuCode);
    }

    private OverrideView toOverrideView(OverrideRow row) {
        Role role = Role.fromCode(row.roleCode());
        return new OverrideView(
                row.overrideId(),
                row.overriddenQuantity(),
                row.suggestedQuantity(),
                row.reason(),
                TimeSupport.format(row.createdAt().atZoneSameInstant(TimeSupport.SHANGHAI).toOffsetDateTime()),
                row.operatorId(),
                row.operatorName(),
                role.name(),
                role.getLabel(),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()));
    }
}
