package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T5：采购单创建后 T4 补货建议按真实服务端计算变化（incomingNotAccepted 不再固定为 0）。
 * 独立内存库，避免影响 T1–T4 的共享测试数据。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t5-replenishment-link-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class PurchaseOrderReplenishmentLinkApiTest extends ApiTestSupport {

    private static final String MAIN_SKU = "SKU-0001";
    private static final String MAIN_OFFER = "962583634459";

    private JsonNode suggestion() {
        ResponseEntity<String> response = get("/api/replenishment/suggestions/SKU-0001", "op-purchaser");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    @Test
    @Order(1)
    void creating_purchase_order_updates_incoming_not_accepted_and_suggestion_from_server_side_calculation() {
        // 初始：没有采购单，已采购未验收入库 0，建议 100。
        JsonNode before = suggestion();
        assertThat(before.path("inputs").path("incomingNotAccepted").asInt()).isZero();
        assertThat(before.path("suggestion").asInt()).isEqualTo(100);
        assertThat(before.path("effectiveQuantity").asInt()).isEqualTo(100);
        assertThat(before.path("formulaExpanded").asText())
                .isEqualTo("max(0, ceil(5.00 ×（7 + 13）− 0 − 0)) = 100");

        ResponseEntity<String> confirm = send(HttpMethod.POST, "/api/sourcing/skus/SKU-0001/confirm",
                "op-purchaser", null, "{\"offerId\":\"" + MAIN_OFFER + "\"}");
        assertThat(confirm.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 创建主场景采购单 100（深圳 50 / 义乌 50）。
        String body = "{\"lines\":[{\"skuCode\":\"SKU-0001\",\"offerId\":\"962583634459\",\"quantity\":100,"
                + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":50},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":50}]}]}";
        ResponseEntity<String> create = send(HttpMethod.POST, "/api/purchase-orders", "op-purchaser", null, body);
        assertThat(create.getStatusCode()).as("创建采购单：%s", create.getBody()).isEqualTo(HttpStatus.OK);

        // 已采购未验收入库数量变为 100（服务端按未关闭采购行的下单数量计算），补货建议变为 0。
        JsonNode after = suggestion();
        assertThat(after.path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(100);
        assertThat(after.path("suggestion").asInt()).isZero();
        assertThat(after.path("effectiveQuantity").asInt()).isZero();
        assertThat(after.path("needsReplenishment").asBoolean()).isFalse();
        assertThat(after.path("alertLabel").asText()).isEqualTo("无需补货");
        assertThat(after.path("formulaExpanded").asText())
                .isEqualTo("max(0, ceil(5.00 ×（7 + 13）− 0 − 100)) = 0");
        // 其他输入不变：销量、交期、覆盖天数、可卖库存仍为原值。
        assertThat(after.path("inputs").path("salesTotal").asInt()).isEqualTo(35);
        assertThat(after.path("inputs").path("averageDailySales").asText()).isEqualTo("5.00");
        assertThat(after.path("inputs").path("leadTimeDays").asInt()).isEqualTo(7);
        assertThat(after.path("inputs").path("coverageDays").asInt()).isEqualTo(13);
        assertThat(after.path("inputs").path("sellableStock").asInt()).isZero();
        assertThat(after.path("inputs").path("targetInventory").asInt()).isEqualTo(100);
        assertThat(after.path("notes").path("incoming").asText())
                .contains("未关闭采购单").contains("未关闭采购行").contains("只由服务端计算")
                .doesNotContain("按 0 计");

        // 采购单创建不产生库存或平台/财务记录：店铺保持断货、可卖 0、无恢复事件。
        JsonNode store = json(get("/api/store/overview", "op-store"));
        assertThat(store.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(store.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(store.path("inventory").path("statusLabel").asText()).isEqualTo("断货");
        assertThat(store.path("recoveryEvents")).isEmpty();

        JsonNode auditPage = json(get("/api/audit-events", "op-owner",
                java.util.Map.of("page", "1", "size", "100")));
        List<String> businessActions = new java.util.ArrayList<>();
        auditPage.path("items").forEach(item -> businessActions.add(item.path("action").asText()));
        assertThat(businessActions).contains("PURCHASE_ORDER_CREATED");
        assertThat(businessActions).noneMatch(action -> action.matches(
                ".*(PLATFORM_ORDER|PREPAYMENT|SHIPMENT|RECEIPT|ACCEPTANCE|LISTING|REFUND|FINANCE).*"));
    }

    @Test
    @Order(2)
    void second_order_quantity_is_checked_against_server_side_effective_quantity_not_client_submission() {
        // 已有一张 100 的采购单后建议为 0、生效数量为 0：再次创建 100 被 422 拒绝，不会重复采购。
        String body = "{\"lines\":[{\"skuCode\":\"SKU-0001\",\"offerId\":\"962583634459\",\"quantity\":100,"
                + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":50},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":50}]}]}";
        ResponseEntity<String> mismatch = send(HttpMethod.POST, "/api/purchase-orders", "op-purchaser", null, body);
        assertThat(mismatch.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(mismatch).path("category").asText()).isEqualTo("INPUT");
        assertThat(json(mismatch).path("code").asText()).isEqualTo("REPLENISHMENT_QUANTITY_MISMATCH");

        // 客户端试图提交 incomingNotAccepted 结果不能被接受。
        String withClientResult = "{\"incomingNotAccepted\":0,\"lines\":[{\"skuCode\":\"SKU-0001\","
                + "\"offerId\":\"962583634459\",\"quantity\":100,\"allocations\":["
                + "{\"warehouseId\":\"WH-SZ\",\"quantity\":50},{\"warehouseId\":\"WH-YW\",\"quantity\":50}]}]}";
        ResponseEntity<String> rejected = send(HttpMethod.POST, "/api/purchase-orders", "op-purchaser", null,
                withClientResult);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(rejected).path("code").asText()).isEqualTo("CLIENT_RESULT_NOT_ACCEPTED");

        // 直接读取补货建议仍是服务端计算的 100 与建议 0。
        JsonNode after = suggestion();
        assertThat(after.path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(100);
        assertThat(after.path("suggestion").asInt()).isZero();
    }
}
