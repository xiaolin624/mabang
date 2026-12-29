package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.OffsetDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1：健康状态与版本信息公开可读，用于启动验证。
 */
class HealthApiTest extends ApiTestSupport {

    @Test
    void health_is_public_and_reports_service_version_and_shanghai_time() {
        ResponseEntity<String> response = get("/api/health", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        assertThat(body.path("status").asText()).isEqualTo("UP");
        assertThat(body.path("service").asText()).isEqualTo("mabang");
        assertThat(body.path("version").asText()).isEqualTo("0.1.0");
        assertThat(body.path("time").asText()).endsWith("+08:00");
        // 时间可解析且与当前上海时间相差在 1 分钟内（独立于实现方式校验时间语义）
        OffsetDateTime reported = OffsetDateTime.parse(body.path("time").asText());
        OffsetDateTime now = OffsetDateTime.now(ZoneId.of("Asia/Shanghai"));
        assertThat(Math.abs(java.time.Duration.between(reported, now).toSeconds())).isLessThan(60);
    }
}
