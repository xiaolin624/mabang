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
 * T6：模拟下单、订单拉取（模拟视为已支付）与预付款。
 * 使用独立内存库；所有断言只读取公开 HTTP 响应，不 mock 领域服务、不直接查库。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t6-platform-order-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class SimulatedPlatformOrderApiTest extends ApiTestSupport {

    private static final String ORDERS_PATH = "/api/purchase-orders";
    private static final String FINANCE_PATH = "/api/finance/purchase-orders";

    private ResponseEntity<String> confirmSource(String skuCode, String offerId) {
        return send(HttpMethod.POST, "/api/sourcing/skus/" + skuCode + "/confirm", "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\"}");
    }

    private ResponseEntity<String> create(String operator, String body) {
        return send(HttpMethod.POST, ORDERS_PATH, operator, null, body);
    }

    private ResponseEntity<String> simulate(String operator, String purchaseOrderId, String body) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/simulate-order", operator, null,
                body == null ? "{}" : body);
    }

    private ResponseEntity<String> pull(String operator, String purchaseOrderId, String body) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/pull-order", operator, null,
                body == null ? "{}" : body);
    }

    private String allocations(int shenzhen, int yiwu) {
        return "[{\"warehouseId\":\"WH-SZ\",\"quantity\":" + shenzhen + "},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":" + yiwu + "}]";
    }

    private String mainOrderBody(int quantity, int shenzhen, int yiwu) {
        return "{\"lines\":[{\"skuCode\":\"SKU-0001\",\"offerId\":\"962583634459\",\"quantity\":"
                + quantity + ",\"allocations\":" + allocations(shenzhen, yiwu) + "}]}";
    }

    private JsonNode createOrder(String body) {
        ResponseEntity<String> response = create("op-purchaser", body);
        assertThat(response.getStatusCode()).as("创建采购单：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode detail(String purchaseOrderId, String operator) {
        ResponseEntity<String> response = get(ORDERS_PATH + "/" + purchaseOrderId, operator);
        assertThat(response.getStatusCode()).as("GET 采购单 %s：%s", purchaseOrderId, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode financeList(String operator) {
        ResponseEntity<String> response = get(FINANCE_PATH, operator, Map.of("page", "1", "size", "100"));
        assertThat(response.getStatusCode()).as("GET 财务预付款视图：%s", response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode financeItem(String operator, String purchaseOrderId) {
        for (JsonNode item : financeList(operator).path("items")) {
            if (purchaseOrderId.equals(item.path("purchaseOrderId").asText())) {
                return item;
            }
        }
        throw new AssertionError("财务视图中未找到采购单 " + purchaseOrderId);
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

    private JsonNode assertError(ResponseEntity<String> response, HttpStatus status, String category,
                                 String code, String path) {
        assertThat(response.getStatusCode()).as("响应体：%s", response.getBody()).isEqualTo(status);
        JsonNode error = json(response);
        assertThat(error.path("category").asText()).as("错误大类：%s", error).isEqualTo(category);
        assertThat(error.path("code").asText()).as("错误代码：%s", error).isEqualTo(code);
        assertThat(error.path("message").asText()).containsPattern("[\\u4e00-\\u9fa5]");
        assertThat(error.path("path").asText()).isEqualTo(path);
        return error;
    }

    @Test
    @Order(1)
    void main_flow_simulated_order_pull_prepayment_finance_visibility_and_audit() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = createOrder(mainOrderBody(100, 50, 50));
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0001");

        // 初始：尚未模拟下单，没有平台订单、没有预付款、平台已付量为 0，不能发货或收货。
        JsonNode initial = detail("PO-0001", "op-purchaser");
        assertThat(initial.path("stage").path("code").asText()).isEqualTo("PENDING_SIMULATED_ORDER");
        assertThat(initial.path("platformOrder").isNull()).isTrue();
        assertThat(initial.path("prepayment").isNull()).isTrue();
        assertThat(initial.path("quantityChain").path("platformPaidQuantity").asInt()).isZero();
        assertThat(initial.path("fulfillmentBoundary").path("orderPulled").asBoolean()).isFalse();
        assertThat(initial.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(initial.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isFalse();
        assertThat(initial.path("fulfillmentBoundary").path("reason").asText()).contains("模拟下单");
        JsonNode financeBefore = financeItem("op-finance", "PO-0001");
        assertThat(financeBefore.path("prepayment").isNull()).isTrue();
        assertThat(financeBefore.path("prepaymentStatus").asText()).isEqualTo("NOT_RECORDED");
        assertThat(financeBefore.path("platformPaidQuantity").asInt()).isZero();
        assertThat(financeBefore.path("platformOrder").isNull()).isTrue();

        // 模拟下单：生成一条待拉取的平台订单，不生成预付款、不视为已支付。
        ResponseEntity<String> simulateResponse = simulate("op-purchaser", "PO-0001", null);
        assertThat(simulateResponse.getStatusCode()).as("模拟下单：%s", simulateResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode simulated = json(simulateResponse);
        assertThat(simulated.path("idempotent").asBoolean()).isFalse();
        assertThat(simulated.path("auditEventId").asLong()).isPositive();
        assertThat(simulated.path("message").asText()).contains("模拟").contains("不代表真实交易")
                .contains("未生成预付款");
        JsonNode afterSimulate = simulated.path("purchaseOrder");
        assertThat(afterSimulate.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(afterSimulate.path("stage").path("code").asText()).isEqualTo("PENDING_ORDER_PULL");
        assertThat(afterSimulate.path("stage").path("label").asText()).isEqualTo("待拉取订单");
        JsonNode platformOrder = afterSimulate.path("platformOrder");
        assertThat(platformOrder.path("platformOrderNo").asText()).isEqualTo("SIM-1688-PO-0001");
        assertThat(platformOrder.path("platformOrderId").asText()).isEqualTo("SIM-1688-PO-0001");
        assertThat(platformOrder.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(platformOrder.path("status").asText()).isEqualTo("PENDING_PULL");
        assertThat(platformOrder.path("statusLabel").asText()).contains("待拉取");
        assertThat(platformOrder.path("simulated").asBoolean()).isTrue();
        assertThat(platformOrder.path("simulationLabel").asText()).isEqualTo("模拟");
        assertThat(platformOrder.path("dataSource").asText()).isEqualTo("SIMULATED_PLATFORM_ACTION");
        assertThat(platformOrder.path("dataSourceLabel").asText()).isEqualTo("模拟平台动作");
        assertThat(platformOrder.path("currency").asText()).isEqualTo("CNY");
        assertThat(platformOrder.path("totalQuantity").asInt()).isEqualTo(100);
        assertThat(platformOrder.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(platformOrder.path("platformPaidQuantity").asInt()).isZero();
        assertThat(platformOrder.path("paid").asBoolean()).isFalse();
        assertThat(platformOrder.path("placedAt").asText()).endsWith("+08:00");
        assertThat(platformOrder.path("placedBy").path("operatorId").asText()).isEqualTo("op-purchaser");
        assertThat(platformOrder.path("placedBy").path("operatorName").asText()).isEqualTo("林采购");
        assertThat(platformOrder.path("placedBy").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(platformOrder.path("pulledAt").isNull()).isTrue();
        assertThat(platformOrder.path("pulledBy").isNull()).isTrue();
        assertThat(platformOrder.path("notes").toString()).contains("模拟").contains("未");
        assertThat(afterSimulate.path("prepayment").isNull()).isTrue();
        assertThat(afterSimulate.path("quantityChain").path("platformPaidQuantity").asInt()).isZero();
        assertThat(afterSimulate.path("lines").get(0).path("quantityChain").path("platformPaidQuantity").asInt())
                .isZero();
        assertThat(afterSimulate.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(afterSimulate.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isFalse();
        assertThat(afterSimulate.path("fulfillmentBoundary").path("reason").asText())
                .contains("待拉取").contains("不能发货或收货");

        // 模拟下单后：财务视图仍无预付款，平台已付量 0。
        JsonNode financeAfterSimulate = financeItem("op-finance", "PO-0001");
        assertThat(financeAfterSimulate.path("prepayment").isNull()).isTrue();
        assertThat(financeAfterSimulate.path("prepaymentStatus").asText()).isEqualTo("NOT_RECORDED");
        assertThat(financeAfterSimulate.path("platformPaidQuantity").asInt()).isZero();
        assertThat(financeAfterSimulate.path("platformOrder").path("status").asText()).isEqualTo("PENDING_PULL");

        // 模拟下单审计：操作人、角色、金额、数量与“模拟”标识。
        JsonNode placedAudit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == simulated.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(placedAudit).as("模拟下单必须写入审计").isNotNull();
        assertThat(placedAudit.path("action").asText()).isEqualTo("SIMULATED_PLATFORM_ORDER_PLACED");
        assertThat(placedAudit.path("objectType").asText()).isEqualTo("PURCHASE_ORDER");
        assertThat(placedAudit.path("objectId").asText()).isEqualTo("PO-0001");
        assertThat(placedAudit.path("operator").path("id").asText()).isEqualTo("op-purchaser");
        assertThat(placedAudit.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(placedAudit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(placedAudit.path("occurredAt").asText()).endsWith("+08:00");
        assertThat(placedAudit.path("source").asText()).isEqualTo("SIMULATED_PLATFORM_ACTION");
        assertThat(placedAudit.path("summary").asText()).contains("模拟").contains("PO-0001")
                .contains("SIM-1688-PO-0001").contains("1380.00").contains("100");
        JsonNode placedDetails = placedAudit.path("details");
        assertThat(placedDetails.path("simulated").asBoolean()).isTrue();
        assertThat(placedDetails.path("realTransaction").asBoolean()).isFalse();
        assertThat(placedDetails.path("amount").asText()).isEqualTo("1380.00");
        assertThat(placedDetails.path("currency").asText()).isEqualTo("CNY");
        assertThat(placedDetails.path("quantity").asInt()).isEqualTo(100);
        assertThat(placedDetails.path("platformOrderNo").asText()).isEqualTo("SIM-1688-PO-0001");
        assertThat(placedDetails.path("status").asText()).isEqualTo("PENDING_PULL");

        // 重复模拟下单：409 业务状态错误，不产生第二条平台订单或审计。
        long auditCountBeforeDuplicate = allAuditEvents().size();
        JsonNode duplicate = assertError(simulate("op-purchaser", "PO-0001", null),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PLATFORM_ORDER_ALREADY_EXISTS",
                ORDERS_PATH + "/PO-0001/simulate-order");
        assertThat(duplicate.path("message").asText()).contains("模拟下单").contains("只能")
                .contains("SIM-1688-PO-0001");
        assertThat(allAuditEvents()).hasSize((int) auditCountBeforeDuplicate);
        assertThat(detail("PO-0001", "op-owner").path("platformOrder").path("status").asText())
                .isEqualTo("PENDING_PULL");

        // 订单拉取：同一事务标记已支付并生成且只生成一笔预付款 ¥1380.00。
        ResponseEntity<String> pullResponse = pull("op-purchaser", "PO-0001", null);
        assertThat(pullResponse.getStatusCode()).as("订单拉取：%s", pullResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode pulled = json(pullResponse);
        assertThat(pulled.path("idempotent").asBoolean()).isFalse();
        assertThat(pulled.path("auditEventId").asLong()).isPositive();
        assertThat(pulled.path("message").asText()).contains("模拟").contains("不代表真实")
                .contains("预付款").contains("1380.00").contains("待发货");
        JsonNode afterPull = pulled.path("purchaseOrder");
        assertThat(afterPull.path("stage").path("code").asText()).isEqualTo("PENDING_SHIPMENT");
        assertThat(afterPull.path("stage").path("label").asText()).isEqualTo("待发货");
        assertThat(afterPull.path("stage").path("note").asText()).contains("付款后等待发货");
        JsonNode paidOrder = afterPull.path("platformOrder");
        assertThat(paidOrder.path("status").asText()).isEqualTo("PAID");
        assertThat(paidOrder.path("statusLabel").asText()).contains("已支付").contains("模拟");
        assertThat(paidOrder.path("paid").asBoolean()).isTrue();
        assertThat(paidOrder.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(paidOrder.path("pulledAt").asText()).endsWith("+08:00");
        assertThat(paidOrder.path("pulledBy").path("operatorName").asText()).isEqualTo("林采购");
        assertThat(paidOrder.path("pulledBy").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(paidOrder.path("simulated").asBoolean()).isTrue();
        JsonNode prepayment = afterPull.path("prepayment");
        assertThat(prepayment.path("prepaymentId").asText()).isEqualTo("PREPAY-PO-0001");
        assertThat(prepayment.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(prepayment.path("platformOrderId").asText()).isEqualTo("SIM-1688-PO-0001");
        assertThat(prepayment.path("platformOrderNo").asText()).isEqualTo("SIM-1688-PO-0001");
        assertThat(prepayment.path("amount").asText()).isEqualTo("1380.00");
        assertThat(prepayment.path("currency").asText()).isEqualTo("CNY");
        assertThat(prepayment.path("paidQuantity").asInt()).isEqualTo(100);
        assertThat(prepayment.path("status").asText()).isEqualTo("RECORDED");
        assertThat(prepayment.path("simulated").asBoolean()).isTrue();
        assertThat(prepayment.path("simulationLabel").asText()).isEqualTo("模拟");
        assertThat(prepayment.path("dataSource").asText()).isEqualTo("SIMULATED_PLATFORM_ACTION");
        assertThat(prepayment.path("dataSourceLabel").asText()).isEqualTo("模拟平台动作");
        assertThat(prepayment.path("recordedAt").asText()).endsWith("+08:00");
        assertThat(prepayment.path("recordedBy").path("operatorName").asText()).isEqualTo("林采购");
        assertThat(prepayment.path("note").asText()).contains("模拟").contains("不代表");
        assertThat(afterPull.path("quantityChain").path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(afterPull.path("quantityChain").path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(afterPull.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isZero();
        assertThat(afterPull.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(afterPull.path("quantityChain").path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(afterPull.path("quantityChain").path("listedSellableQuantity").asInt()).isZero();
        assertThat(afterPull.path("lines").get(0).path("quantityChain").path("platformPaidQuantity").asInt())
                .isEqualTo(100);
        assertThat(afterPull.path("fulfillmentBoundary").path("orderPulled").asBoolean()).isTrue();
        assertThat(afterPull.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isTrue();
        assertThat(afterPull.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isFalse();
        assertThat(afterPull.path("fulfillmentBoundary").path("reason").asText()).contains("已拉取");

        // 订单拉取审计：操作人、角色、金额与“模拟”标识。
        JsonNode pulledAudit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == pulled.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(pulledAudit).as("订单拉取必须写入审计").isNotNull();
        assertThat(pulledAudit.path("action").asText()).isEqualTo("SIMULATED_PLATFORM_ORDER_PULLED");
        assertThat(pulledAudit.path("objectType").asText()).isEqualTo("PURCHASE_ORDER");
        assertThat(pulledAudit.path("objectId").asText()).isEqualTo("PO-0001");
        assertThat(pulledAudit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(pulledAudit.path("occurredAt").asText()).endsWith("+08:00");
        assertThat(pulledAudit.path("source").asText()).isEqualTo("SIMULATED_PLATFORM_ACTION");
        assertThat(pulledAudit.path("summary").asText()).contains("模拟").contains("SIM-1688-PO-0001")
                .contains("PREPAY-PO-0001").contains("1380.00").contains("100");
        JsonNode pulledDetails = pulledAudit.path("details");
        assertThat(pulledDetails.path("simulated").asBoolean()).isTrue();
        assertThat(pulledDetails.path("realPayment").asBoolean()).isFalse();
        assertThat(pulledDetails.path("prepaymentId").asText()).isEqualTo("PREPAY-PO-0001");
        assertThat(pulledDetails.path("amount").asText()).isEqualTo("1380.00");
        assertThat(pulledDetails.path("paidQuantity").asInt()).isEqualTo(100);
        assertThat(pulledDetails.path("platformOrderNo").asText()).isEqualTo("SIM-1688-PO-0001");

        // 财务视图（财务角色可读）展示预付款金额与平台已付量；详情各角色可读。
        JsonNode financeAfterPull = financeItem("op-finance", "PO-0001");
        assertThat(financeAfterPull.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(financeAfterPull.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(financeAfterPull.path("stage").path("label").asText()).isEqualTo("待发货");
        assertThat(financeAfterPull.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(financeAfterPull.path("prepaymentStatus").asText()).isEqualTo("RECORDED");
        assertThat(financeAfterPull.path("prepaymentStatusLabel").asText()).contains("模拟");
        assertThat(financeAfterPull.path("prepayment").path("prepaymentId").asText())
                .isEqualTo("PREPAY-PO-0001");
        assertThat(financeAfterPull.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(financeAfterPull.path("prepayment").path("paidQuantity").asInt()).isEqualTo(100);
        assertThat(financeAfterPull.path("prepayment").path("simulated").asBoolean()).isTrue();
        assertThat(financeAfterPull.path("prepayment").path("dataSource").asText())
                .isEqualTo("SIMULATED_PLATFORM_ACTION");
        assertThat(financeAfterPull.path("notes").toString()).contains("模拟").contains("预付款");
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            JsonNode finance = financeItem(operator, "PO-0001");
            assertThat(finance.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
            JsonNode order = detail("PO-0001", operator);
            assertThat(order.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
            assertThat(order.path("platformOrder").path("platformOrderNo").asText())
                    .isEqualTo("SIM-1688-PO-0001");
        }
        ResponseEntity<String> financeDetailResponse = get(FINANCE_PATH + "/PO-0001", "op-finance");
        assertThat(financeDetailResponse.getStatusCode()).as("财务预付款详情：%s", financeDetailResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode financeDetail = json(financeDetailResponse);
        assertThat(financeDetail.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(financeDetail.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(financeDetail.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(financeDetail.path("notes").path("scope").asText()).contains("已验收成本")
                .contains("T11").contains("T12");
        assertThat(get(FINANCE_PATH + "/PO-9999", "op-finance").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(FINANCE_PATH, "op-finance", Map.of("page", "0")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // 预付款不代表货物已验收/可卖：店铺仍断货，库存不变，数量链其余口径仍为 0。
        JsonNode store = json(get("/api/store/overview", "op-store"));
        assertThat(store.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(store.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(auditEventsByAction("SIMULATED_PLATFORM_ORDER_PLACED")).hasSize(1);
        assertThat(auditEventsByAction("SIMULATED_PLATFORM_ORDER_PULLED")).hasSize(1);
    }

    @Test
    @Order(2)
    void repeated_pull_is_idempotent_and_records_single_prepayment_with_exact_cents() {
        // SKU-0009 / 985478552803：单价 ¥7.30（起订量缺失需显式确认），8 个 = ¥58.40，验证两位小数精确计算。
        assertThat(confirmSource("SKU-0009", "985478552803").getStatusCode()).isEqualTo(HttpStatus.OK);
        String body = "{\"lines\":[{\"skuCode\":\"SKU-0009\",\"offerId\":\"985478552803\",\"quantity\":8,"
                + "\"moqMissingAcknowledged\":true,\"allocations\":" + allocations(4, 4) + "}]}";
        JsonNode created = createOrder(body);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0002");
        assertThat(created.path("purchaseOrder").path("totalAmount").asText()).isEqualTo("58.40");

        ResponseEntity<String> simulateResponse = simulate("op-purchaser", "PO-0002", null);
        assertThat(simulateResponse.getStatusCode()).as("模拟下单 PO-0002：%s", simulateResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode simulated = json(simulateResponse);
        assertThat(simulated.path("purchaseOrder").path("platformOrder").path("platformOrderNo").asText())
                .isEqualTo("SIM-1688-PO-0002");
        assertThat(simulated.path("purchaseOrder").path("platformOrder").path("totalAmount").asText())
                .isEqualTo("58.40");
        assertThat(simulated.path("purchaseOrder").path("prepayment").isNull()).isTrue();
        assertThat(simulated.path("purchaseOrder").path("platformOrder").path("platformPaidQuantity").asInt())
                .isZero();

        ResponseEntity<String> firstPull = pull("op-purchaser", "PO-0002", null);
        assertThat(firstPull.getStatusCode()).as("首次订单拉取 PO-0002：%s", firstPull.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode first = json(firstPull);
        assertThat(first.path("idempotent").asBoolean()).isFalse();
        long firstPullAuditId = first.path("auditEventId").asLong();
        assertThat(firstPullAuditId).isPositive();
        assertThat(first.path("purchaseOrder").path("prepayment").path("amount").asText()).isEqualTo("58.40");
        assertThat(first.path("purchaseOrder").path("prepayment").path("paidQuantity").asInt()).isEqualTo(8);
        assertThat(first.path("purchaseOrder").path("quantityChain").path("platformPaidQuantity").asInt())
                .isEqualTo(8);
        assertThat(first.path("purchaseOrder").path("stage").path("label").asText()).isEqualTo("待发货");

        int pullAuditCount = auditEventsByAction("SIMULATED_PLATFORM_ORDER_PULLED").size();
        long auditCountBeforeRepeat = allAuditEvents().size();

        // 重复拉取（模拟重复点击）幂等：200、不新增审计、不生成第二笔预付款，返回原审计事件。
        for (int attempt = 1; attempt <= 3; attempt++) {
            ResponseEntity<String> repeatResponse = pull("op-purchaser", "PO-0002", null);
            assertThat(repeatResponse.getStatusCode()).as("第 %d 次重复拉取：%s", attempt, repeatResponse.getBody())
                    .isEqualTo(HttpStatus.OK);
            JsonNode repeat = json(repeatResponse);
            assertThat(repeat.path("idempotent").asBoolean()).isTrue();
            assertThat(repeat.path("auditEventId").asLong()).isEqualTo(firstPullAuditId);
            assertThat(repeat.path("message").asText()).contains("未重复生成预付款").contains("模拟");
            JsonNode order = repeat.path("purchaseOrder");
            assertThat(order.path("prepayment").path("prepaymentId").asText()).isEqualTo("PREPAY-PO-0002");
            assertThat(order.path("prepayment").path("amount").asText()).isEqualTo("58.40");
            assertThat(order.path("prepayment").path("paidQuantity").asInt()).isEqualTo(8);
            assertThat(order.path("platformOrder").path("status").asText()).isEqualTo("PAID");
            assertThat(order.path("platformOrder").path("platformPaidQuantity").asInt()).isEqualTo(8);
            assertThat(order.path("quantityChain").path("platformPaidQuantity").asInt()).isEqualTo(8);
            assertThat(order.path("stage").path("label").asText()).isEqualTo("待发货");
        }

        assertThat(auditEventsByAction("SIMULATED_PLATFORM_ORDER_PULLED").size()).isEqualTo(pullAuditCount);
        assertThat(allAuditEvents()).hasSize((int) auditCountBeforeRepeat);

        // 财务视图只出现一笔该采购单的预付款 ¥58.40；平台已付 8。
        long financeMatches = 0;
        for (JsonNode item : financeList("op-finance").path("items")) {
            if ("PO-0002".equals(item.path("purchaseOrderId").asText())) {
                financeMatches += 1;
                assertThat(item.path("prepayment").path("amount").asText()).isEqualTo("58.40");
                assertThat(item.path("prepayment").path("paidQuantity").asInt()).isEqualTo(8);
                assertThat(item.path("platformPaidQuantity").asInt()).isEqualTo(8);
                assertThat(item.path("prepaymentStatus").asText()).isEqualTo("RECORDED");
            }
        }
        assertThat(financeMatches).isEqualTo(1);
        JsonNode detail = detail("PO-0002", "op-finance");
        assertThat(detail.path("prepayment").path("amount").asText()).isEqualTo("58.40");
        assertThat(detail.path("platformOrder").path("totalAmount").asText()).isEqualTo("58.40");
        // 只有拉取完成后的预付款；没有发货、收货、验收或上架事实。
        assertThat(detail.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isZero();
        assertThat(detail.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(detail.path("quantityChain").path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(detail.path("quantityChain").path("listedSellableQuantity").asInt()).isZero();
    }

    @Test
    @Order(3)
    void pull_before_simulated_order_is_rejected_and_unpulled_order_cannot_ship_or_receive() {
        assertThat(confirmSource("SKU-0007", "867078101893").getStatusCode()).isEqualTo(HttpStatus.OK);
        String body = "{\"lines\":[{\"skuCode\":\"SKU-0007\",\"offerId\":\"867078101893\",\"quantity\":2,"
                + "\"allocations\":" + allocations(1, 1) + "}]}";
        JsonNode created = createOrder(body);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0003");
        assertThat(created.path("purchaseOrder").path("totalAmount").asText()).isEqualTo("42.00");

        // 尚未模拟下单：订单拉取被 409 拒绝，不生成平台订单、预付款或审计。
        long auditCountBefore = allAuditEvents().size();
        JsonNode notPlaced = assertError(pull("op-purchaser", "PO-0003", null),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PLATFORM_ORDER_NOT_PLACED",
                ORDERS_PATH + "/PO-0003/pull-order");
        assertThat(notPlaced.path("message").asText()).contains("尚未模拟下单").contains("模拟")
                .contains("不代表真实");
        assertThat(allAuditEvents()).hasSize((int) auditCountBefore);
        JsonNode beforeSimulate = detail("PO-0003", "op-purchaser");
        assertThat(beforeSimulate.path("platformOrder").isNull()).isTrue();
        assertThat(beforeSimulate.path("prepayment").isNull()).isTrue();
        assertThat(beforeSimulate.path("stage").path("code").asText()).isEqualTo("PENDING_SIMULATED_ORDER");
        assertThat(beforeSimulate.path("quantityChain").path("platformPaidQuantity").asInt()).isZero();
        assertThat(beforeSimulate.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(beforeSimulate.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isFalse();
        assertThat(beforeSimulate.path("fulfillmentBoundary").path("reason").asText()).contains("不能发货或收货");
        assertThat(financeItem("op-finance", "PO-0003").path("prepayment").isNull()).isTrue();

        // 未知采购单：404；不产生任何业务记录。
        assertError(simulate("op-purchaser", "PO-9999", null), HttpStatus.NOT_FOUND, "NOT_FOUND",
                "RESOURCE_NOT_FOUND", ORDERS_PATH + "/PO-9999/simulate-order");
        assertError(pull("op-purchaser", "PO-9999", null), HttpStatus.NOT_FOUND, "NOT_FOUND",
                "RESOURCE_NOT_FOUND", ORDERS_PATH + "/PO-9999/pull-order");

        // 仅模拟下单（待拉取）：仍不视为已支付、无预付款、平台已付 0，发货/收货状态边界仍关闭。
        JsonNode simulated = json(simulate("op-purchaser", "PO-0003", null));
        assertThat(simulated.path("purchaseOrder").path("stage").path("code").asText())
                .isEqualTo("PENDING_ORDER_PULL");
        JsonNode pending = simulated.path("purchaseOrder");
        assertThat(pending.path("platformOrder").path("status").asText()).isEqualTo("PENDING_PULL");
        assertThat(pending.path("platformOrder").path("platformPaidQuantity").asInt()).isZero();
        assertThat(pending.path("prepayment").isNull()).isTrue();
        assertThat(pending.path("quantityChain").path("platformPaidQuantity").asInt()).isZero();
        assertThat(pending.path("fulfillmentBoundary").path("orderPulled").asBoolean()).isFalse();
        assertThat(pending.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(pending.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isFalse();
        assertThat(pending.path("fulfillmentBoundary").path("reason").asText())
                .contains("待拉取").contains("不能发货或收货");
        assertThat(pending.path("notes").path("boundary").asText()).contains("只有完成拉取的采购单才允许后续发货");
        JsonNode financePending = financeItem("op-finance", "PO-0003");
        assertThat(financePending.path("prepayment").isNull()).isTrue();
        assertThat(financePending.path("platformPaidQuantity").asInt()).isZero();
        assertThat(financePending.path("stage").path("label").asText()).isEqualTo("待拉取订单");

        // 完成订单拉取后才允许后续发货（T7 交付发货）；预付款 ¥42.00 生成。
        JsonNode pulled = json(pull("op-purchaser", "PO-0003", null));
        JsonNode afterPull = pulled.path("purchaseOrder");
        assertThat(afterPull.path("prepayment").path("amount").asText()).isEqualTo("42.00");
        assertThat(afterPull.path("prepayment").path("paidQuantity").asInt()).isEqualTo(2);
        assertThat(afterPull.path("quantityChain").path("platformPaidQuantity").asInt()).isEqualTo(2);
        assertThat(afterPull.path("fulfillmentBoundary").path("orderPulled").asBoolean()).isTrue();
        assertThat(afterPull.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isTrue();
        assertThat(afterPull.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isFalse();
        assertThat(afterPull.path("fulfillmentBoundary").path("note").asText()).contains("T7").contains("T8");
        assertThat(afterPull.path("notes").path("simulatedPlatform").asText())
                .contains("模拟").contains("不代表真实交易");
    }

    @Test
    @Order(4)
    void only_purchaser_can_simulate_or_pull_with_distinct_role_state_and_input_errors() {
        String body = "{\"lines\":[{\"skuCode\":\"SKU-0007\",\"offerId\":\"867078101893\",\"quantity\":2,"
                + "\"allocations\":" + allocations(1, 1) + "}]}";
        JsonNode created = createOrder(body);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0004");

        // /api/me 权限：只有采购有模拟下单与订单拉取；所有角色可读财务预付款视图。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            JsonNode me = json(get("/api/me", operator));
            assertThat(me.path("permissions").toString()).contains("FINANCE_VIEW");
            if ("op-purchaser".equals(operator)) {
                assertThat(me.path("permissions").toString())
                        .contains("SIMULATE_PLATFORM_ORDER").contains("PULL_PLATFORM_ORDER");
            } else {
                assertThat(me.path("permissions").toString())
                        .doesNotContain("SIMULATE_PLATFORM_ORDER").doesNotContain("PULL_PLATFORM_ORDER");
            }
        }

        long deniedWriteBefore = auditEventsByAction("PERMISSION_DENIED_WRITE").size();
        long deniedActionBefore = auditEventsByAction("PERMISSION_DENIED_ACTION").size();

        // 老板、店铺为只读角色：授权守卫 403 PERMISSION_DENIED，并写 PERMISSION_DENIED_WRITE。
        for (String operator : List.of("op-owner", "op-store")) {
            for (String action : List.of("simulate-order", "pull-order")) {
                String actionPath = ORDERS_PATH + "/PO-0004/" + action;
                JsonNode error = assertError(send(HttpMethod.POST, actionPath, operator, null, "{}"),
                        HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED", actionPath);
                assertThat(error.path("message").asText()).contains("只读");
            }
        }
        assertThat(auditEventsByAction("PERMISSION_DENIED_WRITE").size()).isEqualTo(deniedWriteBefore + 4);

        // 仓库、财务可过授权守卫但非采购：服务端 403 + 中文原因，并写 PERMISSION_DENIED_ACTION。
        Map<String, String> roleLabels = Map.of("op-warehouse", "仓库", "op-finance", "财务");
        for (Map.Entry<String, String> entry : roleLabels.entrySet()) {
            for (String action : List.of("simulate-order", "pull-order")) {
                String actionPath = ORDERS_PATH + "/PO-0004/" + action;
                JsonNode error = assertError(send(HttpMethod.POST, actionPath, entry.getKey(), null, "{}"),
                        HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED", actionPath);
                assertThat(error.path("message").asText()).contains("采购").contains(entry.getValue())
                        .contains("只能只读查看预付款");
            }
        }
        List<JsonNode> deniedActions = auditEventsByAction("PERMISSION_DENIED_ACTION");
        assertThat(deniedActions).hasSize((int) deniedActionBefore + 4);
        for (String operator : List.of("op-warehouse", "op-finance")) {
            String expectedRole = "op-warehouse".equals(operator) ? "WAREHOUSE" : "FINANCE";
            for (String expectedAction : List.of("SIMULATE_PLATFORM_ORDER", "PULL_PLATFORM_ORDER")) {
                long matches = deniedActions.stream()
                        .filter(item -> operator.equals(item.path("operator").path("id").asText()))
                        .filter(item -> expectedRole.equals(item.path("operator").path("role").asText()))
                        .filter(item -> expectedAction.equals(item.path("details").path("action").asText()))
                        .filter(item -> item.path("source").asText().equals("SERVER_POLICY"))
                        .count();
                assertThat(matches).as("%s 的 %s 越权尝试应写入审计", operator, expectedAction).isEqualTo(1);
            }
        }

        // 越权失败不产生平台订单、预付款或成功动作审计。
        JsonNode afterDenied = detail("PO-0004", "op-owner");
        assertThat(afterDenied.path("platformOrder").isNull()).isTrue();
        assertThat(afterDenied.path("prepayment").isNull()).isTrue();
        assertThat(afterDenied.path("stage").path("code").asText()).isEqualTo("PENDING_SIMULATED_ORDER");
        assertThat(financeItem("op-finance", "PO-0004").path("prepayment").isNull()).isTrue();
        assertThat(auditEventsByAction("SIMULATED_PLATFORM_ORDER_PLACED").stream()
                .filter(item -> "PO-0004".equals(item.path("objectId").asText())).toList()).isEmpty();
        assertThat(auditEventsByAction("SIMULATED_PLATFORM_ORDER_PULLED").stream()
                .filter(item -> "PO-0004".equals(item.path("objectId").asText())).toList()).isEmpty();

        // 采购提交客户端结果字段：422 INPUT，不落任何副作用；请求体不是 JSON 对象同样 422。
        String simulatePath = ORDERS_PATH + "/PO-0004/simulate-order";
        JsonNode clientField = assertError(simulate("op-purchaser", "PO-0004", "{\"amount\":\"0.01\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "CLIENT_RESULT_NOT_ACCEPTED", simulatePath);
        assertThat(clientField.path("message").asText()).contains("服务端").contains("不接受客户端提交")
                .contains("amount");
        assertThat(clientField.path("details").path("field").asText()).isEqualTo("amount");
        assertError(simulate("op-purchaser", "PO-0004", "{\"status\":\"PAID\",\"prepayment\":{\"amount\":\"1.00\"}}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "CLIENT_RESULT_NOT_ACCEPTED", simulatePath);
        assertError(simulate("op-purchaser", "PO-0004", "[]"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_REQUEST_BODY", simulatePath);
        assertThat(detail("PO-0004", "op-owner").path("platformOrder").isNull()).isTrue();

        // 拉取前提交客户端结果字段同样 422；状态仍是待模拟下单。
        String pullPath = ORDERS_PATH + "/PO-0004/pull-order";
        JsonNode pullClientField = assertError(pull("op-purchaser", "PO-0004", "{\"prepaymentAmount\":\"0.01\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "CLIENT_RESULT_NOT_ACCEPTED", pullPath);
        assertThat(pullClientField.path("details").path("field").asText()).isEqualTo("prepaymentAmount");
        assertThat(detail("PO-0004", "op-owner").path("platformOrder").isNull()).isTrue();
        assertThat(financeItem("op-finance", "PO-0004").path("prepayment").isNull()).isTrue();

        // 采购正常模拟下单后，拉取前提交非法字段 422 不改变待拉取状态；随后正常拉取成功。
        assertThat(simulate("op-purchaser", "PO-0004", "{}").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertError(pull("op-purchaser", "PO-0004", "{\"status\":\"PAID\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "CLIENT_RESULT_NOT_ACCEPTED", pullPath);
        JsonNode stillPending = detail("PO-0004", "op-owner");
        assertThat(stillPending.path("platformOrder").path("status").asText()).isEqualTo("PENDING_PULL");
        assertThat(stillPending.path("prepayment").isNull()).isTrue();
        assertThat(stillPending.path("quantityChain").path("platformPaidQuantity").asInt()).isZero();

        ResponseEntity<String> pulled = pull("op-purchaser", "PO-0004", "{}");
        assertThat(pulled.getStatusCode()).as("拉取 PO-0004：%s", pulled.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(json(pulled).path("purchaseOrder").path("prepayment").path("amount").asText())
                .isEqualTo("42.00");
        assertThat(auditEventsByAction("SIMULATED_PLATFORM_ORDER_PLACED").stream()
                .filter(item -> "PO-0004".equals(item.path("objectId").asText())).count()).isEqualTo(1);
        assertThat(auditEventsByAction("SIMULATED_PLATFORM_ORDER_PULLED").stream()
                .filter(item -> "PO-0004".equals(item.path("objectId").asText())).count()).isEqualTo(1);

        // 财务只读：可读取预付款视图与采购单详情，但模拟下单/拉取均被 403 拒绝。
        JsonNode financeItem = financeItem("op-finance", "PO-0004");
        assertThat(financeItem.path("prepayment").path("amount").asText()).isEqualTo("42.00");
        assertThat(financeItem.path("platformPaidQuantity").asInt()).isEqualTo(2);
        assertThat(send(HttpMethod.POST, ORDERS_PATH + "/PO-0004/pull-order", "op-finance", null, "{}")
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(5)
    void concurrent_simulate_and_pull_do_not_create_duplicate_platform_orders_or_prepayments() throws Exception {
        String body = "{\"lines\":[{\"skuCode\":\"SKU-0007\",\"offerId\":\"867078101893\",\"quantity\":2,"
                + "\"allocations\":" + allocations(1, 1) + "}]}";
        JsonNode created = createOrder(body);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0005");

        // 并发模拟下单（模拟双击/并发请求）：仅一个成功生成平台订单，其余 409；不产生预付款。
        List<ConcurrentHttpResult> simulateResults =
                concurrentPosts("op-purchaser", ORDERS_PATH + "/PO-0005/simulate-order", 4);
        long simulateSuccesses = simulateResults.stream().filter(r -> r.status() == 200).count();
        long simulateConflicts = simulateResults.stream().filter(r -> r.status() == 409).count();
        assertThat(simulateSuccesses).as("并发模拟下单成功数：%s", simulateResults).isEqualTo(1);
        assertThat(simulateConflicts).as("并发模拟下单被拒绝数：%s", simulateResults).isEqualTo(3);
        for (ConcurrentHttpResult result : simulateResults) {
            if (result.status() == 409) {
                JsonNode error = objectMapper.readTree(result.body());
                assertThat(error.path("category").asText()).isEqualTo("BUSINESS_STATE");
                assertThat(error.path("code").asText()).isEqualTo("PLATFORM_ORDER_ALREADY_EXISTS");
            }
        }
        assertThat(auditEventsByAction("SIMULATED_PLATFORM_ORDER_PLACED").stream()
                .filter(item -> "PO-0005".equals(item.path("objectId").asText())).count()).isEqualTo(1);
        JsonNode afterSimulate = detail("PO-0005", "op-owner");
        assertThat(afterSimulate.path("platformOrder").path("platformOrderNo").asText())
                .isEqualTo("SIM-1688-PO-0005");
        assertThat(afterSimulate.path("platformOrder").path("status").asText()).isEqualTo("PENDING_PULL");
        assertThat(afterSimulate.path("prepayment").isNull()).isTrue();
        assertThat(afterSimulate.path("quantityChain").path("platformPaidQuantity").asInt()).isZero();
        assertThat(financeItem("op-finance", "PO-0005").path("prepayment").isNull()).isTrue();

        // 并发订单拉取（模拟重复点击）：全部幂等成功，只生成一笔预付款与一条拉取审计。
        List<ConcurrentHttpResult> pullResults =
                concurrentPosts("op-purchaser", ORDERS_PATH + "/PO-0005/pull-order", 4);
        assertThat(pullResults).allSatisfy(result ->
                assertThat(result.status()).as("并发拉取响应：%s", result.body()).isEqualTo(200));
        long nonIdempotent = 0;
        long idempotentRepeats = 0;
        long pullAuditId = 0;
        for (ConcurrentHttpResult result : pullResults) {
            JsonNode pulled = objectMapper.readTree(result.body());
            if (!pulled.path("idempotent").asBoolean()) {
                nonIdempotent += 1;
                pullAuditId = pulled.path("auditEventId").asLong();
            } else {
                idempotentRepeats += 1;
            }
            JsonNode order = pulled.path("purchaseOrder");
            assertThat(order.path("prepayment").path("prepaymentId").asText()).isEqualTo("PREPAY-PO-0005");
            assertThat(order.path("prepayment").path("amount").asText()).isEqualTo("42.00");
            assertThat(order.path("prepayment").path("paidQuantity").asInt()).isEqualTo(2);
            assertThat(order.path("platformOrder").path("status").asText()).isEqualTo("PAID");
            assertThat(order.path("platformOrder").path("platformPaidQuantity").asInt()).isEqualTo(2);
            assertThat(order.path("quantityChain").path("platformPaidQuantity").asInt()).isEqualTo(2);
            assertThat(order.path("stage").path("label").asText()).isEqualTo("待发货");
        }
        assertThat(nonIdempotent).as("并发拉取中只应有一个非幂等首次拉取").isEqualTo(1);
        assertThat(idempotentRepeats).isEqualTo(3);
        assertThat(pullAuditId).isPositive();
        long firstPullAuditId = pullAuditId;

        List<JsonNode> pullAudits = auditEventsByAction("SIMULATED_PLATFORM_ORDER_PULLED").stream()
                .filter(item -> "PO-0005".equals(item.path("objectId").asText())).toList();
        assertThat(pullAudits).hasSize(1);
        assertThat(pullAudits.get(0).path("id").asLong()).isEqualTo(firstPullAuditId);

        // 财务视图只有一个预付款项；再次并发拉取仍幂等，不产生第二笔预付款。
        List<ConcurrentHttpResult> repeatResults =
                concurrentPosts("op-purchaser", ORDERS_PATH + "/PO-0005/pull-order", 3);
        assertThat(repeatResults).allSatisfy(result -> {
            assertThat(result.status()).isEqualTo(200);
            try {
                JsonNode repeat = objectMapper.readTree(result.body());
                assertThat(repeat.path("idempotent").asBoolean()).isTrue();
                assertThat(repeat.path("auditEventId").asLong()).isEqualTo(firstPullAuditId);
            } catch (Exception error) {
                throw new AssertionError("解析并发重复拉取响应失败", error);
            }
        });
        assertThat(auditEventsByAction("SIMULATED_PLATFORM_ORDER_PULLED").stream()
                .filter(item -> "PO-0005".equals(item.path("objectId").asText())).count()).isEqualTo(1);
        long financeMatches = 0;
        for (JsonNode item : financeList("op-finance").path("items")) {
            if ("PO-0005".equals(item.path("purchaseOrderId").asText())) {
                financeMatches += 1;
                assertThat(item.path("prepayment").path("prepaymentId").asText()).isEqualTo("PREPAY-PO-0005");
                assertThat(item.path("prepayment").path("amount").asText()).isEqualTo("42.00");
                assertThat(item.path("prepayment").path("paidQuantity").asInt()).isEqualTo(2);
            }
        }
        assertThat(financeMatches).isEqualTo(1);
        JsonNode detail = detail("PO-0005", "op-purchaser");
        assertThat(detail.path("prepayment").path("prepaymentId").asText()).isEqualTo("PREPAY-PO-0005");
        assertThat(detail.path("quantityChain").path("platformPaidQuantity").asInt()).isEqualTo(2);
        assertThat(detail.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isZero();
        assertThat(detail.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isZero();
    }

    private record ConcurrentHttpResult(int status, String body) {
    }

    private List<ConcurrentHttpResult> concurrentPosts(String operator, String path, int count) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<ConcurrentHttpResult>> futures = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("并发请求未能同时开始");
                    }
                    HttpRequest request = HttpRequest.newBuilder(uri(path, null))
                            .version(HttpClient.Version.HTTP_1_1)
                            .header("X-Demo-Operator", operator)
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{}", StandardCharsets.UTF_8))
                            .build();
                    HttpResponse<String> response = client.send(request,
                            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    return new ConcurrentHttpResult(response.statusCode(), response.body());
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            start.countDown();
            List<ConcurrentHttpResult> results = new ArrayList<>();
            for (Future<ConcurrentHttpResult> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
            client.close();
        }
    }
}
