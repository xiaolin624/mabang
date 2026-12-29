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
 * T11 后续修复：未发（SHORT）差异的待处理预占不得被重复占用。
 * HTTP API 接缝：真实 Spring 上下文、同一套 Flyway 迁移、内存 H2、真实领域服务；
 * 只读公开 HTTP 响应断言，不 mock 内部服务、不直接查库。
 *
 * 覆盖：同一采购行多次创建 PENDING SHORT 的累计上限、超限拒绝且不写差异/审计、
 * 待处理预占后不得再把已预占数量声明发货、处理成功后预占转为已取消未发且不重复取消。
 */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t11-short-reservation-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class PurchaseOrderShortReservationApiTest extends ApiTestSupport {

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

    private String mainOrderBody(int quantity, int shenzhen, int yiwu) {
        return "{\"lines\":[{\"skuCode\":\"SKU-0001\",\"offerId\":\"962583634459\",\"quantity\":"
                + quantity + ",\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":" + shenzhen
                + "},{\"warehouseId\":\"WH-YW\",\"quantity\":" + yiwu + "}]}]}";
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

    private JsonNode suggestion(String skuCode) {
        ResponseEntity<String> response = get("/api/replenishment/suggestions/" + skuCode, "op-purchaser");
        assertThat(response.getStatusCode()).as("GET 补货建议：%s", response.getBody()).isEqualTo(HttpStatus.OK);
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

    private List<JsonNode> auditEventsByAction(String action) {
        return allAuditEvents().stream()
                .filter(item -> action.equals(item.path("action").asText()))
                .toList();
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
    void pending_short_reservation_accumulates_blocks_shipment_and_releases_on_processing_without_double_counting() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> createResponse = create("op-purchaser", mainOrderBody(100, 50, 50));
        assertThat(createResponse.getStatusCode()).as("创建采购单：%s", createResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode createdOrder = json(createResponse).path("purchaseOrder");
        long lineId = createdOrder.path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 48)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-YW", 47)).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // 发货 95 后未发余量 5：尚无待处理 SHORT 预占，可创建/可发货余量均为 5。
        JsonNode before = detail("PO-0001", "op-owner");
        assertThat(before.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(before.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(before.path("shortReservation").path("pendingShortQuantity").asInt()).isZero();
        assertThat(before.path("shortReservation").path("availableToCreateShortQuantity").asInt()).isEqualTo(5);
        assertThat(before.path("shortReservation").path("availableToShipQuantity").asInt()).isEqualTo(5);
        JsonNode beforeLine = before.path("lines").get(0);
        assertThat(beforeLine.path("shortReservation").path("pendingShortQuantity").asInt()).isZero();
        assertThat(beforeLine.path("shortReservation").path("availableToCreateShortQuantity").asInt()).isEqualTo(5);
        assertThat(beforeLine.path("shortReservation").path("availableToShipQuantity").asInt()).isEqualTo(5);
        assertThat(suggestion("SKU-0001").path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(100);
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText())
                .isEqualTo("0.00");

        // 创建 PENDING SHORT 3：待处理预占 3，可创建余量 2；未发余量仍为 5，已取消未发仍为 0。
        ResponseEntity<String> firstCreate = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":3}");
        assertThat(firstCreate.getStatusCode()).as("创建 SHORT 3：%s", firstCreate.getBody())
                .isEqualTo(HttpStatus.OK);
        String firstShortId = json(firstCreate).path("discrepancy").path("discrepancyId").asText();
        JsonNode afterFirst = detail("PO-0001", "op-owner");
        assertThat(afterFirst.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(afterFirst.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(afterFirst.path("shortReservation").path("pendingShortQuantity").asInt()).isEqualTo(3);
        assertThat(afterFirst.path("shortReservation").path("availableToCreateShortQuantity").asInt()).isEqualTo(2);
        assertThat(afterFirst.path("shortReservation").path("availableToShipQuantity").asInt()).isEqualTo(2);
        JsonNode afterFirstLine = afterFirst.path("lines").get(0);
        assertThat(afterFirstLine.path("shortReservation").path("pendingShortQuantity").asInt()).isEqualTo(3);
        assertThat(afterFirstLine.path("shortReservation").path("availableToCreateShortQuantity").asInt())
                .isEqualTo(2);
        assertThat(afterFirstLine.path("shortReservation").path("availableToShipQuantity").asInt()).isEqualTo(2);
        assertThat(afterFirst.path("pendingDiscrepancyCount").asInt()).isEqualTo(1);
        assertThat(suggestion("SKU-0001").path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(100);

        // 再创建 SHORT 3：未发余量仍为 5，但已被待处理 SHORT 预占 3，可创建余量仅 2 → 409 拒绝且无差异/审计写入。
        ResponseEntity<String> secondCreate = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":3}");
        assertError(secondCreate, HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_RESERVED_BY_PENDING_SHORT");
        assertThat(json(secondCreate).path("message").asText())
                .contains("待处理").contains("预占").contains("可创建未发差异余量 2");
        assertThat(json(secondCreate).path("category").asText()).isEqualTo("BUSINESS_STATE");
        JsonNode stillOne = detail("PO-0001", "op-owner");
        assertThat(list(stillOne.path("discrepancyItems"))).hasSize(1);
        assertThat(stillOne.path("shortReservation").path("pendingShortQuantity").asInt()).isEqualTo(3);
        assertThat(stillOne.path("shortReservation").path("availableToCreateShortQuantity").asInt()).isEqualTo(2);
        assertThat(auditEventsByAction("SHORT_DISCREPANCY_CREATED")).hasSize(1);
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText())
                .isEqualTo("0.00");

        // 再创建 SHORT 2 成功：累计待处理预占 5 = 未发余量 5，可创建/可发货余量均为 0。
        ResponseEntity<String> secondShort = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":2}");
        assertThat(secondShort.getStatusCode()).as("创建 SHORT 2：%s", secondShort.getBody())
                .isEqualTo(HttpStatus.OK);
        String secondShortId = json(secondShort).path("discrepancy").path("discrepancyId").asText();
        JsonNode afterSecond = detail("PO-0001", "op-owner");
        assertThat(afterSecond.path("shortReservation").path("pendingShortQuantity").asInt()).isEqualTo(5);
        assertThat(afterSecond.path("shortReservation").path("availableToCreateShortQuantity").asInt()).isZero();
        assertThat(afterSecond.path("shortReservation").path("availableToShipQuantity").asInt()).isZero();
        assertThat(afterSecond.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(afterSecond.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isZero();

        // 累计预占 5 后再创建 SHORT 1：请求 1 未超过未发余量 5，但超过可创建余量 0 → 409 预占错误，无新差异/审计。
        ResponseEntity<String> blockedShort = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":1}");
        assertError(blockedShort, HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_RESERVED_BY_PENDING_SHORT");
        assertThat(json(blockedShort).path("message").asText())
                .contains("可创建未发差异余量 0").contains("不是已取消未发");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).hasSize(2);
        assertThat(auditEventsByAction("SHORT_DISCREPANCY_CREATED")).hasSize(2);

        // 请求 6 超过未发余量 5：仍返回原有 UNSHIPPED_QUANTITY_EXCEEDED，无新差异/审计。
        ResponseEntity<String> overUnshipped = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":6}");
        assertError(overUnshipped, HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_EXCEEDED");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).hasSize(2);
        assertThat(auditEventsByAction("SHORT_DISCREPANCY_CREATED")).hasSize(2);

        // 待处理 SHORT 预占 5 后，新增供应商发货声明 1 被拒绝：不得把已预留给 PENDING SHORT 的数量再次发走。
        ResponseEntity<String> blockedShip = ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 1));
        assertError(blockedShip, HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_RESERVED_BY_PENDING_SHORT");
        assertThat(json(blockedShip).path("message").asText())
                .contains("待处理").contains("预占").contains("可继续发货余量 0").contains("不是已取消未发");
        JsonNode afterBlockedShip = detail("PO-0001", "op-owner");
        assertThat(list(afterBlockedShip.path("shipmentBatches"))).hasSize(2);
        assertThat(afterBlockedShip.path("shipmentSummary").path("unshippedRemainingQuantity").asInt())
                .isEqualTo(5);
        assertThat(afterBlockedShip.path("shortReservation").path("pendingShortQuantity").asInt()).isEqualTo(5);
        assertThat(afterBlockedShip.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(afterBlockedShip.path("fulfillmentBoundary").path("reason").asText())
                .contains("待处理").contains("预占");
        assertThat(auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED")).hasSize(2);
        assertThat(auditEventsByAction("SHORT_DISCREPANCY_CREATED")).hasSize(2);

        // 处理第一笔 SHORT 3：预占从 5 降到 2，对应 3 转为已取消未发；未发余量 5→2，其他口径不倒改。
        ResponseEntity<String> processFirst = process("op-purchaser", "PO-0001", firstShortId,
                "{\"processingType\":\"REFUND_NO_REPLACEMENT\"}");
        assertThat(processFirst.getStatusCode()).as("处理 SHORT 3：%s", processFirst.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode afterProcessFirst = detail("PO-0001", "op-owner");
        assertThat(afterProcessFirst.path("shortReservation").path("pendingShortQuantity").asInt()).isEqualTo(2);
        assertThat(afterProcessFirst.path("shortReservation").path("availableToCreateShortQuantity").asInt())
                .isZero();
        assertThat(afterProcessFirst.path("shortReservation").path("availableToShipQuantity").asInt()).isZero();
        assertThat(afterProcessFirst.path("quantityChain").path("cancelledUnshippedQuantity").asInt())
                .isEqualTo(3);
        assertThat(afterProcessFirst.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(2);
        assertThat(afterProcessFirst.path("pendingDiscrepancyCount").asInt()).isEqualTo(1);
        assertThat(afterProcessFirst.path("supplierPendingRefund").asText()).isEqualTo("41.40");
        assertThat(afterProcessFirst.path("supplierPendingRefundQuantity").asInt()).isEqualTo(3);
        assertThat(list(afterProcessFirst.path("supplierRefundLines"))).hasSize(1);
        assertThat(suggestion("SKU-0001").path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(97);
        JsonNode firstProcessAudit = auditEventsByAction("DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED").stream()
                .filter(item -> firstShortId.equals(item.path("objectId").asText()))
                .findFirst().orElseThrow();
        JsonNode firstProcessDetails = firstProcessAudit.path("details");
        assertThat(firstProcessDetails.path("pendingShortReservedBeforeQuantity").asInt()).isEqualTo(5);
        assertThat(firstProcessDetails.path("pendingShortReservedAfterQuantity").asInt()).isEqualTo(2);
        assertThat(firstProcessDetails.path("cancelledUnshippedBeforeQuantity").asInt()).isZero();
        assertThat(firstProcessDetails.path("cancelledUnshippedAfterQuantity").asInt()).isEqualTo(3);

        // 处理第二笔 SHORT 2：预占 2→0，已取消未发 3→5，未发余量 2→0；不重复取消/不双重计数。
        ResponseEntity<String> processSecond = process("op-purchaser", "PO-0001", secondShortId,
                "{\"processingType\":\"REFUND_NO_REPLACEMENT\"}");
        assertThat(processSecond.getStatusCode()).as("处理 SHORT 2：%s", processSecond.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode afterAll = detail("PO-0001", "op-owner");
        assertThat(afterAll.path("quantityChain").path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(afterAll.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(afterAll.path("quantityChain").path("inTransitQuantity").asInt()).isEqualTo(95);
        assertThat(afterAll.path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        assertThat(afterAll.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isEqualTo(5);
        assertThat(afterAll.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(afterAll.path("shortReservation").path("pendingShortQuantity").asInt()).isZero();
        assertThat(afterAll.path("shortReservation").path("availableToCreateShortQuantity").asInt()).isZero();
        assertThat(afterAll.path("shortReservation").path("availableToShipQuantity").asInt()).isZero();
        assertThat(afterAll.path("pendingDiscrepancyCount").asInt()).isZero();
        assertThat(afterAll.path("supplierPendingRefund").asText()).isEqualTo("69.00");
        assertThat(afterAll.path("supplierPendingRefundQuantity").asInt()).isEqualTo(5);
        assertThat(list(afterAll.path("supplierRefundLines"))).hasSize(2);
        assertThat(afterAll.path("stage").path("code").asText()).isEqualTo("PENDING_REFUND_ARRIVAL");
        assertThat(afterAll.path("closed").asBoolean()).isFalse();
        assertThat(suggestion("SKU-0001").path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(95);
        JsonNode secondProcessDetails = auditEventsByAction("DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED").stream()
                .filter(item -> secondShortId.equals(item.path("objectId").asText()))
                .findFirst().orElseThrow().path("details");
        assertThat(secondProcessDetails.path("pendingShortReservedBeforeQuantity").asInt()).isEqualTo(2);
        assertThat(secondProcessDetails.path("pendingShortReservedAfterQuantity").asInt()).isZero();
        assertThat(secondProcessDetails.path("cancelledUnshippedBeforeQuantity").asInt()).isEqualTo(3);
        assertThat(secondProcessDetails.path("cancelledUnshippedAfterQuantity").asInt()).isEqualTo(5);

        // 已处理不能重复处理；待退、已取消未发、预占均不变。
        assertError(process("op-purchaser", "PO-0001", secondShortId, "{}"),
                HttpStatus.CONFLICT, "DISCREPANCY_ALREADY_PROCESSED");
        JsonNode afterDuplicate = detail("PO-0001", "op-owner");
        assertThat(afterDuplicate.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isEqualTo(5);
        assertThat(afterDuplicate.path("shortReservation").path("pendingShortQuantity").asInt()).isZero();
        assertThat(afterDuplicate.path("supplierPendingRefund").asText()).isEqualTo("69.00");
        assertThat(list(afterDuplicate.path("supplierRefundLines"))).hasSize(2);
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText())
                .isEqualTo("69.00");

        // 已取消 5 后未发余量为 0：再创建 SHORT 1 被 409 拒绝，无新差异/审计。
        assertError(createShort("op-purchaser", "PO-0001", "{\"lineId\":" + lineId + ",\"quantity\":1}"),
                HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_EXCEEDED");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).hasSize(2);

        // 审计：失败的超限创建/发货尝试不产生成功事件；成功创建 2 条、处理 2 条、发货 2 条。
        assertThat(auditEventsByAction("SHORT_DISCREPANCY_CREATED")).hasSize(2);
        assertThat(auditEventsByAction("DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED")).hasSize(2);
        assertThat(auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED")).hasSize(2);
        List<JsonNode> shortCreateAudits = auditEventsByAction("SHORT_DISCREPANCY_CREATED");
        JsonNode secondCreateAudit = shortCreateAudits.stream()
                .filter(item -> secondShortId.equals(item.path("objectId").asText()))
                .findFirst().orElseThrow();
        assertThat(secondCreateAudit.path("details").path("pendingShortReservedBeforeQuantity").asInt())
                .isEqualTo(3);
        assertThat(secondCreateAudit.path("details").path("availableToCreateShortBeforeQuantity").asInt())
                .isEqualTo(2);
        assertThat(secondCreateAudit.path("details").path("pendingShortReservedAfterQuantity").asInt())
                .isEqualTo(5);
        assertThat(secondCreateAudit.path("details").path("availableToCreateShortAfterQuantity").asInt())
                .isZero();
    }
}
