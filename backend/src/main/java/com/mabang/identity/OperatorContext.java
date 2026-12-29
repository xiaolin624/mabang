package com.mabang.identity;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 单次请求的服务端操作人上下文，由 OperatorContextFilter 解析请求头后写入。
 */
public record OperatorContext(DemoOperator operator) {

    public static final String REQUEST_ATTRIBUTE = OperatorContext.class.getName();

    public Role role() {
        return operator.role();
    }

    public static OperatorContext require(HttpServletRequest request) {
        Object value = request.getAttribute(REQUEST_ATTRIBUTE);
        if (value instanceof OperatorContext context) {
            return context;
        }
        throw new IllegalStateException("请求缺少操作人上下文：应已由 OperatorContextFilter 注入");
    }
}
