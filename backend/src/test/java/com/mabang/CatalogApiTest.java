package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1：真实货源目录 HTTP 接缝测试。断言只读公开 API 响应，并与仓库中的真实快照逐条核对。
 */
class CatalogApiTest extends ApiTestSupport {

    private static final String OWNER = "op-owner";

    private JsonNode snapshot() {
        try (InputStream input = getClass().getResourceAsStream("/evidence/snapshots/1688-offers.json")) {
            assertThat(input).as("classpath 中必须包含真实快照 evidence/snapshots/1688-offers.json").isNotNull();
            return objectMapper.readTree(input);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private List<JsonNode> allOffersFromApi() {
        List<JsonNode> all = new ArrayList<>();
        int page = 1;
        while (true) {
            Map<String, String> query = new LinkedHashMap<>();
            query.put("page", String.valueOf(page));
            query.put("size", "100");
            ResponseEntity<String> response = get("/api/catalog/offers", OWNER, query);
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

    @Test
    void sku_directory_paginates_with_main_sku_first_and_real_source_facts() {
        ResponseEntity<String> response = get("/api/catalog/skus", OWNER);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        assertThat(body.path("page").asInt()).isEqualTo(1);
        assertThat(body.path("size").asInt()).isEqualTo(20);
        assertThat(body.path("total").asInt()).isEqualTo(117);
        assertThat(body.path("totalPages").asInt()).isEqualTo(6);
        assertThat(body.path("items").size()).isEqualTo(20);
        assertThat(body.path("sort").asText()).isEqualTo("main-first-then-sku-code");

        JsonNode main = body.path("items").get(0);
        assertThat(main.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(main.path("name").asText()).isEqualTo("客户定制款 316 不锈钢卡通吸管保温杯");
        assertThat(main.path("category").asText()).isEqualTo("杯壶水具");
        assertThat(main.path("categorySource").asText()).isEqualTo("INTERNAL_CATALOG");
        assertThat(main.path("isMainSku").asBoolean()).isTrue();
        assertThat(main.path("offerCount").asInt()).isEqualTo(4);
        assertThat(main.path("primaryOfferId").asText()).isEqualTo("962583634459");
        assertThat(main.path("dataSource").asText()).isEqualTo("INTERNAL_CATALOG");
        assertThat(main.path("dataSourceLabel").asText()).isEqualTo("内部目录主数据");

        JsonNode offer = main.path("primaryOffer");
        assertThat(offer.path("offerId").asText()).isEqualTo("962583634459");
        assertThat(offer.path("title").asText()).contains("定制");
        assertThat(offer.path("listPrice").asText()).isEqualTo("13.80");
        assertThat(offer.path("currency").asText()).isEqualTo("CNY");
        assertThat(offer.path("priceBasis").asText()).isEqualTo("LIST_PRICE");
        assertThat(offer.path("priceNote").asText()).contains("列表展示价").contains("未在详情页复核");
        assertThat(offer.path("moqText").asText()).isEqualTo("50个起订");
        assertThat(offer.path("moqQuantity").asInt()).isEqualTo(50);
        assertThat(offer.path("moqUnit").asText()).isEqualTo("个");
        assertThat(offer.path("moqLabel").asText()).isEqualTo("50个起订");
        assertThat(offer.path("moqMissing").asBoolean()).isFalse();
        assertThat(offer.path("supplier").path("name").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(offer.path("supplier").path("yearsOnPlatform").asInt()).isEqualTo(10);
        assertThat(offer.path("supplier").path("yearsOnPlatformDisplay").asText()).isEqualTo("10 年");
        assertThat(offer.path("supplier").path("yearsOnPlatformMissing").asBoolean()).isFalse();
        assertThat(offer.path("channel").path("keyword").asText()).isEqualTo("保务杯");
        assertThat(offer.path("channel").path("url").asText()).isEqualTo("https://www.1688.com/chanpin/-B1A3CEF1B1AD.html");
        assertThat(offer.path("provenance").path("capturedAt").asText()).isEqualTo("2026-12-29T18:02:53+08:00");
        assertThat(offer.path("provenance").path("rawFile").asText()).isEqualTo("data/raw/1688/chanpin-B1A3CEF1B1AD.html");
        assertThat(offer.path("provenance").path("rawSha256").asText()).isEqualTo(
                "ac55415c694e7bc7dc245649ff110ed3e26a2325b7fa53bf4beab6f23f0aa8d9");
        assertThat(offer.path("url").asText()).isEqualTo("https://detail.1688.com/offer/962583634459.html");
        assertThat(offer.path("imagePath").asText()).isEqualTo("/images/1688/962583634459.jpg");
        assertThat(offer.path("imageCached").asBoolean()).isTrue();
        assertThat(offer.path("sourceImageUrl").asText()).startsWith("https://cbu01.alicdn.com/");
        assertThat(offer.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(offer.path("dataSourceLabel").asText()).isEqualTo("真实 1688 快照");
        assertThat(offer.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(offer.path("skuIsMain").asBoolean()).isTrue();
        assertThat(offer.path("bindingPrimary").asBoolean()).isTrue();

        // 第二页和第 6 页
        JsonNode page6 = json(get("/api/catalog/skus", OWNER, Map.of("page", "6", "size", "20")));
        assertThat(page6.path("items").size()).isEqualTo(17);
        assertThat(page6.path("total").asInt()).isEqualTo(117);
        JsonNode beyond = json(get("/api/catalog/skus", OWNER, Map.of("page", "7", "size", "20")));
        assertThat(beyond.path("items").size()).isZero();
        assertThat(beyond.path("total").asInt()).isEqualTo(117);
        // 所有 SKU 编码唯一
        Set<String> codes = new HashSet<>();
        for (int page = 1; page <= 6; page += 1) {
            JsonNode bodyPage = json(get("/api/catalog/skus", OWNER, Map.of("page", String.valueOf(page), "size", "20")));
            bodyPage.path("items").forEach(item -> codes.add(item.path("skuCode").asText()));
        }
        assertThat(codes).hasSize(117);
    }

    @Test
    void sku_directory_filters_by_keyword_category_and_source() {
        JsonNode byName = json(get("/api/catalog/skus", OWNER, Map.of("keyword", "客户定制款")));
        assertThat(byName.path("total").asInt()).isEqualTo(1);
        assertThat(byName.path("items").get(0).path("skuCode").asText()).isEqualTo("SKU-0001");

        JsonNode byOfferId = json(get("/api/catalog/skus", OWNER, Map.of("keyword", "962583634459")));
        assertThat(byOfferId.path("total").asInt()).isEqualTo(1);
        assertThat(byOfferId.path("items").get(0).path("skuCode").asText()).isEqualTo("SKU-0001");

        JsonNode bySupplier = json(get("/api/catalog/skus", OWNER, Map.of("keyword", "永康市璟航工贸有限公司")));
        assertThat(bySupplier.path("total").asInt()).isEqualTo(1);
        assertThat(bySupplier.path("items").get(0).path("skuCode").asText()).isEqualTo("SKU-0001");

        JsonNode empty = json(get("/api/catalog/skus", OWNER, Map.of("keyword", "不存在的关键词xyz")));
        assertThat(empty.path("total").asInt()).isZero();
        assertThat(empty.path("items").size()).isZero();
        assertThat(empty.path("totalPages").asInt()).isZero();

        JsonNode cups = json(get("/api/catalog/skus", OWNER, Map.of("category", "杯壶水具", "size", "100")));
        assertThat(cups.path("total").asInt()).isEqualTo(54);
        cups.path("items").forEach(item ->
                assertThat(item.path("category").asText()).isEqualTo("杯壶水具"));

        JsonNode sourceCup = json(get("/api/catalog/skus", OWNER, Map.of("source", "保务杯", "size", "100")));
        assertThat(sourceCup.path("total").asInt()).isEqualTo(57);
        JsonNode sourceDress = json(get("/api/catalog/skus", OWNER, Map.of("source", "女女", "size", "100")));
        assertThat(sourceDress.path("total").asInt()).isEqualTo(60);

        // 组合条件：杯壶水具 + 女女频道应无结果（分类是内部归类，来源是采集频道）
        JsonNode combined = json(get("/api/catalog/skus", OWNER,
                Map.of("category", "杯壶水具", "source", "女女")));
        assertThat(combined.path("total").asInt()).isZero();

        JsonNode combinedHit = json(get("/api/catalog/skus", OWNER,
                Map.of("keyword", "316", "category", "杯壶水具", "source", "保务杯", "size", "100")));
        assertThat(combinedHit.path("total").asInt()).isGreaterThan(0);
        combinedHit.path("items").forEach(item -> {
            assertThat(item.path("category").asText()).isEqualTo("杯壶水具");
            assertThat(item.path("primaryOffer").path("channel").path("keyword").asText()).isEqualTo("保务杯");
        });
    }

    @Test
    void sku_directory_rejects_invalid_parameters_with_422_input_contract() {
        Map<String, String> invalidPages = Map.of("page", "0");
        Map<String, String> invalidSize = Map.of("size", "101");
        Map<String, String> zeroSize = Map.of("size", "0");
        Map<String, String> nonNumeric = Map.of("page", "abc");
        Map<String, String> badCategory = Map.of("category", "不存在的分类");
        Map<String, String> badSource = Map.of("source", "不存在的来源");
        Map<String, String> longKeyword = Map.of("keyword", "长".repeat(81));
        for (Map<String, String> query : List.of(invalidPages, invalidSize, zeroSize, nonNumeric,
                badCategory, badSource, longKeyword)) {
            ResponseEntity<String> response = get("/api/catalog/skus", OWNER, query);
            assertThat(response.getStatusCode()).as("参数 %s", query).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            JsonNode body = json(response);
            assertThat(body.path("code").asText()).isEqualTo("INVALID_PARAMETER");
            assertThat(body.path("category").asText()).isEqualTo("INPUT");
            assertThat(body.path("message").asText()).isNotBlank().containsPattern("[\\u4e00-\\u9fa5]");
            assertThat(body.path("path").asText()).isEqualTo("/api/catalog/skus");
            assertThat(body.path("timestamp").asText()).endsWith("+08:00");
        }
    }

    @Test
    void sku_detail_lists_all_four_main_offers_with_provenance_and_distinct_suppliers() {
        ResponseEntity<String> response = get("/api/catalog/skus/SKU-0001", OWNER);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        JsonNode sku = body.path("sku");
        assertThat(sku.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(sku.path("name").asText()).isEqualTo("客户定制款 316 不锈钢卡通吸管保温杯");
        assertThat(sku.path("category").asText()).isEqualTo("杯壶水具");
        assertThat(sku.path("isMainSku").asBoolean()).isTrue();
        assertThat(sku.path("offerCount").asInt()).isEqualTo(4);
        assertThat(sku.path("primaryOfferId").asText()).isEqualTo("962583634459");
        assertThat(sku.path("dataSource").asText()).isEqualTo("INTERNAL_CATALOG");
        assertThat(body.path("notes").path("category").asText()).contains("不是 1688");
        assertThat(body.path("notes").path("price").asText()).contains("列表展示价");
        assertThat(body.path("notes").path("moq").asText()).contains("平台列表未展示");

        JsonNode offers = body.path("offers");
        assertThat(offers).hasSize(4);
        assertThat(offers).extracting(node -> node.path("offerId").asText())
                .containsExactly("962583634459", "1055156460227", "1080236710938", "1091495901844");

        JsonNode first = offers.get(0);
        assertThat(first.path("listPrice").asText()).isEqualTo("13.80");
        assertThat(first.path("moqQuantity").asInt()).isEqualTo(50);
        assertThat(first.path("moqLabel").asText()).isEqualTo("50个起订");
        assertThat(first.path("supplier").path("name").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(first.path("supplier").path("yearsOnPlatform").asInt()).isEqualTo(10);
        assertThat(first.path("bindingPrimary").asBoolean()).isTrue();
        assertThat(first.path("provenance").path("snapshotId").asText()).isEqualTo("1688-public-seo-2026-12-29");
        assertThat(first.path("provenance").path("extraction").asText()).contains("列表展示口径");

        JsonNode second = offers.get(1);
        assertThat(second.path("listPrice").asText()).isEqualTo("13.00");
        assertThat(second.path("moqQuantity").asInt()).isEqualTo(2);
        assertThat(second.path("supplier").path("name").asText()).isEqualTo("永康市正曜工贸有限公司");
        assertThat(second.path("supplier").path("yearsOnPlatform").asInt()).isEqualTo(2);
        assertThat(second.path("bindingPrimary").asBoolean()).isFalse();

        JsonNode third = offers.get(2);
        assertThat(third.path("listPrice").asText()).isEqualTo("12.50");
        assertThat(third.path("moqQuantity").asInt()).isEqualTo(2);
        assertThat(third.path("supplier").path("name").asText()).isEqualTo("永康市叶迪工贸有限公司");
        assertThat(third.path("supplier").path("yearsOnPlatform").isNull()).isTrue();
        assertThat(third.path("supplier").path("yearsOnPlatformMissing").asBoolean()).isTrue();
        assertThat(third.path("supplier").path("yearsOnPlatformDisplay").asText()).isEqualTo("平台列表未展示");

        JsonNode fourth = offers.get(3);
        assertThat(fourth.path("listPrice").asText()).isEqualTo("13.50");
        assertThat(fourth.path("moqQuantity").asInt()).isEqualTo(2);
        assertThat(fourth.path("supplier").path("name").asText()).isEqualTo("永康市澜慕工贸有限公司");
        assertThat(fourth.path("supplier").path("yearsOnPlatform").asInt()).isEqualTo(3);
        offers.forEach(offer -> {
            assertThat(offer.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(offer.path("skuCode").asText()).isEqualTo("SKU-0001");
        });
    }

    @Test
    void missing_moq_and_missing_supplier_years_are_labelled_without_inference() {
        JsonNode offer = json(get("/api/catalog/offers/1101830242781", OWNER)).path("offer");

        assertThat(offer.path("offerId").asText()).isEqualTo("1101830242781");
        assertThat(offer.path("moqText").asText()).isEqualTo("已售100+件");
        assertThat(offer.path("moqQuantity").isNull()).isTrue();
        assertThat(offer.path("moqUnit").isNull()).isTrue();
        assertThat(offer.path("moqMissing").asBoolean()).isTrue();
        assertThat(offer.path("moqLabel").asText()).isEqualTo("平台列表未展示");
        assertThat(offer.path("moqNote").asText()).contains("已售100+件").contains("未").contains("推定");
        assertThat(offer.path("listPrice").asText()).isEqualTo("18.90");
        assertThat(offer.path("priceNote").asText()).contains("未在详情页复核");
        assertThat(offer.path("supplier").path("yearsOnPlatform").isNull()).isTrue();
        assertThat(offer.path("supplier").path("yearsOnPlatformDisplay").asText()).isEqualTo("平台列表未展示");
        assertThat(offer.path("supplier").path("yearsOnPlatformMissing").asBoolean()).isTrue();
        assertThat(offer.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(offer.path("dataSourceLabel").asText()).isEqualTo("真实 1688 快照");
        assertThat(offer.path("skuCode").asText()).startsWith("SKU-");
        assertThat(offer.path("skuCategory").asText()).isEqualTo("杯壶水具");
        assertThat(offer.path("sourceImageUrl").asText()).startsWith("https://cbu01.alicdn.com/");
    }

    @Test
    void offer_directory_matches_every_record_of_the_real_snapshot() {
        JsonNode snapshot = snapshot();
        List<JsonNode> apiOffers = allOffersFromApi();

        assertThat(apiOffers).hasSize(120);
        assertThat(apiOffers).hasSize(snapshot.path("offers").size());
        Map<String, JsonNode> byId = new LinkedHashMap<>();
        apiOffers.forEach(offer -> byId.put(offer.path("offerId").asText(), offer));
        int missingMoq = 0;
        int missingYears = 0;
        int cached = 0;
        for (JsonNode expected : snapshot.path("offers")) {
            String id = expected.path("offerId").asText();
            JsonNode actual = byId.get(id);
            assertThat(actual).as("目录接口必须返回快照中的货源 %s", id).isNotNull();
            assertThat(actual.path("title").asText()).isEqualTo(expected.path("title").asText());
            assertThat(actual.path("url").asText()).isEqualTo(expected.path("url").asText());
            assertThat(actual.path("sourceImageUrl").asText()).isEqualTo(expected.path("imageUrl").asText());
            assertThat(actual.path("listPrice").asText()).isEqualTo(expected.path("listPrice").asText());
            assertThat(actual.path("currency").asText()).isEqualTo(expected.path("currency").asText());
            assertThat(actual.path("priceBasis").asText()).isEqualTo("LIST_PRICE");
            if (expected.path("moqText").isNull()) {
                assertThat(actual.path("moqText").isNull()).isTrue();
            } else {
                assertThat(actual.path("moqText").asText()).isEqualTo(expected.path("moqText").asText());
            }
            if (expected.path("moqQuantity").isNull()) {
                missingMoq += 1;
                assertThat(actual.path("moqQuantity").isNull()).isTrue();
                assertThat(actual.path("moqMissing").asBoolean()).isTrue();
                assertThat(actual.path("moqLabel").asText()).isEqualTo("平台列表未展示");
            } else {
                assertThat(actual.path("moqQuantity").asInt()).isEqualTo(expected.path("moqQuantity").asInt());
                assertThat(actual.path("moqLabel").asText()).isEqualTo(expected.path("moqText").asText());
                assertThat(actual.path("moqMissing").asBoolean()).isFalse();
            }
            if (expected.path("moqUnit").isNull()) {
                assertThat(actual.path("moqUnit").isNull()).isTrue();
            } else {
                assertThat(actual.path("moqUnit").asText()).isEqualTo(expected.path("moqUnit").asText());
            }
            assertThat(actual.path("supplier").path("name").asText())
                    .isEqualTo(expected.path("supplier").path("name").asText());
            if (expected.path("supplier").path("yearsOnPlatform").isNull()) {
                missingYears += 1;
                assertThat(actual.path("supplier").path("yearsOnPlatform").isNull()).isTrue();
                assertThat(actual.path("supplier").path("yearsOnPlatformMissing").asBoolean()).isTrue();
            } else {
                assertThat(actual.path("supplier").path("yearsOnPlatform").asInt())
                        .isEqualTo(expected.path("supplier").path("yearsOnPlatform").asInt());
            }
            assertThat(actual.path("serviceTags")).isEqualTo(expected.path("serviceTags"));
            assertThat(actual.path("channel").path("keyword").asText())
                    .isEqualTo(expected.path("channel").path("keyword").asText());
            assertThat(actual.path("channel").path("url").asText())
                    .isEqualTo(expected.path("channel").path("url").asText());
            assertThat(actual.path("provenance").path("capturedAt").asText())
                    .isEqualTo(expected.path("provenance").path("capturedAt").asText());
            assertThat(actual.path("provenance").path("rawFile").asText())
                    .isEqualTo(expected.path("provenance").path("rawFile").asText());
            assertThat(actual.path("provenance").path("rawSha256").asText())
                    .isEqualTo(expected.path("provenance").path("rawSha256").asText());
            assertThat(actual.path("provenance").path("extraction").asText())
                    .isEqualTo(expected.path("provenance").path("extraction").asText());
            assertThat(actual.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(actual.path("skuCode").asText()).startsWith("SKU-");
            assertThat(actual.path("imagePath").asText()).isEqualTo("/images/1688/" + id + ".jpg");
            if (actual.path("imageCached").asBoolean()) {
                cached += 1;
            } else {
                assertThat(id).as("只有源图 404 的 1043822428588 可以缺失").isEqualTo("1043822428588");
            }
        }
        assertThat(missingMoq).isEqualTo(10);
        assertThat(missingYears).isEqualTo(52);
        assertThat(cached).isEqualTo(119);
        assertThat(apiOffers.stream().filter(offer -> !offer.path("imageCached").asBoolean()).count()).isEqualTo(1);

        // 主内部 SKU 绑定 4 个货源，且这 4 个货源的主绑定标记唯一
        List<JsonNode> mainOffers = apiOffers.stream()
                .filter(offer -> "SKU-0001".equals(offer.path("skuCode").asText()))
                .toList();
        assertThat(mainOffers).hasSize(4);
        assertThat(mainOffers.stream().filter(offer -> offer.path("bindingPrimary").asBoolean()).count()).isEqualTo(1);
        // 117 个内部 SKU 编码全部出现
        Set<String> skuCodes = new HashSet<>();
        apiOffers.forEach(offer -> skuCodes.add(offer.path("skuCode").asText()));
        assertThat(skuCodes).hasSize(117);
    }

    @Test
    void offer_directory_supports_filters_and_pagination() {
        JsonNode source = json(get("/api/catalog/offers", OWNER,
                Map.of("source", "保务杯", "size", "100")));
        assertThat(source.path("total").asInt()).isEqualTo(60);
        source.path("items").forEach(item ->
                assertThat(item.path("channel").path("keyword").asText()).isEqualTo("保务杯"));

        JsonNode category = json(get("/api/catalog/offers", OWNER,
                Map.of("category", "女装", "size", "100")));
        assertThat(category.path("total").asInt()).isEqualTo(14);
        category.path("items").forEach(item ->
                assertThat(item.path("skuCategory").asText()).isEqualTo("女装"));

        JsonNode keyword = json(get("/api/catalog/offers", OWNER, Map.of("keyword", "962583634459")));
        assertThat(keyword.path("total").asInt()).isEqualTo(1);
        assertThat(keyword.path("items").get(0).path("offerId").asText()).isEqualTo("962583634459");

        JsonNode keyword2 = json(get("/api/catalog/offers", OWNER, Map.of("keyword", "筒灯")));
        assertThat(keyword2.path("total").asInt()).isGreaterThanOrEqualTo(2);
        keyword2.path("items").forEach(item ->
                assertThat(item.path("title").asText()).contains("筒灯"));

        JsonNode paged = json(get("/api/catalog/offers", OWNER, Map.of("page", "2", "size", "50")));
        assertThat(paged.path("total").asInt()).isEqualTo(120);
        assertThat(paged.path("items").size()).isEqualTo(50);
        assertThat(paged.path("totalPages").asInt()).isEqualTo(3);
        ResponseEntity<String> invalid = get("/api/catalog/offers", OWNER, Map.of("size", "101"));
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void unknown_sku_and_offer_return_404_error_contract() {
        ResponseEntity<String> skuResponse = get("/api/catalog/skus/SKU-9999", OWNER);
        assertThat(skuResponse.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        JsonNode skuError = json(skuResponse);
        assertThat(skuError.path("code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(skuError.path("category").asText()).isEqualTo("NOT_FOUND");
        assertThat(skuError.path("message").asText()).contains("未找到").contains("SKU-9999");
        assertThat(skuError.path("path").asText()).isEqualTo("/api/catalog/skus/SKU-9999");
        assertThat(skuError.path("timestamp").asText()).endsWith("+08:00");

        ResponseEntity<String> offerResponse = get("/api/catalog/offers/000000000000", OWNER);
        assertThat(offerResponse.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        JsonNode offerError = json(offerResponse);
        assertThat(offerError.path("code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(offerError.path("category").asText()).isEqualTo("NOT_FOUND");
        assertThat(offerError.path("message").asText()).contains("未找到").contains("000000000000");
    }
}
