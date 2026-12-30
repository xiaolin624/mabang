package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1：目录汇总暴露真实快照口径、来源证据、筛选分面与数据来源图例。
 */
class CatalogSummaryApiTest extends ApiTestSupport {

    @Test
    void summary_reports_real_snapshot_counts_provenance_facets_and_data_source_legend() {
        ResponseEntity<String> response = get("/api/catalog/summary", "op-owner");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);

        JsonNode counts = body.path("counts");
        assertThat(counts.path("offers").asInt()).isEqualTo(120);
        assertThat(counts.path("internalSkus").asInt()).isEqualTo(117);
        assertThat(counts.path("mainSkuOffers").asInt()).isEqualTo(4);
        assertThat(counts.path("missingMoqOffers").asInt()).isEqualTo(10);
        assertThat(counts.path("missingYearsOffers").asInt()).isEqualTo(52);
        assertThat(counts.path("missingPriceOffers").asInt()).isEqualTo(0);
        assertThat(counts.path("suppliers").asInt()).isEqualTo(117);
        // 真实图片：119 张已缓存；1 张源 CDN 返回 404，必须如实计为未缓存，不伪造替代图。
        assertThat(counts.path("cachedImages").asInt()).isEqualTo(119);
        assertThat(counts.path("missingImages").asInt()).isEqualTo(1);

        JsonNode snapshot = body.path("snapshot");
        assertThat(snapshot.path("snapshotId").asText()).isEqualTo("1688-public-seo-2026-12-29");
        assertThat(snapshot.path("platform").asText()).isEqualTo("1688");
        assertThat(snapshot.path("sourceKind").asText()).isEqualTo("public-seo-channel-pages");
        assertThat(snapshot.path("capturedAt").asText()).isEqualTo("2026-12-29T18:02:53+08:00");
        assertThat(snapshot.path("offerCount").asInt()).isEqualTo(120);
        assertThat(snapshot.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(snapshot.path("caveats").size()).isGreaterThanOrEqualTo(4);
        assertThat(snapshot.path("caveats").toString()).contains("列表展示口径");

        JsonNode sources = body.path("sources");
        assertThat(sources).hasSize(2);
        Map<String, JsonNode> byKeyword = new HashMap<>();
        sources.forEach(source -> byKeyword.put(source.path("channelKeyword").asText(), source));
        assertThat(byKeyword).containsOnlyKeys("保务杯", "女女");
        JsonNode cupSource = byKeyword.get("保务杯");
        assertThat(cupSource.path("file").asText()).isEqualTo("data/raw/1688/chanpin-B1A3CEF1B1AD.html");
        assertThat(cupSource.path("sha256").asText())
                .isEqualTo("ac55415c694e7bc7dc245649ff110ed3e26a2325b7fa53bf4beab6f23f0aa8d9");
        assertThat(cupSource.path("channelUrl").asText()).isEqualTo("https://www.1688.com/chanpin/-B1A3CEF1B1AD.html");
        assertThat(cupSource.path("capturedAt").asText()).isEqualTo("2026-12-29T18:02:53+08:00");
        assertThat(cupSource.path("parsedCount").asInt()).isEqualTo(60);
        assertThat(cupSource.path("note").asText()).contains("笔误");

        JsonNode facets = body.path("facets");
        Map<String, Integer> categoryCounts = new HashMap<>();
        facets.path("categories").forEach(item -> categoryCounts.put(item.path("value").asText(), item.path("count").asInt()));
        assertThat(categoryCounts.get("杯壶水具")).isEqualTo(54);
        assertThat(categoryCounts.get("女装")).isEqualTo(14);
        assertThat(categoryCounts.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(117);
        Map<String, JsonNode> sourceFacets = new HashMap<>();
        facets.path("sources").forEach(item -> sourceFacets.put(item.path("value").asText(), item));
        assertThat(sourceFacets).containsOnlyKeys("保务杯", "女女");
        assertThat(sourceFacets.get("保务杯").path("offerCount").asInt()).isEqualTo(60);
        assertThat(sourceFacets.get("保务杯").path("skuCount").asInt()).isEqualTo(57);
        assertThat(sourceFacets.get("女女").path("offerCount").asInt()).isEqualTo(60);
        assertThat(sourceFacets.get("女女").path("skuCount").asInt()).isEqualTo(60);
        assertThat(sourceFacets.get("保务杯").path("label").asText()).contains("保务杯");

        Map<String, String> legend = new HashMap<>();
        body.path("dataSourceLegend").forEach(item ->
                legend.put(item.path("key").asText(), item.path("label").asText() + "|" + item.path("description").asText()));
        assertThat(legend).containsOnlyKeys(
                "REAL_1688_SNAPSHOT", "INTERNAL_CATALOG", "INTERNAL_SIMULATION",
                "SIMULATED_PLATFORM_ACTION", "AI_SUGGESTION");
        assertThat(legend.get("REAL_1688_SNAPSHOT")).startsWith("真实 1688 快照|");
        assertThat(legend.get("INTERNAL_CATALOG")).startsWith("内部目录主数据|");
        assertThat(legend.get("INTERNAL_SIMULATION")).startsWith("内部模拟数据|");
        assertThat(legend.get("SIMULATED_PLATFORM_ACTION")).startsWith("模拟平台动作|");
        assertThat(legend.get("AI_SUGGESTION")).startsWith("AI 建议|");
        assertThat(legend.get("AI_SUGGESTION")).contains("不");
    }

    @Test
    void catalog_requires_operator_identity() {
        ResponseEntity<String> response = get("/api/catalog/summary", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        JsonNode body = json(response);
        assertThat(body.path("code").asText()).isEqualTo("OPERATOR_REQUIRED");
        assertThat(body.path("category").asText()).isEqualTo("AUTHENTICATION");
        assertThat(body.path("path").asText()).isEqualTo("/api/catalog/summary");
    }
}
