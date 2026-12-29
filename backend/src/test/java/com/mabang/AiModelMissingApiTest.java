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

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T2：真实模型提供方在模型目录缺失时必须显式报错（503 + 中文说明），不加载模型、不返回假候选。
 * 使用不存在的模型目录，不会加载 190MB 真实权重，也不访问网络。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"mabang.ai.provider=chinese-clip",
                "mabang.ai.model-dir=./target/does-not-exist-mabang-model"})
@ActiveProfiles("test")
class AiModelMissingApiTest {

    private static final String OPERATOR_HEADER = "X-Demo-Operator";
    private static final String MAIN_IMAGE = "/static/images/1688/962583634459.jpg";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void missing_model_returns_503_ai_model_unavailable_and_status_explains_recovery_without_candidates()
            throws Exception {
        ResponseEntity<String> statusResponse = rest.exchange(
                URI.create("http://localhost:" + port + "/api/ai/status"), HttpMethod.GET,
                new HttpEntity<>(operatorHeaders("op-owner")), String.class);
        assertThat(statusResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode status = json(statusResponse);
        assertThat(status.path("available").asBoolean()).isFalse();
        assertThat(status.path("unavailableCode").asText()).isEqualTo("AI_MODEL_UNAVAILABLE");
        assertThat(status.path("unavailableMessage").asText())
                .contains("模型不可用").contains("prepare:ai-model").contains("MABANG_AI_MODEL_DIR")
                .contains("未返回任何候选");
        assertThat(status.path("provider").asText()).isEqualTo("CHINESE_CLIP");
        assertThat(status.path("model").path("providerLabel").asText()).contains("Chinese-CLIP");
        assertThat(status.path("model").path("modelRevision").asText())
                .isEqualTo("f26904860903e70e050b8f48255e5f48401816e9");
        assertThat(status.path("model").path("license").asText()).contains("MIT");
        assertThat(status.path("model").path("weightsInRepo").asBoolean()).isFalse();
        assertThat(status.path("threshold").asDouble()).isEqualTo(0.90);
        assertThat(status.has("skus")).isFalse();
        assertThat(status.has("offers")).isFalse();

        ResponseEntity<String> response = postMultipart("op-purchaser", "image", "main-cup.jpg",
                "image/jpeg", classpathBytes(MAIN_IMAGE));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        JsonNode body = json(response);
        assertThat(body.path("code").asText()).isEqualTo("AI_MODEL_UNAVAILABLE");
        assertThat(body.path("category").asText()).isEqualTo("UNAVAILABLE");
        assertThat(body.path("message").asText()).contains("模型不可用").contains("未返回任何候选");
        assertThat(body.path("path").asText()).isEqualTo("/api/ai/image-search");
        assertThat(body.path("timestamp").asText()).endsWith("+08:00");
        assertThat(body.has("skus")).isFalse();
        assertThat(body.has("offers")).isFalse();
        assertThat(body.toString()).doesNotContain("org.springframework").doesNotContain("java.lang.")
                .doesNotContain("Exception");
    }

    private HttpHeaders operatorHeaders(String operator) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(OPERATOR_HEADER, operator);
        return headers;
    }

    private JsonNode json(ResponseEntity<String> response) throws Exception {
        return objectMapper.readTree(response.getBody());
    }

    private byte[] classpathBytes(String path) throws Exception {
        try (InputStream input = getClass().getResourceAsStream(path)) {
            if (input == null) {
                throw new AssertionError("classpath 缺少 " + path);
            }
            return input.readAllBytes();
        }
    }

    private ResponseEntity<String> postMultipart(String operatorId, String fieldName, String filename,
                                                 String contentType, byte[] bytes) throws Exception {
        String boundary = "----MabangBoundary" + UUID.randomUUID();
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + fieldName
                + "\"; filename=\"" + filename + "\"\r\nContent-Type: " + contentType + "\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.writeBytes(bytes);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/ai/image-search"))
                .header(OPERATOR_HEADER, operatorId)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        HttpResponse<String> response = HttpClient.newHttpClient()
                .send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return ResponseEntity.status(response.statusCode()).body(response.body());
    }
}
