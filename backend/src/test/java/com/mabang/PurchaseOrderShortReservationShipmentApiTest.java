package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T11 后续修复：待处理（PENDING）SHORT 预占后，新增供应商发货声明不得占用预留给 PENDING SHORT 的数量；
 * 未被预占的余量仍可正常发货，处理 PENDING SHORT 后预占转为已取消未发。
 * HTTP API 接缝：真实 Spring 上下文、内存 H2，只读公开 HTTP 响应断言。
 */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t11-short-reservation-shipment-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class PurchaseOrderShortReservationShipmentApiTest extends ApiTestSupport {

    private static final String ORDERS_PATH = "/api/purchase-orders";
    private static final String FINANCE_PATH = "/api/finance/purchase-orders";

    private ResponseEntity<String> confirmSource(String skuCode, String offerId) {
        return send(HttpMethod.POST, "/api/sourcing/skus/" + skuCode + "/confirm", "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\"}");
    }

    private ResponseEntity<String> create(String operator, String body) {
        return send(HttpMethod.POST, ORDERS_PATH, operator, null, body);
    }

    private ResponseEntity<String> simulate(String operator, String purchaseOrderId) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/simulate-order", operator, null, "{}");
    }

    private ResponseEntity<String> pull(String operator, String purchaseOrderId) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/pull-order", operator, null, "{}");
    }

    private ResponseEntity<String> ship(String operator, String purchaseOrderId, String body) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/shipments", operator, null, body);
    }

    private ResponseEntity<String> createShort(String operator, String purchaseOrderId, String body) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/discrepancies", operator, null, body);
    }

    private ResponseEntity<String> process(String operator, String purchaseOrderId, String discrepancyId,
                                           String body) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/discrepancies/" + discrepancyId
                + "/process", operator, null, body);
    }

    private String shipmentBody(long lineId, String warehouseId, int quantity) {
        return "{\"lineId\":" + lineId + ",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}";
    }

    private JsonNode detail(String purchaseOrderId, String operator) {
        ResponseEntity<String> response = get(ORDERS_PATH + "/" + purchaseOrderId, operator);
        assertThat(response.getStatusCode()).as("GET 采购单 %s：%s", purchaseOrderId, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode financeDetail(String operator, String purchaseOrderId) {
        ResponseEntity<String> response = get(FINANCE_PATH + "/" + purchaseOrderId, operator);
        assertThat(response.getStatusCode()).as("GET 财务采购单视图：%s", response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private List<JsonNode> allAuditEvents() {
        List<JsonNode> all = new ArrayList<>();
        int page = 1;
        while (true) {
            ResponseEntity<String> response = get("/api/audit-events", "op-owner",
                    Map.of("page", String.valueOf(page), "size", "100"));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode body = json(response);
            body.path("items").forEach(all::add);
            if (page >= body.path("totalPages").asInt()) {
                break;
            }
            page += 1;
        }
        return all;
    }

    private long auditCount(String action) {
        return allAuditEvents().stream()
                .filter(item -> action.equals(item.path("action").asText()))
                .count();
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> items = new ArrayList<>();
        array.forEach(items::add);
        return items;
    }

    private void assertError(ResponseEntity<String> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).as("错误响应：%s", response.getBody()).isEqualTo(status);
        assertThat(json(response).path("code").asText()).isEqualTo(code);
        assertThat(json(response).path("message").asText()).isNotBlank();
    }

    @Test
    void pending_short_reserves_part_of_unshipped_and_blocks_new_shipment_but_allows_unreserved_remainder() {
        assertThat(confirmSource("SKU-0007", "867078101893").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> createResponse = create("op-purchaser",
                "{\"lines\":[{\"skuCode\":\"SKU-0007\",\"offerId\":\"867078101893\",\"quantity\":10,"
                        + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":10}]}]}");
        assertThat(createResponse.getStatusCode()).as("创建采购单：%s", createResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        long lineId = json(createResponse).path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 5)).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // 发货 5 后未发余量 5；创建 PENDING SHORT 3：待处理预占 3，可创建/可发货余量 2，未发余量仍为 5。
        ResponseEntity<String> short3 = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":3}");
        assertThat(short3.getStatusCode()).as("创建 SHORT 3：%s", short3.getBody()).isEqualTo(HttpStatus.OK);
        String shortId = json(short3).path("discrepancy").path("discrepancyId").asText();
        JsonNode afterShort = detail("PO-0001", "op-owner");
        assertThat(afterShort.path("shortReservation").path("pendingShortQuantity").asInt()).isEqualTo(3);
        assertThat(afterShort.path("shortReservation").path("availableToCreateShortQuantity").asInt()).isEqualTo(2);
        assertThat(afterShort.path("shortReservation").path("availableToShipQuantity").asInt()).isEqualTo(2);
        assertThat(afterShort.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(afterShort.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(afterShort.path("notes").path("shortReservation").asText())
                .contains("PENDING").contains("不是已取消未发");

        // 请求发货 3（超过可发货余量 2，会把预留给 PENDING SHORT 的数量发走）被拒绝且无批次/审计副作用。
        ResponseEntity<String> blocked = ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 3));
        assertError(blocked, HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_RESERVED_BY_PENDING_SHORT");
        assertThat(json(blocked).path("message").asText())
                .contains("待处理").contains("预占").contains("可继续发货余量 2").contains("不是已取消未发");
        JsonNode afterBlocked = detail("PO-0001", "op-owner");
        assertThat(list(afterBlocked.path("shipmentBatches"))).hasSize(1);
        assertThat(afterBlocked.path("shipmentSummary").path("declaredShippedQuantity").asInt()).isEqualTo(5);
        assertThat(afterBlocked.path("shipmentSummary").path("unshippedRemainingQuantity").asInt()).isEqualTo(5);
        assertThat(afterBlocked.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isTrue();
        assertThat(auditCount("SIMULATED_SUPPLIER_SHIPMENT_DECLARED")).isEqualTo(1);

        // 未被预占的余量 2 仍可发货：累计声明发货 7、未发余量 3、待处理预占 3、可发货余量 0。
        ResponseEntity<String> allowed = ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 2));
        assertThat(allowed.getStatusCode()).as("发未被预占的余量 2：%s", allowed.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode afterAllowed = detail("PO-0001", "op-owner");
        assertThat(afterAllowed.path("shipmentSummary").path("declaredShippedQuantity").asInt()).isEqualTo(7);
        assertThat(afterAllowed.path("shipmentSummary").path("unshippedRemainingQuantity").asInt()).isEqualTo(3);
        assertThat(afterAllowed.path("shortReservation").path("pendingShortQuantity").asInt()).isEqualTo(3);
        assertThat(afterAllowed.path("shortReservation").path("availableToShipQuantity").asInt()).isZero();
        assertThat(afterAllowed.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(afterAllowed.path("fulfillmentBoundary").path("reason").asText())
                .contains("待处理").contains("预占").contains("可继续发货余量 0");
        assertThat(afterAllowed.path("lines").get(0).path("allocations").get(0)
                .path("shippableRemainingQuantity").asInt()).isEqualTo(3);
        assertThat(auditCount("SIMULATED_SUPPLIER_SHIPMENT_DECLARED")).isEqualTo(2);

        // 已无未被预占的余量：再发货 1 被预占规则拒绝（仓配余量 3 仍足够）。
        assertError(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 1)),
                HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_RESERVED_BY_PENDING_SHORT");
        assertThat(list(detail("PO-0001", "op-owner").path("shipmentBatches"))).hasSize(2);
        assertThat(auditCount("SIMULATED_SUPPLIER_SHIPMENT_DECLARED")).isEqualTo(2);

        // 累计预占 3 = 未发余量 3：再创建 SHORT 1 被拒绝，无新差异/审计。
        assertError(createShort("op-purchaser", "PO-0001", "{\"lineId\":" + lineId + ",\"quantity\":1}"),
                HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_RESERVED_BY_PENDING_SHORT");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).hasSize(1);
        assertThat(auditCount("SHORT_DISCREPANCY_CREATED")).isEqualTo(1);

        // 处理 PENDING SHORT 3：预占 3→0 转为已取消未发 0→3；未发余量 3→0；不重复取消、不双重计数。
        ResponseEntity<String> processed = process("op-purchaser", "PO-0001", shortId,
                "{\"processingType\":\"REFUND_NO_REPLACEMENT\"}");
        assertThat(processed.getStatusCode()).as("处理 SHORT 3：%s", processed.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode afterProcess = detail("PO-0001", "op-owner");
        assertThat(afterProcess.path("shortReservation").path("pendingShortQuantity").asInt()).isZero();
        assertThat(afterProcess.path("shortReservation").path("availableToCreateShortQuantity").asInt()).isZero();
        assertThat(afterProcess.path("shortReservation").path("availableToShipQuantity").asInt()).isZero();
        assertThat(afterProcess.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isEqualTo(3);
        assertThat(afterProcess.path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        assertThat(afterProcess.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(7);
        assertThat(afterProcess.path("supplierPendingRefund").asText()).isEqualTo("63.00");
        assertThat(afterProcess.path("supplierPendingRefundQuantity").asInt()).isEqualTo(3);
        assertThat(afterProcess.path("stage").path("code").asText()).isEqualTo("PENDING_REFUND_ARRIVAL");
        assertThat(afterProcess.path("closed").asBoolean()).isFalse();
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText()).isEqualTo("63.00");

        // 已取消 3 后未发余量 0：再发货/再创建 SHORT 都被原有未发上限拒绝，无额外批次/差异/审计。
        assertError(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 1)),
                HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_EXCEEDED");
        assertError(createShort("op-purchaser", "PO-0001", "{\"lineId\":" + lineId + ",\"quantity\":1}"),
                HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_EXCEEDED");
        assertThat(list(detail("PO-0001", "op-owner").path("shipmentBatches"))).hasSize(2);
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).hasSize(1);
        assertThat(auditCount("SIMULATED_SUPPLIER_SHIPMENT_DECLARED")).isEqualTo(2);
        assertThat(auditCount("SHORT_DISCREPANCY_CREATED")).isEqualTo(1);
    }
}
