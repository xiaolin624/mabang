package com.mabang.common;

/**
 * 错误大类：权限、输入、业务状态等可区分，供前端和调用方稳定处理。
 */
public enum ErrorCategory {
    AUTHENTICATION,
    PERMISSION,
    NOT_FOUND,
    METHOD_NOT_ALLOWED,
    INPUT,
    BUSINESS_STATE,
    UNAVAILABLE,
    INTERNAL
}
