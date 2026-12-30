package com.mabang.common;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * 时间语义：内部统一使用 Asia/Shanghai（+08:00），接口返回带偏移量的 ISO-8601 字符串。
 */
public final class TimeSupport {

    public static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    public static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private TimeSupport() {
    }

    public static OffsetDateTime now() {
        return OffsetDateTime.now(SHANGHAI).truncatedTo(ChronoUnit.MILLIS);
    }

    public static String nowIso() {
        return ISO.format(now());
    }

    public static String format(OffsetDateTime value) {
        return value == null ? null : ISO.format(value);
    }
}
