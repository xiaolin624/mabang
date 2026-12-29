package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T3：同一内部 SKU 下的真实 1688 供应商比较、缺失值、内部模拟指标、定制证据与确定性推荐排序。
 * 使用独立内存库，避免 T3 的确认/绑定/建档写入影响 T1/T2/T4 的共享测试数据。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t3-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class SupplierComparisonApiTest extends ApiTestSupport {

    private JsonNode comparison(String skuCode, String operator, Map<String, String> query) {
        ResponseEntity<String> response = get("/api/sourcing/skus/" + skuCode + "/comparison", operator, query);
        assertThat(response.getStatusCode()).as("GET comparison %s %s", skuCode, query)
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private Map<String, JsonNode> offersById(JsonNode comparison) {
        Map<String, JsonNode> byId = new HashMap<>();
        comparison.path("offers").forEach(offer -> byId.put(offer.path("offer").path("offerId").asText(), offer));
        return byId;
    }

    private List<JsonNode> allAuditEvents() {
        List<JsonNode> all = new ArrayList<>();
        int page = 1;
        while (true) {
            ResponseEntity<String> response = get("/api/audit-events", "op-owner",
                    Map.of("page", String.valueOf(page), "size", "100"));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode body = json(response);
            body.path("items").forEach(all::add);
            if (page >= body.path("totalPages").asInt()) {
                break;
            }
            page += 1;
        }
        return all;
    }

    private List<JsonNode> auditEventsByAction(String action) {
        return allAuditEvents().stream()
                .filter(item -> action.equals(item.path("action").asText()))
                .toList();
    }

    @Test
    @Order(1)
    void main_sku_comparison_shows_four_real_offers_fields_missing_values_internal_metrics_customization_evidence_and_explainable_recommendation() {
        JsonNode body = comparison("SKU-0001", "op-owner", Map.of("quantity", "100"));

        assertThat(body.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(body.path("skuName").asText()).isEqualTo("客户定制款 316 不锈钢卡通吸管保温杯");
        assertThat(body.path("isMainSku").asBoolean()).isTrue();
        assertThat(body.path("offerCount").asInt()).isEqualTo(4);
        assertThat(body.path("requestedQuantity").asInt()).isEqualTo(100);
        assertThat(body.path("generatedAt").asText()).endsWith("+08:00");

        // 权重来自可配置默认值，并随响应返回以便解释排序。
        JsonNode weights = body.path("weights");
        assertThat(weights.path("price").asInt()).isEqualTo(40);
        assertThat(weights.path("leadTime").asInt()).isEqualTo(25);
        assertThat(weights.path("quality").asInt()).isEqualTo(25);
        assertThat(weights.path("platformYears").asInt()).isEqualTo(10);
        assertThat(body.path("weightsSource").asText()).isEqualTo("CONFIG");
        assertThat(body.path("defaultWeights")).isEqualTo(weights);
        assertThat(body.path("weightsNote").asText()).contains("权重").contains("建议排序");

        JsonNode offers = body.path("offers");
        assertThat(offers).hasSize(4);
        Map<String, JsonNode> byId = offersById(body);
        assertThat(byId.keySet()).containsExactlyInAnyOrder(
                "962583634459", "1055156460227", "1080236710938", "1091495901844");

        // 推荐排序是确定性的 AI 建议；绝不自动选中，初始没有人工确认。
        JsonNode recommendation = body.path("recommendation");
        assertThat(recommendation.path("offerId").asText()).isEqualTo("962583634459");
        assertThat(recommendation.path("offerTitle").asText()).contains("定制");
        assertThat(recommendation.path("dataSource").asText()).isEqualTo("AI_SUGGESTION");
        assertThat(recommendation.path("dataSourceLabel").asText()).isEqualTo("AI 建议");
        assertThat(recommendation.path("autoSelected").asBoolean()).isFalse();
        assertThat(recommendation.path("note").asText()).contains("不会自动确认").contains("采购可自由选择");
        assertThat(recommendation.path("summaryReasons").toString()).contains("单价").contains("内部模拟");
        assertThat(body.path("confirmedSource").isNull()).isTrue();

        // 主货源应排第 1，但不自动确认；排序按综合分降序、完整度降序、货源 ID 稳定排序。
        JsonNode first = offers.get(0);
        assertThat(first.path("offer").path("offerId").asText()).isEqualTo("962583634459");
        assertThat(first.path("rank").asInt()).isEqualTo(1);
        assertThat(first.path("recommended").asBoolean()).isTrue();
        assertThat(first.path("rankingDataSource").asText()).isEqualTo("AI_SUGGESTION");
        assertThat(first.path("rankingDataSourceLabel").asText()).isEqualTo("AI 建议");
        assertThat(first.path("score").asDouble()).isEqualTo(95.73, org.assertj.core.data.Offset.offset(0.02));
        assertThat(first.path("scoreDisplay").asText()).isEqualTo("95.73");
        for (int i = 1; i < offers.size(); i += 1) {
            assertThat(offers.get(i).path("recommended").asBoolean()).isFalse();
            assertThat(offers.get(i).path("rank").asInt()).isEqualTo(i + 1);
            assertThat(offers.get(i).path("score").asDouble())
                    .isLessThanOrEqualTo(offers.get(i - 1).path("score").asDouble());
        }

        for (JsonNode card : offers) {
            JsonNode offer = card.path("offer");
            String offerId = offer.path("offerId").asText();

            // 真实 1688 快照字段：单价、起订量、平台年限、来源链接、供应商与采集证据。
            assertThat(offer.path("dataSource").asText()).as(offerId).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(offer.path("dataSourceLabel").asText()).isEqualTo("真实 1688 快照");
            assertThat(offer.path("url").asText()).startsWith("https://detail.1688.com/offer/");
            assertThat(offer.path("imagePath").asText()).isEqualTo("/images/1688/" + offerId + ".jpg");
            assertThat(offer.path("supplier").path("name").asText()).isNotBlank();
            assertThat(offer.path("listPrice").asText()).isNotBlank();
            assertThat(offer.path("priceNote").asText()).contains("未在详情页复核");
            JsonNode sourceData = card.path("sourceData");
            assertThat(sourceData.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(sourceData.path("snapshotId").asText()).isEqualTo("1688-public-seo-2026-12-29");
            assertThat(sourceData.path("capturedAt").asText()).isEqualTo("2026-12-29T18:02:53+08:00");
            assertThat(sourceData.path("rawFile").asText()).isEqualTo("data/raw/1688/chanpin-B1A3CEF1B1AD.html");
            assertThat(sourceData.path("rawSha256").asText()).hasSize(64);
            assertThat(sourceData.path("channelKeyword").asText()).isEqualTo("保务杯");
            assertThat(sourceData.path("sourceUrl").asText()).isEqualTo(offer.path("url").asText());

            JsonNode fields = card.path("snapshotFields");
            assertThat(fields.path("listPrice").path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(fields.path("moq").path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(fields.path("platformYears").path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(fields.path("listPrice").path("display").asText()).contains(offer.path("listPrice").asText());
            assertThat(fields.path("moq").path("display").asText()).isNotBlank();
            assertThat(card.path("moqAssessment").path("status").asText()).isEqualTo("SATISFIED");
            assertThat(card.path("moqAssessment").path("satisfied").asBoolean()).isTrue();
            assertThat(card.path("moqAssessment").path("detail").asText()).contains("100");

            // 内部模拟交期与历史合格率必须与真实快照字段分开标识。
            JsonNode metrics = card.path("internalMetrics");
            assertThat(metrics.path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
            assertThat(metrics.path("dataSourceLabel").asText()).isEqualTo("内部模拟数据");
            assertThat(metrics.path("leadTimeDays").asInt()).isPositive();
            assertThat(metrics.path("leadTimeDisplay").asText()).endsWith(" 天");
            assertThat(metrics.path("qualificationRate").asText()).isNotBlank();
            assertThat(metrics.path("qualificationRateDisplay").asText()).endsWith("%");
            assertThat(metrics.path("note").asText()).contains("内部模拟").contains("不是 1688 平台字段");
            assertThat(metrics.path("dataSource").asText()).isNotEqualTo(offer.path("dataSource").asText());

            // 推荐理由是逐项、可解释的，并标明每个理由的来源。
            JsonNode factors = card.path("factors");
            assertThat(factors).hasSize(4);
            Map<String, JsonNode> factorByKey = new HashMap<>();
            factors.forEach(factor -> factorByKey.put(factor.path("key").asText(), factor));
            assertThat(factorByKey.keySet()).containsExactlyInAnyOrder(
                    "PRICE", "LEAD_TIME", "QUALIFICATION_RATE", "PLATFORM_YEARS");
            assertThat(factorByKey.get("PRICE").path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(factorByKey.get("LEAD_TIME").path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
            assertThat(factorByKey.get("QUALIFICATION_RATE").path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
            assertThat(factorByKey.get("PLATFORM_YEARS").path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(factorByKey.get("PRICE").path("explanation").asText()).contains("单价").contains("越低越好");
            assertThat(factorByKey.get("LEAD_TIME").path("explanation").asText()).contains("内部模拟交期");
            assertThat(factorByKey.get("QUALIFICATION_RATE").path("explanation").asText()).contains("历史合格率");
            assertThat(factorByKey.get("PLATFORM_YEARS").path("explanation").asText()).contains("平台年限");
            assertThat(card.path("reasons").size()).isGreaterThanOrEqualTo(6);
            assertThat(card.path("reasons").toString()).contains("单价").contains("交期")
                    .contains("历史合格率").contains("平台年限").contains("综合");

            JsonNode constraints = card.path("hardConstraints");
            Map<String, JsonNode> constraintByKey = new HashMap<>();
            constraints.forEach(c -> constraintByKey.put(c.path("key").asText(), c));
            assertThat(constraintByKey.keySet()).containsExactlyInAnyOrder("MOQ", "CUSTOMIZATION");
            assertThat(constraintByKey.get("MOQ").path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(constraintByKey.get("CUSTOMIZATION").path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(constraintByKey.get("MOQ").path("status").asText()).isEqualTo("SATISFIED");
        }

        // 定制证据：只有 962583634459 的标题明确含“定制”，另外三个必须显示未证实，不得推断为支持定制。
        assertThat(byId.get("962583634459").path("customization").path("evidenced").asBoolean()).isTrue();
        assertThat(byId.get("962583634459").path("customization").path("status").asText()).isEqualTo("EVIDENCED");
        assertThat(byId.get("962583634459").path("customization").path("label").asText()).contains("标题明确含");
        assertThat(byId.get("962583634459").path("customization").path("evidenceText").asText()).contains("定制");
        for (String other : List.of("1055156460227", "1080236710938", "1091495901844")) {
            JsonNode customization = byId.get(other).path("customization");
            assertThat(customization.path("evidenced").asBoolean()).as(other).isFalse();
            assertThat(customization.path("status").asText()).as(other).isEqualTo("UNVERIFIED");
            assertThat(customization.path("label").asText()).as(other).isEqualTo("未证实");
            assertThat(customization.path("note").asText()).contains("未证实").contains("不推断");
            Map<String, JsonNode> constraints = new HashMap<>();
            byId.get(other).path("hardConstraints").forEach(c -> constraints.put(c.path("key").asText(), c));
            assertThat(constraints.get("CUSTOMIZATION").path("status").asText()).isEqualTo("UNVERIFIED");
            assertThat(constraints.get("CUSTOMIZATION").path("label").asText()).isEqualTo("定制能力");
            assertThat(constraints.get("CUSTOMIZATION").path("valueDisplay").asText()).isEqualTo("未证实");
            assertThat(constraints.get("CUSTOMIZATION").path("statusLabel").asText()).isEqualTo("未证实");
            assertThat(constraints.get("CUSTOMIZATION").path("satisfied").asBoolean()).isFalse();
        }

        // 平台年限真实字段：1080236710938 缺失，显示“未提供”，不按 0 分补值，降低数据完整度。
        JsonNode missingYears = byId.get("1080236710938");
        assertThat(missingYears.path("snapshotFields").path("platformYears").path("missing").asBoolean()).isTrue();
        assertThat(missingYears.path("snapshotFields").path("platformYears").path("display").asText()).isEqualTo("未提供");
        assertThat(missingYears.path("snapshotFields").path("platformYears").path("rawDisplay").asText())
                .isEqualTo("平台列表未展示");
        assertThat(missingYears.path("snapshotFields").path("platformYears").path("value").isNull()).isTrue();
        JsonNode completeness = missingYears.path("dataCompleteness");
        assertThat(completeness.path("availableFields").asInt()).isEqualTo(4);
        assertThat(completeness.path("totalFields").asInt()).isEqualTo(5);
        assertThat(completeness.path("ratio").asDouble()).isEqualTo(0.8);
        assertThat(completeness.path("label").asText()).isEqualTo("数据完整度 80.00%");
        assertThat(completeness.path("missingFields").toString()).contains("platformYears");
        assertThat(completeness.path("note").asText()).contains("不按 0 分补值");
        Map<String, JsonNode> missingFactors = new HashMap<>();
        missingYears.path("factors").forEach(factor -> missingFactors.put(factor.path("key").asText(), factor));
        JsonNode yearsFactor = missingFactors.get("PLATFORM_YEARS");
        assertThat(yearsFactor.path("available").asBoolean()).isFalse();
        assertThat(yearsFactor.path("missing").asBoolean()).isTrue();
        assertThat(yearsFactor.path("score").isNull()).isTrue();
        assertThat(yearsFactor.path("contribution").isNull()).isTrue();
        assertThat(yearsFactor.path("explanation").asText()).contains("未提供").contains("不按 0 分补值");
        assertThat(missingYears.path("score").isNumber()).isTrue();
        assertThat(missingYears.path("reasons").toString()).contains("未提供");
        for (String present : List.of("962583634459", "1055156460227", "1091495901844")) {
            assertThat(byId.get(present).path("dataCompleteness").path("ratio").asDouble()).as(present).isEqualTo(1.0);
            assertThat(byId.get(present).path("snapshotFields").path("platformYears").path("missing").asBoolean())
                    .isFalse();
            assertThat(byId.get(present).path("snapshotFields").path("platformYears").path("display").asText())
                    .endsWith(" 年");
        }
        assertThat(byId.get("962583634459").path("internalMetrics").path("leadTimeDays").asInt()).isEqualTo(7);
        assertThat(byId.get("962583634459").path("internalMetrics").path("qualificationRate").asText())
                .isEqualTo("0.9800");

        // 比较是只读动作：不自动确认、不创建内部 SKU、不写审计或采购/库存/财务。
        assertThat(auditEventsByAction("SOURCE_CONFIRMED")).isEmpty();
        JsonNode summary = json(get("/api/catalog/summary", "op-owner"));
        assertThat(summary.path("counts").path("offers").asInt()).isEqualTo(120);
        assertThat(summary.path("counts").path("internalSkus").asInt()).isEqualTo(117);
        assertThat(auditEventsByAction("INTERNAL_SKU_CREATED_FROM_OFFER")).isEmpty();
    }

    @Test
    @Order(2)
    void missing_moq_is_marked_unavailable_never_satisfied_and_weights_can_be_configured_per_request_with_explicit_errors() {
        // 起订量评估依赖请求数量：数量不足时主货源不满足 50 个起订，其余 2 个起订满足。
        JsonNode small = comparison("SKU-0001", "op-purchaser", Map.of("quantity", "20"));
        Map<String, JsonNode> smallById = offersById(small);
        assertThat(small.path("requestedQuantity").asInt()).isEqualTo(20);
        assertThat(smallById.get("962583634459").path("moqAssessment").path("status").asText())
                .isEqualTo("NOT_SATISFIED");
        assertThat(smallById.get("962583634459").path("moqAssessment").path("satisfied").asBoolean()).isFalse();
        assertThat(smallById.get("962583634459").path("moqAssessment").path("detail").asText())
                .contains("20").contains("50");
        for (String other : List.of("1055156460227", "1080236710938", "1091495901844")) {
            assertThat(smallById.get(other).path("moqAssessment").path("status").asText()).isEqualTo("SATISFIED");
        }
        Map<String, JsonNode> smallConstraints = new HashMap<>();
        smallById.get("962583634459").path("hardConstraints")
                .forEach(c -> smallConstraints.put(c.path("key").asText(), c));
        assertThat(smallConstraints.get("MOQ").path("status").asText()).isEqualTo("NOT_SATISFIED");
        assertThat(smallConstraints.get("MOQ").path("satisfied").asBoolean()).isFalse();

        // 缺失起订量的真实货源：显示“未提供”，起订量评估为无法判断（不能视为满足）。
        JsonNode missingOfferDetail = json(get("/api/catalog/offers/985478552803", "op-owner"));
        String missingSku = missingOfferDetail.path("offer").path("skuCode").asText();
        assertThat(missingSku).isNotBlank();
        JsonNode missing = comparison(missingSku, "op-owner", Map.of("quantity", "100"));
        JsonNode missingCard = null;
        for (JsonNode card : missing.path("offers")) {
            if ("985478552803".equals(card.path("offer").path("offerId").asText())) {
                missingCard = card;
            }
        }
        assertThat(missingCard).isNotNull();
        JsonNode moqField = missingCard.path("snapshotFields").path("moq");
        assertThat(moqField.path("missing").asBoolean()).isTrue();
        assertThat(moqField.path("display").asText()).isEqualTo("未提供");
        assertThat(moqField.path("rawDisplay").asText()).isEqualTo("平台列表未展示");
        assertThat(moqField.path("quantity").isNull()).isTrue();
        assertThat(moqField.path("text").asText()).isNotBlank();
        JsonNode moqAssessment = missingCard.path("moqAssessment");
        assertThat(moqAssessment.path("status").asText()).isEqualTo("MOQ_MISSING");
        assertThat(moqAssessment.path("satisfied").isNull()).isTrue();
        assertThat(moqAssessment.path("label").asText()).contains("无法判断");
        assertThat(moqAssessment.path("detail").asText()).contains("显式确认");
        assertThat(missingCard.path("dataCompleteness").path("ratio").asDouble()).isLessThan(1.0);
        assertThat(missingCard.path("dataCompleteness").path("missingFields").toString()).contains("moq");

        // 请求级权重覆盖：只保留单价权重时，最便宜的 1080236710938 排第 1，证明权重可配置且规则确定。
        Map<String, String> priceOnly = new HashMap<>();
        priceOnly.put("quantity", "100");
        priceOnly.put("weightPrice", "100");
        priceOnly.put("weightLeadTime", "0");
        priceOnly.put("weightQuality", "0");
        priceOnly.put("weightPlatformYears", "0");
        JsonNode priceWeighted = comparison("SKU-0001", "op-purchaser", priceOnly);
        assertThat(priceWeighted.path("weightsSource").asText()).isEqualTo("REQUEST_OVERRIDE");
        assertThat(priceWeighted.path("weights").path("price").asInt()).isEqualTo(100);
        assertThat(priceWeighted.path("weights").path("leadTime").asInt()).isZero();
        assertThat(priceWeighted.path("weights").path("quality").asInt()).isZero();
        assertThat(priceWeighted.path("weights").path("platformYears").asInt()).isZero();
        assertThat(priceWeighted.path("defaultWeights").path("price").asInt()).isEqualTo(40);
        JsonNode priceFirst = priceWeighted.path("offers").get(0);
        assertThat(priceFirst.path("offer").path("offerId").asText()).isEqualTo("1080236710938");
        assertThat(priceFirst.path("score").asDouble()).isEqualTo(100.0);
        assertThat(priceWeighted.path("recommendation").path("offerId").asText()).isEqualTo("1080236710938");
        assertThat(priceWeighted.path("recommendation").path("autoSelected").asBoolean()).isFalse();
        // 排序是价格：12.50 < 13.00 < 13.50 < 13.80。
        assertThat(priceWeighted.path("offers").findValuesAsText("offerId"))
                .doesNotContain("__never__");
        List<String> priceOrder = new ArrayList<>();
        priceWeighted.path("offers").forEach(card -> priceOrder.add(card.path("offer").path("offerId").asText()));
        assertThat(priceOrder).containsExactly(
                "1080236710938", "1055156460227", "1091495901844", "962583634459");

        // 同样权重重复请求得到相同顺序：确定性。
        JsonNode priceWeightedAgain = comparison("SKU-0001", "op-owner", priceOnly);
        List<String> againOrder = new ArrayList<>();
        priceWeightedAgain.path("offers").forEach(card -> againOrder.add(card.path("offer").path("offerId").asText()));
        assertThat(againOrder).isEqualTo(priceOrder);

        // 非法权重：负数、全零、超界、非数字，均返回 INPUT/422，不产生任何业务写入。
        for (Map<String, String> invalid : List.of(
                Map.of("weightPrice", "-1"),
                Map.of("weightPrice", "0", "weightLeadTime", "0", "weightQuality", "0", "weightPlatformYears", "0"),
                Map.of("weightPrice", "101"),
                Map.of("weightPrice", "abc"))) {
            ResponseEntity<String> response = get("/api/sourcing/skus/SKU-0001/comparison", "op-purchaser", invalid);
            assertThat(response.getStatusCode()).as("query %s", invalid).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            JsonNode error = json(response);
            assertThat(error.path("category").asText()).isEqualTo("INPUT");
            assertThat(error.path("code").asText()).isIn("INVALID_RECOMMENDATION_WEIGHTS", "INVALID_PARAMETER");
            assertThat(error.path("message").asText()).containsPattern("[\\u4e00-\\u9fa5]");
        }
        // 非法请求数量：0、负数、非数字。
        for (String quantity : List.of("0", "-5", "abc")) {
            ResponseEntity<String> response = get("/api/sourcing/skus/SKU-0001/comparison", "op-purchaser",
                    Map.of("quantity", quantity));
            assertThat(response.getStatusCode()).as("quantity %s", quantity).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(json(response).path("category").asText()).isEqualTo("INPUT");
        }
        assertThat(auditEventsByAction("SOURCE_CONFIRMED")).isEmpty();
        assertThat(auditEventsByAction("INTERNAL_SKU_CREATED_FROM_OFFER")).isEmpty();
    }

    @Test
    @Order(3)
    void comparison_is_viewable_by_all_roles_and_unknown_sku_returns_not_found() {
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            ResponseEntity<String> response = get("/api/sourcing/skus/SKU-0001/comparison", operator);
            assertThat(response.getStatusCode()).as("角色 %s 可只读查看供应商比较", operator).isEqualTo(HttpStatus.OK);
            assertThat(json(response).path("offers")).hasSize(4);
            // 未指定数量时起订量评估为“未评估”，不擅自假设采购数量。
            assertThat(json(response).path("requestedQuantity").isNull()).isTrue();
            assertThat(json(response).path("offers").get(0).path("moqAssessment").path("status").asText())
                    .isEqualTo("NOT_EVALUATED");
        }
        ResponseEntity<String> unknown = get("/api/sourcing/skus/SKU-9999/comparison", "op-owner");
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(unknown).path("code").asText()).isEqualTo("RESOURCE_NOT_FOUND");

        // 服务端权限：所有角色可查看比较；只有采购拥有确认、绑定与从货源建档权限。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            JsonNode me = json(get("/api/me", operator));
            assertThat(me.path("permissions").toString()).as(operator).contains("SOURCING_VIEW");
        }
        for (String operator : List.of("op-warehouse", "op-finance")) {
            JsonNode me = json(get("/api/me", operator));
            assertThat(me.path("permissions").toString()).as(operator)
                    .doesNotContain("SOURCE_CONFIRM").doesNotContain("OFFER_BIND")
                    .doesNotContain("SKU_CREATE_FROM_OFFER");
        }
        for (String operator : List.of("op-owner", "op-store")) {
            JsonNode me = json(get("/api/me", operator));
            assertThat(me.path("permissions").toString()).as(operator)
                    .doesNotContain("SOURCE_CONFIRM").doesNotContain("OFFER_BIND")
                    .doesNotContain("SKU_CREATE_FROM_OFFER");
        }
        JsonNode purchaserMe = json(get("/api/me", "op-purchaser"));
        assertThat(purchaserMe.path("permissions").toString())
                .contains("SOURCE_CONFIRM").contains("OFFER_BIND").contains("SKU_CREATE_FROM_OFFER");
    }

    @Test
    @Order(4)
    void purchaser_manually_confirms_a_bound_source_free_choice_persists_audit_and_never_writes_purchase_order_inventory_or_finance() {
        String confirmPath = "/api/sourcing/skus/SKU-0001/confirm";
        String confirmMain = "{\"offerId\":\"962583634459\"}";

        JsonNode before = comparison("SKU-0001", "op-purchaser", Map.of("quantity", "100"));
        assertThat(before.path("confirmedSource").isNull()).isTrue();
        assertThat(before.path("recommendation").path("offerId").asText()).isEqualTo("962583634459");
        assertThat(before.path("recommendation").path("autoSelected").asBoolean()).isFalse();
        JsonNode storeBefore = json(get("/api/store/overview", "op-purchaser"));
        JsonNode replenishmentBefore = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        JsonNode summaryBefore = json(get("/api/catalog/summary", "op-owner"));
        int confirmedEventsBefore = auditEventsByAction("SOURCE_CONFIRMED").size();

        // 老板、店铺由 T1 授权守卫拒绝写方法；仓库、财务通过守卫后由服务端角色校验拒绝。全部进入审计。
        for (String operator : List.of("op-owner", "op-store")) {
            ResponseEntity<String> response = send(HttpMethod.POST, confirmPath, operator, null, confirmMain);
            assertThat(response.getStatusCode()).as("只读角色 %s 不能确认货源", operator).isEqualTo(HttpStatus.FORBIDDEN);
            JsonNode error = json(response);
            assertThat(error.path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(error.path("category").asText()).isEqualTo("PERMISSION");
            assertThat(error.path("message").asText()).contains("只读");
            assertThat(error.path("timestamp").asText()).endsWith("+08:00");
        }
        Map<String, String> nonPurchaserLabels = Map.of("op-warehouse", "仓库", "op-finance", "财务");
        for (Map.Entry<String, String> entry : nonPurchaserLabels.entrySet()) {
            ResponseEntity<String> response = send(HttpMethod.POST, confirmPath, entry.getKey(), null, confirmMain);
            assertThat(response.getStatusCode()).as("角色 %s 不能确认货源", entry.getKey())
                    .isEqualTo(HttpStatus.FORBIDDEN);
            JsonNode error = json(response);
            assertThat(error.path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(error.path("category").asText()).isEqualTo("PERMISSION");
            assertThat(error.path("message").asText()).contains("采购").contains(entry.getValue());
            assertThat(error.path("path").asText()).isEqualTo(confirmPath);
        }
        for (String operator : List.of("op-owner", "op-store")) {
            JsonNode recorded = allAuditEvents().stream()
                    .filter(item -> "PERMISSION_DENIED_WRITE".equals(item.path("action").asText()))
                    .filter(item -> ("POST " + confirmPath).equals(item.path("objectId").asText()))
                    .filter(item -> operator.equals(item.path("operator").path("id").asText()))
                    .findFirst().orElse(null);
            assertThat(recorded).as("只读角色 %s 越权确认应写入审计", operator).isNotNull();
            assertThat(recorded.path("source").asText()).isEqualTo("SERVER_POLICY");
        }
        for (String operator : List.of("op-warehouse", "op-finance")) {
            JsonNode recorded = allAuditEvents().stream()
                    .filter(item -> "PERMISSION_DENIED_ACTION".equals(item.path("action").asText()))
                    .filter(item -> "SOURCE_CONFIRM".equals(item.path("details").path("action").asText()))
                    .filter(item -> ("POST " + confirmPath).equals(item.path("objectId").asText()))
                    .filter(item -> operator.equals(item.path("operator").path("id").asText()))
                    .findFirst().orElse(null);
            assertThat(recorded).as("角色 %s 越权确认应写入审计", operator).isNotNull();
            assertThat(recorded.path("source").asText()).isEqualTo("SERVER_POLICY");
            assertThat(recorded.path("details").path("reason").asText()).isEqualTo("ROLE_NOT_ALLOWED");
        }

        // 非法输入、未知对象与未绑定货源：明确错误，不产生确认或成功审计。
        ResponseEntity<String> malformed = send(HttpMethod.POST, confirmPath, "op-purchaser", null, "{\"offerId\":");
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(malformed).path("category").asText()).isEqualTo("INPUT");
        for (String invalidBody : List.of("{}", "{\"offerId\":\"\"}", "{\"offerId\":\"   \"}",
                "{\"offerId\":123}", "{\"offerId\":null}", "{\"offerId\":\"" + "9".repeat(31) + "\"}")) {
            ResponseEntity<String> response = send(HttpMethod.POST, confirmPath, "op-purchaser", null, invalidBody);
            assertThat(response.getStatusCode()).as("body %s", invalidBody).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            JsonNode error = json(response);
            assertThat(error.path("category").asText()).isEqualTo("INPUT");
            assertThat(error.path("code").asText()).isEqualTo("INVALID_OFFER_ID");
            assertThat(error.path("message").asText()).containsPattern("[\\u4e00-\\u9fa5]");
        }
        ResponseEntity<String> unknownOffer = send(HttpMethod.POST, confirmPath, "op-purchaser", null,
                "{\"offerId\":\"000000000000\"}");
        assertThat(unknownOffer.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<String> unknownSku = send(HttpMethod.POST, "/api/sourcing/skus/SKU-9999/confirm",
                "op-purchaser", null, confirmMain);
        assertThat(unknownSku.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // 985478552803 绑定在其他内部 SKU 下，不能直接确认为 SKU-0001 的货源。
        String otherSku = json(get("/api/catalog/offers/985478552803", "op-owner")).path("offer").path("skuCode").asText();
        assertThat(otherSku).isNotBlank().isNotEqualTo("SKU-0001");
        ResponseEntity<String> notBound = send(HttpMethod.POST, confirmPath, "op-purchaser", null,
                "{\"offerId\":\"985478552803\"}");
        assertThat(notBound.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode notBoundError = json(notBound);
        assertThat(notBoundError.path("category").asText()).isEqualTo("BUSINESS_STATE");
        assertThat(notBoundError.path("code").asText()).isEqualTo("OFFER_NOT_BOUND_TO_SKU");
        assertThat(notBoundError.path("message").asText()).contains("未绑定").contains("SKU-0001");
        assertThat(auditEventsByAction("SOURCE_CONFIRMED")).hasSize(confirmedEventsBefore);
        assertThat(comparison("SKU-0001", "op-purchaser", null).path("confirmedSource").isNull()).isTrue();

        // 采购确认主货源：必须由采购手动调用，记录确认与审计，响应包含最新比较结果。
        ResponseEntity<String> confirmed = send(HttpMethod.POST, confirmPath, "op-purchaser", null, confirmMain);
        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode result = json(confirmed);
        assertThat(result.path("auditEventId").asLong()).isPositive();
        assertThat(result.path("message").asText()).contains("人工确认").contains("不创建采购单")
                .contains("不修改库存");
        JsonNode source = result.path("confirmedSource");
        assertThat(source.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(source.path("offerId").asText()).isEqualTo("962583634459");
        assertThat(source.path("offerTitle").asText()).contains("定制");
        assertThat(source.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(source.path("listPrice").asText()).isEqualTo("13.80");
        assertThat(source.path("moqDisplay").asText()).isEqualTo("50个起订");
        assertThat(source.path("imagePath").asText()).isEqualTo("/images/1688/962583634459.jpg");
        assertThat(source.path("url").asText()).isEqualTo("https://detail.1688.com/offer/962583634459.html");
        assertThat(source.path("operatorId").asText()).isEqualTo("op-purchaser");
        assertThat(source.path("operatorName").asText()).isEqualTo("林采购");
        assertThat(source.path("role").asText()).isEqualTo("PURCHASER");
        assertThat(source.path("roleLabel").asText()).isEqualTo("采购");
        assertThat(source.path("confirmedAt").asText()).endsWith("+08:00");
        assertThat(source.path("dataSource").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(source.path("dataSourceLabel").asText()).isEqualTo("采购人工确认");
        assertThat(result.path("comparison").path("confirmedSource")).isEqualTo(source);
        // 系统推荐仍为 962583634459，但自动选中始终为 false；确认来自人工动作。
        assertThat(result.path("comparison").path("recommendation").path("offerId").asText())
                .isEqualTo("962583634459");
        assertThat(result.path("comparison").path("recommendation").path("autoSelected").asBoolean()).isFalse();
        assertThat(result.path("comparison").path("weightsSource").asText()).isEqualTo("CONFIG");

        // 持久化：再次读取比较接口看到相同确认。
        JsonNode after = comparison("SKU-0001", "op-owner", null);
        assertThat(after.path("confirmedSource")).isEqualTo(source);
        assertThat(after.path("recommendation").path("autoSelected").asBoolean()).isFalse();

        // 确认只记录货源选择：不创建内部 SKU、不改变目录计数、店铺/补货与采购/库存/财务均不变。
        JsonNode summaryAfter = json(get("/api/catalog/summary", "op-owner"));
        assertThat(summaryAfter.path("counts")).isEqualTo(summaryBefore.path("counts"));
        JsonNode storeAfter = json(get("/api/store/overview", "op-purchaser"));
        assertThat(storeAfter.path("inventory")).isEqualTo(storeBefore.path("inventory"));
        assertThat(storeAfter.path("sales")).isEqualTo(storeBefore.path("sales"));
        JsonNode replenishmentAfter = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        assertThat(replenishmentAfter.path("suggestion")).isEqualTo(replenishmentBefore.path("suggestion"));
        assertThat(replenishmentAfter.path("inputs")).isEqualTo(replenishmentBefore.path("inputs"));
        assertThat(allAuditEvents().stream()
                .filter(item -> item.path("action").asText().contains("PURCHASE_ORDER")
                        || item.path("action").asText().contains("INVENTORY")
                        || item.path("action").asText().contains("PREPAYMENT")
                        || item.path("action").asText().contains("REFUND")
                        || item.path("action").asText().contains("COST"))).isEmpty();

        // 审计事件：操作人、角色、对象、选择、推荐对照与来源。
        List<JsonNode> confirmedEvents = auditEventsByAction("SOURCE_CONFIRMED");
        assertThat(confirmedEvents).hasSize(confirmedEventsBefore + 1);
        JsonNode audit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == result.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(audit).isNotNull();
        assertThat(audit.path("action").asText()).isEqualTo("SOURCE_CONFIRMED");
        assertThat(audit.path("objectType").asText()).isEqualTo("INTERNAL_SKU");
        assertThat(audit.path("objectId").asText()).isEqualTo("SKU-0001");
        assertThat(audit.path("operator").path("id").asText()).isEqualTo("op-purchaser");
        assertThat(audit.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(audit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(audit.path("operator").path("roleLabel").asText()).isEqualTo("采购");
        assertThat(audit.path("source").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(audit.path("occurredAt").asText()).endsWith("+08:00");
        assertThat(audit.path("summary").asText()).contains("962583634459").contains("人工确认");
        JsonNode details = audit.path("details");
        assertThat(details.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(details.path("offerId").asText()).isEqualTo("962583634459");
        assertThat(details.path("offerTitle").asText()).contains("定制");
        assertThat(details.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(details.path("listPrice").asText()).isEqualTo("13.80");
        assertThat(details.path("moqLabel").asText()).isEqualTo("50个起订");
        assertThat(details.path("recommendedOfferId").asText()).isEqualTo("962583634459");
        assertThat(details.path("chosenIsRecommended").asBoolean()).isTrue();
        assertThat(details.path("chosenRank").asInt()).isEqualTo(1);
        assertThat(details.path("autoSelected").asBoolean()).isFalse();
        assertThat(details.path("dataSource").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(details.path("offerDataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(details.path("sourceUrl").asText())
                .isEqualTo("https://detail.1688.com/offer/962583634459.html");
        assertThat(details.path("doesNotWrite").toString())
                .contains("PURCHASE_ORDER").contains("INVENTORY").contains("PREPAYMENT")
                .contains("COST").contains("REFUND");

        // 重复确认同一货源：明确 409，不再写入审计。
        ResponseEntity<String> duplicate = send(HttpMethod.POST, confirmPath, "op-purchaser", null, confirmMain);
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(duplicate).path("category").asText()).isEqualTo("BUSINESS_STATE");
        assertThat(json(duplicate).path("code").asText()).isEqualTo("SOURCE_ALREADY_CONFIRMED");
        assertThat(json(duplicate).path("message").asText()).contains("已确认");
        assertThat(auditEventsByAction("SOURCE_CONFIRMED")).hasSize(confirmedEventsBefore + 1);

        // 采购可自由选择任一货源：改选 1080236710938 后成为当前确认，推荐仍只作建议。
        ResponseEntity<String> switched = send(HttpMethod.POST, confirmPath, "op-purchaser", null,
                "{\"offerId\":\"1080236710938\"}");
        assertThat(switched.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode switchedResult = json(switched);
        assertThat(switchedResult.path("confirmedSource").path("offerId").asText()).isEqualTo("1080236710938");
        assertThat(switchedResult.path("confirmedSource").path("offerTitle").asText()).contains("吸管杯");
        assertThat(switchedResult.path("confirmedSource").path("confirmationId").asLong())
                .isGreaterThan(source.path("confirmationId").asLong());
        JsonNode switchedComparison = switchedResult.path("comparison");
        assertThat(switchedComparison.path("recommendation").path("offerId").asText())
                .isEqualTo("962583634459");
        assertThat(switchedComparison.path("recommendation").path("autoSelected").asBoolean()).isFalse();
        Map<String, JsonNode> switchedOffers = offersById(switchedComparison);
        assertThat(switchedOffers.get("1080236710938").path("offer").path("listPrice").asText()).isEqualTo("12.50");
        JsonNode switchAudit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == switchedResult.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(switchAudit).isNotNull();
        assertThat(switchAudit.path("details").path("offerId").asText()).isEqualTo("1080236710938");
        assertThat(switchAudit.path("details").path("recommendedOfferId").asText()).isEqualTo("962583634459");
        assertThat(switchAudit.path("details").path("chosenIsRecommended").asBoolean()).isFalse();
        assertThat(switchAudit.path("details").path("chosenRank").asInt()).isEqualTo(2);
        assertThat(auditEventsByAction("SOURCE_CONFIRMED")).hasSize(confirmedEventsBefore + 2);

        // 再改回主货源，作为后续演示/采购流程引用的当前确认；历史确认审计保留。
        ResponseEntity<String> back = send(HttpMethod.POST, confirmPath, "op-purchaser", null, confirmMain);
        assertThat(back.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(back).path("confirmedSource").path("offerId").asText()).isEqualTo("962583634459");
        assertThat(auditEventsByAction("SOURCE_CONFIRMED")).hasSize(confirmedEventsBefore + 3);
        assertThat(comparison("SKU-0001", "op-purchaser", null).path("confirmedSource").path("offerId").asText())
                .isEqualTo("962583634459");
    }

    @Test
    @Order(5)
    void purchaser_binds_multiple_real_offers_to_one_sku_duplicate_binding_and_invalid_targets_return_explicit_errors_and_are_audited() {
        String skuCode = "SKU-0002";
        String offerId = "1055156460227";
        String bindPath = "/api/sourcing/skus/" + skuCode + "/offers/" + offerId + "/bind";

        JsonNode skuBefore = json(get("/api/catalog/skus/" + skuCode, "op-owner")).path("sku");
        int offerCountBefore = skuBefore.path("offerCount").asInt();
        assertThat(offerCountBefore).isGreaterThanOrEqualTo(1);
        assertThat(json(get("/api/catalog/skus/" + skuCode, "op-owner")).path("offers").toString())
                .doesNotContain("\"offerId\":\"" + offerId + "\"");
        JsonNode storeBefore = json(get("/api/store/overview", "op-store"));
        JsonNode replenishmentBefore = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        int boundEventsBefore = auditEventsByAction("OFFER_BOUND_TO_SKU").size();

        // 越权：老板/店铺只读被授权守卫拒绝；仓库/财务由服务端角色校验拒绝并写审计。
        for (String operator : List.of("op-owner", "op-store")) {
            ResponseEntity<String> response = send(HttpMethod.POST, bindPath, operator, null, null);
            assertThat(response.getStatusCode()).as("只读角色 %s 不能绑定货源", operator).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(json(response).path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(json(response).path("message").asText()).contains("只读");
        }
        for (String operator : List.of("op-warehouse", "op-finance")) {
            ResponseEntity<String> response = send(HttpMethod.POST, bindPath, operator, null, null);
            assertThat(response.getStatusCode()).as("角色 %s 不能绑定货源", operator).isEqualTo(HttpStatus.FORBIDDEN);
            JsonNode error = json(response);
            assertThat(error.path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(error.path("category").asText()).isEqualTo("PERMISSION");
            assertThat(error.path("message").asText()).contains("采购");
        }
        assertThat(allAuditEvents().stream()
                .filter(item -> "PERMISSION_DENIED_ACTION".equals(item.path("action").asText()))
                .filter(item -> "OFFER_BIND".equals(item.path("details").path("action").asText()))
                .filter(item -> ("POST " + bindPath).equals(item.path("objectId").asText()))
                .map(item -> item.path("operator").path("id").asText())
                .toList()).contains("op-warehouse", "op-finance");
        assertThat(allAuditEvents().stream()
                .filter(item -> "PERMISSION_DENIED_WRITE".equals(item.path("action").asText()))
                .filter(item -> ("POST " + bindPath).equals(item.path("objectId").asText()))
                .map(item -> item.path("operator").path("id").asText())
                .toList()).contains("op-owner", "op-store");
        assertThat(auditEventsByAction("OFFER_BOUND_TO_SKU")).hasSize(boundEventsBefore);

        // 未知内部 SKU、未知 1688 货源：404。
        ResponseEntity<String> unknownSku = send(HttpMethod.POST,
                "/api/sourcing/skus/SKU-9999/offers/" + offerId + "/bind", "op-purchaser", null, null);
        assertThat(unknownSku.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(unknownSku).path("category").asText()).isEqualTo("NOT_FOUND");
        ResponseEntity<String> unknownOffer = send(HttpMethod.POST,
                "/api/sourcing/skus/" + skuCode + "/offers/000000000000/bind", "op-purchaser", null, null);
        assertThat(unknownOffer.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 重复绑定：962583634459 已绑定到 SKU-0001，重复绑定返回 409 DUPLICATE_BINDING，不产生审计。
        ResponseEntity<String> duplicate = send(HttpMethod.POST,
                "/api/sourcing/skus/SKU-0001/offers/962583634459/bind", "op-purchaser", null, null);
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode duplicateError = json(duplicate);
        assertThat(duplicateError.path("category").asText()).isEqualTo("BUSINESS_STATE");
        assertThat(duplicateError.path("code").asText()).isEqualTo("DUPLICATE_BINDING");
        assertThat(duplicateError.path("message").asText()).contains("已绑定").contains("不能重复绑定");
        assertThat(auditEventsByAction("OFFER_BOUND_TO_SKU")).hasSize(boundEventsBefore);

        // 采购把第二个真实货源绑定到同一内部 SKU：SOURCING 自有绑定关系建立，比较中可见两个货源。
        ResponseEntity<String> bound = send(HttpMethod.POST, bindPath, "op-purchaser", null, null);
        assertThat(bound.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode result = json(bound);
        assertThat(result.path("auditEventId").asLong()).isPositive();
        assertThat(result.path("message").asText()).contains("已绑定").contains("不创建采购单")
                .contains("不修改库存");
        JsonNode binding = result.path("binding");
        assertThat(binding.path("skuCode").asText()).isEqualTo(skuCode);
        assertThat(binding.path("offerId").asText()).isEqualTo(offerId);
        assertThat(binding.path("primary").asBoolean()).isFalse();
        assertThat(binding.path("offerCount").asInt()).isEqualTo(offerCountBefore + 1);
        assertThat(binding.path("offerTitle").asText()).contains("苹果吸管杯");
        assertThat(binding.path("supplierName").asText()).isEqualTo("永康市正曜工贸有限公司");
        JsonNode comparisonAfter = result.path("comparison");
        assertThat(comparisonAfter.path("skuCode").asText()).isEqualTo(skuCode);
        assertThat(comparisonAfter.path("offerCount").asInt()).isEqualTo(offerCountBefore + 1);
        Map<String, JsonNode> afterById = offersById(comparisonAfter);
        assertThat(afterById).containsKey(offerId);
        JsonNode added = afterById.get(offerId);
        assertThat(added.path("offer").path("title").asText()).isEqualTo(binding.path("offerTitle").asText());
        assertThat(added.path("offer").path("url").asText())
                .isEqualTo("https://detail.1688.com/offer/1055156460227.html");
        assertThat(added.path("offer").path("listPrice").asText()).isEqualTo("13.00");
        assertThat(added.path("offer").path("moqQuantity").asInt()).isEqualTo(2);
        assertThat(added.path("offer").path("supplier").path("name").asText())
                .isEqualTo("永康市正曜工贸有限公司");
        assertThat(added.path("offer").path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(added.path("customization").path("status").asText()).isEqualTo("UNVERIFIED");
        assertThat(added.path("internalMetrics").path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");

        // 绑定持久化：目录 SKU 详情与比较接口都能读取新关联；可据此人工确认（后续采购流程可引用）。
        JsonNode skuAfter = json(get("/api/catalog/skus/" + skuCode, "op-owner")).path("sku");
        assertThat(skuAfter.path("offerCount").asInt()).isEqualTo(offerCountBefore + 1);
        assertThat(json(get("/api/catalog/skus/" + skuCode, "op-owner")).path("offers").toString())
                .contains("\"offerId\":\"" + offerId + "\"");
        assertThat(offersById(comparison(skuCode, "op-owner", null))).containsKey(offerId);

        // 审计：记录绑定操作人、角色、对象、货源来源与不写入业务承诺。
        JsonNode audit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == result.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(audit).isNotNull();
        assertThat(audit.path("action").asText()).isEqualTo("OFFER_BOUND_TO_SKU");
        // 审计 API 的服务端标签与统一时间线共用同一来源（此前两处标签已漂移）。
        assertThat(audit.path("actionLabel").asText()).isEqualTo("为内部 SKU 绑定真实 1688 货源");
        assertThat(audit.path("category").asText()).isEqualTo("SOURCING");
        assertThat(audit.path("categoryLabel").asText()).isEqualTo("货源与目录");
        JsonNode timeline = json(get("/api/timeline", "op-owner",
                Map.of("action", "OFFER_BOUND_TO_SKU", "size", "100")));
        JsonNode timelineEvent = null;
        for (JsonNode item : timeline.path("items")) {
            if (item.path("id").asLong() == audit.path("id").asLong()) {
                timelineEvent = item;
            }
        }
        assertThat(timelineEvent).as("绑定事件应出现在统一时间线中").isNotNull();
        assertThat(timelineEvent.path("actionLabel").asText()).isEqualTo(audit.path("actionLabel").asText());
        assertThat(timelineEvent.path("category").asText()).isEqualTo(audit.path("category").asText());
        assertThat(timelineEvent.path("categoryLabel").asText()).isEqualTo(audit.path("categoryLabel").asText());
        assertThat(audit.path("objectType").asText()).isEqualTo("INTERNAL_SKU");
        assertThat(audit.path("objectId").asText()).isEqualTo(skuCode);
        assertThat(audit.path("operator").path("id").asText()).isEqualTo("op-purchaser");
        assertThat(audit.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(audit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(audit.path("source").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(audit.path("occurredAt").asText()).endsWith("+08:00");
        assertThat(audit.path("summary").asText()).contains(offerId).contains(skuCode);
        JsonNode details = audit.path("details");
        assertThat(details.path("skuCode").asText()).isEqualTo(skuCode);
        assertThat(details.path("offerId").asText()).isEqualTo(offerId);
        assertThat(details.path("offerTitle").asText()).contains("苹果吸管杯");
        assertThat(details.path("sourceUrl").asText())
                .isEqualTo("https://detail.1688.com/offer/1055156460227.html");
        assertThat(details.path("listPrice").asText()).isEqualTo("13.00");
        assertThat(details.path("moqLabel").asText()).isEqualTo("2个起订");
        assertThat(details.path("supplierName").asText()).isEqualTo("永康市正曜工贸有限公司");
        assertThat(details.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(details.path("snapshotId").asText()).isEqualTo("1688-public-seo-2026-12-29");
        assertThat(details.path("primary").asBoolean()).isFalse();
        assertThat(details.path("offerCount").asInt()).isEqualTo(offerCountBefore + 1);
        assertThat(details.path("doesNotWrite").toString()).contains("PURCHASE_ORDER")
                .contains("INVENTORY").contains("PREPAYMENT").contains("COST").contains("REFUND");
        assertThat(auditEventsByAction("OFFER_BOUND_TO_SKU")).hasSize(boundEventsBefore + 1);

        // 重复绑定刚建立的同一关系：409，不产生第二条审计或重复关联。
        ResponseEntity<String> duplicateAgain = send(HttpMethod.POST, bindPath, "op-purchaser", null, null);
        assertThat(duplicateAgain.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(duplicateAgain).path("code").asText()).isEqualTo("DUPLICATE_BINDING");
        assertThat(auditEventsByAction("OFFER_BOUND_TO_SKU")).hasSize(boundEventsBefore + 1);
        assertThat(json(get("/api/catalog/skus/" + skuCode, "op-owner")).path("sku").path("offerCount").asInt())
                .isEqualTo(offerCountBefore + 1);

        // 绑定只改目录/货源关系：目录总数、店铺与补货数据不变，不产生采购/库存/财务动作。
        JsonNode summaryAfter = json(get("/api/catalog/summary", "op-owner"));
        assertThat(summaryAfter.path("counts").path("offers").asInt()).isEqualTo(120);
        assertThat(summaryAfter.path("counts").path("internalSkus").asInt()).isEqualTo(117);
        assertThat(summaryAfter.path("counts").path("mainSkuOffers").asInt()).isEqualTo(4);
        assertThat(json(get("/api/store/overview", "op-store")).path("inventory")).isEqualTo(storeBefore.path("inventory"));
        JsonNode replenishmentAfter = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        assertThat(replenishmentAfter.path("suggestion")).isEqualTo(replenishmentBefore.path("suggestion"));
        assertThat(replenishmentAfter.path("inputs")).isEqualTo(replenishmentBefore.path("inputs"));
        assertThat(allAuditEvents().stream()
                .filter(item -> item.path("action").asText().contains("PURCHASE_ORDER")
                        || item.path("action").asText().contains("INVENTORY")
                        || item.path("action").asText().contains("PREPAYMENT")
                        || item.path("action").asText().contains("COST")
                        || item.path("action").asText().contains("REFUND"))).isEmpty();
    }

    @Test
    @Order(6)
    void purchaser_creates_new_internal_sku_from_real_offer_preserves_title_link_image_price_moq_supplier_and_does_not_modify_source_offer() {
        String offerId = "962583634459";
        String createPath = "/api/sourcing/skus/from-offer";
        JsonNode offerBefore = json(get("/api/catalog/offers/" + offerId, "op-owner")).path("offer");
        JsonNode summaryBefore = json(get("/api/catalog/summary", "op-owner"));
        assertThat(summaryBefore.path("counts").path("internalSkus").asInt()).isEqualTo(117);
        assertThat(summaryBefore.path("counts").path("mainSkuOffers").asInt()).isEqualTo(4);
        JsonNode storeBefore = json(get("/api/store/overview", "op-store"));
        JsonNode replenishmentBefore = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        int createdEventsBefore = auditEventsByAction("INTERNAL_SKU_CREATED_FROM_OFFER").size();

        ResponseEntity<String> created = send(HttpMethod.POST, createPath, "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\"}");
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode result = json(created);
        assertThat(result.path("skuCode").asText()).isEqualTo("SKU-0118");
        assertThat(result.path("skuName").asText()).isEqualTo(offerBefore.path("title").asText());
        assertThat(result.path("skuName").asText()).contains("定制");
        assertThat(result.path("category").asText()).isEqualTo("待分类");
        assertThat(result.path("primaryOfferId").asText()).isEqualTo(offerId);
        assertThat(result.path("auditEventId").asLong()).isPositive();
        assertThat(result.path("message").asText()).contains("已创建").contains("不创建采购单")
                .contains("不修改库存");

        // 原真实货源的标题、来源链接、图片、价格、起订量、供应商全部保留。
        JsonNode preserved = result.path("offer");
        assertThat(preserved.path("title").asText()).isEqualTo(offerBefore.path("title").asText());
        assertThat(preserved.path("url").asText()).isEqualTo(offerBefore.path("url").asText());
        assertThat(preserved.path("url").asText()).isEqualTo("https://detail.1688.com/offer/962583634459.html");
        assertThat(preserved.path("imagePath").asText()).isEqualTo(offerBefore.path("imagePath").asText());
        assertThat(preserved.path("imagePath").asText()).isEqualTo("/images/1688/962583634459.jpg");
        assertThat(preserved.path("imageCached").asBoolean()).isTrue();
        assertThat(preserved.path("listPrice").asText()).isEqualTo("13.80");
        assertThat(preserved.path("moqQuantity").asInt()).isEqualTo(50);
        assertThat(preserved.path("moqLabel").asText()).isEqualTo("50个起订");
        assertThat(preserved.path("supplier").path("name").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(preserved.path("supplier").path("yearsOnPlatform").asInt()).isEqualTo(10);
        assertThat(preserved.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(preserved.path("provenance").path("snapshotId").asText()).isEqualTo("1688-public-seo-2026-12-29");
        assertThat(preserved.path("provenance").path("rawFile").asText())
                .isEqualTo("data/raw/1688/chanpin-B1A3CEF1B1AD.html");

        // 新内部 SKU 出现在目录中：主货源是保留的真实货源，内部目录主数据标识，不是主推 SKU。
        JsonNode skuDetail = json(get("/api/catalog/skus/SKU-0118", "op-owner"));
        JsonNode sku = skuDetail.path("sku");
        assertThat(sku.path("skuCode").asText()).isEqualTo("SKU-0118");
        assertThat(sku.path("name").asText()).isEqualTo(offerBefore.path("title").asText());
        assertThat(sku.path("category").asText()).isEqualTo("待分类");
        assertThat(sku.path("categorySource").asText()).isEqualTo("INTERNAL_CATALOG");
        assertThat(sku.path("isMainSku").asBoolean()).isFalse();
        assertThat(sku.path("primaryOfferId").asText()).isEqualTo(offerId);
        assertThat(sku.path("offerCount").asInt()).isEqualTo(1);
        assertThat(sku.path("dataSource").asText()).isEqualTo("INTERNAL_CATALOG");
        assertThat(skuDetail.path("offers")).hasSize(1);
        JsonNode boundOffer = skuDetail.path("offers").get(0);
        assertThat(boundOffer.path("offerId").asText()).isEqualTo(offerId);
        assertThat(boundOffer.path("skuCode").asText()).isEqualTo("SKU-0118");
        assertThat(boundOffer.path("bindingPrimary").asBoolean()).isTrue();
        assertThat(boundOffer.path("title").asText()).isEqualTo(offerBefore.path("title").asText());
        assertThat(boundOffer.path("listPrice").asText()).isEqualTo("13.80");
        assertThat(boundOffer.path("moqQuantity").asInt()).isEqualTo(50);
        assertThat(boundOffer.path("supplier").path("name").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(boundOffer.path("url").asText()).isEqualTo("https://detail.1688.com/offer/962583634459.html");
        assertThat(boundOffer.path("imagePath").asText()).isEqualTo("/images/1688/962583634459.jpg");

        // 新 SKU 可直接用于供应商比较与人工确认（后续采购流程可引用），推荐不自动选中。
        JsonNode comparison = comparison("SKU-0118", "op-purchaser", Map.of("quantity", "100"));
        assertThat(comparison.path("skuCode").asText()).isEqualTo("SKU-0118");
        assertThat(comparison.path("offerCount").asInt()).isEqualTo(1);
        assertThat(comparison.path("offers")).hasSize(1);
        JsonNode card = comparison.path("offers").get(0);
        assertThat(card.path("offer").path("offerId").asText()).isEqualTo(offerId);
        assertThat(card.path("customization").path("status").asText()).isEqualTo("EVIDENCED");
        assertThat(card.path("moqAssessment").path("status").asText()).isEqualTo("SATISFIED");
        assertThat(card.path("recommended").asBoolean()).isTrue();
        assertThat(comparison.path("recommendation").path("offerId").asText()).isEqualTo(offerId);
        assertThat(comparison.path("recommendation").path("autoSelected").asBoolean()).isFalse();
        assertThat(comparison.path("confirmedSource").isNull()).isTrue();
        ResponseEntity<String> confirmed = send(HttpMethod.POST, "/api/sourcing/skus/SKU-0118/confirm",
                "op-purchaser", null, "{\"offerId\":\"" + offerId + "\"}");
        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(confirmed).path("confirmedSource").path("offerId").asText()).isEqualTo(offerId);
        assertThat(json(confirmed).path("confirmedSource").path("skuCode").asText()).isEqualTo("SKU-0118");

        // 新 SKU 绑定真实货源后不能重复绑定同一货源。
        ResponseEntity<String> duplicateBinding = send(HttpMethod.POST,
                "/api/sourcing/skus/SKU-0118/offers/" + offerId + "/bind", "op-purchaser", null, null);
        assertThat(duplicateBinding.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(duplicateBinding).path("code").asText()).isEqualTo("DUPLICATE_BINDING");

        // 原货源与 SKU-0001 未被修改或夺走绑定；目录只新增 1 个内部 SKU。
        JsonNode offerAfter = json(get("/api/catalog/offers/" + offerId, "op-owner")).path("offer");
        assertThat(offerAfter.path("title").asText()).isEqualTo(offerBefore.path("title").asText());
        assertThat(offerAfter.path("url").asText()).isEqualTo(offerBefore.path("url").asText());
        assertThat(offerAfter.path("listPrice").asText()).isEqualTo(offerBefore.path("listPrice").asText());
        assertThat(offerAfter.path("moqQuantity").asInt()).isEqualTo(offerBefore.path("moqQuantity").asInt());
        assertThat(offerAfter.path("supplier").path("name").asText())
                .isEqualTo(offerBefore.path("supplier").path("name").asText());
        assertThat(offerAfter.path("skuCode").asText()).isEqualTo("SKU-0001");
        JsonNode mainSku = json(get("/api/catalog/skus/SKU-0001", "op-owner"));
        assertThat(mainSku.path("sku").path("offerCount").asInt()).isEqualTo(4);
        assertThat(mainSku.path("offers")).hasSize(4);
        assertThat(mainSku.path("sku").path("isMainSku").asBoolean()).isTrue();
        assertThat(mainSku.path("sku").path("name").asText()).isEqualTo("客户定制款 316 不锈钢卡通吸管保温杯");
        JsonNode summaryAfter = json(get("/api/catalog/summary", "op-owner"));
        assertThat(summaryAfter.path("counts").path("offers").asInt()).isEqualTo(120);
        assertThat(summaryAfter.path("counts").path("internalSkus").asInt()).isEqualTo(118);
        assertThat(summaryAfter.path("counts").path("mainSkuOffers").asInt()).isEqualTo(4);
        // 原主 SKU 的货源确认仍为人工确认的 962583634459，未被新建动作改变。
        assertThat(comparison("SKU-0001", "op-owner", null).path("confirmedSource").path("offerId").asText())
                .isEqualTo("962583634459");

        // 审计：记录新建 SKU 与保留的货源字段、来源，不写采购/库存/财务。
        List<JsonNode> createdEvents = auditEventsByAction("INTERNAL_SKU_CREATED_FROM_OFFER");
        assertThat(createdEvents).hasSize(createdEventsBefore + 1);
        JsonNode audit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == result.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(audit).isNotNull();
        assertThat(audit.path("action").asText()).isEqualTo("INTERNAL_SKU_CREATED_FROM_OFFER");
        assertThat(audit.path("objectType").asText()).isEqualTo("INTERNAL_SKU");
        assertThat(audit.path("objectId").asText()).isEqualTo("SKU-0118");
        assertThat(audit.path("operator").path("id").asText()).isEqualTo("op-purchaser");
        assertThat(audit.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(audit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(audit.path("source").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(audit.path("occurredAt").asText()).endsWith("+08:00");
        assertThat(audit.path("summary").asText()).contains("SKU-0118").contains(offerId);
        JsonNode details = audit.path("details");
        assertThat(details.path("skuCode").asText()).isEqualTo("SKU-0118");
        assertThat(details.path("skuName").asText()).isEqualTo(offerBefore.path("title").asText());
        assertThat(details.path("category").asText()).isEqualTo("待分类");
        assertThat(details.path("offerId").asText()).isEqualTo(offerId);
        assertThat(details.path("offerTitle").asText()).isEqualTo(offerBefore.path("title").asText());
        assertThat(details.path("sourceUrl").asText())
                .isEqualTo("https://detail.1688.com/offer/962583634459.html");
        assertThat(details.path("imagePath").asText()).isEqualTo("/images/1688/962583634459.jpg");
        assertThat(details.path("listPrice").asText()).isEqualTo("13.80");
        assertThat(details.path("moqQuantity").asInt()).isEqualTo(50);
        assertThat(details.path("moqLabel").asText()).isEqualTo("50个起订");
        assertThat(details.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(details.path("supplierYearsOnPlatform").asInt()).isEqualTo(10);
        assertThat(details.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(details.path("snapshotId").asText()).isEqualTo("1688-public-seo-2026-12-29");
        assertThat(details.path("rawFile").asText()).isEqualTo("data/raw/1688/chanpin-B1A3CEF1B1AD.html");
        assertThat(details.path("rawSha256").asText()).hasSize(64);
        assertThat(details.path("bindingPrimary").asBoolean()).isTrue();
        assertThat(details.path("didNotModifyOffer").asBoolean()).isTrue();
        assertThat(details.path("doesNotWrite").toString()).contains("PURCHASE_ORDER")
                .contains("INVENTORY").contains("PREPAYMENT").contains("COST").contains("REFUND");

        // 重复从同一货源建档：409，不创建第二个 SKU，也不增加成功审计。
        ResponseEntity<String> duplicate = send(HttpMethod.POST, createPath, "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\"}");
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode duplicateError = json(duplicate);
        assertThat(duplicateError.path("category").asText()).isEqualTo("BUSINESS_STATE");
        assertThat(duplicateError.path("code").asText()).isEqualTo("OFFER_ALREADY_HAS_INTERNAL_SKU");
        assertThat(duplicateError.path("message").asText()).contains("SKU-0118");
        assertThat(json(get("/api/catalog/summary", "op-owner")).path("counts").path("internalSkus").asInt())
                .isEqualTo(118);
        assertThat(auditEventsByAction("INTERNAL_SKU_CREATED_FROM_OFFER")).hasSize(createdEventsBefore + 1);

        // 店铺与补货数据不变，不产生采购/库存/财务动作。
        JsonNode storeAfter = json(get("/api/store/overview", "op-store"));
        assertThat(storeAfter.path("inventory")).isEqualTo(storeBefore.path("inventory"));
        assertThat(storeAfter.path("sales")).isEqualTo(storeBefore.path("sales"));
        JsonNode replenishmentAfter = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        assertThat(replenishmentAfter.path("suggestion")).isEqualTo(replenishmentBefore.path("suggestion"));
        assertThat(replenishmentAfter.path("inputs")).isEqualTo(replenishmentBefore.path("inputs"));
    }

    @Test
    @Order(7)
    void create_sku_from_offer_enforces_purchaser_role_validates_name_category_and_offer_and_audits_denied_attempts() {
        String createPath = "/api/sourcing/skus/from-offer";
        String offerId = "1080236710938";
        String validBody = "{\"offerId\":\"" + offerId + "\"}";

        for (String operator : List.of("op-owner", "op-store")) {
            ResponseEntity<String> response = send(HttpMethod.POST, createPath, operator, null, validBody);
            assertThat(response.getStatusCode()).as("只读角色 %s 不能从货源建档", operator).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(json(response).path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(json(response).path("message").asText()).contains("只读");
        }
        for (String operator : List.of("op-warehouse", "op-finance")) {
            ResponseEntity<String> response = send(HttpMethod.POST, createPath, operator, null, validBody);
            assertThat(response.getStatusCode()).as("角色 %s 不能从货源建档", operator).isEqualTo(HttpStatus.FORBIDDEN);
            JsonNode error = json(response);
            assertThat(error.path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(error.path("category").asText()).isEqualTo("PERMISSION");
            assertThat(error.path("message").asText()).contains("采购");
        }
        assertThat(allAuditEvents().stream()
                .filter(item -> "PERMISSION_DENIED_ACTION".equals(item.path("action").asText()))
                .filter(item -> "CREATE_SKU_FROM_OFFER".equals(item.path("details").path("action").asText()))
                .filter(item -> ("POST " + createPath).equals(item.path("objectId").asText()))
                .map(item -> item.path("operator").path("id").asText())
                .toList()).contains("op-warehouse", "op-finance");
        assertThat(allAuditEvents().stream()
                .filter(item -> "PERMISSION_DENIED_WRITE".equals(item.path("action").asText()))
                .filter(item -> ("POST " + createPath).equals(item.path("objectId").asText()))
                .map(item -> item.path("operator").path("id").asText())
                .toList()).contains("op-owner", "op-store");
        int createdBefore = auditEventsByAction("INTERNAL_SKU_CREATED_FROM_OFFER").size();

        // 损坏 JSON 与非法 offerId。
        ResponseEntity<String> malformed = send(HttpMethod.POST, createPath, "op-purchaser", null, "{\"offerId\":");
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(malformed).path("category").asText()).isEqualTo("INPUT");
        for (String invalidBody : List.of("{}", "{\"offerId\":\"\"}", "{\"offerId\":123}",
                "{\"offerId\":\"   \"}", "{\"offerId\":\"" + "8".repeat(31) + "\"}")) {
            ResponseEntity<String> response = send(HttpMethod.POST, createPath, "op-purchaser", null, invalidBody);
            assertThat(response.getStatusCode()).as("body %s", invalidBody).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(json(response).path("code").asText()).isEqualTo("INVALID_OFFER_ID");
            assertThat(json(response).path("category").asText()).isEqualTo("INPUT");
        }
        ResponseEntity<String> unknown = send(HttpMethod.POST, createPath, "op-purchaser", null,
                "{\"offerId\":\"000000000000\"}");
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(unknown).path("category").asText()).isEqualTo("NOT_FOUND");

        // 可选名称与分类的非法输入。
        for (String invalid : List.of("", "   ")) {
            ResponseEntity<String> response = send(HttpMethod.POST, createPath, "op-purchaser", null,
                    "{\"offerId\":\"" + offerId + "\",\"name\":\"" + invalid + "\"}");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(json(response).path("code").asText()).isEqualTo("INVALID_SKU_NAME");
            assertThat(json(response).path("category").asText()).isEqualTo("INPUT");
        }
        ResponseEntity<String> longName = send(HttpMethod.POST, createPath, "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\",\"name\":\"" + "名".repeat(401) + "\"}");
        assertThat(longName.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(longName).path("code").asText()).isEqualTo("INVALID_SKU_NAME");
        ResponseEntity<String> nonTextName = send(HttpMethod.POST, createPath, "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\",\"name\":123}");
        assertThat(nonTextName.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(nonTextName).path("code").asText()).isEqualTo("INVALID_SKU_NAME");
        ResponseEntity<String> blankCategory = send(HttpMethod.POST, createPath, "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\",\"category\":\"   \"}");
        assertThat(blankCategory.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(blankCategory).path("code").asText()).isEqualTo("INVALID_SKU_CATEGORY");
        ResponseEntity<String> longCategory = send(HttpMethod.POST, createPath, "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\",\"category\":\"" + "类".repeat(61) + "\"}");
        assertThat(longCategory.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(longCategory).path("code").asText()).isEqualTo("INVALID_SKU_CATEGORY");
        assertThat(json(get("/api/catalog/summary", "op-owner")).path("counts").path("internalSkus").asInt())
                .isEqualTo(118);
        assertThat(auditEventsByAction("INTERNAL_SKU_CREATED_FROM_OFFER")).hasSize(createdBefore);

        // 合法自定义名称与分类：创建第二个新 SKU，保留全部真实货源字段。
        String otherOffer = "985478552803";
        JsonNode otherOfferBefore = json(get("/api/catalog/offers/" + otherOffer, "op-owner")).path("offer");
        ResponseEntity<String> custom = send(HttpMethod.POST, createPath, "op-purchaser", null,
                "{\"offerId\":\"" + otherOffer + "\",\"name\":\"采购人工建档：定制杯项目 B\",\"category\":\"杯壶水具\"}");
        assertThat(custom.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode customResult = json(custom);
        assertThat(customResult.path("skuCode").asText()).isEqualTo("SKU-0119");
        assertThat(customResult.path("skuName").asText()).isEqualTo("采购人工建档：定制杯项目 B");
        assertThat(customResult.path("category").asText()).isEqualTo("杯壶水具");
        assertThat(customResult.path("primaryOfferId").asText()).isEqualTo(otherOffer);
        assertThat(customResult.path("offer").path("title").asText()).isEqualTo(otherOfferBefore.path("title").asText());
        assertThat(customResult.path("offer").path("url").asText()).isEqualTo(otherOfferBefore.path("url").asText());
        assertThat(customResult.path("offer").path("listPrice").asText())
                .isEqualTo(otherOfferBefore.path("listPrice").asText());
        assertThat(customResult.path("offer").path("moqQuantity").isNull())
                .isEqualTo(otherOfferBefore.path("moqQuantity").isNull());
        assertThat(customResult.path("offer").path("moqQuantity").isNull()).isTrue();
        assertThat(customResult.path("offer").path("supplier").path("name").asText())
                .isEqualTo(otherOfferBefore.path("supplier").path("name").asText());
        JsonNode customSku = json(get("/api/catalog/skus/SKU-0119", "op-owner")).path("sku");
        assertThat(customSku.path("name").asText()).isEqualTo("采购人工建档：定制杯项目 B");
        assertThat(customSku.path("category").asText()).isEqualTo("杯壶水具");
        assertThat(customSku.path("primaryOfferId").asText()).isEqualTo(otherOffer);
        assertThat(json(get("/api/catalog/summary", "op-owner")).path("counts").path("internalSkus").asInt())
                .isEqualTo(119);
        assertThat(auditEventsByAction("INTERNAL_SKU_CREATED_FROM_OFFER")).hasSize(createdBefore + 1);
        // 新 SKU 的比较接口也标识缺失起订量为“未提供”，不视为满足。
        JsonNode customComparison = comparison("SKU-0119", "op-purchaser", Map.of("quantity", "100"));
        JsonNode customCard = customComparison.path("offers").get(0);
        assertThat(customCard.path("snapshotFields").path("moq").path("missing").asBoolean()).isTrue();
        assertThat(customCard.path("snapshotFields").path("moq").path("display").asText()).isEqualTo("未提供");
        assertThat(customCard.path("moqAssessment").path("status").asText()).isEqualTo("MOQ_MISSING");
        assertThat(customCard.path("moqAssessment").path("satisfied").isNull()).isTrue();
    }
}
