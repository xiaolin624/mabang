package com.mabang.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.UUID;

/**
 * HTTP API 接缝测试基座：真实 Spring Boot 上下文、真实 Flyway 迁移、内存 H2、真实领域服务。
 * 业务断言只读公开 HTTP 响应，不直接查询数据库、不 mock 内部服务。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class ApiTestSupport {

    public static final String OPERATOR_HEADER = "X-Demo-Operator";

    @LocalServerPort
    protected int port;

    @Autowired
    protected TestRestTemplate rest;

    @Autowired
    protected ObjectMapper objectMapper;

    protected URI uri(String path, Map<String, String> query) {
        UriComponentsBuilder builder = UriComponentsBuilder
                .fromUriString("http://localhost:" + port + path);
        if (query != null) {
            query.forEach(builder::queryParam);
        }
        return builder.encode(StandardCharsets.UTF_8).build().toUri();
    }

    protected ResponseEntity<String> get(String path, String operatorId) {
        return get(path, operatorId, null);
    }

    protected ResponseEntity<String> get(String path, String operatorId, Map<String, String> query) {
        HttpHeaders headers = new HttpHeaders();
        if (operatorId != null) {
            headers.set(OPERATOR_HEADER, operatorId);
        }
        return rest.exchange(uri(path, query), HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    protected ResponseEntity<String> send(HttpMethod method, String path, String operatorId,
                                          Map<String, String> extraHeaders, String body) {
        HttpHeaders headers = new HttpHeaders();
        if (operatorId != null) {
            headers.set(OPERATOR_HEADER, operatorId);
        }
        if (extraHeaders != null) {
            extraHeaders.forEach(headers::set);
        }
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return rest.exchange(uri(path, null), method, new HttpEntity<>(body, headers), String.class);
    }

    protected JsonNode json(ResponseEntity<String> response) {
        try {
            return objectMapper.readTree(response.getBody());
        } catch (Exception error) {
            throw new AssertionError("响应不是合法 JSON: " + response.getBody(), error);
        }
    }

    /** 通过公开 HTTP multipart 接口上传文件字节；不触碰任何内部服务或数据库。 */
    protected ResponseEntity<String> postMultipart(String path, String operatorId, String fieldName,
                                                   String filename, String contentType, byte[] bytes) {
        try {
            String boundary = "----MabangBoundary" + UUID.randomUUID();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            String partHead = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + filename + "\"\r\n"
                    + "Content-Type: " + contentType + "\r\n\r\n";
            body.writeBytes(partHead.getBytes(StandardCharsets.UTF_8));
            body.writeBytes(bytes);
            body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path, null))
                    .version(HttpClient.Version.HTTP_1_1)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
            if (operatorId != null) {
                builder.header(OPERATOR_HEADER, operatorId);
            }
            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return ResponseEntity.status(response.statusCode()).body(response.body());
        } catch (Exception error) {
            throw new AssertionError("multipart HTTP 请求失败：" + path, error);
        }
    }

    protected byte[] classpathBytes(String path) {
        try (InputStream input = getClass().getResourceAsStream(path)) {
            if (input == null) {
                throw new AssertionError("classpath 中缺少测试资源：" + path);
            }
            return input.readAllBytes();
        } catch (java.io.IOException error) {
            throw new AssertionError("读取测试资源失败：" + path, error);
        }
    }
}
