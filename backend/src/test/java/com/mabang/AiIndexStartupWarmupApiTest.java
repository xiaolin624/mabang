package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T2/T15：准备/启动流程预热 AI 索引。独立内存库 + 确定性替身，显式开启 warm-index-on-startup
 * （测试 profile 默认关闭），验证在第一个用户以图找货之前索引已经构建并缓存。
 */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-ai-warmup-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "mabang.ai.warm-index-on-startup=true"
})
class AiIndexStartupWarmupApiTest extends ApiTestSupport {

    private static final String MAIN_IMAGE = "/static/images/1688/962583634459.jpg";

    @Test
    void startup_warmup_builds_and_caches_index_before_first_user_image_search() {
        // 尚未发生任何以图找货请求：状态接口必须已报告 119/120 索引就绪。
        ResponseEntity<String> statusResponse = get("/api/ai/status", "op-owner");
        assertThat(statusResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode status = json(statusResponse);
        assertThat(status.path("available").asBoolean()).isTrue();
        assertThat(status.path("model").path("provider").asText()).isEqualTo("DETERMINISTIC_STANDIN");
        JsonNode indexBefore = status.path("index");
        assertThat(indexBefore.path("state").asText()).isEqualTo("READY");
        assertThat(indexBefore.path("cacheHit").asBoolean()).isTrue();
        assertThat(indexBefore.path("indexedOffers").asInt()).isEqualTo(119);
        assertThat(indexBefore.path("totalOffers").asInt()).isEqualTo(120);
        assertThat(indexBefore.path("skippedOffers").size()).isEqualTo(1);
        assertThat(indexBefore.path("skippedOffers").get(0).path("offerId").asText())
                .isEqualTo("1043822428588");

        // 首个用户查询直接复用已预热索引：不再懒建索引，响应明确 cacheHit=true。
        ResponseEntity<String> search = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "main-cup.jpg", "image/jpeg", classpathBytes(MAIN_IMAGE));
        assertThat(search.getStatusCode()).as("以图找货响应：%s", search.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(search);
        assertThat(body.path("index").path("state").asText()).isEqualTo("READY");
        assertThat(body.path("index").path("cacheHit").asBoolean()).isTrue();
        assertThat(body.path("index").path("indexedOffers").asInt()).isEqualTo(119);
        assertThat(body.path("index").path("totalOffers").asInt()).isEqualTo(120);
        assertThat(body.path("status").asText()).isEqualTo("RELIABLE_MATCH");
    }
}
