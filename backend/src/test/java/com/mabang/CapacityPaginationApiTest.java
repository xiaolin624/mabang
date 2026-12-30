package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 规格要求：用 5,000 个明确标识为合成的容量测试 SKU 验证分页、搜索和响应时间；
 * 这批数据只在测试类路径的独立内存库中存在，不进入演示目录，也不冒充 1688 货源。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("capacity")
class CapacityPaginationApiTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper objectMapper;

    private ResponseEntity<String> get(String path, String operator, Map<String, String> query) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString("http://localhost:" + port + path);
        if (query != null) {
            query.forEach(builder::queryParam);
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Demo-Operator", operator);
        return rest.exchange(builder.encode(StandardCharsets.UTF_8).build().toUri(), HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
    }

    private JsonNode json(ResponseEntity<String> response) {
        try {
            return objectMapper.readTree(response.getBody());
        } catch (Exception error) {
            throw new AssertionError("响应不是合法 JSON: " + response.getBody(), error);
        }
    }

    @Test
    void catalog_paginates_and_searches_five_thousand_synthetic_skus_quickly() {
        String operator = "op-owner";

        // 预热一次查询，测量后续三次并取最小值，避免 JVM 首次加载影响计时
        get("/api/catalog/skus", operator, Map.of("page", "1", "size", "100"));
        List<Long> elapsed = new ArrayList<>();
        JsonNode first = null;
        for (int i = 0; i < 3; i += 1) {
            long start = System.nanoTime();
            ResponseEntity<String> response = get("/api/catalog/skus", operator, Map.of("page", "1", "size", "100"));
            elapsed.add((System.nanoTime() - start) / 1_000_000);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            first = json(response);
        }
        long best = elapsed.stream().mapToLong(Long::longValue).min().orElseThrow();

        assertThat(first).isNotNull();
        assertThat(first.path("total").asInt()).isEqualTo(5117);
        assertThat(first.path("totalPages").asInt()).isEqualTo(52);
        assertThat(first.path("items").size()).isEqualTo(100);
        assertThat(first.path("page").asInt()).isEqualTo(1);

        // 最后一个合成 SKU 分页可到达
        JsonNode lastPage = json(get("/api/catalog/skus", operator, Map.of("page", "52", "size", "100")));
        assertThat(lastPage.path("items").size()).isEqualTo(17);
        assertThat(lastPage.path("items").get(lastPage.path("items").size() - 1).path("skuCode").asText())
                .isEqualTo("CAP-5000");

        // 分页越界返回空列表而不是把全部数据倒给前端
        JsonNode beyond = json(get("/api/catalog/skus", operator, Map.of("page", "9999", "size", "100")));
        assertThat(beyond.path("items").size()).isZero();
        assertThat(beyond.path("total").asInt()).isEqualTo(5117);

        // 合成 SKU 明确标记为合成，没有真实 1688 货源，也不冒充 1688
        JsonNode syntheticPage = json(get("/api/catalog/skus", operator, Map.of("keyword", "CAP-0001")));
        assertThat(syntheticPage.path("total").asInt()).isEqualTo(1);
        JsonNode synthetic = syntheticPage.path("items").get(0);
        assertThat(synthetic.path("skuCode").asText()).isEqualTo("CAP-0001");
        assertThat(synthetic.path("name").asText()).startsWith("合成容量测试商品");
        assertThat(synthetic.path("dataSource").asText()).isEqualTo("SYNTHETIC_CAPACITY_TEST");
        assertThat(synthetic.path("offerCount").asInt()).isZero();
        assertThat(synthetic.path("primaryOffer").isNull()).isTrue();

        // 等值关键词搜索
        JsonNode single = json(get("/api/catalog/skus", operator, Map.of("keyword", "合成容量测试商品 4999")));
        assertThat(single.path("total").asInt()).isEqualTo(1);
        assertThat(single.path("items").get(0).path("skuCode").asText()).isEqualTo("CAP-4999");

        // 关键词 + 分类 + 分页组合
        JsonNode filtered = json(get("/api/catalog/skus", operator,
                Map.of("keyword", "合成容量测试", "category", "容量测试（合成）", "page", "10", "size", "50")));
        assertThat(filtered.path("total").asInt()).isEqualTo(5000);
        assertThat(filtered.path("items").size()).isEqualTo(50);
        assertThat(filtered.path("totalPages").asInt()).isEqualTo(100);

        // 容量测试不污染真实货源：120 条真实货源保持不变，117 个真实内部 SKU + 5000 个合成 SKU
        ResponseEntity<String> summaryResponse = get("/api/catalog/summary", operator, null);
        JsonNode summary = json(summaryResponse);
        assertThat(summary.path("counts").path("offers").asInt()).isEqualTo(120);
        assertThat(summary.path("counts").path("internalSkus").asInt()).isEqualTo(5117);

        // 响应时间预算（宽松上限，避免环境抖动误报）；H2 本地期望为几十毫秒级
        assertThat(best).as("100 条分页查询耗时毫秒（三次最小值）：" + elapsed).isLessThan(1500);
    }
}
