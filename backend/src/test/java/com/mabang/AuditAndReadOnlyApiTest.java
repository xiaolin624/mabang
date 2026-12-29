package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1：老板与店铺只读，任何写请求被服务端拒绝并进入审计；审计事件可查询、可区分操作人与角色。
 */
class AuditAndReadOnlyApiTest extends ApiTestSupport {

    private ResponseEntity<String> writeProbe(String method, String path, String operator) {
        return send(HttpMethod.valueOf(method), path, operator, null, "{}");
    }

    @Test
    void owner_and_store_write_attempts_are_rejected_with_403_and_recorded_as_audit_events() {
        for (String operator : List.of("op-owner", "op-store")) {
            String probePath = "/api/catalog/write-probe/" + UUID.randomUUID();
            ResponseEntity<String> response = writeProbe("POST", probePath, operator);

            assertThat(response.getStatusCode()).as("角色 %s 的写请求", operator).isEqualTo(HttpStatus.FORBIDDEN);
            JsonNode error = json(response);
            assertThat(error.path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(error.path("category").asText()).isEqualTo("PERMISSION");
            assertThat(error.path("message").asText()).contains("只读").containsPattern("[\\u4e00-\\u9fa5]");
            assertThat(error.path("path").asText()).isEqualTo(probePath);
            assertThat(error.path("timestamp").asText()).endsWith("+08:00");

            ResponseEntity<String> auditResponse = get("/api/audit-events", "op-owner", Map.of("size", "100"));
            assertThat(auditResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode audit = json(auditResponse);
            JsonNode recorded = null;
            for (JsonNode item : audit.path("items")) {
                if (("POST " + probePath).equals(item.path("objectId").asText())) {
                    recorded = item;
                    break;
                }
            }
            assertThat(recorded).as("写操作被拒绝后应写入审计事件").isNotNull();
            assertThat(recorded.path("action").asText()).isEqualTo("PERMISSION_DENIED_WRITE");
            assertThat(recorded.path("objectType").asText()).isEqualTo("API_REQUEST");
            assertThat(recorded.path("operator").path("id").asText()).isEqualTo(operator);
            assertThat(recorded.path("operator").path("role").asText())
                    .isEqualTo(operator.equals("op-owner") ? "OWNER" : "STORE");
            assertThat(recorded.path("operator").path("roleLabel").asText())
                    .isEqualTo(operator.equals("op-owner") ? "老板" : "店铺");
            assertThat(recorded.path("operator").path("name").asText()).isNotBlank();
            assertThat(recorded.path("occurredAt").asText()).endsWith("+08:00");
            assertThat(recorded.path("summary").asText()).contains("只读").containsPattern("[\\u4e00-\\u9fa5]");
            assertThat(recorded.path("details").path("method").asText()).isEqualTo("POST");
            assertThat(recorded.path("details").path("path").asText()).isEqualTo(probePath);
            assertThat(recorded.path("source").asText()).isEqualTo("SERVER_POLICY");
            assertThat(recorded.path("id").asLong()).isPositive();
        }
    }

    @Test
    void purchaser_warehouse_and_finance_pass_the_authorization_guard() {
        for (String operator : List.of("op-purchaser", "op-warehouse", "op-finance")) {
            String probePath = "/api/catalog/write-probe/" + UUID.randomUUID();
            ResponseEntity<String> response = writeProbe("POST", probePath, operator);

            // 写权限守卫通过后，T1 尚无写接口，因此得到正常的“未知资源”404，而不是权限 403。
            assertThat(response.getStatusCode()).as("角色 %s 不应被只读守卫拒绝", operator)
                    .isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(json(response).path("code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
        }
    }

    @Test
    void audit_events_are_paginated_newest_first_and_require_operator_identity() {
        ResponseEntity<String> unauthorized = get("/api/audit-events", null);
        assertThat(unauthorized.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(json(unauthorized).path("code").asText()).isEqualTo("OPERATOR_REQUIRED");

        // 制造三条审计事件，确认按时间/ID 倒序
        String prefix = "/api/catalog/audit-order/" + UUID.randomUUID();
        for (int i = 0; i < 3; i += 1) {
            writeProbe("PUT", prefix + "-" + i, "op-owner");
        }

        ResponseEntity<String> response = get("/api/audit-events", "op-finance", Map.of("page", "1", "size", "2"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        assertThat(body.path("page").asInt()).isEqualTo(1);
        assertThat(body.path("size").asInt()).isEqualTo(2);
        assertThat(body.path("items").size()).isEqualTo(2);
        long total = body.path("total").asLong();
        assertThat(total).isGreaterThanOrEqualTo(3);
        assertThat(body.path("totalPages").asInt()).isEqualTo((int) ((total + 1) / 2));
        JsonNode first = body.path("items").get(0);
        JsonNode second = body.path("items").get(1);
        assertThat(first.path("objectId").asText()).isEqualTo("PUT " + prefix + "-2");
        assertThat(second.path("objectId").asText()).isEqualTo("PUT " + prefix + "-1");
        assertThat(first.path("id").asLong()).isGreaterThan(second.path("id").asLong());

        JsonNode beyond = json(get("/api/audit-events", "op-owner", Map.of("page", "9999", "size", "20")));
        assertThat(beyond.path("items").size()).isZero();

        ResponseEntity<String> invalid = get("/api/audit-events", "op-owner", Map.of("size", "0"));
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(invalid).path("code").asText()).isEqualTo("INVALID_PARAMETER");
        assertThat(json(invalid).path("category").asText()).isEqualTo("INPUT");
    }

    @Test
    void wrong_method_on_known_endpoint_returns_405_for_writable_role_and_403_for_read_only_role() {
        ResponseEntity<String> purchaser = writeProbe("DELETE", "/api/catalog/skus/SKU-0001", "op-purchaser");
        assertThat(purchaser.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        JsonNode body = json(purchaser);
        assertThat(body.path("code").asText()).isEqualTo("METHOD_NOT_ALLOWED");
        assertThat(body.path("category").asText()).isEqualTo("METHOD_NOT_ALLOWED");
        assertThat(body.path("message").asText()).contains("DELETE");

        ResponseEntity<String> owner = writeProbe("DELETE", "/api/catalog/skus/SKU-0001", "op-owner");
        assertThat(owner.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(json(owner).path("code").asText()).isEqualTo("PERMISSION_DENIED");
    }
}
