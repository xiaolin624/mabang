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
 * T8：仓库实收与收货边界。
 * HTTP API 接缝：真实 Spring 上下文、同一套 Flyway 迁移、内存 H2、真实领域服务；
 * 所有断言只读取公开 HTTP 响应，不 mock 内部领域服务、不直接查库。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t8-receipt-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class WarehouseReceiptApiTest extends ApiTestSupport {

    private static final String ORDERS_PATH = "/api/purchase-orders";
    private static final String WAREHOUSE_PATH = "/api/warehouse";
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

    private ResponseEntity<String> receive(String operator, String shipmentBatchId, String warehouseId, int quantity) {
        return receiveBody(operator, shipmentBatchId,
                "{\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}");
    }

    private ResponseEntity<String> receiveBody(String operator, String shipmentBatchId, String body) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + shipmentBatchId + "/receipts",
                operator, null, body);
    }

    private JsonNode worklist(String operator, String warehouseId) {
        ResponseEntity<String> response = get(WAREHOUSE_PATH + "/receipt-batches", operator,
                Map.of("warehouseId", warehouseId));
        assertThat(response.getStatusCode()).as("GET 仓库待收工作台 %s：%s", warehouseId, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private String shipmentBody(long lineId, String warehouseId, int quantity) {
        return "{\"lineId\":" + lineId + ",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}";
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

    private JsonNode financeDetail(String operator, String purchaseOrderId) {
        ResponseEntity<String> response = get(FINANCE_PATH + "/" + purchaseOrderId, operator);
        assertThat(response.getStatusCode()).as("GET 财务采购单视图：%s", response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode storeOverview() {
        ResponseEntity<String> response = get("/api/store/overview", "op-store");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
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

    private static JsonNode receiptOf(JsonNode batch) {
        return batch.path("shipmentBatch");
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> items = new ArrayList<>();
        array.forEach(items::add);
        return items;
    }

    @Test
    @Order(1)
    void main_flow_receives_48_and_47_in_two_warehouse_contexts_and_shows_95_received_0_in_transit_95_not_accepted_without_inventory_or_cost() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = createOrder(mainOrderBody(100, 50, 50));
        JsonNode createdOrder = created.path("purchaseOrder");
        assertThat(createdOrder.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        long lineId = createdOrder.path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> firstShip = ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 48));
        assertThat(firstShip.getStatusCode()).as("第一批发货：%s", firstShip.getBody()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> secondShip = ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-YW", 47));
        assertThat(secondShip.getStatusCode()).as("第二批发货：%s", secondShip.getBody()).isEqualTo(HttpStatus.OK);

        // 已支付、未关闭且存在发往仓库的尚未收完批次：边界派生 receiptAllowed=true。
        JsonNode afterShipments = detail("PO-0001", "op-owner");
        assertThat(afterShipments.path("fulfillmentBoundary").path("orderPulled").asBoolean()).isTrue();
        assertThat(afterShipments.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isTrue();
        assertThat(afterShipments.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isTrue();
        assertThat(afterShipments.path("fulfillmentBoundary").path("reason").asText())
                .contains("待收批次").contains("允许").contains("实收");
        assertThat(afterShipments.path("fulfillmentBoundary").path("note").asText())
                .contains("批次剩余量").contains("全部实收后为 false");

        // 仓库上下文列表：两个仓库；每个上下文只返回发往该仓的批次，另一仓批次不可见。
        JsonNode contexts = json(get(WAREHOUSE_PATH + "/warehouses", "op-warehouse"));
        assertThat(contexts.path("items")).hasSize(2);
        List<String> contextIds = new ArrayList<>();
        contexts.path("items").forEach(item -> contextIds.add(item.path("warehouseId").asText()));
        assertThat(contextIds).containsExactly("WH-SZ", "WH-YW");

        JsonNode szWorklist = worklist("op-warehouse", "WH-SZ");
        assertThat(szWorklist.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(szWorklist.path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(szWorklist.path("batches")).hasSize(1);
        JsonNode szBatch = szWorklist.path("batches").get(0);
        assertThat(szBatch.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(szBatch.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(szBatch.path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(szBatch.path("supplierDeclaredQuantity").asInt()).isEqualTo(48);
        assertThat(szBatch.path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(szBatch.path("remainingReceivableQuantity").asInt()).isEqualTo(48);
        assertThat(szBatch.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(szBatch.path("lineReceivedQuantity").asInt()).isZero();
        assertThat(szBatch.path("lineReceivableRemainingQuantity").asInt()).isEqualTo(100);
        assertThat(szBatch.path("receiptStatus").asText()).isEqualTo("PENDING_RECEIPT");
        assertThat(szBatch.path("receiptStatusLabel").asText()).contains("待实收");
        assertThat(szBatch.path("simulated").asBoolean()).isTrue();
        assertThat(szBatch.path("simulatedTrackingNo").asText()).isEqualTo("SIM-TRACK-SHIP-0001");
        assertThat(szWorklist.path("pendingBatchCount").asInt()).isEqualTo(1);
        assertThat(szWorklist.path("pendingReceivableQuantity").asInt()).isEqualTo(48);
        assertThat(szWorklist.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(szWorklist.path("receipts")).isEmpty();
        assertThat(szWorklist.toString()).doesNotContain("SHIP-0002").doesNotContain("义乌仓");

        JsonNode ywWorklist = worklist("op-warehouse", "WH-YW");
        assertThat(ywWorklist.path("warehouseName").asText()).isEqualTo("义乌仓");
        assertThat(ywWorklist.path("batches")).hasSize(1);
        assertThat(ywWorklist.path("batches").get(0).path("shipmentBatchId").asText()).isEqualTo("SHIP-0002");
        assertThat(ywWorklist.path("batches").get(0).path("remainingReceivableQuantity").asInt()).isEqualTo(47);
        assertThat(ywWorklist.toString()).doesNotContain("SHIP-0001").doesNotContain("深圳仓");

        // 错误仓库上下文：深圳仓批次不能在自己选定义乌仓时被实收；403，且无副作用、写越权审计。
        String receiptPath = WAREHOUSE_PATH + "/receipt-batches/SHIP-0001/receipts";
        long deniedActionBefore = auditEventsByAction("PERMISSION_DENIED_ACTION").size();
        JsonNode wrongWarehouse = assertError(receive("op-warehouse", "SHIP-0001", "WH-YW", 1),
                HttpStatus.FORBIDDEN, "PERMISSION", "WAREHOUSE_CONTEXT_MISMATCH", receiptPath);
        assertThat(wrongWarehouse.path("message").asText()).contains("义乌仓").contains("深圳仓")
                .contains("仓库上下文").contains("无权");
        List<JsonNode> deniedAfter = auditEventsByAction("PERMISSION_DENIED_ACTION");
        assertThat(deniedAfter).hasSize((int) deniedActionBefore + 1);
        JsonNode deniedAudit = deniedAfter.stream()
                .filter(item -> "op-warehouse".equals(item.path("operator").path("id").asText()))
                .filter(item -> "WAREHOUSE".equals(item.path("operator").path("role").asText()))
                .filter(item -> "CONFIRM_WAREHOUSE_RECEIPT".equals(item.path("details").path("action").asText()))
                .findFirst().orElse(null);
        assertThat(deniedAudit).as("错误仓库上下文的越权尝试应写入审计").isNotNull();
        assertThat(detail("PO-0001", "op-owner").path("quantityChain").path("warehouseReceivedQuantity").asInt())
                .isZero();

        // 分批实收：深圳仓先实收 20，批次与采购行剩余、在途、未验收均由服务端重算。
        ResponseEntity<String> partialResponse = receive("op-warehouse", "SHIP-0001", "WH-SZ", 20);
        assertThat(partialResponse.getStatusCode()).as("分批实收 20：%s", partialResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode partial = json(partialResponse);
        JsonNode partialReceipt = partial.path("receipt");
        assertThat(partialReceipt.path("receiptId").asText()).isEqualTo("RCPT-0001");
        assertThat(partialReceipt.path("receiptNo").asText()).isEqualTo("RCPT-0001");
        assertThat(partialReceipt.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(partialReceipt.path("lineId").asLong()).isEqualTo(lineId);
        assertThat(partialReceipt.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(partialReceipt.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(partialReceipt.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(partialReceipt.path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(partialReceipt.path("receivedQuantity").asInt()).isEqualTo(20);
        assertThat(partialReceipt.path("status").asText()).isEqualTo("RECEIVED_NOT_ACCEPTED");
        assertThat(partialReceipt.path("statusLabel").asText()).contains("已实收").contains("未验收");
        assertThat(partialReceipt.path("dataSource").asText()).isEqualTo("WAREHOUSE_ACTION");
        assertThat(partialReceipt.path("dataSourceLabel").asText()).contains("仓库实收").contains("未验收");
        assertThat(partialReceipt.path("receivedAt").asText()).endsWith("+08:00");
        assertThat(partialReceipt.path("receivedBy").path("operatorId").asText()).isEqualTo("op-warehouse");
        assertThat(partialReceipt.path("receivedBy").path("operatorName").asText()).isEqualTo("吴仓管");
        assertThat(partialReceipt.path("receivedBy").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(partialReceipt.path("receivedBy").path("roleLabel").asText()).isEqualTo("仓库");
        assertThat(partialReceipt.path("note").asText()).contains("未验收").contains("不增加可卖库存");
        assertThat(partial.path("auditEventId").asLong()).isPositive();
        assertThat(partial.path("message").asText()).contains("已确认仓库实收").contains("SHIP-0001")
                .contains("深圳仓").contains("20").contains("未验收");
        JsonNode partialBatch = receiptOf(partial);
        assertThat(partialBatch.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(partialBatch.path("warehouseReceivedQuantity").asInt()).isEqualTo(20);
        assertThat(partialBatch.path("remainingReceivableQuantity").asInt()).isEqualTo(28);
        assertThat(partialBatch.path("lineReceivedQuantity").asInt()).isEqualTo(20);
        assertThat(partialBatch.path("lineReceivableRemainingQuantity").asInt()).isEqualTo(80);
        assertThat(partialBatch.path("receiptStatus").asText()).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(partialBatch.path("receiptStatusLabel").asText()).contains("部分实收");
        JsonNode partialWorklist = partial.path("worklist");
        assertThat(partialWorklist.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(partialWorklist.path("pendingBatchCount").asInt()).isEqualTo(1);
        assertThat(partialWorklist.path("pendingReceivableQuantity").asInt()).isEqualTo(28);
        assertThat(partialWorklist.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(20);
        assertThat(partialWorklist.path("receiptCount").asInt()).isEqualTo(1);
        assertThat(partialWorklist.path("receipts")).hasSize(1);
        assertThat(partialWorklist.path("receipts").get(0).path("receiptId").asText()).isEqualTo("RCPT-0001");
        assertThat(partialWorklist.path("receipts").get(0).path("receivedQuantity").asInt()).isEqualTo(20);

        JsonNode partialOrder = partial.path("purchaseOrder");
        JsonNode partialChain = partialOrder.path("quantityChain");
        assertThat(partialChain.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(partialChain.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(partialChain.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(partialChain.path("inTransitQuantity").asInt()).isEqualTo(75);
        assertThat(partialChain.path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(partialChain.path("warehouseReceivedQuantity").asInt()).isEqualTo(20);
        assertThat(partialChain.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(20);
        assertThat(partialChain.path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(partialChain.path("listedSellableQuantity").asInt()).isZero();
        assertThat(partialChain.path("defectiveQuantity").asInt()).isZero();
        assertThat(partialChain.path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(partialChain.path("settledQuantity").asInt()).isZero();
        JsonNode partialLineChain = partialOrder.path("lines").get(0).path("quantityChain");
        assertThat(partialLineChain.path("inTransitQuantity").asInt()).isEqualTo(75);
        assertThat(partialLineChain.path("warehouseReceivedQuantity").asInt()).isEqualTo(20);
        assertThat(partialLineChain.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(20);
        assertThat(partialOrder.path("shipmentSummary").path("declaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(partialOrder.path("shipmentSummary").path("inTransitQuantity").asInt()).isEqualTo(75);
        assertThat(partialOrder.path("shipmentSummary").path("warehouseReceivedQuantity").asInt()).isEqualTo(20);
        assertThat(partialOrder.path("shipmentSummary").path("receivedNotAcceptedQuantity").asInt()).isEqualTo(20);
        assertThat(partialOrder.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        // 仍有两个批次尚未收完（深圳仓剩余 28、义乌仓剩余 47）：receiptAllowed 保持 true。
        assertThat(partialOrder.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isTrue();

        // 收货不增加可卖库存、已验收成本或店铺恢复；店铺仍断货。
        JsonNode storeAfterPartial = storeOverview();
        assertThat(storeAfterPartial.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(storeAfterPartial.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(storeAfterPartial.path("recoveryEvents")).isEmpty();
        JsonNode financeAfterPartial = financeDetail("op-finance", "PO-0001");
        assertThat(financeAfterPartial.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(financeAfterPartial.path("acceptedCost").asText()).isEqualTo("0.00");
        assertThat(financeAfterPartial.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(20);

        // 实收审计：记录仓库、批次、数量、操作人与时间，并明确未验收边界。
        JsonNode receiptAudit = auditEvent(partial.path("auditEventId").asLong());
        assertThat(receiptAudit).as("仓库实收必须写入审计").isNotNull();
        assertThat(receiptAudit.path("action").asText()).isEqualTo("WAREHOUSE_RECEIPT_CONFIRMED");
        assertThat(receiptAudit.path("objectType").asText()).isEqualTo("SHIPMENT_BATCH");
        assertThat(receiptAudit.path("objectId").asText()).isEqualTo("SHIP-0001");
        assertThat(receiptAudit.path("operator").path("id").asText()).isEqualTo("op-warehouse");
        assertThat(receiptAudit.path("operator").path("name").asText()).isEqualTo("吴仓管");
        assertThat(receiptAudit.path("operator").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(receiptAudit.path("operator").path("roleLabel").asText()).isEqualTo("仓库");
        assertThat(receiptAudit.path("occurredAt").asText()).endsWith("+08:00");
        assertThat(receiptAudit.path("source").asText()).isEqualTo("WAREHOUSE_ACTION");
        assertThat(receiptAudit.path("summary").asText()).contains("深圳仓").contains("SHIP-0001")
                .contains("PO-0001").contains("20").contains("吴仓管").contains("未验收");
        JsonNode receiptDetails = receiptAudit.path("details");
        assertThat(receiptDetails.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(receiptDetails.path("receiptId").asText()).isEqualTo("RCPT-0001");
        assertThat(receiptDetails.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(receiptDetails.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(receiptDetails.path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(receiptDetails.path("receivedQuantity").asInt()).isEqualTo(20);
        assertThat(receiptDetails.path("cumulativeBatchReceivedQuantity").asInt()).isEqualTo(20);
        assertThat(receiptDetails.path("remainingReceivableQuantity").asInt()).isEqualTo(28);
        assertThat(receiptDetails.path("lineReceivedQuantity").asInt()).isEqualTo(20);
        assertThat(receiptDetails.path("lineReceivableRemainingQuantity").asInt()).isEqualTo(80);
        assertThat(receiptDetails.path("operatorName").asText()).isEqualTo("吴仓管");
        assertThat(receiptDetails.path("doesNotWrite").toString()).contains("INVENTORY").contains("ACCEPTED_COST")
                .contains("PREPAYMENT").contains("REFUND");

        // 剩余 28 继续留在在途；同一批再超量 1 个被 409 拒绝且无副作用。
        long auditBeforeOverBatch = allAuditEvents().size();
        JsonNode overBatch = assertError(receive("op-warehouse", "SHIP-0001", "WH-SZ", 29),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_RECEIPT_EXCEEDED", receiptPath);
        assertThat(overBatch.path("message").asText()).contains("批次").contains("SHIP-0001")
                .contains("供应商声明发货量 48").contains("已实收 20").contains("剩余 28").contains("请求 29")
                .contains("未写入实收");
        assertThat(allAuditEvents()).hasSize((int) auditBeforeOverBatch);
        assertThat(detail("PO-0001", "op-owner").path("quantityChain").path("warehouseReceivedQuantity").asInt())
                .isEqualTo(20);

        // 在批次剩余量内继续实收 28：批次全部实收，剩余未收为 0。
        ResponseEntity<String> secondResponse = receive("op-warehouse", "SHIP-0001", "WH-SZ", 28);
        assertThat(secondResponse.getStatusCode()).as("继续实收 28：%s", secondResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode secondReceipt = json(secondResponse);
        assertThat(secondReceipt.path("receipt").path("receiptId").asText()).isEqualTo("RCPT-0002");
        assertThat(secondReceipt.path("shipmentBatch").path("warehouseReceivedQuantity").asInt()).isEqualTo(48);
        assertThat(secondReceipt.path("shipmentBatch").path("remainingReceivableQuantity").asInt()).isZero();
        assertThat(secondReceipt.path("shipmentBatch").path("receiptStatus").asText()).isEqualTo("RECEIVED");
        assertThat(secondReceipt.path("shipmentBatch").path("receiptStatusLabel").asText())
                .contains("已全部实收").contains("未验收");
        assertThat(secondReceipt.path("worklist").path("pendingBatchCount").asInt()).isZero();
        assertThat(secondReceipt.path("worklist").path("pendingReceivableQuantity").asInt()).isZero();
        assertThat(secondReceipt.path("worklist").path("receivedNotAcceptedQuantity").asInt()).isEqualTo(48);
        assertThat(secondReceipt.path("worklist").path("receiptCount").asInt()).isEqualTo(2);
        JsonNode secondChain = secondReceipt.path("purchaseOrder").path("quantityChain");
        assertThat(secondChain.path("inTransitQuantity").asInt()).isEqualTo(47);
        assertThat(secondChain.path("warehouseReceivedQuantity").asInt()).isEqualTo(48);
        assertThat(secondChain.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(48);
        assertThat(secondChain.path("acceptedQualifiedQuantity").asInt()).isZero();
        // 深圳仓批次已全部实收，但义乌仓批次尚未收完：receiptAllowed 仍为 true。
        assertThat(secondReceipt.path("purchaseOrder").path("fulfillmentBoundary")
                .path("receiptAllowed").asBoolean()).isTrue();

        // 批次已全部实收：再实收 1 个被 409 拒绝（批次剩余 0），不产生新实收或审计。
        long auditBeforeBatchFull = allAuditEvents().size();
        JsonNode overFullBatch = assertError(receive("op-warehouse", "SHIP-0001", "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_RECEIPT_EXCEEDED", receiptPath);
        assertThat(overFullBatch.path("message").asText()).contains("剩余 0").contains("请求 1");
        assertThat(allAuditEvents()).hasSize((int) auditBeforeBatchFull);

        // 义乌仓上下文实收 47：两仓合计实收 95、在途 0、未验收 95。
        ResponseEntity<String> yiwuResponse = receive("op-warehouse", "SHIP-0002", "WH-YW", 47);
        assertThat(yiwuResponse.getStatusCode()).as("义乌仓实收 47：%s", yiwuResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode yiwu = json(yiwuResponse);
        assertThat(yiwu.path("receipt").path("receiptId").asText()).isEqualTo("RCPT-0003");
        assertThat(yiwu.path("receipt").path("warehouseName").asText()).isEqualTo("义乌仓");
        assertThat(yiwu.path("receipt").path("receivedQuantity").asInt()).isEqualTo(47);
        JsonNode finalOrder = yiwu.path("purchaseOrder");
        JsonNode finalChain = finalOrder.path("quantityChain");
        assertThat(finalChain.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(finalChain.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(finalChain.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(finalChain.path("inTransitQuantity").asInt()).isZero();
        assertThat(finalChain.path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(finalChain.path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(finalChain.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(95);
        assertThat(finalChain.path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(finalChain.path("listedSellableQuantity").asInt()).isZero();
        assertThat(finalChain.path("defectiveQuantity").asInt()).isZero();
        assertThat(finalChain.path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(finalChain.path("settledQuantity").asInt()).isZero();
        assertThat(finalChain.path("note").asText()).contains("未验收").contains("95");
        JsonNode finalLineChain = finalOrder.path("lines").get(0).path("quantityChain");
        assertThat(finalLineChain.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(finalLineChain.path("inTransitQuantity").asInt()).isZero();
        assertThat(finalLineChain.path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(finalLineChain.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(95);
        assertThat(finalLineChain.path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(finalLineChain.path("listedSellableQuantity").asInt()).isZero();
        assertThat(finalLineChain.path("defectiveQuantity").asInt()).isZero();
        assertThat(finalOrder.path("shipmentSummary").path("declaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(finalOrder.path("shipmentSummary").path("inTransitQuantity").asInt()).isZero();
        assertThat(finalOrder.path("shipmentSummary").path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(finalOrder.path("shipmentSummary").path("receivedNotAcceptedQuantity").asInt()).isEqualTo(95);
        assertThat(finalOrder.path("stage").path("label").asText()).isEqualTo("履约中");
        assertThat(finalOrder.path("closed").asBoolean()).isFalse();
        // 未发余量仍为 5，允许后续发货；两批发货批次均已全部实收，receiptAllowed 派生为 false。
        assertThat(finalOrder.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isTrue();
        assertThat(finalOrder.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isFalse();
        assertThat(finalOrder.path("fulfillmentBoundary").path("reason").asText())
                .contains("没有尚未收完的发货批次");
        assertThat(finalOrder.path("fulfillmentBoundary").path("note").asText())
                .contains("已支付").contains("未关闭").contains("尚未收完");
        assertThat(finalOrder.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(finalOrder.path("prepayment").path("prepaymentId").asText()).isEqualTo("PREPAY-PO-0001");
        assertThat(finalOrder.path("shipmentBatches")).hasSize(2);
        for (JsonNode batch : finalOrder.path("shipmentBatches")) {
            assertThat(batch.path("status").asText()).isEqualTo("DECLARED");
            assertThat(batch.path("receiptStatus").asText()).isEqualTo("RECEIVED");
            assertThat(batch.path("warehouseReceivedQuantity").asInt()).isPositive();
            assertThat(batch.path("remainingReceivableQuantity").asInt()).isZero();
            assertThat(batch.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(
                    batch.path("supplierDeclaredQuantity").asInt());
        }
        assertThat(yiwu.path("worklist").path("pendingBatchCount").asInt()).isZero();
        assertThat(yiwu.path("worklist").path("receivedNotAcceptedQuantity").asInt()).isEqualTo(47);

        // 未验收不得成为可卖库存或已验收成本：店铺仍断货、无恢复事件，财务已验收成本 0、预付款仍 1380.00。
        JsonNode storeFinal = storeOverview();
        assertThat(storeFinal.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(storeFinal.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(storeFinal.path("recoveryEvents")).isEmpty();
        for (JsonNode warehouse : storeFinal.path("inventory").path("warehouses")) {
            assertThat(warehouse.path("sellableQuantity").asInt()).isZero();
        }
        JsonNode financeFinal = financeDetail("op-finance", "PO-0001");
        assertThat(financeFinal.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(financeFinal.path("acceptedCost").asText()).isEqualTo("0.00");
        assertThat(financeFinal.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(95);
        assertThat(financeFinal.path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(financeFinal.path("stage").path("label").asText()).isEqualTo("履约中");

        // 刷新读取持久化结果；三次实收各一条审计，不自动生成验收、上架、差异或退款记录。
        JsonNode reloaded = detail("PO-0001", "op-owner");
        assertThat(reloaded.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(reloaded.path("quantityChain").path("inTransitQuantity").asInt()).isZero();
        assertThat(reloaded.path("quantityChain").path("receivedNotAcceptedQuantity").asInt()).isEqualTo(95);
        List<JsonNode> receiptAudits = auditEventsByAction("WAREHOUSE_RECEIPT_CONFIRMED");
        assertThat(receiptAudits).hasSize(3);
        for (JsonNode audit : receiptAudits) {
            assertThat(audit.path("operator").path("id").asText()).isEqualTo("op-warehouse");
            assertThat(audit.path("operator").path("role").asText()).isEqualTo("WAREHOUSE");
            assertThat(audit.path("occurredAt").asText()).endsWith("+08:00");
            assertThat(audit.path("details").path("warehouseId").asText()).isIn("WH-SZ", "WH-YW");
            assertThat(audit.path("details").path("shipmentBatchId").asText()).isIn("SHIP-0001", "SHIP-0002");
            assertThat(audit.path("details").path("receivedQuantity").asInt()).isPositive();
        }
        assertThat(auditEventsByAction("SHORT_DIFFERENCE_CREATED")).isEmpty();
        assertThat(auditEventsByAction("WAREHOUSE_ACCEPTANCE_RECORDED")).isEmpty();
    }

    @Test
    @Order(2)
    void over_batch_over_line_receivable_invalid_quantity_fields_and_client_results_are_rejected_without_side_effects() {
        assertThat(confirmSource("SKU-0007", "867078101893").getStatusCode()).isEqualTo(HttpStatus.OK);
        String orderBody = "{\"lines\":[{\"skuCode\":\"SKU-0007\",\"offerId\":\"867078101893\",\"quantity\":2,"
                + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":2}]}]}";
        JsonNode created = createOrder(orderBody);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0002");
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0002").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0002").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> shipped = ship("op-purchaser", "PO-0002", shipmentBody(lineId, "WH-SZ", 1));
        assertThat(shipped.getStatusCode()).as("发货：%s", shipped.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(json(shipped).path("shipmentBatch").path("shipmentBatchId").asText()).isEqualTo("SHIP-0003");
        String receiptPath = WAREHOUSE_PATH + "/receipt-batches/SHIP-0003/receipts";
        long auditBefore = allAuditEvents().size();

        // 超采购行可收余量：下单 2、批次声明 1；请求 3 先超过采购行可收余量 2（即使批次剩余 1 也不足）。
        JsonNode overLine = assertError(receive("op-warehouse", "SHIP-0003", "WH-SZ", 3),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_LINE_RECEIVABLE_EXCEEDED", receiptPath);
        assertThat(overLine.path("message").asText()).contains("采购行 #1").contains("下单数量 2")
                .contains("累计已实收 0").contains("已取消未发 0").contains("采购行可收余量 2")
                .contains("请求 3").contains("未写入实收").contains("未增加库存");
        assertThat(overLine.path("details").path("orderedQuantity").asInt()).isEqualTo(2);
        assertThat(overLine.path("details").path("lineReceivableRemainingQuantity").asInt()).isEqualTo(2);
        assertThat(overLine.path("details").path("batchRemainingQuantity").asInt()).isEqualTo(1);
        assertThat(overLine.path("details").path("requestedQuantity").asInt()).isEqualTo(3);

        // 超批次剩余量：请求 2 未超过采购行可收余量 2，但超过批次剩余 1，返回 409 BATCH_RECEIPT_EXCEEDED。
        JsonNode overBatch = assertError(receive("op-warehouse", "SHIP-0003", "WH-SZ", 2),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_RECEIPT_EXCEEDED", receiptPath);
        assertThat(overBatch.path("message").asText()).contains("批次 SHIP-0003")
                .contains("供应商声明发货量 1").contains("已实收 0").contains("批次剩余 1")
                .contains("请求 2").contains("未写入实收");
        assertThat(overBatch.path("details").path("shipmentBatchId").asText()).isEqualTo("SHIP-0003");
        assertThat(overBatch.path("details").path("batchRemainingQuantity").asInt()).isEqualTo(1);

        // 非法数量：0、负数、小数、字符串、超上限、缺失均为 422 INPUT，代码稳定。
        for (String quantity : List.of("0", "-1", "1.5", "\"1\"", "1000001")) {
            JsonNode invalid = assertError(receiveBody("op-warehouse", "SHIP-0003",
                            "{\"warehouseId\":\"WH-SZ\",\"quantity\":" + quantity + "}"),
                    HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_RECEIPT_QUANTITY", receiptPath);
            assertThat(invalid.path("message").asText()).contains("正整数").contains("本次实收数量");
        }
        assertError(receiveBody("op-warehouse", "SHIP-0003", "{\"warehouseId\":\"WH-SZ\"}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_RECEIPT_QUANTITY", receiptPath);

        // 仓库上下文缺失/非法/未知与非法请求体：422 INPUT，不产生审计或实收。
        JsonNode missingContext = assertError(receiveBody("op-warehouse", "SHIP-0003", "{\"quantity\":1}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "WAREHOUSE_CONTEXT_REQUIRED", receiptPath);
        assertThat(missingContext.path("message").asText()).contains("当前仓库上下文").contains("warehouseId");
        assertError(receiveBody("op-warehouse", "SHIP-0003", "{\"warehouseId\":123,\"quantity\":1}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_WAREHOUSE_CONTEXT", receiptPath);
        assertError(receiveBody("op-warehouse", "SHIP-0003", "{\"warehouseId\":\"\",\"quantity\":1}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_WAREHOUSE_CONTEXT", receiptPath);
        JsonNode unknownWarehouse = assertError(receive("op-warehouse", "SHIP-0003", "WH-XX", 1),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "UNKNOWN_WAREHOUSE", receiptPath);
        assertThat(unknownWarehouse.path("message").asText()).contains("未找到仓库").contains("WH-XX");
        assertError(receiveBody("op-warehouse", "SHIP-0003", "[]"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_REQUEST_BODY", receiptPath);
        assertError(receiveBody("op-warehouse", "SHIP-0003", "null"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_REQUEST_BODY", receiptPath);

        // 客户端不能提交累计实收、未验收数量、库存、成本、预付款、退款、状态或单据结果。
        for (String field : List.of("cumulativeReceivedQuantity", "warehouseReceivedQuantity", "receivedNotAcceptedQuantity",
                "lineReceivedQuantity", "remainingReceivableQuantity", "acceptedQualifiedQuantity", "inventory",
                "acceptedCost", "prepayment", "refund", "status", "receiptId", "receiptNo", "dataSource")) {
            JsonNode clientResult = assertError(receiveBody("op-warehouse", "SHIP-0003",
                            "{\"warehouseId\":\"WH-SZ\",\"quantity\":1,\"" + field + "\":1}"),
                    HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "CLIENT_RESULT_NOT_ACCEPTED", receiptPath);
            assertThat(clientResult.path("details").path("field").asText()).isEqualTo(field);
            assertThat(clientResult.path("message").asText()).contains("不接受客户端提交");
        }

        // 查询上下文缺失与未知仓库：422 INPUT，不能绕过仓库上下文读取工作台。
        JsonNode missingQuery = assertError(get(WAREHOUSE_PATH + "/receipt-batches", "op-warehouse", Map.of()),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "WAREHOUSE_CONTEXT_REQUIRED",
                WAREHOUSE_PATH + "/receipt-batches");
        assertThat(missingQuery.path("message").asText()).contains("warehouseId");
        assertError(get(WAREHOUSE_PATH + "/receipt-batches", "op-warehouse", Map.of("warehouseId", "WH-XX")),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "UNKNOWN_WAREHOUSE", WAREHOUSE_PATH + "/receipt-batches");

        // 未知批次 404；以上失败请求均无副作用：无实收、无数量变化、无新增审计。
        assertError(receive("op-warehouse", "SHIP-9999", "WH-SZ", 1),
                HttpStatus.NOT_FOUND, "NOT_FOUND", "RESOURCE_NOT_FOUND",
                WAREHOUSE_PATH + "/receipt-batches/SHIP-9999/receipts");
        assertThat(allAuditEvents()).hasSize((int) auditBefore);
        JsonNode unchanged = detail("PO-0002", "op-owner");
        assertThat(unchanged.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(unchanged.path("quantityChain").path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(unchanged.path("quantityChain").path("inTransitQuantity").asInt()).isEqualTo(1);
        JsonNode szWorklist = worklist("op-warehouse", "WH-SZ");
        JsonNode batch = list(szWorklist.path("batches")).stream()
                .filter(item -> "SHIP-0003".equals(item.path("shipmentBatchId").asText()))
                .findFirst().orElseThrow();
        assertThat(batch.path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(batch.path("remainingReceivableQuantity").asInt()).isEqualTo(1);
        assertThat(batch.path("receiptStatus").asText()).isEqualTo("PENDING_RECEIPT");
        assertThat(batch.path("lineReceivableRemainingQuantity").asInt()).isEqualTo(2);
        assertThat(list(szWorklist.path("receipts")).stream()
                .filter(item -> "SHIP-0003".equals(item.path("shipmentBatchId").asText())).toList()).isEmpty();

        // 合法实收 1 个填满批次：批次剩余 0，采购行可收余量仍 1；再收 1 个被 409 拒绝（批次剩余 0）。
        ResponseEntity<String> valid = receive("op-warehouse", "SHIP-0003", "WH-SZ", 1);
        assertThat(valid.getStatusCode()).as("合法实收：%s", valid.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode validBody = json(valid);
        assertThat(validBody.path("receipt").path("receiptId").asText()).isEqualTo("RCPT-0004");
        assertThat(validBody.path("shipmentBatch").path("warehouseReceivedQuantity").asInt()).isEqualTo(1);
        assertThat(validBody.path("shipmentBatch").path("remainingReceivableQuantity").asInt()).isZero();
        assertThat(validBody.path("shipmentBatch").path("receiptStatus").asText()).isEqualTo("RECEIVED");
        assertThat(validBody.path("shipmentBatch").path("lineReceivableRemainingQuantity").asInt()).isEqualTo(1);
        assertThat(validBody.path("purchaseOrder").path("quantityChain").path("inTransitQuantity").asInt()).isZero();
        assertThat(validBody.path("purchaseOrder").path("quantityChain").path("warehouseReceivedQuantity").asInt())
                .isEqualTo(1);
        JsonNode afterFill = assertError(receive("op-warehouse", "SHIP-0003", "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_RECEIPT_EXCEEDED", receiptPath);
        assertThat(afterFill.path("message").asText()).contains("批次剩余 0").contains("请求 1");
        assertThat(auditEventsByAction("WAREHOUSE_RECEIPT_CONFIRMED").stream()
                .filter(item -> "SHIP-0003".equals(item.path("objectId").asText())).count()).isEqualTo(1);
        // 实收只产生 1 条记录；再请求失败不追加审计。
        assertThat(detail("PO-0002", "op-owner").path("quantityChain")
                .path("receivedNotAcceptedQuantity").asInt()).isEqualTo(1);
        assertThat(allAuditEvents()).hasSize((int) auditBefore + 1);
    }

    @Test
    @Order(3)
    void only_warehouse_can_confirm_receipt_and_roles_are_read_only_with_audited_permission_errors() {
        assertThat(confirmSource("SKU-0009", "985478552803").getStatusCode()).isEqualTo(HttpStatus.OK);
        String orderBody = "{\"lines\":[{\"skuCode\":\"SKU-0009\",\"offerId\":\"985478552803\",\"quantity\":2,"
                + "\"moqMissingAcknowledged\":true,"
                + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":2}]}]}";
        JsonNode created = createOrder(orderBody);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0003");
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0003").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0003").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> shipped = ship("op-purchaser", "PO-0003", shipmentBody(lineId, "WH-SZ", 1));
        assertThat(shipped.getStatusCode()).as("发货：%s", shipped.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(json(shipped).path("shipmentBatch").path("shipmentBatchId").asText()).isEqualTo("SHIP-0004");
        String receiptPath = WAREHOUSE_PATH + "/receipt-batches/SHIP-0004/receipts";

        // 权限清单：只有仓库拥有 CONFIRM_WAREHOUSE_RECEIPT；五个角色都有只读的 WAREHOUSE_RECEIPT_VIEW。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            JsonNode me = json(get("/api/me", operator));
            assertThat(me.path("permissions").toString()).contains("WAREHOUSE_RECEIPT_VIEW");
            if ("op-warehouse".equals(operator)) {
                assertThat(me.path("permissions").toString()).contains("CONFIRM_WAREHOUSE_RECEIPT");
            } else {
                assertThat(me.path("permissions").toString()).doesNotContain("CONFIRM_WAREHOUSE_RECEIPT");
            }
        }

        // 五个角色均可只读查看本仓工作台；当前仓库上下文只返回该仓批次（义乌仓不包含深圳仓批次）。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            JsonNode sz = worklist(operator, "WH-SZ");
            assertThat(sz.toString()).contains("SHIP-0004").doesNotContain("SHIP-0002");
            JsonNode yw = worklist(operator, "WH-YW");
            assertThat(yw.toString()).contains("SHIP-0002").doesNotContain("SHIP-0004");
        }

        // 老板/店铺：授权守卫 403 PERMISSION_DENIED，写 PERMISSION_DENIED_WRITE。
        long deniedWriteBefore = auditEventsByAction("PERMISSION_DENIED_WRITE").size();
        for (String operator : List.of("op-owner", "op-store")) {
            JsonNode error = assertError(receive(operator, "SHIP-0004", "WH-SZ", 1),
                    HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED", receiptPath);
            assertThat(error.path("message").asText()).contains("只读");
        }
        assertThat(auditEventsByAction("PERMISSION_DENIED_WRITE")).hasSize((int) deniedWriteBefore + 2);

        // 采购/财务：403 PERMISSION_DENIED，写越权审计，不能代替仓库收货。
        long deniedActionBefore = auditEventsByAction("PERMISSION_DENIED_ACTION").size();
        for (Map.Entry<String, String> entry : Map.of("op-purchaser", "采购", "op-finance", "财务").entrySet()) {
            JsonNode error = assertError(receive(entry.getKey(), "SHIP-0004", "WH-SZ", 1),
                    HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED", receiptPath);
            assertThat(error.path("message").asText()).contains("仓库").contains(entry.getValue())
                    .contains("不能代替收货");
        }
        List<JsonNode> deniedActions = auditEventsByAction("PERMISSION_DENIED_ACTION");
        assertThat(deniedActions).hasSize((int) deniedActionBefore + 2);
        for (Map.Entry<String, String> entry : Map.of("op-purchaser", "PURCHASER", "op-finance", "FINANCE").entrySet()) {
            long matches = deniedActions.stream()
                    .filter(item -> entry.getKey().equals(item.path("operator").path("id").asText()))
                    .filter(item -> entry.getValue().equals(item.path("operator").path("role").asText()))
                    .filter(item -> "CONFIRM_WAREHOUSE_RECEIPT".equals(item.path("details").path("action").asText()))
                    .filter(item -> "SERVER_POLICY".equals(item.path("source").asText()))
                    .count();
            assertThat(matches).as("%s 的 CONFIRM_WAREHOUSE_RECEIPT 越权应写入审计", entry.getKey()).isEqualTo(1);
        }

        // 仓库在错误仓库上下文（义乌仓）尝试确认深圳仓批次：403 WAREHOUSE_CONTEXT_MISMATCH 并写越权审计。
        long mismatchBefore = auditEventsByAction("PERMISSION_DENIED_ACTION").size();
        JsonNode mismatch = assertError(receive("op-warehouse", "SHIP-0004", "WH-YW", 1),
                HttpStatus.FORBIDDEN, "PERMISSION", "WAREHOUSE_CONTEXT_MISMATCH", receiptPath);
        assertThat(mismatch.path("message").asText()).contains("义乌仓").contains("深圳仓").contains("无权");
        assertThat(mismatch.path("details").path("batchWarehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(mismatch.path("details").path("contextWarehouseId").asText()).isEqualTo("WH-YW");
        assertThat(auditEventsByAction("PERMISSION_DENIED_ACTION")).hasSize((int) mismatchBefore + 1);

        // 以上越权失败不产生实收或数量变化；仓库在正确上下文可确认实收。
        assertThat(detail("PO-0003", "op-owner").path("quantityChain").path("warehouseReceivedQuantity").asInt())
                .isZero();
        JsonNode afterDenied = worklist("op-warehouse", "WH-SZ");
        JsonNode batch = list(afterDenied.path("batches")).stream()
                .filter(item -> "SHIP-0004".equals(item.path("shipmentBatchId").asText()))
                .findFirst().orElseThrow();
        assertThat(batch.path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(batch.path("remainingReceivableQuantity").asInt()).isEqualTo(1);

        ResponseEntity<String> confirmed = receive("op-warehouse", "SHIP-0004", "WH-SZ", 1);
        assertThat(confirmed.getStatusCode()).as("仓库正确上下文实收：%s", confirmed.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode confirmedBody = json(confirmed);
        assertThat(confirmedBody.path("receipt").path("receiptId").asText()).isEqualTo("RCPT-0005");
        assertThat(confirmedBody.path("receipt").path("receivedBy").path("operatorName").asText())
                .isEqualTo("吴仓管");
        assertThat(confirmedBody.path("purchaseOrder").path("quantityChain")
                .path("warehouseReceivedQuantity").asInt()).isEqualTo(1);
        assertThat(confirmedBody.path("purchaseOrder").path("quantityChain")
                .path("receivedNotAcceptedQuantity").asInt()).isEqualTo(1);
        assertThat(confirmedBody.path("purchaseOrder").path("quantityChain")
                .path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(auditEventsByAction("WAREHOUSE_RECEIPT_CONFIRMED").stream()
                .filter(item -> "PO-0003".equals(item.path("details").path("purchaseOrderId").asText())).count())
                .isEqualTo(1);
    }

    @Test
    @Order(4)
    void concurrent_receipts_do_not_exceed_batch_remaining_or_duplicate_receipts() throws Exception {
        assertThat(confirmSource("SKU-0003", "957977468941").getStatusCode()).isEqualTo(HttpStatus.OK);
        String orderBody = "{\"lines\":[{\"skuCode\":\"SKU-0003\",\"offerId\":\"957977468941\",\"quantity\":10,"
                + "\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":10}]}]}";
        JsonNode created = createOrder(orderBody);
        assertThat(created.path("purchaseOrder").path("purchaseOrderId").asText()).isEqualTo("PO-0004");
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0004").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0004").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> shipped = ship("op-purchaser", "PO-0004", shipmentBody(lineId, "WH-SZ", 10));
        assertThat(shipped.getStatusCode()).as("发货：%s", shipped.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(json(shipped).path("shipmentBatch").path("shipmentBatchId").asText()).isEqualTo("SHIP-0005");

        List<ConcurrentHttpResult> results = concurrentPosts("op-warehouse",
                WAREHOUSE_PATH + "/receipt-batches/SHIP-0005/receipts", 4,
                "{\"warehouseId\":\"WH-SZ\",\"quantity\":10}");
        long successes = results.stream().filter(result -> result.status() == 200).count();
        long conflicts = results.stream().filter(result -> result.status() == 409).count();
        assertThat(successes).as("并发实收成功数：%s", results).isEqualTo(1);
        assertThat(conflicts).as("并发实收被拒绝数：%s", results).isEqualTo(3);
        for (ConcurrentHttpResult result : results) {
            if (result.status() == 409) {
                JsonNode error = objectMapper.readTree(result.body());
                assertThat(error.path("category").asText()).isEqualTo("BUSINESS_STATE");
                // 并发成功一次后，采购行可收余量与批次剩余量同时为 0；先命中采购行可收余量校验。
                assertThat(error.path("code").asText()).isIn("PURCHASE_LINE_RECEIVABLE_EXCEEDED",
                        "BATCH_RECEIPT_EXCEEDED");
            }
        }
        assertThat(auditEventsByAction("WAREHOUSE_RECEIPT_CONFIRMED").stream()
                .filter(item -> "SHIP-0005".equals(item.path("objectId").asText())).count()).isEqualTo(1);
        JsonNode finalDetail = detail("PO-0004", "op-owner");
        assertThat(finalDetail.path("quantityChain").path("warehouseReceivedQuantity").asInt()).isEqualTo(10);
        assertThat(finalDetail.path("quantityChain").path("receivedNotAcceptedQuantity").asInt()).isEqualTo(10);
        assertThat(finalDetail.path("quantityChain").path("inTransitQuantity").asInt()).isZero();
        assertThat(finalDetail.path("quantityChain").path("acceptedQualifiedQuantity").asInt()).isZero();
        JsonNode worklist = worklist("op-owner", "WH-SZ");
        List<JsonNode> batchReceipts = list(worklist.path("receipts")).stream()
                .filter(item -> "SHIP-0005".equals(item.path("shipmentBatchId").asText())).toList();
        assertThat(batchReceipts).hasSize(1);
        assertThat(batchReceipts.get(0).path("receivedQuantity").asInt()).isEqualTo(10);
        assertThat(json(get("/api/store/overview", "op-store")).path("inventory").path("sellableStock").asInt())
                .isZero();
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
