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
 * T7：模拟供应商分批发货。
 * HTTP API 接缝：真实 Spring 上下文、同一套 Flyway 迁移、内存 H2、真实领域服务；
 * 所有断言只读取公开 HTTP 响应，不 mock 内部领域服务、不直接查库。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t7-shipment-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class SupplierShipmentApiTest extends ApiTestSupport {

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

    private String shipmentBody(long lineId, String warehouseId, int quantity) {
        return "{\"lineId\":" + lineId + ",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}";
    }

    private String allocations(int shenzhen, int yiwu) {
        return "[{\"warehouseId\":\"WH-SZ\",\"quantity\":" + shenzhen + "},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":" + yiwu + "}]";
    }

    private String singleAllocation(String warehouseId, int quantity) {
        return "[{\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}]";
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

    private List<JsonNode> auditEventsByAction(String action) {
        return allAuditEvents().stream()
                .filter(item -> action.equals(item.path("action").asText()))
                .toList();
    }

    private JsonNode auditEvent(long id) {
        return allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == id)
                .findFirst().orElse(null);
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

    private static JsonNode allocationOf(JsonNode detail, String warehouseId) {
        for (JsonNode allocation : detail.path("lines").get(0).path("allocations")) {
            if (warehouseId.equals(allocation.path("warehouseId").asText())) {
                return allocation;
            }
        }
        throw new AssertionError("未找到仓库分配 " + warehouseId);
    }

    @Test
    @Order(1)
    void main_flow_two_simulated_shipments_48_and_47_show_95_declared_95_in_transit_5_unshipped_without_touching_inventory() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = createOrder(mainOrderBody(100, 50, 50));
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(lineId).isPositive();

        // 未模拟下单的采购单不能发货：409 业务状态，不产生批次、审计或任何数量变化。
        long auditBeforeUnpaid = allAuditEvents().size();
        String shipPath = ORDERS_PATH + "/PO-0001/shipments";
        JsonNode notPlaced = assertError(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 48)),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PLATFORM_ORDER_NOT_PLACED", shipPath);
        assertThat(notPlaced.path("message").asText()).contains("尚未模拟下单").contains("不能发货").contains("模拟");
        assertThat(allAuditEvents()).hasSize((int) auditBeforeUnpaid);
        JsonNode beforePaid = detail("PO-0001", "op-purchaser");
        assertThat(beforePaid.path("shipmentBatches")).isEmpty();
        assertThat(beforePaid.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isZero();

        // 仅模拟下单、尚未完成订单拉取（未视为已支付）：仍不能发货。
        assertThat(simulate("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        long auditAfterSimulate = allAuditEvents().size();
        JsonNode pending = assertError(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 48)),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "ORDER_NOT_PAID", shipPath);
        assertThat(pending.path("message").asText()).contains("未视为已支付").contains("不能发货").contains("模拟");
        assertThat(allAuditEvents()).hasSize((int) auditAfterSimulate);
        assertThat(detail("PO-0001", "op-purchaser").path("shipmentBatches")).isEmpty();

        // 完成订单拉取后才允许创建模拟供应商发货批次。
        JsonNode pulled = json(pull("op-purchaser", "PO-0001"));
        assertThat(pulled.path("purchaseOrder").path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        JsonNode afterPull = detail("PO-0001", "op-purchaser");
        assertThat(afterPull.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isTrue();
        assertThat(afterPull.path("fulfillmentBoundary").path("reason").asText()).contains("允许").contains("发货");

        // 第一批：深圳仓 48 个（模拟供应商发货声明）。
        ResponseEntity<String> firstResponse = ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 48));
        assertThat(firstResponse.getStatusCode()).as("第一批发货：%s", firstResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode first = json(firstResponse);
        assertThat(first.path("auditEventId").asLong()).isPositive();
        assertThat(first.path("message").asText()).contains("模拟").contains("不代表真实物流")
                .contains("深圳仓").contains("48").contains("不增加库存").contains("未发差异");
        JsonNode firstBatch = first.path("shipmentBatch");
        assertThat(firstBatch.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(firstBatch.path("shipmentBatchNo").asText()).isEqualTo("SHIP-0001");
        assertThat(firstBatch.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(firstBatch.path("lineId").asLong()).isEqualTo(lineId);
        assertThat(firstBatch.path("lineNo").asInt()).isEqualTo(1);
        assertThat(firstBatch.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(firstBatch.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(firstBatch.path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(firstBatch.path("supplierDeclaredQuantity").asInt()).isEqualTo(48);
        assertThat(firstBatch.path("status").asText()).isEqualTo("DECLARED");
        assertThat(firstBatch.path("statusLabel").asText()).contains("已声明发货").contains("模拟");
        assertThat(firstBatch.path("simulated").asBoolean()).isTrue();
        assertThat(firstBatch.path("simulationLabel").asText()).isEqualTo("模拟");
        assertThat(firstBatch.path("simulatedCarrier").asText()).contains("模拟");
        assertThat(firstBatch.path("simulatedTrackingNo").asText()).isEqualTo("SIM-TRACK-SHIP-0001");
        assertThat(firstBatch.path("dataSource").asText()).isEqualTo("SIMULATED_PLATFORM_ACTION");
        assertThat(firstBatch.path("dataSourceLabel").asText()).isEqualTo("模拟平台动作");
        assertThat(firstBatch.path("declaredAt").asText()).endsWith("+08:00");
        assertThat(firstBatch.path("declaredBy").path("operatorId").asText()).isEqualTo("op-purchaser");
        assertThat(firstBatch.path("declaredBy").path("operatorName").asText()).isEqualTo("林采购");
        assertThat(firstBatch.path("declaredBy").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(firstBatch.path("note").asText()).contains("模拟").contains("不代表真实物流");

        JsonNode afterFirst = first.path("purchaseOrder");
        assertThat(afterFirst.path("stage").path("code").asText()).isEqualTo("PERFORMANCE_IN_PROGRESS");
        assertThat(afterFirst.path("stage").path("label").asText()).isEqualTo("履约中");
        assertThat(afterFirst.path("shipmentBatches")).hasSize(1);
        assertThat(afterFirst.path("quantityChain").path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(afterFirst.path("quantityChain").path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(afterFirst.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(48);
        assertThat(afterFirst.path("quantityChain").path("inTransitQuantity").asInt()).isEqualTo(48);
        assertThat(afterFirst.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(52);
        assertThat(afterFirst.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(afterFirst.path("quantityChain").path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(afterFirst.path("quantityChain").path("listedSellableQuantity").asInt()).isZero();
        assertThat(afterFirst.path("quantityChain").path("defectiveQuantity").asInt()).isZero();
        assertThat(afterFirst.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(afterFirst.path("quantityChain").path("settledQuantity").asInt()).isZero();
        JsonNode firstLineChain = afterFirst.path("lines").get(0).path("quantityChain");
        assertThat(firstLineChain.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(48);
        assertThat(firstLineChain.path("inTransitQuantity").asInt()).isEqualTo(48);
        assertThat(firstLineChain.path("unshippedQuantity").asInt()).isEqualTo(52);
        assertThat(allocationOf(afterFirst, "WH-SZ").path("declaredShippedQuantity").asInt()).isEqualTo(48);
        assertThat(allocationOf(afterFirst, "WH-SZ").path("shippableRemainingQuantity").asInt()).isEqualTo(2);
        assertThat(allocationOf(afterFirst, "WH-YW").path("declaredShippedQuantity").asInt()).isZero();
        assertThat(allocationOf(afterFirst, "WH-YW").path("shippableRemainingQuantity").asInt()).isEqualTo(50);
        assertThat(afterFirst.path("shipmentSummary").path("declaredShippedQuantity").asInt()).isEqualTo(48);
        assertThat(afterFirst.path("shipmentSummary").path("inTransitQuantity").asInt()).isEqualTo(48);
        assertThat(afterFirst.path("shipmentSummary").path("unshippedRemainingQuantity").asInt()).isEqualTo(52);
        assertThat(afterFirst.path("shipmentSummary").path("batchCount").asInt()).isEqualTo(1);
        assertThat(afterFirst.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isTrue();
        // T8 起已支付且存在尚未收完的批次，仓库可按仓库上下文确认实收。
        assertThat(afterFirst.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isTrue();

        // 发货只产生声明发货与在途：预付款、库存、已验收成本不变，不自动生成未发差异。
        assertThat(afterFirst.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        JsonNode storeAfterFirst = json(get("/api/store/overview", "op-store"));
        assertThat(storeAfterFirst.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(storeAfterFirst.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        JsonNode financeAfterFirst = financeDetail("op-finance", "PO-0001");
        assertThat(financeAfterFirst.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(financeAfterFirst.path("stage").path("label").asText()).isEqualTo("履约中");

        // 成功发货审计：操作人、角色、时间、批次、目的仓、数量与“模拟”来源。
        JsonNode firstAudit = auditEvent(first.path("auditEventId").asLong());
        assertThat(firstAudit).as("模拟发货必须写入审计").isNotNull();
        assertThat(firstAudit.path("action").asText()).isEqualTo("SIMULATED_SUPPLIER_SHIPMENT_DECLARED");
        assertThat(firstAudit.path("objectType").asText()).isEqualTo("PURCHASE_ORDER");
        assertThat(firstAudit.path("objectId").asText()).isEqualTo("PO-0001");
        assertThat(firstAudit.path("operator").path("id").asText()).isEqualTo("op-purchaser");
        assertThat(firstAudit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(firstAudit.path("occurredAt").asText()).endsWith("+08:00");
        assertThat(firstAudit.path("source").asText()).isEqualTo("SIMULATED_PLATFORM_ACTION");
        assertThat(firstAudit.path("summary").asText()).contains("模拟").contains("SHIP-0001")
                .contains("PO-0001").contains("深圳仓").contains("48").contains("SIM-TRACK-SHIP-0001");
        JsonNode firstDetails = firstAudit.path("details");
        assertThat(firstDetails.path("simulated").asBoolean()).isTrue();
        assertThat(firstDetails.path("realLogistics").asBoolean()).isFalse();
        assertThat(firstDetails.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(firstDetails.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(firstDetails.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(firstDetails.path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(firstDetails.path("supplierDeclaredQuantity").asInt()).isEqualTo(48);
        assertThat(firstDetails.path("cumulativeDeclaredQuantity").asInt()).isEqualTo(48);
        assertThat(firstDetails.path("warehouseAllocatedQuantity").asInt()).isEqualTo(50);
        assertThat(firstDetails.path("warehouseRemainingQuantity").asInt()).isEqualTo(2);
        assertThat(firstDetails.path("unshippedRemainingQuantity").asInt()).isEqualTo(52);
        assertThat(firstDetails.path("simulatedTrackingNo").asText()).isEqualTo("SIM-TRACK-SHIP-0001");
        assertThat(firstDetails.path("doesNotWrite").toString()).contains("INVENTORY").contains("PREPAYMENT")
                .contains("ACCEPTED_COST").contains("SHORT_DIFFERENCE");

        // 第二批：义乌仓 47 个。累计声明发货 95、在途 95、未发 5；实收/合格/可卖仍为 0。
        ResponseEntity<String> secondResponse = ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-YW", 47));
        assertThat(secondResponse.getStatusCode()).as("第二批发货：%s", secondResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode second = json(secondResponse);
        JsonNode secondBatch = second.path("shipmentBatch");
        assertThat(secondBatch.path("shipmentBatchId").asText()).isEqualTo("SHIP-0002");
        assertThat(secondBatch.path("warehouseId").asText()).isEqualTo("WH-YW");
        assertThat(secondBatch.path("warehouseName").asText()).isEqualTo("义乌仓");
        assertThat(secondBatch.path("supplierDeclaredQuantity").asInt()).isEqualTo(47);
        assertThat(secondBatch.path("simulatedTrackingNo").asText()).isEqualTo("SIM-TRACK-SHIP-0002");

        JsonNode finalDetail = second.path("purchaseOrder");
        JsonNode chain = finalDetail.path("quantityChain");
        assertThat(chain.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(chain.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(chain.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(chain.path("inTransitQuantity").asInt()).isEqualTo(95);
        assertThat(chain.path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(chain.path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(chain.path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(chain.path("listedSellableQuantity").asInt()).isZero();
        assertThat(chain.path("defectiveQuantity").asInt()).isZero();
        assertThat(chain.path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(chain.path("settledQuantity").asInt()).isZero();
        JsonNode lineChain = finalDetail.path("lines").get(0).path("quantityChain");
        assertThat(lineChain.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(lineChain.path("inTransitQuantity").asInt()).isEqualTo(95);
        assertThat(lineChain.path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(finalDetail.path("shipmentBatches")).hasSize(2);
        assertThat(finalDetail.path("stage").path("code").asText()).isEqualTo("PERFORMANCE_IN_PROGRESS");
        assertThat(finalDetail.path("stage").path("label").asText()).isEqualTo("履约中");
        assertThat(finalDetail.path("shipmentSummary").path("declaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(finalDetail.path("shipmentSummary").path("unshippedRemainingQuantity").asInt()).isEqualTo(5);
        assertThat(finalDetail.path("shipmentSummary").path("batchCount").asInt()).isEqualTo(2);
        assertThat(allocationOf(finalDetail, "WH-SZ").path("declaredShippedQuantity").asInt()).isEqualTo(48);
        assertThat(allocationOf(finalDetail, "WH-SZ").path("shippableRemainingQuantity").asInt()).isEqualTo(2);
        assertThat(allocationOf(finalDetail, "WH-YW").path("declaredShippedQuantity").asInt()).isEqualTo(47);
        assertThat(allocationOf(finalDetail, "WH-YW").path("shippableRemainingQuantity").asInt()).isEqualTo(3);
        assertThat(finalDetail.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isTrue();
        assertThat(finalDetail.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isTrue();
        assertThat(finalDetail.path("notes").toString()).contains("模拟").contains("不增加库存")
                .contains("未发差异").contains("不代表真实物流");

        // 发货后预付款仍为原一笔 ¥1380.00、库存仍为 0，采购单未关闭。
        assertThat(finalDetail.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(finalDetail.path("prepayment").path("prepaymentId").asText()).isEqualTo("PREPAY-PO-0001");
        assertThat(finalDetail.path("closed").asBoolean()).isFalse();
        JsonNode storeAfterSecond = json(get("/api/store/overview", "op-store"));
        assertThat(storeAfterSecond.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(storeAfterSecond.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(storeAfterSecond.path("recoveryEvents")).isEmpty();
        JsonNode financeAfterSecond = financeDetail("op-finance", "PO-0001");
        assertThat(financeAfterSecond.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(financeAfterSecond.path("stage").path("label").asText()).isEqualTo("履约中");

        // 刷新读取（持久化）与审计：两批发货各一条审计，不自动生成差异或其他记录。
        JsonNode reloaded = detail("PO-0001", "op-owner");
        assertThat(reloaded.path("shipmentBatches")).hasSize(2);
        assertThat(reloaded.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(reloaded.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(reloaded.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED")).hasSize(2);
        assertThat(auditEventsByAction("SHORT_DIFFERENCE_CREATED")).isEmpty();
    }

    @Test
    @Order(2)
    void warehouse_cap_unshipped_remaining_wrong_warehouse_invalid_quantity_and_client_results_are_rejected_without_side_effects() {
        assertThat(confirmSource("SKU-0007", "867078101893").getStatusCode()).isEqualTo(HttpStatus.OK);
        String orderBody = "{\"lines\":[{\"skuCode\":\"SKU-0007\",\"offerId\":\"867078101893\",\"quantity\":2,"
                + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":2}]}]}";
        JsonNode created = createOrder(orderBody);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0002");
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0002").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0002").getStatusCode()).isEqualTo(HttpStatus.OK);

        String shipPath = ORDERS_PATH + "/PO-0002/shipments";
        long auditBefore = allAuditEvents().size();

        // 仓配上限：该采购行只分配深圳仓 2 个，请求 3 个被 409 拒绝且无副作用。
        JsonNode overCap = assertError(ship("op-purchaser", "PO-0002", shipmentBody(lineId, "WH-SZ", 3)),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "WAREHOUSE_ALLOCATION_EXCEEDED", shipPath);
        assertThat(overCap.path("message").asText()).contains("深圳仓").contains("已分配 2").contains("已声明发货 0")
                .contains("仓配余量 2").contains("请求 3").contains("未创建发货批次");

        // 非法数量（0、负数、小数、字符串、缺失、超过最大值）：422 INPUT，不落任何批次或审计。
        for (String quantity : List.of("0", "-1", "1.5", "\"1\"", "1000001")) {
            JsonNode invalid = assertError(ship("op-purchaser", "PO-0002",
                            "{\"lineId\":" + lineId + ",\"warehouseId\":\"WH-SZ\",\"quantity\":" + quantity + "}"),
                    HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_SHIPMENT_QUANTITY", shipPath);
            assertThat(invalid.path("message").asText()).contains("正整数").contains("供应商声明发货量");
        }
        assertError(ship("op-purchaser", "PO-0002",
                        "{\"lineId\":" + lineId + ",\"warehouseId\":\"WH-SZ\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_SHIPMENT_QUANTITY", shipPath);
        assertError(ship("op-purchaser", "PO-0002",
                        "{\"lineId\":" + lineId + ",\"warehouseId\":\"WH-SZ\",\"quantity\":1,"
                                + "\"logisticsNote\":\"" + "演".repeat(201) + "\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_LOGISTICS_NOTE", shipPath);

        // 错误仓库：不存在的仓库与未分配给该采购行的仓库都返回 422 INPUT，但错误代码可区分。
        JsonNode unknownWarehouse = assertError(ship("op-purchaser", "PO-0002", shipmentBody(lineId, "WH-XX", 1)),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "UNKNOWN_WAREHOUSE", shipPath);
        assertThat(unknownWarehouse.path("message").asText()).contains("未找到仓库").contains("WH-XX");
        JsonNode notAllocated = assertError(ship("op-purchaser", "PO-0002", shipmentBody(lineId, "WH-YW", 1)),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "WAREHOUSE_NOT_ALLOCATED", shipPath);
        assertThat(notAllocated.path("message").asText()).contains("义乌仓").contains("未分配给采购行 #1")
                .contains("深圳仓");

        // 采购行标识错误：不存在、不属于本单或缺省都返回 422 INPUT。
        assertError(ship("op-purchaser", "PO-0002", shipmentBody(999999L, "WH-SZ", 1)),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "PURCHASE_LINE_NOT_IN_ORDER", shipPath);
        assertError(ship("op-purchaser", "PO-0002",
                        "{\"lineNo\":99,\"warehouseId\":\"WH-SZ\",\"quantity\":1}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "PURCHASE_LINE_NOT_IN_ORDER", shipPath);
        assertError(ship("op-purchaser", "PO-0002", "{\"warehouseId\":\"WH-SZ\",\"quantity\":1}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_PURCHASE_LINE", shipPath);
        assertError(ship("op-purchaser", "PO-0002", "[]"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_REQUEST_BODY", shipPath);

        // 客户端不能提交累计发货量、仓配余量、状态、批次编号或库存等结果字段。
        for (String field : List.of("cumulativeDeclaredQuantity", "shippableRemainingQuantity", "status",
                "shipmentBatchId", "inventory", "prepayment")) {
            JsonNode clientResult = assertError(ship("op-purchaser", "PO-0002",
                            "{\"lineId\":" + lineId + ",\"warehouseId\":\"WH-SZ\",\"quantity\":1,\""
                                    + field + "\":1}"),
                    HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "CLIENT_RESULT_NOT_ACCEPTED", shipPath);
            assertThat(clientResult.path("details").path("field").asText()).isEqualTo(field);
        }

        // 以上失败请求均无副作用：无批次、无数量变化、无新增审计。
        assertThat(allAuditEvents()).hasSize((int) auditBefore);
        JsonNode unchanged = detail("PO-0002", "op-purchaser");
        assertThat(unchanged.path("shipmentBatches")).isEmpty();
        assertThat(unchanged.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isZero();
        assertThat(unchanged.path("quantityChain").path("inTransitQuantity").asInt()).isZero();
        assertThat(unchanged.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(2);
        assertThat(allocationOf(unchanged, "WH-SZ").path("shippableRemainingQuantity").asInt()).isEqualTo(2);

        // 合法发货 1 个（带模拟物流备注）：产生批次、声明发货与在途。
        ResponseEntity<String> firstResponse = ship("op-purchaser", "PO-0002",
                "{\"lineId\":" + lineId + ",\"warehouseId\":\"WH-SZ\",\"quantity\":1,"
                        + "\"logisticsNote\":\"演示模拟物流备注\"}");
        assertThat(firstResponse.getStatusCode()).as("合法发货：%s", firstResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode first = json(firstResponse);
        assertThat(first.path("shipmentBatch").path("shipmentBatchId").asText()).isEqualTo("SHIP-0003");
        assertThat(first.path("shipmentBatch").path("logisticsNote").asText()).isEqualTo("演示模拟物流备注");
        JsonNode afterFirst = first.path("purchaseOrder");
        assertThat(afterFirst.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(1);
        assertThat(afterFirst.path("quantityChain").path("inTransitQuantity").asInt()).isEqualTo(1);
        assertThat(afterFirst.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(1);
        assertThat(allocationOf(afterFirst, "WH-SZ").path("shippableRemainingQuantity").asInt()).isEqualTo(1);
        assertThat(allocationOf(afterFirst, "WH-SZ").path("declaredShippedQuantity").asInt()).isEqualTo(1);
        assertThat(auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED").stream()
                .filter(item -> "PO-0002".equals(item.path("objectId").asText())).count()).isEqualTo(1);

        // 再超量 2 个：只剩仓配余量/未发余量各 1 个，被 409 拒绝且无副作用。
        JsonNode overRemaining = assertError(ship("op-purchaser", "PO-0002", shipmentBody(lineId, "WH-SZ", 2)),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "WAREHOUSE_ALLOCATION_EXCEEDED", shipPath);
        assertThat(overRemaining.path("message").asText()).contains("已声明发货 1").contains("仓配余量 1");
        assertThat(detail("PO-0002", "op-owner").path("shipmentBatches")).hasSize(1);
        assertThat(detail("PO-0002", "op-owner").path("quantityChain").path("unshippedQuantity").asInt())
                .isEqualTo(1);

        // 使用 lineNo 与 declaredQuantity/destinationWarehouseId 别名补足最后 1 个：未发余量归零，禁止继续发货。
        ResponseEntity<String> secondResponse = ship("op-purchaser", "PO-0002",
                "{\"lineNo\":1,\"destinationWarehouseId\":\"WH-SZ\",\"declaredQuantity\":1}");
        assertThat(secondResponse.getStatusCode()).as("第二次合法发货：%s", secondResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode second = json(secondResponse);
        assertThat(second.path("shipmentBatch").path("shipmentBatchId").asText()).isEqualTo("SHIP-0004");
        JsonNode full = second.path("purchaseOrder");
        assertThat(full.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(2);
        assertThat(full.path("quantityChain").path("inTransitQuantity").asInt()).isEqualTo(2);
        assertThat(full.path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        assertThat(allocationOf(full, "WH-SZ").path("shippableRemainingQuantity").asInt()).isZero();
        assertThat(full.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(full.path("fulfillmentBoundary").path("reason").asText()).contains("未发余量为 0");
        assertThat(full.path("shipmentSummary").path("unshippedRemainingQuantity").asInt()).isZero();

        long auditBeforeFinalReject = allAuditEvents().size();
        JsonNode afterFull = assertError(ship("op-purchaser", "PO-0002", shipmentBody(lineId, "WH-SZ", 1)),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "WAREHOUSE_ALLOCATION_EXCEEDED", shipPath);
        assertThat(afterFull.path("message").asText()).contains("仓配余量 0");
        assertThat(allAuditEvents()).hasSize((int) auditBeforeFinalReject);
        assertThat(auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED").stream()
                .filter(item -> "PO-0002".equals(item.path("objectId").asText())).count()).isEqualTo(2);

        // 发货不改变库存、预付款或验收成本，也不自动生成未发差异。
        assertThat(detail("PO-0002", "op-finance").path("prepayment").path("amount").asText()).isEqualTo("42.00");
        assertThat(json(get("/api/store/overview", "op-store")).path("inventory").path("sellableStock").asInt())
                .isZero();
        assertThat(detail("PO-0002", "op-owner").path("quantityChain").path("cancelledUnshippedQuantity").asInt())
                .isZero();
        assertThat(detail("PO-0002", "op-owner").path("quantityChain").path("warehouseReceivedQuantity").asInt())
                .isZero();
    }

    @Test
    @Order(3)
    void only_purchaser_can_create_shipments_and_other_roles_are_read_only_with_audited_permission_errors() {
        assertThat(confirmSource("SKU-0009", "985478552803").getStatusCode()).isEqualTo(HttpStatus.OK);
        String orderBody = "{\"lines\":[{\"skuCode\":\"SKU-0009\",\"offerId\":\"985478552803\",\"quantity\":2,"
                + "\"moqMissingAcknowledged\":true,"
                + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":2}]}]}";
        JsonNode created = createOrder(orderBody);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0003");
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        String shipPath = ORDERS_PATH + "/PO-0003/shipments";

        // 权限清单：只有采购拥有 CREATE_SHIPMENT_BATCH。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            JsonNode me = json(get("/api/me", operator));
            if ("op-purchaser".equals(operator)) {
                assertThat(me.path("permissions").toString()).contains("CREATE_SHIPMENT_BATCH");
            } else {
                assertThat(me.path("permissions").toString()).doesNotContain("CREATE_SHIPMENT_BATCH");
            }
        }

        // 未模拟下单与仅模拟下单（未拉取）时，即使是采购也不能发货：409，不产生批次或审计。
        long auditBefore = allAuditEvents().size();
        JsonNode notPlaced = assertError(ship("op-purchaser", "PO-0003", shipmentBody(lineId, "WH-SZ", 1)),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PLATFORM_ORDER_NOT_PLACED", shipPath);
        assertThat(notPlaced.path("message").asText()).contains("尚未模拟下单").contains("不能发货");
        assertThat(allAuditEvents()).hasSize((int) auditBefore);
        assertThat(simulate("op-purchaser", "PO-0003").getStatusCode()).isEqualTo(HttpStatus.OK);
        long auditAfterSimulate = allAuditEvents().size();
        JsonNode notPaid = assertError(ship("op-purchaser", "PO-0003", shipmentBody(lineId, "WH-SZ", 1)),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "ORDER_NOT_PAID", shipPath);
        assertThat(notPaid.path("message").asText()).contains("未视为已支付").contains("不能发货");
        assertThat(allAuditEvents()).hasSize((int) auditAfterSimulate);

        // 老板、店铺：授权守卫 403 PERMISSION_DENIED，并写 PERMISSION_DENIED_WRITE。
        long deniedWriteBefore = auditEventsByAction("PERMISSION_DENIED_WRITE").size();
        for (String operator : List.of("op-owner", "op-store")) {
            JsonNode error = assertError(ship(operator, "PO-0003", shipmentBody(lineId, "WH-SZ", 1)),
                    HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED", shipPath);
            assertThat(error.path("message").asText()).contains("只读");
        }
        assertThat(auditEventsByAction("PERMISSION_DENIED_WRITE")).hasSize((int) deniedWriteBefore + 2);

        // 仓库、财务可过授权守卫但非采购：403 PERMISSION_DENIED，中文说明只读查看发货批次，并写越权审计。
        long deniedActionBefore = auditEventsByAction("PERMISSION_DENIED_ACTION").size();
        Map<String, String> roleLabels = Map.of("op-warehouse", "仓库", "op-finance", "财务");
        for (Map.Entry<String, String> entry : roleLabels.entrySet()) {
            JsonNode error = assertError(ship(entry.getKey(), "PO-0003", shipmentBody(lineId, "WH-SZ", 1)),
                    HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED", shipPath);
            assertThat(error.path("message").asText()).contains("采购").contains(entry.getValue())
                    .contains("只读查看发货批次");
        }
        List<JsonNode> deniedActions = auditEventsByAction("PERMISSION_DENIED_ACTION");
        assertThat(deniedActions).hasSize((int) deniedActionBefore + 2);
        for (Map.Entry<String, String> entry : roleLabels.entrySet()) {
            String expectedRole = "op-warehouse".equals(entry.getKey()) ? "WAREHOUSE" : "FINANCE";
            long matches = deniedActions.stream()
                    .filter(item -> entry.getKey().equals(item.path("operator").path("id").asText()))
                    .filter(item -> expectedRole.equals(item.path("operator").path("role").asText()))
                    .filter(item -> "CREATE_SHIPMENT_BATCH".equals(item.path("details").path("action").asText()))
                    .filter(item -> "SERVER_POLICY".equals(item.path("source").asText()))
                    .count();
            assertThat(matches).as("%s 的 CREATE_SHIPMENT_BATCH 越权应写入审计", entry.getKey()).isEqualTo(1);
        }

        // 越权与未支付失败不产生批次、数量变化或成功动作审计。
        JsonNode afterDenied = detail("PO-0003", "op-owner");
        assertThat(afterDenied.path("shipmentBatches")).isEmpty();
        assertThat(afterDenied.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isZero();
        assertThat(auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED").stream()
                .filter(item -> "PO-0003".equals(item.path("objectId").asText())).toList()).isEmpty();

        // 未知采购单：404，不产生任何记录。
        assertError(ship("op-purchaser", "PO-9999", shipmentBody(lineId, "WH-SZ", 1)),
                HttpStatus.NOT_FOUND, "NOT_FOUND", "RESOURCE_NOT_FOUND", ORDERS_PATH + "/PO-9999/shipments");

        // 采购完成订单拉取后创建一批；老板、店铺、仓库、财务均可只读查看批次与数量链，但仍不能创建发货。
        assertThat(pull("op-purchaser", "PO-0003").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> shipped = ship("op-purchaser", "PO-0003",
                "{\"lineId\":" + lineId + ",\"warehouseId\":\"WH-SZ\",\"quantity\":1}");
        assertThat(shipped.getStatusCode()).as("采购发货：%s", shipped.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode shippedOrder = json(shipped).path("purchaseOrder");
        assertThat(shippedOrder.path("shipmentBatches")).hasSize(1);
        assertThat(shippedOrder.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(1);
        assertThat(shippedOrder.path("quantityChain").path("inTransitQuantity").asInt()).isEqualTo(1);
        assertThat(shippedOrder.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(1);
        assertThat(shippedOrder.path("prepayment").path("amount").asText()).isEqualTo("14.60");

        for (String operator : List.of("op-owner", "op-store", "op-warehouse", "op-finance")) {
            JsonNode readable = detail("PO-0003", operator);
            assertThat(readable.path("shipmentBatches")).hasSize(1);
            assertThat(readable.path("shipmentBatches").get(0).path("simulated").asBoolean()).isTrue();
            assertThat(readable.path("shipmentBatches").get(0).path("simulationLabel").asText()).isEqualTo("模拟");
            assertThat(readable.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(1);
            assertThat(readable.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(1);
            assertThat(readable.path("lines").get(0).path("allocations").get(0)
                    .path("shippableRemainingQuantity").asInt()).isEqualTo(1);
        }
        JsonNode financeAfterShip = financeDetail("op-finance", "PO-0003");
        assertThat(financeAfterShip.path("prepayment").path("amount").asText()).isEqualTo("14.60");
        assertThat(financeAfterShip.path("stage").path("label").asText()).isEqualTo("履约中");

        long deniedActionBeforeAfterPaid = auditEventsByAction("PERMISSION_DENIED_ACTION").size();
        assertError(ship("op-warehouse", "PO-0003", shipmentBody(lineId, "WH-SZ", 1)),
                HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED", shipPath);
        assertError(ship("op-finance", "PO-0003", shipmentBody(lineId, "WH-SZ", 1)),
                HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED", shipPath);
        assertThat(auditEventsByAction("PERMISSION_DENIED_ACTION"))
                .hasSize((int) deniedActionBeforeAfterPaid + 2);
        assertThat(detail("PO-0003", "op-owner").path("shipmentBatches")).hasSize(1);

        // 发货后库存仍为 0、店铺仍断货。
        JsonNode store = json(get("/api/store/overview", "op-store"));
        assertThat(store.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(store.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
    }

    @Test
    @Order(4)
    void concurrent_shipments_do_not_exceed_warehouse_allocation_or_duplicate_batches() throws Exception {
        assertThat(confirmSource("SKU-0003", "957977468941").getStatusCode()).isEqualTo(HttpStatus.OK);
        String orderBody = "{\"lines\":[{\"skuCode\":\"SKU-0003\",\"offerId\":\"957977468941\",\"quantity\":10,"
                + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":10}]}]}";
        JsonNode created = createOrder(orderBody);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0004");
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0004").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0004").getStatusCode()).isEqualTo(HttpStatus.OK);

        List<ConcurrentHttpResult> results = concurrentPosts("op-purchaser",
                ORDERS_PATH + "/PO-0004/shipments", 4, shipmentBody(lineId, "WH-SZ", 10));
        long successes = results.stream().filter(result -> result.status() == 200).count();
        long conflicts = results.stream().filter(result -> result.status() == 409).count();
        assertThat(successes).as("并发发货成功数：%s", results).isEqualTo(1);
        assertThat(conflicts).as("并发发货被拒绝数：%s", results).isEqualTo(3);
        for (ConcurrentHttpResult result : results) {
            if (result.status() == 409) {
                JsonNode error = objectMapper.readTree(result.body());
                assertThat(error.path("category").asText()).isEqualTo("BUSINESS_STATE");
                assertThat(error.path("code").asText()).isEqualTo("WAREHOUSE_ALLOCATION_EXCEEDED");
            }
        }
        assertThat(auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED").stream()
                .filter(item -> "PO-0004".equals(item.path("objectId").asText())).count()).isEqualTo(1);
        JsonNode finalDetail = detail("PO-0004", "op-owner");
        assertThat(finalDetail.path("shipmentBatches")).hasSize(1);
        assertThat(finalDetail.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(10);
        assertThat(finalDetail.path("quantityChain").path("inTransitQuantity").asInt()).isEqualTo(10);
        assertThat(finalDetail.path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        assertThat(allocationOf(finalDetail, "WH-SZ").path("declaredShippedQuantity").asInt()).isEqualTo(10);
        assertThat(allocationOf(finalDetail, "WH-SZ").path("shippableRemainingQuantity").asInt()).isZero();
    }

    @Test
    @Order(5)
    void shipments_are_per_purchase_line_and_do_not_borrow_capacity_from_another_line() {
        // SKU-0003 已在上一个用例确认；SKU-0005 与其同属供应商 SUP-0002，可放在同一张采购单的两个采购行。
        assertThat(confirmSource("SKU-0005", "948512997557").getStatusCode()).isEqualTo(HttpStatus.OK);
        String orderBody = "{\"lines\":["
                + "{\"skuCode\":\"SKU-0003\",\"offerId\":\"957977468941\",\"quantity\":10,\"allocations\":"
                + "[{\"warehouseId\":\"WH-SZ\",\"quantity\":5},{\"warehouseId\":\"WH-YW\",\"quantity\":5}]},"
                + "{\"skuCode\":\"SKU-0005\",\"offerId\":\"948512997557\",\"quantity\":10,\"allocations\":"
                + "[{\"warehouseId\":\"WH-SZ\",\"quantity\":7},{\"warehouseId\":\"WH-YW\",\"quantity\":3}]}]}";
        JsonNode created = createOrder(orderBody);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0005");
        long lineOne = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        long lineTwo = created.path("purchaseOrder").path("lines").get(1).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0005").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0005").getStatusCode()).isEqualTo(HttpStatus.OK);

        String shipPath = ORDERS_PATH + "/PO-0005/shipments";
        ResponseEntity<String> first = ship("op-purchaser", "PO-0005", shipmentBody(lineOne, "WH-SZ", 5));
        assertThat(first.getStatusCode()).as("采购行 #1 深圳仓 5：%s", first.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode firstOrder = json(first).path("purchaseOrder");
        assertThat(firstOrder.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(5);
        assertThat(firstOrder.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(15);
        assertThat(firstOrder.path("lines").get(0).path("quantityChain")
                .path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(5);
        assertThat(firstOrder.path("lines").get(1).path("quantityChain")
                .path("supplierDeclaredShippedQuantity").asInt()).isZero();

        // 采购行 #1 深圳仓已满 5 个：再多 1 个被 409 拒绝；采购行 #2 的深圳仓 7 个仍可独立发货。
        JsonNode over = assertError(ship("op-purchaser", "PO-0005", shipmentBody(lineOne, "WH-SZ", 1)),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "WAREHOUSE_ALLOCATION_EXCEEDED", shipPath);
        assertThat(over.path("message").asText()).contains("采购行 #1").contains("深圳仓").contains("仓配余量 0");
        ResponseEntity<String> second = ship("op-purchaser", "PO-0005", shipmentBody(lineTwo, "WH-SZ", 7));
        assertThat(second.getStatusCode()).as("采购行 #2 深圳仓 7：%s", second.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(json(second).path("purchaseOrder").path("lines").get(0).path("quantityChain")
                .path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(5);
        assertThat(json(second).path("purchaseOrder").path("lines").get(1).path("quantityChain")
                .path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(7);

        assertThat(ship("op-purchaser", "PO-0005", shipmentBody(lineTwo, "WH-YW", 3)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<String> last = ship("op-purchaser", "PO-0005", shipmentBody(lineOne, "WH-YW", 5));
        assertThat(last.getStatusCode()).as("采购行 #1 义乌仓 5：%s", last.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode finalDetail = json(last).path("purchaseOrder");
        assertThat(finalDetail.path("shipmentBatches")).hasSize(4);
        assertThat(finalDetail.path("quantityChain").path("orderedQuantity").asInt()).isEqualTo(20);
        assertThat(finalDetail.path("quantityChain").path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(20);
        assertThat(finalDetail.path("quantityChain").path("inTransitQuantity").asInt()).isEqualTo(20);
        assertThat(finalDetail.path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        assertThat(finalDetail.path("lines").get(0).path("quantityChain")
                .path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(10);
        assertThat(finalDetail.path("lines").get(0).path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        assertThat(finalDetail.path("lines").get(1).path("quantityChain")
                .path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(10);
        assertThat(finalDetail.path("lines").get(1).path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        for (JsonNode allocation : finalDetail.path("lines").get(0).path("allocations")) {
            assertThat(allocation.path("shippableRemainingQuantity").asInt()).isZero();
        }
        for (JsonNode allocation : finalDetail.path("lines").get(1).path("allocations")) {
            assertThat(allocation.path("shippableRemainingQuantity").asInt()).isZero();
        }
        assertThat(finalDetail.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(auditEventsByAction("SIMULATED_SUPPLIER_SHIPMENT_DECLARED").stream()
                .filter(item -> "PO-0005".equals(item.path("objectId").asText())).count()).isEqualTo(4);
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
                                    java.net.URI.create("http://localhost:" + port + path))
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
