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
 * T11 边界：未发差异上限、发货前/未支付拒绝、角色 403、数量 422、超未发/已处理/撤回 409、
 * 错误状态与试算金额拒绝，且不产生重复待退或库存副作用。
 */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t11-discrepancy-boundary-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class PurchaseOrderDiscrepancyBoundaryApiTest extends ApiTestSupport {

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

    private ResponseEntity<String> withdraw(String operator, String purchaseOrderId, String discrepancyId) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/discrepancies/" + discrepancyId
                + "/withdraw", operator, null, "{}");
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
        assertThat(response.getStatusCode()).as("GET 财务视图：%s", response.getBody()).isEqualTo(HttpStatus.OK);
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

    private void assertErrorCategory(ResponseEntity<String> response, HttpStatus status, String category) {
        assertThat(response.getStatusCode()).as("错误响应：%s", response.getBody()).isEqualTo(status);
        assertThat(json(response).path("category").asText()).isEqualTo(category);
        assertThat(json(response).path("message").asText()).isNotBlank();
    }

    @Test
    void boundary_roles_quantities_unshipped_limit_pre_payment_status_processed_withdraw_amount_rejections_no_duplicate_refund() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(confirmSource("SKU-0007", "867078101893").getStatusCode()).isEqualTo(HttpStatus.OK);

        // PO-0001 主流程：先创建，随后模拟下单、拉取订单。
        ResponseEntity<String> createFirst = create("op-purchaser", mainOrderBody(100, 50, 50));
        assertThat(createFirst.getStatusCode()).as("创建采购单 PO-0001：%s", createFirst.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(json(createFirst).path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        long lineId = json(createFirst).path("purchaseOrder").path("lines").get(0).path("lineId").asLong();

        // PO-0002 用于未支付/未拉取状态：创建未发差异必须在订单已拉取（模拟视为已支付）之后。
        ResponseEntity<String> createSecond = create("op-purchaser",
                "{\"lines\":[{\"skuCode\":\"SKU-0007\",\"offerId\":\"867078101893\",\"quantity\":2,"
                        + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":2}]}]}");
        assertThat(createSecond.getStatusCode()).as("创建采购单 PO-0002：%s", createSecond.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(json(createSecond).path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0002");
        long secondLineId = json(createSecond).path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        JsonNode notPlaced = json(createShort("op-purchaser", "PO-0002",
                "{\"lineId\":" + secondLineId + ",\"quantity\":1}"));
        assertThat(notPlaced.path("code").asText()).isEqualTo("PLATFORM_ORDER_NOT_PLACED");
        assertErrorCategory(createShort("op-purchaser", "PO-0002",
                "{\"lineId\":" + secondLineId + ",\"quantity\":1}"), HttpStatus.CONFLICT, "BUSINESS_STATE");
        assertThat(simulate("op-purchaser", "PO-0002").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertError(createShort("op-purchaser", "PO-0002", "{\"lineId\":" + secondLineId + ",\"quantity\":1}"),
                HttpStatus.CONFLICT, "ORDER_NOT_PAID");
        assertThat(list(detail("PO-0002", "op-owner").path("discrepancyItems"))).isEmpty();

        assertThat(simulate("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);

        // 其他角色创建 SHORT：403，且无差异记录。
        for (String operator : List.of("op-warehouse", "op-finance", "op-owner", "op-store")) {
            ResponseEntity<String> response = createShort(operator, "PO-0001", "{\"lineId\":" + lineId
                    + ",\"quantity\":1}");
            assertErrorCategory(response, HttpStatus.FORBIDDEN, "PERMISSION");
            assertError(response, HttpStatus.FORBIDDEN, "PERMISSION_DENIED");
        }
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).isEmpty();

        // 发货前创建未发差异：409，不产生差异。
        assertError(createShort("op-purchaser", "PO-0001", "{\"lineId\":" + lineId + ",\"quantity\":5}"),
                HttpStatus.CONFLICT, "SHORT_BEFORE_SHIPMENT_NOT_ALLOWED");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).isEmpty();

        // 发货 48 后未发余量 52；非法数量与类型 422、超过未发余量 409，均无副作用。
        assertThat(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 48)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        for (String quantityFragment : List.of("0", "-1", "1.5", "\"5\"", "true", "1000001")) {
            ResponseEntity<String> response = createShort("op-purchaser", "PO-0001",
                    "{\"lineId\":" + lineId + ",\"quantity\":" + quantityFragment + "}");
            assertError(response, HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SHORT_QUANTITY");
        }
        assertError(createShort("op-purchaser", "PO-0001", "{\"lineId\":" + lineId + "}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SHORT_QUANTITY");
        assertError(createShort("op-purchaser", "PO-0001",
                        "{\"lineId\":" + lineId + ",\"quantity\":1,\"discrepancyType\":\"DAMAGED\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "UNSUPPORTED_DISCREPANCY_TYPE");
        assertError(createShort("op-purchaser", "PO-0001",
                        "{\"lineId\":" + lineId + ",\"quantity\":1,\"amount\":\"1.00\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "CLIENT_RESULT_NOT_ACCEPTED");
        assertError(createShort("op-purchaser", "PO-0001",
                        "{\"lineId\":" + lineId + ",\"quantity\":1,\"unitPrice\":\"0.01\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "CLIENT_RESULT_NOT_ACCEPTED");
        assertError(createShort("op-purchaser", "PO-0001",
                        "{\"lineId\":" + lineId + ",\"quantity\":1,\"status\":\"PROCESSED\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "CLIENT_RESULT_NOT_ACCEPTED");
        assertError(createShort("op-purchaser", "PO-0001", "{\"lineId\":999999,\"quantity\":1}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "PURCHASE_LINE_NOT_IN_ORDER");
        assertError(createShort("op-purchaser", "PO-0001", "{\"lineId\":" + lineId + ",\"quantity\":53}"),
                HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_EXCEEDED");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).isEmpty();

        // 创建 SHORT 5：待处理；未处理前不算已取消、不形成待退。
        ResponseEntity<String> shortCreated = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":5}");
        assertThat(shortCreated.getStatusCode()).as("创建 SHORT：%s", shortCreated.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(json(shortCreated).path("discrepancy").path("discrepancyId").asText()).isEqualTo("DIFF-0001");
        assertThat(json(shortCreated).path("discrepancy").path("quantity").asInt()).isEqualTo(5);
        JsonNode pendingDetail = detail("PO-0001", "op-owner");
        assertThat(pendingDetail.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(52);
        assertThat(pendingDetail.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText()).isEqualTo("0.00");

        // 处理差异只有采购可执行：其他角色 403，不改变状态、不产生待退。
        for (String operator : List.of("op-warehouse", "op-finance", "op-owner", "op-store")) {
            ResponseEntity<String> response = process(operator, "PO-0001", "DIFF-0001", "{}");
            assertErrorCategory(response, HttpStatus.FORBIDDEN, "PERMISSION");
            assertError(response, HttpStatus.FORBIDDEN, "PERMISSION_DENIED");
        }
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems")).get(0).path("status").asText())
                .isEqualTo("PENDING");
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText()).isEqualTo("0.00");

        // 试算金额/处理类型非法 422；待处理撤回 409：都不改变待处理状态与待退。
        assertError(process("op-purchaser", "PO-0001", "DIFF-0001", "{\"amount\":\"69.00\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "CLIENT_RESULT_NOT_ACCEPTED");
        assertError(process("op-purchaser", "PO-0001", "DIFF-0001", "{\"unitPrice\":\"0.01\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "CLIENT_RESULT_NOT_ACCEPTED");
        assertError(process("op-purchaser", "PO-0001", "DIFF-0001", "{\"processingType\":\"RESHIP\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "UNSUPPORTED_PROCESSING_TYPE");
        assertError(withdraw("op-purchaser", "PO-0001", "DIFF-0001"),
                HttpStatus.CONFLICT, "DISCREPANCY_WITHDRAW_NOT_ALLOWED");
        assertError(withdraw("op-finance", "PO-0001", "DIFF-0001"),
                HttpStatus.FORBIDDEN, "PERMISSION_DENIED");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems")).get(0).path("status").asText())
                .isEqualTo("PENDING");
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText()).isEqualTo("0.00");

        // 处理 SHORT 5 成功：取消 5，未发余量 47；财务待退 69.00。
        ResponseEntity<String> processed = process("op-purchaser", "PO-0001", "DIFF-0001", "{}");
        assertThat(processed.getStatusCode()).as("处理 SHORT：%s", processed.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(json(processed).path("discrepancy").path("status").asText()).isEqualTo("PROCESSED");
        assertThat(json(processed).path("discrepancy").path("refundAmount").asText()).isEqualTo("69.00");
        JsonNode afterShort = detail("PO-0001", "op-owner");
        assertThat(afterShort.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isEqualTo(5);
        assertThat(afterShort.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(47);
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText()).isEqualTo("69.00");

        // 已处理不能重复处理、不能撤回；待退不重复。
        assertError(process("op-purchaser", "PO-0001", "DIFF-0001", "{}"),
                HttpStatus.CONFLICT, "DISCREPANCY_ALREADY_PROCESSED");
        assertError(process("op-purchaser", "PO-0001", "DIFF-0001",
                        "{\"processingType\":\"REFUND_NO_REPLACEMENT\"}"),
                HttpStatus.CONFLICT, "DISCREPANCY_ALREADY_PROCESSED");
        assertError(withdraw("op-purchaser", "PO-0001", "DIFF-0001"),
                HttpStatus.CONFLICT, "DISCREPANCY_WITHDRAW_NOT_ALLOWED");
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText()).isEqualTo("69.00");
        assertThat(list(financeDetail("op-finance", "PO-0001").path("supplierRefundLines"))).hasSize(1);

        // 取消 5 后再超未发余量（47）创建 48 被 409 拒绝；创建 47 成功；再处理取消至 0。
        assertError(createShort("op-purchaser", "PO-0001", "{\"lineId\":" + lineId + ",\"quantity\":48}"),
                HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_EXCEEDED");
        ResponseEntity<String> secondShort = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":47}");
        assertThat(secondShort.getStatusCode()).as("创建第二笔 SHORT：%s", secondShort.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(json(secondShort).path("discrepancy").path("discrepancyId").asText()).isEqualTo("DIFF-0002");
        ResponseEntity<String> secondProcessed = process("op-purchaser", "PO-0001", "DIFF-0002", "{}");
        assertThat(secondProcessed.getStatusCode()).as("处理第二笔 SHORT：%s", secondProcessed.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode afterAll = detail("PO-0001", "op-owner");
        assertThat(afterAll.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isEqualTo(52);
        assertThat(afterAll.path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        JsonNode financeAll = financeDetail("op-finance", "PO-0001");
        assertThat(financeAll.path("supplierPendingRefund").asText()).isEqualTo("717.60");
        assertThat(financeAll.path("supplierPendingRefundQuantity").asInt()).isEqualTo(52);
        assertThat(list(financeAll.path("supplierRefundLines"))).hasSize(2);
        assertThat(financeAll.path("closed").asBoolean()).isFalse();
        assertError(createShort("op-purchaser", "PO-0001", "{\"lineId\":" + lineId + ",\"quantity\":1}"),
                HttpStatus.CONFLICT, "UNSHIPPED_QUANTITY_EXCEEDED");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).hasSize(2);

        // 不存在的差异/采购单：404；差异不属于当前采购单：404。
        assertError(process("op-purchaser", "PO-0001", "DIFF-9999", "{}"),
                HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND");
        assertError(process("op-purchaser", "PO-0002", "DIFF-0001", "{}"),
                HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND");
        assertError(createShort("op-purchaser", "PO-9999", "{\"lineId\":" + lineId + ",\"quantity\":1}"),
                HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND");

        // 审计：失败尝试不产生成功差异事件；越权尝试记录到权限审计。
        List<JsonNode> audits = allAuditEvents();
        long createdAudits = audits.stream()
                .filter(item -> "SHORT_DISCREPANCY_CREATED".equals(item.path("action").asText()))
                .count();
        long processedAudits = audits.stream()
                .filter(item -> "DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED"
                        .equals(item.path("action").asText()))
                .count();
        assertThat(createdAudits).isEqualTo(2);
        assertThat(processedAudits).isEqualTo(2);
        List<JsonNode> denied = audits.stream()
                .filter(item -> "PERMISSION_DENIED_ACTION".equals(item.path("action").asText()))
                .toList();
        assertThat(denied).anySatisfy(item ->
                assertThat(item.path("details").path("action").asText()).isEqualTo("CREATE_SHORT_DISCREPANCY"));
        assertThat(denied).anySatisfy(item ->
                assertThat(item.path("details").path("action").asText()).isEqualTo("PROCESS_DISCREPANCY"));
        assertThat(denied).anySatisfy(item ->
                assertThat(item.path("details").path("action").asText())
                        .isEqualTo("WITHDRAW_DISCREPANCY"));
    }
}
