package com.mabang.replenishment;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.catalog.CatalogDtos.DataSourceLegendItem;
import com.mabang.store.StoreDtos.ProductView;
import com.mabang.store.StoreDtos.SalesDayView;

import java.util.List;
import java.util.Map;

/**
 * 补货建议接口响应模型。销量、交期、覆盖天数、库存与采购覆盖均为内部模拟业务数据；
 * 产品名称、图片与来源来自真实 1688 快照与内部目录主数据。
 */
public final class ReplenishmentDtos {

    private ReplenishmentDtos() {
    }

    /** 采购覆盖请求：quantity 与 reason 按原始 JSON 节点接收，由服务端严格校验正整数与非空原因。 */
    public record OverrideRequest(JsonNode quantity, JsonNode reason) {
    }

    public record InputsView(
            int salesTotal,
            int salesWindowDays,
            String averageDailySales,
            String averageDailySalesBasis,
            int leadTimeDays,
            int coverageDays,
            int sellableStock,
            int incomingNotAccepted,
            int targetInventory,
            String targetInventoryBasis) {
    }

    public record SalesWindowView(
            int windowDays,
            String fromDate,
            String toDate,
            boolean completeDaysOnly,
            String timeZone) {
    }

    public record OverrideView(
            long overrideId,
            int quantity,
            int originalSuggestion,
            String reason,
            String createdAt,
            String operatorId,
            String operatorName,
            String role,
            String roleLabel,
            String dataSource,
            String dataSourceLabel) {
    }

    public record SuggestionView(
            String skuCode,
            String skuName,
            boolean isMainSku,
            boolean monitored,
            boolean needsReplenishment,
            String alertLabel,
            int suggestion,
            int effectiveQuantity,
            InputsView inputs,
            String formula,
            String formulaExpanded,
            SalesWindowView salesWindow,
            List<SalesDayView> salesHistory,
            OverrideView override,
            ProductView product,
            String asOfDate,
            String dataSource,
            String dataSourceLabel,
            Map<String, String> notes) {
    }

    public record SuggestionListResponse(
            String asOfDate,
            String timeZone,
            int monitoredCount,
            List<SuggestionView> items,
            List<DataSourceLegendItem> dataSourceLegend,
            Map<String, String> notes) {
    }

    public record OverrideResult(
            SuggestionView suggestion,
            long overrideId,
            long auditEventId,
            String message) {
    }
}
