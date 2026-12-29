package com.mabang.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * 演示时钟语义：默认使用 Asia/Shanghai 当前时刻；可通过 mabang.clock.fixed-date 固定日期，
 * 让测试/演示的“最近 7 个完整日”窗口可复现。相对日期都在读取时按本时钟计算，不落库会过期的日期。
 */
@Component
public class DemoClock {

    private final Clock clock;

    public DemoClock(@Value("${mabang.clock.fixed-date:}") String fixedDate) {
        ZoneId zone = TimeSupport.SHANGHAI;
        if (fixedDate != null && !fixedDate.isBlank()) {
            LocalDate date = LocalDate.parse(fixedDate.trim());
            this.clock = Clock.fixed(date.atStartOfDay(zone).toInstant(), zone);
        } else {
            this.clock = Clock.system(zone);
        }
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public OffsetDateTime now() {
        return OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    public ZoneId zone() {
        return clock.getZone();
    }
}
