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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T2：模型文件大小/SHA-256 与固定清单不一致时必须显式报错（503 + 中文说明），不加载模型、不返回假候选。
 * 使用临时目录中的伪造模型文件，不会加载真实权重。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AiModelIntegrityApiTest {

    private static final String OPERATOR_HEADER = "X-Demo-Operator";
    private static final String MAIN_IMAGE = "/static/images/1688/962583634459.jpg";
    private static Path modelDir;

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void modelProperties(DynamicPropertyRegistry registry) {
        try {
            modelDir = Files.createTempDirectory("mabang-ai-tampered-model");
            Files.writeString(modelDir.resolve("model_quantized.onnx"), "this-is-not-the-pinned-model");
        } catch (Exception error) {
            throw new IllegalStateException("无法准备篡改模型测试目录", error);
        }
        registry.add("mabang.ai.provider", () -> "chinese-clip");
        registry.add("mabang.ai.model-dir", () -> modelDir.toString());
    }

    @Test
    void size_or_hash_mismatch_returns_503_ai_model_integrity_failed_without_loading_or_candidates()
            throws Exception {
        ResponseEntity<String> statusResponse = rest.exchange(
                URI.create("http://localhost:" + port + "/api/ai/status"), HttpMethod.GET,
                new HttpEntity<>(operatorHeaders("op-owner")), String.class);
        assertThat(statusResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode status = json(statusResponse);
        assertThat(status.path("available").asBoolean()).isFalse();
        assertThat(status.path("unavailableCode").asText()).isEqualTo("AI_MODEL_INTEGRITY_FAILED");
        assertThat(status.path("unavailableMessage").asText())
                .contains("模型校验失败").contains("model_quantized.onnx").contains("未加载模型")
                .contains("未返回任何候选");
        assertThat(status.path("provider").asText()).isEqualTo("CHINESE_CLIP");
        assertThat(status.has("skus")).isFalse();

        ResponseEntity<String> response = postMultipart("op-purchaser", "image", "main-cup.jpg",
                "image/jpeg", classpathBytes(MAIN_IMAGE));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        JsonNode body = json(response);
        assertThat(body.path("code").asText()).isEqualTo("AI_MODEL_INTEGRITY_FAILED");
        assertThat(body.path("category").asText()).isEqualTo("UNAVAILABLE");
        assertThat(body.path("message").asText()).contains("模型校验失败").contains("未返回任何候选");
        assertThat(body.has("skus")).isFalse();
        assertThat(body.has("offers")).isFalse();
        assertThat(body.toString()).doesNotContain("org.springframework").doesNotContain("java.lang.");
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
