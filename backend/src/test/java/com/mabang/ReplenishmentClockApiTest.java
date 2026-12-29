package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T4：演示时钟语义——“最近 7 个完整日”按 Asia/Shanghai 当日动态解析，可通过固定日期在测试/演示中复现。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "mabang.clock.fixed-date=2026-12-29")
class ReplenishmentClockApiTest extends ApiTestSupport {

    @Test
    void sales_window_is_the_seven_complete_days_before_the_configured_demo_date() {
        ResponseEntity<String> storeResponse = get("/api/store/overview", "op-store");
        assertThat(storeResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode store = json(storeResponse);
        assertThat(store.path("asOfDate").asText()).isEqualTo("2026-12-29");
        assertThat(store.path("sales").path("fromDate").asText()).isEqualTo("2026-12-22");
        assertThat(store.path("sales").path("toDate").asText()).isEqualTo("2026-12-28");
        JsonNode history = store.path("sales").path("history");
        assertThat(history).hasSize(7);
        assertThat(history.get(0).path("date").asText()).isEqualTo("2026-12-22");
        assertThat(history.get(6).path("date").asText()).isEqualTo("2026-12-28");
        assertThat(history.get(0).path("dayOffset").asInt()).isEqualTo(7);
        assertThat(history.get(6).path("dayOffset").asInt()).isEqualTo(1);

        ResponseEntity<String> suggestionResponse =
                get("/api/replenishment/suggestions/SKU-0001", "op-purchaser");
        assertThat(suggestionResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode suggestion = json(suggestionResponse);
        assertThat(suggestion.path("asOfDate").asText()).isEqualTo("2026-12-29");
        assertThat(suggestion.path("salesWindow").path("fromDate").asText()).isEqualTo("2026-12-22");
        assertThat(suggestion.path("salesWindow").path("toDate").asText()).isEqualTo("2026-12-28");
        assertThat(suggestion.path("suggestion").asInt()).isEqualTo(100);
    }
}
