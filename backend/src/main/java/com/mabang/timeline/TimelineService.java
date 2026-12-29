package com.mabang.timeline;

import com.mabang.audit.AuditDtos.AuditEventView;
import com.mabang.audit.AuditRepository;
import com.mabang.common.ApiException;
import com.mabang.purchase.PurchaseOrderRepository;
import com.mabang.purchase.PurchaseOrderRepository.LineRow;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.timeline.TimelineDtos.TimelineEventView;
import com.mabang.timeline.TimelineDtos.TimelinePageView;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * T13 统一时间线：采购单详情内时间线与全局时间线读取同一张审计事件表，只读、不产生新的业务事实。
 * 采购单范围包含该采购单的审计事件、明细中关联该采购单的仓库/差异/店铺恢复事件，以及创建前用于它的
 * 以图找货、货源确认、绑定与建档来源事件（按真实审计记录解析，不由演示脚本生成）。
 */
@Service
public class TimelineService {

    public static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ROLE_CODES = Set.of(
            "OWNER", "PURCHASER", "WAREHOUSE", "FINANCE", "STORE", "DEMO_OPS");
    private static final String PURCHASE_ORDER_SCOPE_NOTE =
            "采购单详情时间线与全局时间线读取同一张审计事件表、使用同一组审计事件；默认展示该采购单全部核心事实，"
                    + "角色/对象过滤只缩小显示范围，不修改也不隐藏采购单的数量、金额与状态事实（清除筛选即可看到全部）。";
    private static final String GLOBAL_SCOPE_NOTE =
            "全局时间线读取同一张审计事件表，默认展示全部核心事件，可按角色与对象过滤；过滤只缩小显示范围，"
                    + "不隐藏核心事实（清除筛选即可看到全部）。";

    private final AuditRepository auditRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;

    public TimelineService(AuditRepository auditRepository, PurchaseOrderRepository purchaseOrderRepository) {
        this.auditRepository = auditRepository;
        this.purchaseOrderRepository = purchaseOrderRepository;
    }

    /** 全局时间线：可按角色、对象类型/对象 ID、动作与采购单过滤。 */
    public TimelinePageView globalPage(int page, int size, String role, String objectType, String objectId,
                                       String action, String purchaseOrderId, String order) {
        String normalizedRole = normalizeRole(role);
        String normalizedObjectType = normalizeFilter(objectType, "objectType", 60);
        String normalizedObjectId = normalizeFilter(objectId, "objectId", 400);
        String normalizedAction = normalizeFilter(action, "action", 80);
        String normalizedPurchaseOrderId = normalizeFilter(purchaseOrderId, "purchaseOrderId", 40);
        boolean ascending = ascending(order);
        validatePage(page, size);
        List<Long> lineage = normalizedPurchaseOrderId == null
                ? null : lineageEventIds(normalizedPurchaseOrderId);
        return pageView(page, size, normalizedRole, normalizedObjectType, normalizedObjectId, normalizedAction,
                normalizedPurchaseOrderId, lineage, ascending);
    }

    /** 采购单详情内时间线：与全局时间线使用同一审计事件与同一模型；未知采购单返回 404。 */
    public TimelinePageView purchaseOrderPage(String purchaseOrderId, int page, int size, String role,
                                              String objectType, String objectId, String action, String order) {
        OrderRow orderRow = purchaseOrderRepository.findOrder(purchaseOrderId)
                .orElseThrow(() -> ApiException.notFound("未找到采购单：" + purchaseOrderId + "。"));
        String normalizedRole = normalizeRole(role);
        String normalizedObjectType = normalizeFilter(objectType, "objectType", 60);
        String normalizedObjectId = normalizeFilter(objectId, "objectId", 400);
        String normalizedAction = normalizeFilter(action, "action", 80);
        boolean ascending = ascending(order);
        validatePage(page, size);
        return pageView(page, size, normalizedRole, normalizedObjectType, normalizedObjectId, normalizedAction,
                orderRow.purchaseOrderId(), lineageEventIds(orderRow), ascending);
    }

