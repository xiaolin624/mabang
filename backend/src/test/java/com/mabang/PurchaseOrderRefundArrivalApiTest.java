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

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T12：退款到账与采购单关闭。
 * HTTP API 接缝：真实 Spring 上下文、同一套 Flyway 迁移、内存 H2、真实领域服务；
 * 所有业务断言只读公开 HTTP 响应，不 mock 内部领域服务、不直接查库。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t12-refund-close-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class PurchaseOrderRefundArrivalApiTest extends ApiTestSupport {

    private static final String ORDERS_PATH = "/api/purchase-orders";
    private static final String WAREHOUSE_PATH = "/api/warehouse";
    private static final String FINANCE_PATH = "/api/finance/purchase-orders";
    private static final String STORE_PATH = "/api/store/overview";

    private ResponseEntity<String> confirmSource(String skuCode, String offerId) {
        return send(HttpMethod.POST, "/api/sourcing/skus/" + skuCode + "/confirm", "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\"}");
    }

    private void ensureSourceConfirmed(String skuCode, String offerId) {
        ResponseEntity<String> response = confirmSource(skuCode, offerId);
        assertThat(response.getStatusCode()).as("确认货源 %s/%s：%s", skuCode, offerId, response.getBody())
                .isIn(HttpStatus.OK, HttpStatus.CONFLICT);
    }

    private String orderBody(String skuCode, String offerId, int quantity, int shenzhen, int yiwu) {
        StringBuilder allocations = new StringBuilder();
        if (shenzhen > 0) {
            allocations.append("{\"warehouseId\":\"WH-SZ\",\"quantity\":").append(shenzhen).append("}");
        }
        if (yiwu > 0) {
            if (allocations.length() > 0) {
                allocations.append(",");
            }
            allocations.append("{\"warehouseId\":\"WH-YW\",\"quantity\":").append(yiwu).append("}");
        }
        return "{\"lines\":[{\"skuCode\":\"" + skuCode + "\",\"offerId\":\"" + offerId + "\",\"quantity\":"
                + quantity + ",\"allocations\":[" + allocations + "]}]}";
    }

    private JsonNode newOrder(String skuCode, String offerId, int quantity, int shenzhen, int yiwu) {
        ensureSourceConfirmed(skuCode, offerId);
        ResponseEntity<String> response = send(HttpMethod.POST, ORDERS_PATH, "op-purchaser", null,
                orderBody(skuCode, offerId, quantity, shenzhen, yiwu));
        assertThat(response.getStatusCode()).as("创建采购单：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response).path("purchaseOrder");
    }

    private void simulateAndPull(String purchaseOrderId) {
        assertThat(send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/simulate-order",
                "op-purchaser", null, "{}").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/pull-order",
                "op-purchaser", null, "{}").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<String> ship(String purchaseOrderId, long lineId, String warehouseId, int quantity) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/shipments", "op-purchaser", null,
                "{\"lineId\":" + lineId + ",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}");
    }

    private String shipAndGetBatch(String purchaseOrderId, long lineId, String warehouseId, int quantity) {
        ResponseEntity<String> response = ship(purchaseOrderId, lineId, warehouseId, quantity);
        assertThat(response.getStatusCode()).as("模拟发货：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response).path("shipmentBatch").path("shipmentBatchId").asText();
    }

    private ResponseEntity<String> receive(String batchId, String warehouseId, int quantity) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + batchId + "/receipts",
                "op-warehouse", null, "{\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}");
    }

    private ResponseEntity<String> accept(String batchId, String warehouseId, int qualified, int defective) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + batchId + "/acceptances",
                "op-warehouse", null, "{\"warehouseId\":\"" + warehouseId + "\",\"qualifiedQuantity\":"
                        + qualified + ",\"defectiveQuantity\":" + defective + "}");
    }

    private ResponseEntity<String> list(String batchId, String warehouseId, int quantity) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + batchId + "/listings",
                "op-warehouse", null, "{\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}");
    }

    private ResponseEntity<String> createShort(String purchaseOrderId, long lineId, int quantity) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/discrepancies", "op-purchaser", null,
                "{\"lineId\":" + lineId + ",\"quantity\":" + quantity + "}");
    }

    private ResponseEntity<String> process(String purchaseOrderId, String discrepancyId) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/discrepancies/" + discrepancyId
                + "/process", "op-purchaser", null, "{}");
    }

    private ResponseEntity<String> confirmRefund(String operator, String purchaseOrderId, String body) {
        return send(HttpMethod.POST, FINANCE_PATH + "/" + purchaseOrderId + "/refund-arrival",
                operator, null, body);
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

    private JsonNode storeOverview() {
        ResponseEntity<String> response = get(STORE_PATH, "op-store");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode assertError(ResponseEntity<String> response, HttpStatus status, String category, String code) {
        assertThat(response.getStatusCode()).as("响应体：%s", response.getBody()).isEqualTo(status);
        JsonNode error = json(response);
        assertThat(error.path("category").asText()).as("错误大类：%s", error).isEqualTo(category);
        assertThat(error.path("code").asText()).as("错误代码：%s", error).isEqualTo(code);
        assertThat(error.path("message").asText()).containsPattern("[\\u4e00-\\u9fa5]");
        return error;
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

    private List<JsonNode> auditsForOrder(String action, String purchaseOrderId) {
        return auditEventsByAction(action).stream()
                .filter(item -> purchaseOrderId.equals(item.path("objectId").asText()))
                .toList();
    }

    private List<JsonNode> permissionDeniedFor(String action) {
        return auditEventsByAction("PERMISSION_DENIED_ACTION").stream()
                .filter(item -> action.equals(item.path("details").path("action").asText()))
                .toList();
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> items = new ArrayList<>();
        array.forEach(items::add);
        return items;
    }

    private static JsonNode condition(JsonNode readiness, String code) {
        return list(readiness.path("conditions")).stream()
                .filter(item -> code.equals(item.path("code").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("缺少关闭条件：" + code));
    }

    private static String unresolvedDiscrepancyId(JsonNode orderDetail) {
        return list(orderDetail.path("discrepancyItems")).stream()
                .filter(item -> "PENDING".equals(item.path("status").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("缺少待处理差异")).path("discrepancyId").asText();
    }

    @Test
    @Order(1)
    void main_scenario_finance_confirms_96_60_refund_order_closes_with_final_reconciliation_and_audit() {
        JsonNode created = newOrder("SKU-0001", "962583634459", 100, 50, 50);
        assertThat(created.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        long lineId = created.path("lines").get(0).path("lineId").asLong();
        simulateAndPull("PO-0001");
        String szBatch = shipAndGetBatch("PO-0001", lineId, "WH-SZ", 48);
        String ywBatch = shipAndGetBatch("PO-0001", lineId, "WH-YW", 47);
        assertThat(receive(szBatch, "WH-SZ", 48).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(receive(ywBatch, "WH-YW", 47).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accept(szBatch, "WH-SZ", 46, 2).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accept(ywBatch, "WH-YW", 47, 0).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list(szBatch, "WH-SZ", 46).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list(ywBatch, "WH-YW", 47).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 差异尚未处理：破损 2 待处理、未发 5 未取消，采购单保持打开。
        ResponseEntity<String> createShortResponse = createShort("PO-0001", lineId, 5);
        assertThat(createShortResponse.getStatusCode()).as("创建未发差异：%s", createShortResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(json(createShortResponse).path("discrepancy").path("discrepancyId").asText())
                .isEqualTo("DIFF-0002");
        JsonNode beforeProcessing = detail("PO-0001", "op-owner");
        assertThat(beforeProcessing.path("closed").asBoolean()).isFalse();
        assertThat(beforeProcessing.path("closeReadiness").path("allSatisfied").asBoolean()).isFalse();
        assertThat(condition(beforeProcessing.path("closeReadiness"), "PENDING_DISCREPANCIES_NONE")
                .path("satisfied").asBoolean()).isFalse();

        // 存在待处理差异：财务确认被 409 拒绝，无到账记录、采购单仍打开。
        JsonNode blocked = assertError(confirmRefund("op-finance", "PO-0001", "{}"),
                HttpStatus.CONFLICT, "BUSINESS_STATE",
                "REFUND_CONFIRMATION_BLOCKED_BY_PENDING_DISCREPANCIES");
        assertThat(blocked.path("details").path("pendingDiscrepancyCount").asInt()).isEqualTo(2);
        assertThat(blocked.path("message").asText()).contains("待处理").contains("差异");
        JsonNode financeWhilePending = financeDetail("op-finance", "PO-0001");
        assertThat(financeWhilePending.path("refundArrival").isNull()).isTrue();
        assertThat(list(financeWhilePending.path("refundArrivals"))).isEmpty();
        assertThat(financeWhilePending.path("refundArrivedAmount").asText()).isEqualTo("0.00");
        assertThat(financeWhilePending.path("closed").asBoolean()).isFalse();

        // 采购把破损 2 与未发 5 都处理为退款、不补发：待退 96.60，未发 0、可收余量 0、待上架 0。
        assertThat(process("PO-0001", "DIFF-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(process("PO-0001", "DIFF-0002").getStatusCode()).isEqualTo(HttpStatus.OK);

        JsonNode financeBefore = financeDetail("op-finance", "PO-0001");
        assertThat(financeBefore.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(financeBefore.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(financeBefore.path("supplierPendingRefund").asText()).isEqualTo("96.60");
        assertThat(financeBefore.path("supplierPendingRefundQuantity").asInt()).isEqualTo(7);
        assertThat(list(financeBefore.path("supplierRefundLines"))).hasSize(2);
        assertThat(financeBefore.path("refundArrivedAmount").asText()).isEqualTo("0.00");
        assertThat(financeBefore.path("refundArrivedQuantity").asInt()).isZero();
        assertThat(financeBefore.path("supplierRefundOutstandingAmount").asText()).isEqualTo("96.60");
        assertThat(financeBefore.path("refundStatus").asText()).isEqualTo("PENDING_ARRIVAL");
        assertThat(financeBefore.path("refundStatusLabel").asText()).isEqualTo("待退款到账");
        assertThat(financeBefore.path("refundArrival").isNull()).isTrue();
        assertThat(financeBefore.path("canConfirmRefundArrival").asBoolean()).isTrue();
        assertThat(list(financeBefore.path("refundConfirmationBlockedReasons"))).isEmpty();
        assertThat(financeBefore.path("closed").asBoolean()).isFalse();
        assertThat(financeBefore.path("closedAt").isNull()).isTrue();
        assertThat(financeBefore.path("stage").path("code").asText()).isEqualTo("PENDING_REFUND_ARRIVAL");
        assertThat(financeBefore.path("stage").path("label").asText()).isEqualTo("待退款到账");
        assertThat(financeBefore.path("closeReadiness").path("allSatisfied").asBoolean()).isFalse();
        assertThat(list(financeBefore.path("closeReadiness").path("blockingReasons"))).hasSize(1);
        for (String code : List.of("RECEIVABLE_REMAINING_ZERO", "UNSHIPPED_ALL_CANCELLED",
                "RECEIVED_ALL_ACCEPTED", "QUALIFIED_ALL_LISTED", "PENDING_DISCREPANCIES_NONE")) {
            assertThat(condition(financeBefore.path("closeReadiness"), code).path("satisfied").asBoolean())
                    .as("关闭条件 %s 应已满足", code).isTrue();
        }
        assertThat(condition(financeBefore.path("closeReadiness"), "SUPPLIER_REFUND_ALL_ARRIVED")
                .path("satisfied").asBoolean()).isFalse();
        assertThat(condition(financeBefore.path("closeReadiness"), "RECEIVABLE_REMAINING_ZERO").path("detail")
                .asText()).contains("0");
        assertThat(condition(financeBefore.path("closeReadiness"), "SUPPLIER_REFUND_ALL_ARRIVED").path("detail")
                .asText()).contains("96.60");

        JsonNode detailBefore = detail("PO-0001", "op-owner");
        // 采购单详情、财务视图与关闭条件必须使用同一供应商待退/到账口径（T12 code review 回归）。
        assertThat(detailBefore.path("supplierPendingRefund").asText())
                .isEqualTo(financeBefore.path("supplierPendingRefund").asText()).isEqualTo("96.60");
        assertThat(detailBefore.path("supplierPendingRefundQuantity").asInt())
                .isEqualTo(financeBefore.path("supplierPendingRefundQuantity").asInt()).isEqualTo(7);
        assertThat(detailBefore.path("refundArrivedAmount").asText())
                .isEqualTo(financeBefore.path("refundArrivedAmount").asText()).isEqualTo("0.00");
        assertThat(detailBefore.path("refundArrivedQuantity").asInt())
                .isEqualTo(financeBefore.path("refundArrivedQuantity").asInt()).isZero();
        assertThat(detailBefore.path("supplierRefundOutstandingAmount").asText())
                .isEqualTo(financeBefore.path("supplierRefundOutstandingAmount").asText()).isEqualTo("96.60");
        assertThat(detailBefore.path("refundStatus").asText())
                .isEqualTo(financeBefore.path("refundStatus").asText()).isEqualTo("PENDING_ARRIVAL");
        assertThat(detailBefore.path("closeReadiness")).isEqualTo(financeBefore.path("closeReadiness"));
        assertThat(condition(detailBefore.path("closeReadiness"), "SUPPLIER_REFUND_ALL_ARRIVED")
                .path("detail").asText()).contains("¥96.60").contains("¥0.00").contains("¥96.60");
        assertThat(detailBefore.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isEqualTo(5);
        assertThat(detailBefore.path("quantityChain").path("pendingListingQuantity").asInt()).isZero();
        assertThat(detailBefore.path("quantityChain").path("listedSellableQuantity").asInt()).isEqualTo(93);
        assertThat(detailBefore.path("quantityChain").path("settledQuantity").asInt()).isZero();
        assertThat(detailBefore.path("closeReadiness").path("allSatisfied").asBoolean()).isFalse();

        // 非财务角色一律 403，且不生成到账事实、不关闭采购单。
        for (String operator : List.of("op-purchaser", "op-warehouse")) {
            JsonNode denied = assertError(confirmRefund(operator, "PO-0001", "{}"),
                    HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
            assertThat(denied.path("message").asText()).contains("财务");
        }
        for (String operator : List.of("op-owner", "op-store")) {
            JsonNode denied = assertError(confirmRefund(operator, "PO-0001", "{}"),
                    HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
            assertThat(denied.path("message").asText()).contains("只读");
        }
        assertThat(permissionDeniedFor("CONFIRM_REFUND_ARRIVAL")).hasSize(2);
        JsonNode financeAfterDenied = financeDetail("op-finance", "PO-0001");
        assertThat(financeAfterDenied.path("refundArrival").isNull()).isTrue();
        assertThat(financeAfterDenied.path("closed").asBoolean()).isFalse();
        assertThat(auditsForOrder("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", "PO-0001")).isEmpty();
        assertThat(auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0001")).isEmpty();

        // 客户端不能提交金额/数量/状态等结果字段。
        JsonNode rejectedAmount = assertError(confirmRefund("op-finance", "PO-0001", "{\"amount\":\"96.60\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "CLIENT_RESULT_NOT_ACCEPTED");
        assertThat(rejectedAmount.path("details").path("field").asText()).isEqualTo("amount");
        assertThat(financeDetail("op-finance", "PO-0001").path("refundArrival").isNull()).isTrue();
        assertThat(confirmRefund("op-finance", "PO-9999", "{}").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 财务确认退款到账：生成唯一到账事实 ¥96.60 / 7 个，满足全部关闭条件后自动关闭。
        ResponseEntity<String> confirmed = confirmRefund("op-finance", "PO-0001", "{}");
        assertThat(confirmed.getStatusCode()).as("财务确认退款到账：%s", confirmed.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode confirmBody = json(confirmed);
        assertThat(confirmBody.path("idempotent").asBoolean()).isFalse();
        assertThat(confirmBody.path("message").asText()).contains("退款到账").contains("关闭");
        assertThat(confirmBody.path("auditEventId").asLong()).isPositive();
        JsonNode arrival = confirmBody.path("refundArrival");
        assertThat(arrival.path("refundArrivalId").asText()).startsWith("REFARR-");
        assertThat(arrival.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(arrival.path("amount").asText()).isEqualTo("96.60");
        assertThat(arrival.path("currency").asText()).isEqualTo("CNY");
        assertThat(arrival.path("refundQuantity").asInt()).isEqualTo(7);
        assertThat(arrival.path("status").asText()).isEqualTo("ARRIVED");
        assertThat(arrival.path("statusLabel").asText()).isEqualTo("已到账（模拟）");
        assertThat(arrival.path("simulated").asBoolean()).isTrue();
        assertThat(arrival.path("simulationLabel").asText()).isEqualTo("模拟");
        assertThat(arrival.path("dataSource").asText()).isEqualTo("FINANCE_REFUND_ACTION");
        assertThat(arrival.path("dataSourceLabel").asText()).isEqualTo("财务退款到账动作");
        assertThat(arrival.path("recordedAt").asText()).isNotBlank();
        assertThat(arrival.path("recordedBy").path("operatorId").asText()).isEqualTo("op-finance");
        assertThat(arrival.path("recordedBy").path("operatorName").asText()).isEqualTo("周财务");
        assertThat(arrival.path("recordedBy").path("role").asText()).isEqualTo("FINANCE");
        assertThat(arrival.path("recordedBy").path("roleLabel").asText()).isEqualTo("财务");
        String firstArrivalId = arrival.path("refundArrivalId").asText();

        JsonNode confirmedFinance = confirmBody.path("finance");
        assertThat(confirmedFinance.path("closed").asBoolean()).isTrue();
        assertThat(confirmedFinance.path("closedAt").asText()).isNotBlank();
        assertThat(confirmedFinance.path("closedBy").path("operatorName").asText()).isEqualTo("周财务");
        assertThat(confirmedFinance.path("closedBy").path("role").asText()).isEqualTo("FINANCE");
        assertThat(confirmedFinance.path("refundArrivedAmount").asText()).isEqualTo("96.60");
        assertThat(confirmedFinance.path("refundArrivedQuantity").asInt()).isEqualTo(7);
        assertThat(confirmedFinance.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        assertThat(confirmedFinance.path("refundStatus").asText()).isEqualTo("ARRIVED");
        assertThat(confirmedFinance.path("refundStatusLabel").asText()).isEqualTo("退款已到账");
        assertThat(confirmedFinance.path("refundArrival").path("refundArrivalId").asText())
                .isEqualTo(firstArrivalId);

        // 最终财务对账：预付款 1380.00、已验收成本 1283.40、供应商待退/已退款 96.60、待退余额 0.00。
        JsonNode financeAfter = financeDetail("op-finance", "PO-0001");
        assertThat(financeAfter.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(financeAfter.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(financeAfter.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(financeAfter.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(financeAfter.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(financeAfter.path("pendingListingQuantity").asInt()).isZero();
        assertThat(financeAfter.path("listedSellableQuantity").asInt()).isEqualTo(93);
        assertThat(financeAfter.path("supplierPendingRefund").asText()).isEqualTo("96.60");
        assertThat(financeAfter.path("supplierPendingRefundQuantity").asInt()).isEqualTo(7);
        assertThat(list(financeAfter.path("supplierRefundLines"))).hasSize(2);
        assertThat(financeAfter.path("refundArrivedAmount").asText()).isEqualTo("96.60");
        assertThat(financeAfter.path("refundArrivedQuantity").asInt()).isEqualTo(7);
        assertThat(financeAfter.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        assertThat(financeAfter.path("refundStatus").asText()).isEqualTo("ARRIVED");
        assertThat(list(financeAfter.path("refundArrivals"))).hasSize(1);
        assertThat(financeAfter.path("refundArrival").path("amount").asText()).isEqualTo("96.60");
        assertThat(financeAfter.path("refundArrival").path("recordedBy").path("operatorName").asText())
                .isEqualTo("周财务");
        assertThat(financeAfter.path("dataSourceLegend")).isNotEmpty();
        assertThat(financeAfter.path("notes").path("scope").asText()).contains("退款到账").contains("关闭");
        assertThat(financeAfter.path("supplierPendingRefundNote").asText()).contains("退款到账").contains("已关闭");
        assertThat(financeAfter.path("closed").asBoolean()).isTrue();
        assertThat(financeAfter.path("closedAt").asText()).isNotBlank();
        assertThat(financeAfter.path("closedBy").path("role").asText()).isEqualTo("FINANCE");
        assertThat(financeAfter.path("stage").path("code").asText()).isEqualTo("CLOSED");
        assertThat(financeAfter.path("stage").path("label").asText()).isEqualTo("已关闭");
        assertThat(financeAfter.path("closeReadiness").path("allSatisfied").asBoolean()).isTrue();
        assertThat(list(financeAfter.path("closeReadiness").path("blockingReasons"))).isEmpty();
        assertThat(financeAfter.path("canConfirmRefundArrival").asBoolean()).isFalse();
        assertThat(list(financeAfter.path("refundConfirmationBlockedReasons"))).isNotEmpty();

        // 最终采购单详情：数量链与阶段；主场景可收余量 0、待上架 0、已关闭。
        JsonNode finalDetail = detail("PO-0001", "op-owner");
        JsonNode finalChain = finalDetail.path("quantityChain");
        assertThat(finalChain.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(finalChain.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(finalChain.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(finalChain.path("inTransitQuantity").asInt()).isZero();
        assertThat(finalChain.path("unshippedQuantity").asInt()).isZero();
        assertThat(finalChain.path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(finalChain.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(finalChain.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(finalChain.path("pendingListingQuantity").asInt()).isZero();
        assertThat(finalChain.path("listedSellableQuantity").asInt()).isEqualTo(93);
        assertThat(finalChain.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(finalChain.path("cancelledUnshippedQuantity").asInt()).isEqualTo(5);
        assertThat(finalChain.path("settledQuantity").asInt()).isEqualTo(7);
        assertThat(finalDetail.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(finalDetail.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(finalDetail.path("supplierPendingRefund").asText()).isEqualTo("96.60");
        assertThat(finalDetail.path("refundArrivedAmount").asText()).isEqualTo("96.60");
        assertThat(finalDetail.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        assertThat(finalDetail.path("supplierPendingRefundQuantity").asInt()).isEqualTo(7);
        assertThat(finalDetail.path("refundArrivedQuantity").asInt()).isEqualTo(7);
        assertThat(finalDetail.path("refundArrivedAmount").asText())
                .isEqualTo(financeAfter.path("refundArrivedAmount").asText());
        assertThat(finalDetail.path("refundArrivedQuantity").asInt())
                .isEqualTo(financeAfter.path("refundArrivedQuantity").asInt());
        assertThat(finalDetail.path("supplierRefundOutstandingAmount").asText())
                .isEqualTo(financeAfter.path("supplierRefundOutstandingAmount").asText());
        assertThat(finalDetail.path("closeReadiness")).isEqualTo(financeAfter.path("closeReadiness"));
        assertThat(finalDetail.path("refundStatus").asText()).isEqualTo("ARRIVED");
        assertThat(finalDetail.path("refundArrival").path("refundArrivalId").asText()).isEqualTo(firstArrivalId);
        assertThat(finalDetail.path("closed").asBoolean()).isTrue();
        assertThat(finalDetail.path("closedAt").asText()).isNotBlank();
        assertThat(finalDetail.path("closedBy").path("operatorName").asText()).isEqualTo("周财务");
        assertThat(finalDetail.path("closedBy").path("role").asText()).isEqualTo("FINANCE");
        assertThat(finalDetail.path("stage").path("code").asText()).isEqualTo("CLOSED");
        assertThat(finalDetail.path("stage").path("label").asText()).isEqualTo("已关闭");
        assertThat(finalDetail.path("closeReadiness").path("allSatisfied").asBoolean()).isTrue();
        assertThat(list(finalDetail.path("closeReadiness").path("blockingReasons"))).isEmpty();
        assertThat(finalDetail.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(finalDetail.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isFalse();
        assertThat(finalDetail.path("fulfillmentBoundary").path("reason").asText()).contains("已关闭");
        JsonNode finalLine = finalDetail.path("lines").get(0);
        for (JsonNode batch : list(finalLine.path("shipmentBatches"))) {
            assertThat(batch.path("lineReceivableRemainingQuantity").asInt()).isZero();
        }
        assertThat(finalDetail.path("notes").path("quantityChain").asText()).contains("已结算").contains("7");

        // 其他角色只读看到同一关闭状态与关闭条件。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-store")) {
            JsonNode view = detail("PO-0001", operator);
            assertThat(view.path("closed").asBoolean()).isTrue();
            assertThat(view.path("stage").path("label").asText()).isEqualTo("已关闭");
        }

        // 重复确认幂等：不新增到账记录、不重复记账、不新增审计。
        int refundAuditCount = auditsForOrder("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", "PO-0001").size();
        int closeAuditCount = auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0001").size();
        assertThat(refundAuditCount).isEqualTo(1);
        assertThat(closeAuditCount).isEqualTo(1);
        for (int round = 0; round < 2; round++) {
            ResponseEntity<String> duplicate = confirmRefund("op-finance", "PO-0001", "{}");
            assertThat(duplicate.getStatusCode()).as("重复确认退款到账：%s", duplicate.getBody())
                    .isEqualTo(HttpStatus.OK);
            JsonNode duplicateBody = json(duplicate);
            assertThat(duplicateBody.path("idempotent").asBoolean()).isTrue();
            assertThat(duplicateBody.path("refundArrival").path("refundArrivalId").asText())
                    .isEqualTo(firstArrivalId);
            assertThat(duplicateBody.path("finance").path("closed").asBoolean()).isTrue();
            assertThat(duplicateBody.path("message").asText()).contains("未重复").contains("已存在");
        }
        assertThat(auditsForOrder("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", "PO-0001"))
                .hasSize(refundAuditCount);
        assertThat(auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0001")).hasSize(closeAuditCount);
        JsonNode financeAfterRepeats = financeDetail("op-finance", "PO-0001");
        assertThat(financeAfterRepeats.path("refundArrivedAmount").asText()).isEqualTo("96.60");
        assertThat(financeAfterRepeats.path("refundArrivedQuantity").asInt()).isEqualTo(7);
        assertThat(list(financeAfterRepeats.path("refundArrivals"))).hasSize(1);
        assertThat(list(financeAfterRepeats.path("supplierRefundLines"))).hasSize(2);

        // 审计：退款到账与自动关闭分别记录操作人、角色、金额、数量、来源与关闭条件。
        JsonNode refundAudit = auditsForOrder("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", "PO-0001").get(0);
        assertThat(refundAudit.path("operator").path("name").asText()).isEqualTo("周财务");
        assertThat(refundAudit.path("operator").path("role").asText()).isEqualTo("FINANCE");
        assertThat(refundAudit.path("source").asText()).isEqualTo("FINANCE_REFUND_ACTION");
        assertThat(refundAudit.path("occurredAt").asText()).isNotBlank();
        JsonNode refundAuditDetails = refundAudit.path("details");
        assertThat(refundAuditDetails.path("amount").asText()).isEqualTo("96.60");
        assertThat(refundAuditDetails.path("refundQuantity").asInt()).isEqualTo(7);
        assertThat(refundAuditDetails.path("currency").asText()).isEqualTo("CNY");
        assertThat(refundAuditDetails.path("simulated").asBoolean()).isTrue();
        assertThat(refundAuditDetails.path("supplierPendingRefundBeforeAmount").asText()).isEqualTo("96.60");
        assertThat(refundAuditDetails.path("supplierPendingRefundAfterAmount").asText()).isEqualTo("0.00");
        assertThat(refundAuditDetails.path("refundArrivalId").asText()).isEqualTo(firstArrivalId);
        assertThat(refundAudit.path("summary").asText()).contains("周财务").contains("96.60");
        JsonNode closeAudit = auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0001").get(0);
        assertThat(closeAudit.path("operator").path("name").asText()).isEqualTo("周财务");
        assertThat(closeAudit.path("operator").path("role").asText()).isEqualTo("FINANCE");
        assertThat(closeAudit.path("source").asText()).isEqualTo("SERVER_DERIVED");
        assertThat(closeAudit.path("summary").asText()).contains("自动关闭").contains("采购单 PO-0001");
        JsonNode closeAuditDetails = closeAudit.path("details");
        assertThat(closeAuditDetails.path("triggerAction").asText()).isEqualTo("CONFIRM_REFUND_ARRIVAL");
        assertThat(closeAuditDetails.path("closedAt").asText()).isNotBlank();
        assertThat(list(closeAuditDetails.path("conditions"))).hasSize(6);
        assertThat(list(closeAuditDetails.path("blockingReasons"))).isEmpty();

        // 店铺仍只读、在售、可卖 93（深圳 46、义乌 47）。
        JsonNode store = storeOverview();
        assertThat(store.path("inventory").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(store.path("inventory").path("status").asText()).isEqualTo("ON_SALE");
        assertThat(store.path("inventory").path("statusLabel").asText()).isEqualTo("在售");
        List<JsonNode> warehouses = list(store.path("inventory").path("warehouses"));
        assertThat(warehouses.stream().filter(item -> "WH-SZ".equals(item.path("warehouseId").asText()))
                .findFirst().orElseThrow().path("sellableQuantity").asInt()).isEqualTo(46);
        assertThat(warehouses.stream().filter(item -> "WH-YW".equals(item.path("warehouseId").asText()))
                .findFirst().orElseThrow().path("sellableQuantity").asInt()).isEqualTo(47);
        assertThat(list(store.path("recoveryEvents"))).hasSize(1);
    }

    @Test
    @Order(2)
    void closed_order_rejects_all_subsequent_writes_with_409_and_keeps_terminal_state() {
        JsonNode before = financeDetail("op-finance", "PO-0001");
        JsonNode beforeDetail = detail("PO-0001", "op-owner");
        long lineId = beforeDetail.path("lines").get(0).path("lineId").asLong();
        String szBatch = beforeDetail.path("shipmentBatches").get(0).path("shipmentBatchId").asText();
        assertThat(before.path("closed").asBoolean()).isTrue();
        assertThat(beforeDetail.path("closed").asBoolean()).isTrue();
        int refundAuditsBefore = auditsForOrder("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", "PO-0001").size();
        int closeAuditsBefore = auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0001").size();
        int listingsBefore = auditEventsByAction("WAREHOUSE_LISTING_RECORDED").size();
        int receiptsBefore = auditEventsByAction("WAREHOUSE_RECEIPT_CONFIRMED").size();
        int acceptancesBefore = auditEventsByAction("WAREHOUSE_ACCEPTANCE_RECORDED").size();
        int shipmentsBefore = auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED").size();

        // 模拟下单 / 订单拉取：已关闭采购单返回 409。
        JsonNode closedSimulate = assertError(
                send(HttpMethod.POST, ORDERS_PATH + "/PO-0001/simulate-order", "op-purchaser", null, "{}"),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertThat(closedSimulate.path("message").asText()).contains("已关闭");
        JsonNode closedPull = assertError(
                send(HttpMethod.POST, ORDERS_PATH + "/PO-0001/pull-order", "op-purchaser", null, "{}"),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertThat(closedPull.path("message").asText()).contains("已关闭");

        // 发货批次 / 实收 / 验收 / 上架：全部 409 PURCHASE_ORDER_CLOSED。
        JsonNode closedShip = assertError(ship("PO-0001", lineId, "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertThat(closedShip.path("message").asText()).contains("已关闭");
        JsonNode closedReceipt = assertError(receive(szBatch, "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertThat(closedReceipt.path("message").asText()).contains("已关闭");
        JsonNode closedAcceptance = assertError(accept(szBatch, "WH-SZ", 1, 0),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertThat(closedAcceptance.path("message").asText()).contains("已关闭");
        JsonNode closedListing = assertError(list(szBatch, "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertThat(closedListing.path("message").asText()).contains("已关闭");

        // 差异创建 / 处理 / 撤回：全部 409 PURCHASE_ORDER_CLOSED，即使差异已处理也不改成重复处理错误。
        assertError(createShort("PO-0001", lineId, 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertError(process("PO-0001", "DIFF-0001"),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        JsonNode closedWithdraw = assertError(send(HttpMethod.POST,
                        ORDERS_PATH + "/PO-0001/discrepancies/DIFF-0001/withdraw", "op-purchaser", null, "{}"),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertThat(closedWithdraw.path("message").asText()).contains("已关闭");

        // 权限优先于状态：非仓库角色对已关闭采购单的仓库写入仍是 403；非采购角色仍是 403。
        JsonNode financeShip = assertError(send(HttpMethod.POST, ORDERS_PATH + "/PO-0001/shipments",
                        "op-finance", null, "{\"lineId\":" + lineId
                                + ",\"warehouseId\":\"WH-SZ\",\"quantity\":1}"),
                HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
        assertThat(financeShip.path("message").asText()).contains("采购");
        JsonNode purchaserReceipt = assertError(send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/"
                        + szBatch + "/receipts", "op-purchaser", null,
                        "{\"warehouseId\":\"WH-SZ\",\"quantity\":1}"),
                HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
        assertThat(purchaserReceipt.path("message").asText()).contains("仓库");
        JsonNode ownerListing = assertError(send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/"
                        + szBatch + "/listings", "op-owner", null,
                        "{\"warehouseId\":\"WH-SZ\",\"quantity\":1}"),
                HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
        assertThat(ownerListing.path("message").asText()).matches(".*(只读|仓库).*");

        // 已到账后的重复确认按幂等返回 200，不生成新到账事实或审计；终态保持不变。
        ResponseEntity<String> repeat = confirmRefund("op-finance", "PO-0001", "{}");
        assertThat(repeat.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(repeat).path("idempotent").asBoolean()).isTrue();
        assertThat(json(repeat).path("finance").path("closed").asBoolean()).isTrue();

        // 终态数据与副作用完全不变。
        JsonNode after = financeDetail("op-finance", "PO-0001");
        assertThat(after.path("closed").asBoolean()).isTrue();
        assertThat(after.path("closedAt").asText()).isEqualTo(before.path("closedAt").asText());
        assertThat(after.path("refundArrivedAmount").asText()).isEqualTo("96.60");
        assertThat(after.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        assertThat(after.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(after.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(after.path("supplierPendingRefund").asText()).isEqualTo("96.60");
        assertThat(after.path("stage").path("label").asText()).isEqualTo("已关闭");
        assertThat(list(after.path("refundArrivals"))).hasSize(1);
        JsonNode afterDetail = detail("PO-0001", "op-owner");
        assertThat(afterDetail.path("quantityChain").path("listedSellableQuantity").asInt()).isEqualTo(93);
        assertThat(afterDetail.path("quantityChain").path("settledQuantity").asInt()).isEqualTo(7);
        assertThat(afterDetail.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(auditsForOrder("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", "PO-0001"))
                .hasSize(refundAuditsBefore);
        assertThat(auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0001")).hasSize(closeAuditsBefore);
        assertThat(auditEventsByAction("WAREHOUSE_LISTING_RECORDED")).hasSize(listingsBefore);
        assertThat(auditEventsByAction("WAREHOUSE_RECEIPT_CONFIRMED")).hasSize(receiptsBefore);
        assertThat(auditEventsByAction("WAREHOUSE_ACCEPTANCE_RECORDED")).hasSize(acceptancesBefore);
        assertThat(auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED")).hasSize(shipmentsBefore);
        assertThat(storeOverview().path("inventory").path("sellableStock").asInt()).isEqualTo(93);

        // 关闭后退款到账（无待退、未到账的关闭单）409 由后续用例覆盖；此处验证未知采购单仍 404。
        assertThat(confirmRefund("op-finance", "PO-9999", "{}").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @Order(3)
    void refund_arrival_does_not_close_while_other_conditions_unmet_and_last_listing_closes_order() {
        JsonNode created = newOrder("SKU-0007", "867078101893", 3, 3, 0);
        assertThat(created.path("purchaseOrderId").asText()).isEqualTo("PO-0002");
        long lineId = created.path("lines").get(0).path("lineId").asLong();
        simulateAndPull("PO-0002");
        String batch = shipAndGetBatch("PO-0002", lineId, "WH-SZ", 2);
        assertThat(receive(batch, "WH-SZ", 2).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 没有已处理差异：财务不能确认到账（409），采购单保持打开。
        JsonNode noRefund = assertError(confirmRefund("op-finance", "PO-0002", "{}"),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "NO_SUPPLIER_REFUND_TO_CONFIRM");
        assertThat(noRefund.path("message").asText()).contains("待退");
        assertThat(financeDetail("op-finance", "PO-0002").path("refundArrival").isNull()).isTrue();
        JsonNode afterNoRefund = financeDetail("op-finance", "PO-0002");
        assertThat(afterNoRefund.path("refundStatus").asText()).isEqualTo("NONE");
        assertThat(afterNoRefund.path("refundStatusLabel").asText()).isEqualTo("无供应商待退");
        assertThat(afterNoRefund.path("canConfirmRefundArrival").asBoolean()).isFalse();
        assertThat(list(afterNoRefund.path("refundConfirmationBlockedReasons"))).isNotEmpty();
        assertThat(afterNoRefund.path("closed").asBoolean()).isFalse();

        // 破损 1 仍待处理：确认到账被 409 拒绝。
        assertThat(accept(batch, "WH-SZ", 1, 1).getStatusCode()).isEqualTo(HttpStatus.OK);
        String damagedId = unresolvedDiscrepancyId(detail("PO-0002", "op-owner"));
        assertError(confirmRefund("op-finance", "PO-0002", "{}"),
                HttpStatus.CONFLICT, "BUSINESS_STATE",
                "REFUND_CONFIRMATION_BLOCKED_BY_PENDING_DISCREPANCIES");
        assertThat(process("PO-0002", damagedId).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 处理破损后待退 1 个单价金额；财务确认到账成功，但仍有未发 1、可收余量 1、待上架 1 等条件不满足，保持打开。
        JsonNode financeReady = financeDetail("op-finance", "PO-0002");
        BigDecimal unitPrice = new BigDecimal(financeReady.path("supplierPendingRefund").asText());
        assertThat(unitPrice).isPositive();
        assertThat(financeReady.path("supplierPendingRefundQuantity").asInt()).isEqualTo(1);
        assertThat(financeReady.path("canConfirmRefundArrival").asBoolean()).isTrue();
        ResponseEntity<String> firstConfirm = confirmRefund("op-finance", "PO-0002", "{}");
        assertThat(firstConfirm.getStatusCode()).as("确认破损退款到账：%s", firstConfirm.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(json(firstConfirm).path("idempotent").asBoolean()).isFalse();
        assertThat(json(firstConfirm).path("finance").path("closed").asBoolean()).isFalse();
        JsonNode stillOpen = financeDetail("op-finance", "PO-0002");
        assertThat(stillOpen.path("closed").asBoolean()).isFalse();
        assertThat(stillOpen.path("closedAt").isNull()).isTrue();
        assertThat(stillOpen.path("refundStatus").asText()).isEqualTo("ARRIVED");
        assertThat(stillOpen.path("refundArrivedAmount").asText()).isEqualTo(unitPrice.toPlainString());
        assertThat(stillOpen.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        assertThat(stillOpen.path("stage").path("code").asText()).isEqualTo("PERFORMANCE_IN_PROGRESS");
        assertThat(stillOpen.path("closeReadiness").path("allSatisfied").asBoolean()).isFalse();
        assertThat(condition(stillOpen.path("closeReadiness"), "RECEIVABLE_REMAINING_ZERO")
                .path("satisfied").asBoolean()).isFalse();
        assertThat(condition(stillOpen.path("closeReadiness"), "UNSHIPPED_ALL_CANCELLED")
                .path("satisfied").asBoolean()).isFalse();
        assertThat(condition(stillOpen.path("closeReadiness"), "QUALIFIED_ALL_LISTED")
                .path("satisfied").asBoolean()).isFalse();
        assertThat(condition(stillOpen.path("closeReadiness"), "SUPPLIER_REFUND_ALL_ARRIVED")
                .path("satisfied").asBoolean()).isTrue();
        assertThat(list(stillOpen.path("closeReadiness").path("blockingReasons"))).hasSize(3);
        assertThat(auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0002")).isEmpty();
        JsonNode openDetail = detail("PO-0002", "op-owner");
        assertThat(openDetail.path("closed").asBoolean()).isFalse();
        assertThat(openDetail.path("refundArrivedAmount").asText()).isEqualTo(unitPrice.toPlainString());
        assertThat(openDetail.path("stage").path("code").asText()).isEqualTo("PERFORMANCE_IN_PROGRESS");

        // 采购创建并处理未发 1：取消 1、待退合计 2 个单价，已到账 1 个，新的待退再次待财务确认到账。
        ResponseEntity<String> shortResponse = createShort("PO-0002", lineId, 1);
        assertThat(shortResponse.getStatusCode()).as("创建未发差异：%s", shortResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        String shortId = json(shortResponse).path("discrepancy").path("discrepancyId").asText();
        assertThat(process("PO-0002", shortId).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode afterShort = financeDetail("op-finance", "PO-0002");
        BigDecimal totalRefund = unitPrice.multiply(BigDecimal.valueOf(2));
        assertThat(afterShort.path("supplierPendingRefund").asText()).isEqualTo(totalRefund.toPlainString());
        assertThat(afterShort.path("supplierPendingRefundQuantity").asInt()).isEqualTo(2);
        assertThat(afterShort.path("refundArrivedAmount").asText()).isEqualTo(unitPrice.toPlainString());
        assertThat(afterShort.path("supplierRefundOutstandingAmount").asText()).isEqualTo(unitPrice.toPlainString());
        assertThat(afterShort.path("refundStatus").asText()).isEqualTo("PENDING_ARRIVAL");
        assertThat(afterShort.path("canConfirmRefundArrival").asBoolean()).isTrue();
        assertThat(afterShort.path("closed").asBoolean()).isFalse();
        assertThat(afterShort.path("stage").path("code").asText()).isEqualTo("PENDING_REFUND_ARRIVAL");

        // 未发取消后：可收余量 0、未发 0，只剩待上架 1 未满足；财务再次确认到账（结清新增待退）仍不关闭。
        ResponseEntity<String> secondConfirm = confirmRefund("op-finance", "PO-0002", "{}");
        assertThat(secondConfirm.getStatusCode()).as("确认新增待退到账：%s", secondConfirm.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(json(secondConfirm).path("idempotent").asBoolean()).isFalse();
        assertThat(json(secondConfirm).path("finance").path("closed").asBoolean()).isFalse();
        JsonNode beforeListing = financeDetail("op-finance", "PO-0002");
        assertThat(beforeListing.path("closed").asBoolean()).isFalse();
        assertThat(beforeListing.path("refundArrivedAmount").asText()).isEqualTo(totalRefund.toPlainString());
        assertThat(beforeListing.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        assertThat(list(beforeListing.path("refundArrivals"))).hasSize(2);
        assertThat(condition(beforeListing.path("closeReadiness"), "RECEIVABLE_REMAINING_ZERO")
                .path("satisfied").asBoolean()).isTrue();
        assertThat(condition(beforeListing.path("closeReadiness"), "UNSHIPPED_ALL_CANCELLED")
                .path("satisfied").asBoolean()).isTrue();
        assertThat(condition(beforeListing.path("closeReadiness"), "RECEIVED_ALL_ACCEPTED")
                .path("satisfied").asBoolean()).isTrue();
        assertThat(condition(beforeListing.path("closeReadiness"), "PENDING_DISCREPANCIES_NONE")
                .path("satisfied").asBoolean()).isTrue();
        assertThat(condition(beforeListing.path("closeReadiness"), "SUPPLIER_REFUND_ALL_ARRIVED")
                .path("satisfied").asBoolean()).isTrue();
        assertThat(condition(beforeListing.path("closeReadiness"), "QUALIFIED_ALL_LISTED")
                .path("satisfied").asBoolean()).isFalse();
        assertThat(list(beforeListing.path("closeReadiness").path("blockingReasons"))).hasSize(1);
        assertThat(auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0002")).isEmpty();

        // 最后一项动作：仓库上架待上架 1 个 → 自动关闭，关闭人为触发动作的仓库操作人。
        ResponseEntity<String> listing = list(batch, "WH-SZ", 1);
        assertThat(listing.getStatusCode()).as("上架触发自动关闭：%s", listing.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode listingBody = json(listing);
        assertThat(listingBody.path("purchaseOrder").path("closed").asBoolean()).isTrue();
        assertThat(listingBody.path("purchaseOrder").path("closedAt").asText()).isNotBlank();
        assertThat(listingBody.path("purchaseOrder").path("closedBy").path("operatorName").asText())
                .isEqualTo("吴仓管");
        assertThat(listingBody.path("purchaseOrder").path("closedBy").path("role").asText())
                .isEqualTo("WAREHOUSE");
        assertThat(listingBody.path("purchaseOrder").path("stage").path("label").asText()).isEqualTo("已关闭");
        assertThat(listingBody.path("purchaseOrder").path("closeReadiness").path("allSatisfied").asBoolean())
                .isTrue();
        assertThat(listingBody.path("message").asText()).contains("关闭");

        JsonNode afterClose = financeDetail("op-finance", "PO-0002");
        assertThat(afterClose.path("closed").asBoolean()).isTrue();
        assertThat(afterClose.path("closedBy").path("operatorName").asText()).isEqualTo("吴仓管");
        assertThat(afterClose.path("closedBy").path("roleLabel").asText()).isEqualTo("仓库");
        assertThat(afterClose.path("stage").path("label").asText()).isEqualTo("已关闭");
        assertThat(afterClose.path("refundArrivedAmount").asText()).isEqualTo(totalRefund.toPlainString());
        assertThat(afterClose.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        JsonNode closedDetail = detail("PO-0002", "op-owner");
        assertThat(closedDetail.path("closed").asBoolean()).isTrue();
        assertThat(closedDetail.path("quantityChain").path("orderedQuantity").asInt()).isEqualTo(3);
        assertThat(closedDetail.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isEqualTo(2);
        assertThat(closedDetail.path("quantityChain").path("acceptedQualifiedQuantity").asInt()).isEqualTo(1);
        assertThat(closedDetail.path("quantityChain").path("pendingListingQuantity").asInt()).isZero();
        assertThat(closedDetail.path("quantityChain").path("listedSellableQuantity").asInt()).isEqualTo(1);
        assertThat(closedDetail.path("quantityChain").path("defectiveQuantity").asInt()).isEqualTo(1);
        assertThat(closedDetail.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isEqualTo(1);
        assertThat(closedDetail.path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        assertThat(closedDetail.path("quantityChain").path("settledQuantity").asInt()).isEqualTo(2);

        List<JsonNode> closeAudits = auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0002");
        assertThat(closeAudits).hasSize(1);
        JsonNode closeAudit = closeAudits.get(0);
        assertThat(closeAudit.path("operator").path("name").asText()).isEqualTo("吴仓管");
        assertThat(closeAudit.path("operator").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(closeAudit.path("details").path("triggerAction").asText())
                .isEqualTo("RECORD_WAREHOUSE_LISTING");
        assertThat(auditsForOrder("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", "PO-0002")).hasSize(2);

        // 关闭后再次确认到账仍是幂等 200，不新增记录；其他写动作 409。
        ResponseEntity<String> repeat = confirmRefund("op-finance", "PO-0002", "{}");
        assertThat(repeat.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(repeat).path("idempotent").asBoolean()).isTrue();
        assertThat(list(financeDetail("op-finance", "PO-0002").path("refundArrivals"))).hasSize(2);
        assertThat(auditsForOrder("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", "PO-0002")).hasSize(2);
        assertError(list(batch, "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
    }

    @Test
    @Order(4)
    void zero_refund_order_closes_after_last_listing_and_concurrent_refund_confirmation_is_idempotent()
            throws Exception {
        // 无差异、无待退：全部实收验收上架完成后由最后一次上架自动关闭，无需退款到账。
        JsonNode created = newOrder("SKU-0007", "867078101893", 2, 2, 0);
        assertThat(created.path("purchaseOrderId").asText()).isEqualTo("PO-0003");
        long lineId = created.path("lines").get(0).path("lineId").asLong();
        simulateAndPull("PO-0003");
        String batch = shipAndGetBatch("PO-0003", lineId, "WH-SZ", 2);
        assertThat(receive(batch, "WH-SZ", 2).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accept(batch, "WH-SZ", 2, 0).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> firstListing = list(batch, "WH-SZ", 1);
        assertThat(firstListing.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(firstListing).path("purchaseOrder").path("closed").asBoolean()).isFalse();
        JsonNode beforeClose = financeDetail("op-finance", "PO-0003");
        assertThat(beforeClose.path("refundStatus").asText()).isEqualTo("NONE");
        assertThat(beforeClose.path("refundArrivedAmount").asText()).isEqualTo("0.00");
        assertThat(condition(beforeClose.path("closeReadiness"), "SUPPLIER_REFUND_ALL_ARRIVED")
                .path("satisfied").asBoolean()).isTrue();
        assertThat(condition(beforeClose.path("closeReadiness"), "QUALIFIED_ALL_LISTED")
                .path("satisfied").asBoolean()).isFalse();

        ResponseEntity<String> lastListing = list(batch, "WH-SZ", 1);
        assertThat(lastListing.getStatusCode()).as("最后一次上架：%s", lastListing.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode lastBody = json(lastListing);
        assertThat(lastBody.path("purchaseOrder").path("closed").asBoolean()).isTrue();
        assertThat(lastBody.path("purchaseOrder").path("closedBy").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(lastBody.path("purchaseOrder").path("closedBy").path("operatorName").asText())
                .isEqualTo("吴仓管");
        assertThat(lastBody.path("purchaseOrder").path("stage").path("label").asText()).isEqualTo("已关闭");
        JsonNode closedFinance = financeDetail("op-finance", "PO-0003");
        assertThat(closedFinance.path("closed").asBoolean()).isTrue();
        assertThat(closedFinance.path("refundStatus").asText()).isEqualTo("NONE");
        assertThat(closedFinance.path("refundArrival").isNull()).isTrue();
        assertThat(list(closedFinance.path("refundArrivals"))).isEmpty();
        assertThat(closedFinance.path("refundArrivedAmount").asText()).isEqualTo("0.00");
        assertThat(closedFinance.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        assertThat(closedFinance.path("stage").path("label").asText()).isEqualTo("已关闭");
        assertThat(detail("PO-0003", "op-owner").path("quantityChain").path("settledQuantity").asInt()).isZero();
        List<JsonNode> closeAudits = auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0003");
        assertThat(closeAudits).hasSize(1);
        assertThat(closeAudits.get(0).path("operator").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(closeAudits.get(0).path("details").path("triggerAction").asText())
                .isEqualTo("RECORD_WAREHOUSE_LISTING");

        // 已关闭且无待退的采购单：新的退款到账确认返回 409；重复上架返回 409 已关闭。
        JsonNode closedRefund = assertError(confirmRefund("op-finance", "PO-0003", "{}"),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertThat(closedRefund.path("message").asText()).contains("已关闭");
        assertError(list(batch, "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");

        // 并发确认退款到账：只生成一条到账事实、一条财务审计、一条自动关闭审计。
        JsonNode concurrentOrder = newOrder("SKU-0007", "867078101893", 2, 2, 0);
        assertThat(concurrentOrder.path("purchaseOrderId").asText()).isEqualTo("PO-0004");
        long concurrentLineId = concurrentOrder.path("lines").get(0).path("lineId").asLong();
        simulateAndPull("PO-0004");
        String concurrentBatch = shipAndGetBatch("PO-0004", concurrentLineId, "WH-SZ", 1);
        assertThat(receive(concurrentBatch, "WH-SZ", 1).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accept(concurrentBatch, "WH-SZ", 1, 0).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list(concurrentBatch, "WH-SZ", 1).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> shortResponse = createShort("PO-0004", concurrentLineId, 1);
        assertThat(shortResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(process("PO-0004",
                json(shortResponse).path("discrepancy").path("discrepancyId").asText()).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        JsonNode ready = financeDetail("op-finance", "PO-0004");
        assertThat(ready.path("closed").asBoolean()).isFalse();
        assertThat(ready.path("canConfirmRefundArrival").asBoolean()).isTrue();
        assertThat(condition(ready.path("closeReadiness"), "SUPPLIER_REFUND_ALL_ARRIVED")
                .path("satisfied").asBoolean()).isFalse();
        String expectedAmount = ready.path("supplierPendingRefund").asText();
        assertThat(ready.path("supplierPendingRefundQuantity").asInt()).isEqualTo(1);

        List<ConcurrentHttpResult> results = concurrentPosts("op-finance",
                FINANCE_PATH + "/PO-0004/refund-arrival", 4, "{}");
        assertThat(results).hasSize(4);
        for (ConcurrentHttpResult result : results) {
            assertThat(result.status()).as("并发确认响应：%s", result.body()).isEqualTo(HttpStatus.OK.value());
        }
        long nonIdempotent = results.stream()
                .filter(result -> !parse(result.body()).path("idempotent").asBoolean())
                .count();
        assertThat(nonIdempotent).isEqualTo(1);
        List<String> arrivalIds = results.stream()
                .map(result -> parse(result.body()).path("refundArrival").path("refundArrivalId").asText())
                .distinct().toList();
        assertThat(arrivalIds).hasSize(1);
        for (ConcurrentHttpResult result : results) {
            JsonNode body = parse(result.body());
            assertThat(body.path("refundArrival").path("amount").asText()).isEqualTo(expectedAmount);
            assertThat(body.path("finance").path("closed").asBoolean()).isTrue();
        }
        assertThat(auditsForOrder("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", "PO-0004")).hasSize(1);
        assertThat(auditsForOrder("PURCHASE_ORDER_CLOSED", "PO-0004")).hasSize(1);
        JsonNode concurrentFinance = financeDetail("op-finance", "PO-0004");
        assertThat(concurrentFinance.path("closed").asBoolean()).isTrue();
        assertThat(concurrentFinance.path("refundArrivedAmount").asText()).isEqualTo(expectedAmount);
        assertThat(concurrentFinance.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        assertThat(list(concurrentFinance.path("refundArrivals"))).hasSize(1);
        assertThat(detail("PO-0004", "op-owner").path("quantityChain").path("settledQuantity").asInt())
                .isEqualTo(1);
        assertThat(concurrentFinance.path("closedBy").path("role").asText()).isEqualTo("FINANCE");
    }

    private JsonNode parse(String body) {
        try {
            return objectMapper.readTree(body);
        } catch (Exception error) {
            throw new AssertionError("响应不是合法 JSON：" + body, error);
        }
    }

    private record ConcurrentHttpResult(int status, String body) {
    }

    private List<ConcurrentHttpResult> concurrentPosts(String operator, String path, int count, String body)
            throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<ConcurrentHttpResult>> futures = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                futures.add(pool.submit(() -> {
                    HttpRequest request = HttpRequest.newBuilder(
                                    URI.create("http://localhost:" + port + path))
                            .timeout(Duration.ofSeconds(20))
                            .header("Content-Type", "application/json")
                            .header("X-Demo-Operator", operator)
                            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                            .build();
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                    return new ConcurrentHttpResult(response.statusCode(), response.body());
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<ConcurrentHttpResult> results = new ArrayList<>();
            for (Future<ConcurrentHttpResult> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
