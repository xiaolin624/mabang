package com.mabang.common;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/**
 * 通用错误响应体。所有接口错误都使用同一结构。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(
        String code,
        String category,
        String message,
        String path,
        String timestamp,
        Map<String, Object> details) {

    public static ApiError of(ApiException exception, String path) {
        return new ApiError(
                exception.getCode(),
                exception.getCategory().name(),
                exception.getMessage(),
                path,
                TimeSupport.nowIso(),
                exception.getDetails());
    }
}
