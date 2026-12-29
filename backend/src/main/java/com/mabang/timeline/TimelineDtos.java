package com.mabang.timeline;

import java.util.List;
import java.util.Map;

/**
 * T13 统一时间线响应模型：采购单详情内时间线与全局时间线使用同一张审计事件表、同一组事件模型。
 * 每个事件都由服务端整理出操作人、角色、时间、对象、关键数量、金额依据与来源，前端不重复计算业务规则。
 */
public final class TimelineDtos {

    private TimelineDtos() {
    }

    public record TimelineOperatorView(String id, String name, String role, String roleLabel) {
    }

    /** 关键数量口径：如「本次实收 48 个」「验收合格 46 个」。 */
    public record TimelineQuantityView(String label, String value, String unit) {
    }

    /** 来源/依据：可含真实 1688 货源链接、真实 1688 快照、候选来源、预付款编号等。 */
    public record TimelineSourceView(String label, String value, String url) {
    }

    public record TimelineEventView(
            long id,
            String occurredAt,
            TimelineOperatorView operator,
            String action,
            String actionLabel,
            String category,
            String categoryLabel,
            String objectType,
            String objectId,
            String objectLabel,
            String purchaseOrderId,
            String skuCode,
            String summary,
            String source,
            String sourceLabel,
            Map<String, Object> details,
            List<TimelineQuantityView> quantities,
            String amount,
            String amountLabel,
            String amountBasis,
            List<TimelineSourceView> sources,
            boolean simulated,
            String simulationLabel,
            String drillPath) {
    }

    public record TimelinePageView(
            List<TimelineEventView> items,
            int page,
            int size,
            long total,
            int totalPages,
            String scope,
            String purchaseOrderId,
            Map<String, String> appliedFilters,
            List<String> notes) {
    }
}
