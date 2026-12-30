package com.mabang.common;

import org.springframework.http.HttpStatus;

import java.util.Map;

/**
 * 统一业务/接口异常：HTTP 状态 + 可识别错误代码 + 错误大类 + 中文说明 + 可选细节。
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final ErrorCategory category;
    private final String code;
    private final transient Map<String, Object> details;

    public ApiException(HttpStatus status, ErrorCategory category, String code, String message,
                        Map<String, Object> details) {
        super(message);
        this.status = status;
        this.category = category;
        this.code = code;
        this.details = details;
    }

    public static ApiException unauthorized(String code, String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCategory.AUTHENTICATION, code, message, null);
    }

    public static ApiException forbidden(String message) {
        return new ApiException(HttpStatus.FORBIDDEN, ErrorCategory.PERMISSION, "PERMISSION_DENIED", message, null);
    }

    public static ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCategory.NOT_FOUND, "RESOURCE_NOT_FOUND", message, null);
    }

    public static ApiException invalidParameter(String message) {
        return invalidParameter(message, null);
    }

    public static ApiException invalidParameter(String message, Map<String, Object> details) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCategory.INPUT, "INVALID_PARAMETER", message, details);
    }

    /** 带可识别错误代码的输入错误（422 / INPUT），用于区分具体字段校验失败。 */
    public static ApiException input(String code, String message, Map<String, Object> details) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCategory.INPUT, code, message, details);
    }

    public static ApiException businessState(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, ErrorCategory.BUSINESS_STATE, code, message, null);
    }

    public static ApiException serviceUnavailable(String code, String message, Map<String, Object> details) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCategory.UNAVAILABLE, code, message, details);
    }

    public static ApiException serviceUnavailable(String code, String message) {
        return serviceUnavailable(code, message, null);
    }

    public static ApiException input(String code, String message) {
        return input(code, message, null);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public ErrorCategory getCategory() {
        return category;
    }

    public String getCode() {
        return code;
    }

    public Map<String, Object> getDetails() {
        return details;
    }
}
