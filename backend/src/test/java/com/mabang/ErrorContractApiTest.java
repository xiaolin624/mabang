package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1：通用错误响应契约——未知资源 404、统一字段、中文说明、不泄露堆栈。
 */
class ErrorContractApiTest extends ApiTestSupport {

    @Test
    void unknown_api_resource_returns_404_with_unified_error_body_and_no_internal_details() {
        ResponseEntity<String> response = get("/api/does-not-exist", "op-owner");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        JsonNode body = json(response);
        assertThat(body.path("code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(body.path("category").asText()).isEqualTo("NOT_FOUND");
        assertThat(body.path("message").asText()).contains("未找到请求的资源").contains("/api/does-not-exist");
        assertThat(body.path("path").asText()).isEqualTo("/api/does-not-exist");
        assertThat(body.path("timestamp").asText()).endsWith("+08:00");
        assertThat(body.has("trace")).isFalse();
        assertThat(body.has("exception")).isFalse();
        assertThat(body.toString()).doesNotContain("org.springframework").doesNotContain("java.lang.");
    }

    @Test
    void missing_operator_on_unknown_api_resource_still_reports_401_authentication_first() {
        ResponseEntity<String> response = get("/api/does-not-exist", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        JsonNode body = json(response);
        assertThat(body.path("code").asText()).isEqualTo("OPERATOR_REQUIRED");
        assertThat(body.path("category").asText()).isEqualTo("AUTHENTICATION");
    }
}
