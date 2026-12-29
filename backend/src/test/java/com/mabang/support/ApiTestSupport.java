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
import java.nio.charset.StandardCharsets;
import java.util.Map;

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
}