    private TimelinePageView pageView(int page, int size, String role, String objectType, String objectId,
                                      String action, String purchaseOrderId, List<Long> lineage,
                                      boolean ascending) {
        long total = auditRepository.countTimeline(role, objectType, objectId, action, purchaseOrderId, lineage);
        int offset = (page - 1) * size;
        List<AuditEventView> events = total == 0 || offset >= total
                ? List.of()
                : auditRepository.findTimelinePage(ascending, size, offset, role, objectType, objectId, action,
                purchaseOrderId, lineage);
        List<TimelineEventView> items = events.stream()
                .map(event -> TimelinePresenter.toView(event, purchaseOrderId))
                .toList();
        int totalPages = total == 0 ? 0 : (int) ((total + size - 1) / size);
        Map<String, String> appliedFilters = new LinkedHashMap<>();
        putIfPresent(appliedFilters, "role", role);
        putIfPresent(appliedFilters, "objectType", objectType);
        putIfPresent(appliedFilters, "objectId", objectId);
        putIfPresent(appliedFilters, "action", action);
        putIfPresent(appliedFilters, "purchaseOrderId", purchaseOrderId);
        appliedFilters.put("order", ascending ? "asc" : "desc");
        boolean scoped = purchaseOrderId != null;
        List<String> notes = List.of(scoped ? PURCHASE_ORDER_SCOPE_NOTE : GLOBAL_SCOPE_NOTE);
        return new TimelinePageView(items, page, size, total, totalPages,
                scoped ? "PURCHASE_ORDER" : "GLOBAL",
                purchaseOrderId, appliedFilters, notes);
    }

    /** 解析某采购单创建前用于它的主线来源事件 ID（不做跨采购单借用，不包含创建后事件）。 */
    private List<Long> lineageEventIds(String purchaseOrderId) {
        return purchaseOrderRepository.findOrder(purchaseOrderId)
                .map(this::lineageEventIds)
                .orElse(List.of());
    }

    private List<Long> lineageEventIds(OrderRow order) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (LineRow line : purchaseOrderRepository.findLines(order.purchaseOrderId())) {
            String offerPattern = "%\"offerId\":\"" + line.offerId() + "\"%";
            add(ids, auditRepository.findLatestAuditEventId("SOURCE_CONFIRMED", "INTERNAL_SKU", line.skuCode(),
                    offerPattern, order.createdAt()));
            add(ids, auditRepository.findLatestAuditEventId("OFFER_BOUND_TO_SKU", "INTERNAL_SKU", line.skuCode(),
                    offerPattern, order.createdAt()));
            add(ids, auditRepository.findLatestAuditEventId("INTERNAL_SKU_CREATED_FROM_OFFER", "INTERNAL_SKU",
                    line.skuCode(), null, order.createdAt()));
            add(ids, auditRepository.findLatestAuditEventId("AI_IMAGE_SEARCH", null, null,
                    "%\"" + line.skuCode() + "\"%", order.createdAt()));
        }
        return new ArrayList<>(ids);
    }

    private static void add(LinkedHashSet<Long> ids, Long eventId) {
        if (eventId != null) {
            ids.add(eventId);
        }
    }

    private static void validatePage(int page, int size) {
        if (page < 1) {
            throw ApiException.invalidParameter("参数 page 必须是从 1 开始的正整数。");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.invalidParameter("参数 size 必须在 1 到 " + MAX_PAGE_SIZE + " 之间。");
        }
    }

    private static boolean ascending(String order) {
        if (order == null || order.isBlank() || "asc".equalsIgnoreCase(order.trim())) {
            return true;
        }
        if ("desc".equalsIgnoreCase(order.trim())) {
            return false;
        }
        throw ApiException.invalidParameter("参数 order 只能为 asc 或 desc（默认 asc，先发生的在前）。");
    }

    private static String normalizeRole(String role) {
        if (role == null) {
            return null;
        }
        String normalized = role.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty() || !ROLE_CODES.contains(normalized)) {
            throw ApiException.invalidParameter("参数 role 必须是 OWNER、PURCHASER、WAREHOUSE、FINANCE、STORE 或 DEMO_OPS。");
        }
        return normalized;
    }

    private static String normalizeFilter(String value, String name, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw ApiException.invalidParameter("过滤参数 " + name + " 不能为空；请移除该参数或填写具体值。");
        }
        if (trimmed.length() > maxLength) {
            throw ApiException.invalidParameter("过滤参数 " + name + " 不能超过 " + maxLength + " 个字符。");
        }
        return trimmed;
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
