package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T3：默认推荐权重来自服务端配置（mabang.sourcing.weights.*），不是写死在响应里。
 * 这里只把交期权重设为 100、其余为 0：推荐顺序应完全由内部模拟交期决定（越短越好）。
 */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t3-weight-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "mabang.sourcing.weights.price=0",
        "mabang.sourcing.weights.lead-time=100",
        "mabang.sourcing.weights.quality=0",
        "mabang.sourcing.weights.platform-years=0"
})
class SourcingWeightConfigApiTest extends ApiTestSupport {

    @Test
    void configured_default_weights_drive_explainable_recommendation_order_without_request_override() {
        ResponseEntity<String> response = get("/api/sourcing/skus/SKU-0001/comparison", "op-owner");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);

        JsonNode weights = body.path("weights");
        assertThat(weights.path("price").asInt()).isZero();
        assertThat(weights.path("leadTime").asInt()).isEqualTo(100);
        assertThat(weights.path("quality").asInt()).isZero();
        assertThat(weights.path("platformYears").asInt()).isZero();
        assertThat(body.path("defaultWeights")).isEqualTo(weights);
        assertThat(body.path("weightsSource").asText()).isEqualTo("CONFIG");
        assertThat(body.path("weightsNote").asText()).contains("mabang.sourcing.weights");

        // 只按内部模拟交期排序：962(7天) < 1080236710938(9天) < 1055156460227(11天) < 1091495901844(13天)。
        List<String> order = new ArrayList<>();
        body.path("offers").forEach(card -> order.add(card.path("offer").path("offerId").asText()));
        assertThat(order).containsExactly(
                "962583634459", "1080236710938", "1055156460227", "1091495901844");
        JsonNode first = body.path("offers").get(0);
        assertThat(first.path("score").asDouble()).isEqualTo(100.0);
        assertThat(first.path("factors").toString()).contains("内部模拟交期 7 天");
        assertThat(first.path("factors").get(1).path("key").asText()).isEqualTo("LEAD_TIME");
        assertThat(first.path("factors").get(1).path("normalizedWeight").asDouble()).isEqualTo(100.0);
        assertThat(first.path("factors").get(1).path("contribution").asDouble()).isEqualTo(100.0);
        assertThat(body.path("recommendation").path("offerId").asText()).isEqualTo("962583634459");
        assertThat(body.path("recommendation").path("autoSelected").asBoolean()).isFalse();
        assertThat(body.path("confirmedSource").isNull()).isTrue();
        // 权重为 0 的可用因子仍展示真实值，但贡献为 0，不被当作缺失。
        for (JsonNode card : body.path("offers")) {
            for (JsonNode factor : card.path("factors")) {
                if ("LEAD_TIME".equals(factor.path("key").asText())) {
                    continue;
                }
                assertThat(factor.path("weight").asInt()).isZero();
                if (factor.path("available").asBoolean()) {
                    assertThat(factor.path("available").asBoolean()).isTrue();
                    assertThat(factor.path("score").isNumber()).isTrue();
                    assertThat(factor.path("contribution").asDouble()).isEqualTo(0.0);
                } else {
                    // 真实缺失字段（例如 1080236710938 的平台年限）仍显示缺失，不因权重为 0 而补值。
                    assertThat(factor.path("missing").asBoolean()).isTrue();
                    assertThat(factor.path("score").isNull()).isTrue();
                }
            }
        }
    }
}
