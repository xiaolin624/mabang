package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1：五个演示操作人、服务端从操作人得到角色、老板和店铺只读。
 */
class IdentityApiTest extends ApiTestSupport {

    private List<JsonNode> operators() {
        ResponseEntity<String> response = get("/api/operators", null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<JsonNode> items = new ArrayList<>();
        json(response).path("items").forEach(items::add);
        return items;
    }

    private JsonNode operatorByRole(String role) {
        return operators().stream()
                .filter(item -> role.equals(item.path("role").asText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少角色 " + role));
    }

    @Test
    void operators_list_the_five_fixed_demo_identities_and_read_only_flags() {
        List<JsonNode> items = operators();

        assertThat(items).hasSize(5);
        assertThat(items).extracting(item -> item.path("role").asText())
                .containsExactly("OWNER", "PURCHASER", "WAREHOUSE", "FINANCE", "STORE");
        Map<String, Boolean> readOnly = new LinkedHashMap<>();
        items.forEach(item -> readOnly.put(item.path("role").asText(), item.path("readOnly").asBoolean()));
        assertThat(readOnly).containsExactly(
                Map.entry("OWNER", true),
                Map.entry("PURCHASER", false),
                Map.entry("WAREHOUSE", false),
                Map.entry("FINANCE", false),
                Map.entry("STORE", true));
        for (JsonNode item : items) {
            assertThat(item.path("id").asText()).isNotBlank();
            assertThat(item.path("name").asText()).isNotBlank();
            assertThat(item.path("roleLabel").asText()).isNotBlank();
        }
        assertThat(items).extracting(item -> item.path("roleLabel").asText())
                .containsExactly("老板", "采购", "仓库", "财务", "店铺");
    }

    @Test
    void me_derives_role_from_operator_on_server_and_ignores_client_supplied_role() {
        Map<String, String> spoofedRole = Map.of("X-Demo-Role", "OWNER", "X-Role", "OWNER");
        for (String role : List.of("OWNER", "PURCHASER", "WAREHOUSE", "FINANCE", "STORE")) {
            JsonNode operator = operatorByRole(role);

            ResponseEntity<String> response = send(org.springframework.http.HttpMethod.GET, "/api/me",
                    operator.path("id").asText(), spoofedRole, null);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode body = json(response);
            assertThat(body.path("role").asText()).isEqualTo(role);
            assertThat(body.path("operator").path("id").asText()).isEqualTo(operator.path("id").asText());
            assertThat(body.path("operator").path("role").asText()).isEqualTo(role);
            assertThat(body.path("readOnly").asBoolean()).isEqualTo(role.equals("OWNER") || role.equals("STORE"));
            assertThat(body.path("roleLabel").asText()).isEqualTo(operator.path("roleLabel").asText());
            assertThat(body.path("permissions").isArray()).isTrue();
        }
    }

    @Test
    void missing_operator_header_returns_401_authentication_error_with_chinese_message() {
        ResponseEntity<String> response = get("/api/me", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        JsonNode body = json(response);
        assertThat(body.path("code").asText()).isEqualTo("OPERATOR_REQUIRED");
        assertThat(body.path("category").asText()).isEqualTo("AUTHENTICATION");
        assertThat(body.path("message").asText()).contains("操作人").contains("X-Demo-Operator");
        assertThat(body.path("path").asText()).isEqualTo("/api/me");
        assertThat(body.path("timestamp").asText()).endsWith("+08:00");
    }

    @Test
    void unknown_operator_returns_401_with_identifiable_code_and_chinese_message() {
        ResponseEntity<String> response = get("/api/me", "op-does-not-exist");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        JsonNode body = json(response);
        assertThat(body.path("code").asText()).isEqualTo("UNKNOWN_OPERATOR");
        assertThat(body.path("category").asText()).isEqualTo("AUTHENTICATION");
        assertThat(body.path("message").asText()).contains("未知").contains("op-does-not-exist");
        assertThat(body.path("path").asText()).isEqualTo("/api/me");
    }
}
