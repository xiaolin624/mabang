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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T9：验收的分批、超量、负输入、错误仓库/批次/状态、权限、客户端结果字段与无副作用边界。
 * HTTP API 接缝：真实 Spring 上下文、内存 H2、真实领域服务；只读公开响应。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t9-acceptance-boundary-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class WarehouseAcceptanceBoundaryApiTest extends ApiTestSupport {

    private static final String ORDERS_PATH = "/api/purchase-orders";
    private static final String WAREHOUSE_PATH = "/api/warehouse";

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
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + shipmentBatchId + "/receipts",
                operator, null, "{\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}");
    }

    private ResponseEntity<String> accept(String operator, String shipmentBatchId, String body) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + shipmentBatchId + "/acceptances",
                operator, null, body);
    }

    private ResponseEntity<String> accept(String operator, String shipmentBatchId, String warehouseId,
                                          int qualifiedQuantity, int defectiveQuantity) {
        return accept(operator, shipmentBatchId, "{\"warehouseId\":\"" + warehouseId
                + "\",\"qualifiedQuantity\":" + qualifiedQuantity
                + ",\"defectiveQuantity\":" + defectiveQuantity + "}");
    }

    private String shipmentBody(long lineId, String warehouseId, int quantity) {
        return "{\"lineId\":" + lineId + ",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}";
    }

    private String orderBody(String skuCode, String offerId, int quantity) {
        return "{\"lines\":[{\"skuCode\":\"" + skuCode + "\",\"offerId\":\"" + offerId
                + "\",\"quantity\":" + quantity
                + ",\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":" + quantity + "}]}]}";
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

    private JsonNode worklist(String operator, String warehouseId) {
        ResponseEntity<String> response = get(WAREHOUSE_PATH + "/receipt-batches", operator,
                Map.of("warehouseId", warehouseId));
        assertThat(response.getStatusCode()).as("GET 仓库工作台 %s：%s", warehouseId, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode financeDetail(String operator, String purchaseOrderId) {
        ResponseEntity<String> response = get("/api/finance/purchase-orders/" + purchaseOrderId, operator);
        assertThat(response.getStatusCode()).as("GET 财务采购单视图：%s", response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> items = new ArrayList<>();
        array.forEach(items::add);
        return items;
    }

    private static JsonNode bucket(JsonNode worklist, String skuCode) {
        return list(worklist.path("inventoryBuckets")).stream()
                .filter(item -> skuCode.equals(item.path("skuCode").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("工作台缺少库存桶：" + skuCode));
    }

    private static List<JsonNode> acceptancesOfBatch(JsonNode worklist, String batchId) {
        return list(worklist.path("acceptances")).stream()
                .filter(item -> batchId.equals(item.path("shipmentBatchId").asText()))
                .toList();
    }

    private static List<JsonNode> movementsOfSku(JsonNode worklist, String skuCode) {
        return list(worklist.path("inventoryMovements")).stream()
                .filter(item -> skuCode.equals(item.path("skuCode").asText()))
                .toList();
    }

    private static List<JsonNode> discrepanciesOfBatch(JsonNode worklist, String batchId) {
        return list(worklist.path("discrepancies")).stream()
                .filter(item -> batchId.equals(item.path("shipmentBatchId").asText()))
                .toList();
    }

    private JsonNode assertError(ResponseEntity<String> response, HttpStatus status, String category,
                                 String code) {
        assertThat(response.getStatusCode()).as("响应体：%s", response.getBody()).isEqualTo(status);
        JsonNode error = json(response);
        assertThat(error.path("category").asText()).as("错误大类：%s", error).isEqualTo(category);
        assertThat(error.path("code").asText()).as("错误代码：%s", error).isEqualTo(code);
        assertThat(error.path("message").asText()).containsPattern("[\\u4e00-\\u9fa5]");
        return error;
    }

    @Test
    @Order(1)
    void same_batch_can_be_accepted_in_multiple_rounds_and_over_acceptance_after_full_acceptance_is_rejected_without_side_effects() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = createOrder("{\"lines\":[{\"skuCode\":\"SKU-0001\",\"offerId\":\"962583634459\","
                + "\"quantity\":100,\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":50},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":50}]}]}");
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 48)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(receive("op-warehouse", "SHIP-0001", "WH-SZ", 48).getStatusCode()).isEqualTo(HttpStatus.OK);

        // 第一次验收 20 合格 + 2 残次：批次待验收 26，累计合格 20、残次 2。
        ResponseEntity<String> first = accept("op-warehouse", "SHIP-0001", "WH-SZ", 20, 2);
        assertThat(first.getStatusCode()).as("第一次分批验收：%s", first.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode firstJson = json(first);
        assertThat(firstJson.path("acceptance").path("acceptanceId").asText()).isEqualTo("ACC-0001");
        assertThat(firstJson.path("createdDiscrepancy").path("discrepancyId").asText()).isEqualTo("DIFF-0001");
        assertThat(firstJson.path("createdDiscrepancy").path("quantity").asInt()).isEqualTo(2);
        assertThat(firstJson.path("shipmentBatch").path("pendingAcceptanceQuantity").asInt()).isEqualTo(26);
        assertThat(firstJson.path("shipmentBatch").path("acceptanceStatus").asText()).isEqualTo("PARTIALLY_ACCEPTED");
        assertThat(firstJson.path("shipmentBatch").path("acceptanceStatusLabel").asText()).contains("待验收 26");

        JsonNode afterFirst = worklist("op-warehouse", "WH-SZ");
        assertThat(afterFirst.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(26);
        assertThat(afterFirst.path("acceptedQualifiedQuantity").asInt()).isEqualTo(20);
        assertThat(afterFirst.path("pendingListingQuantity").asInt()).isEqualTo(20);
        assertThat(afterFirst.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(afterFirst.path("acceptedCost").asText()).isEqualTo("276.00");
        JsonNode firstBucket = bucket(afterFirst, "SKU-0001");
        assertThat(firstBucket.path("pendingListingQuantity").asInt()).isEqualTo(20);
        assertThat(firstBucket.path("sellableQuantity").asInt()).isZero();
        assertThat(firstBucket.path("defectiveQuantity").asInt()).isEqualTo(2);

        // 第二次验收 26 合格 + 0 残次：批次全部验收，待验收 0；不生成第二条差异。
        ResponseEntity<String> second = accept("op-warehouse", "SHIP-0001",
                "{\"warehouseId\":\"WH-SZ\",\"qualifiedQuantity\":26}");
        assertThat(second.getStatusCode()).as("第二次分批验收：%s", second.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode secondJson = json(second);
        assertThat(secondJson.path("acceptance").path("acceptanceId").asText()).isEqualTo("ACC-0002");
        assertThat(secondJson.path("acceptance").path("defectiveQuantity").asInt()).isZero();
        assertThat(secondJson.path("createdDiscrepancy").isNull()).isTrue();
        assertThat(secondJson.path("shipmentBatch").path("pendingAcceptanceQuantity").asInt()).isZero();
        assertThat(secondJson.path("shipmentBatch").path("acceptanceStatus").asText()).isEqualTo("ACCEPTED");

        JsonNode afterSecond = worklist("op-warehouse", "WH-SZ");
        assertThat(afterSecond.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(afterSecond.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(afterSecond.path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(afterSecond.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(afterSecond.path("acceptedCost").asText()).isEqualTo("634.80");
        assertThat(acceptancesOfBatch(afterSecond, "SHIP-0001")).hasSize(2);
        assertThat(discrepanciesOfBatch(afterSecond, "SHIP-0001")).hasSize(1);
        assertThat(discrepanciesOfBatch(afterSecond, "SHIP-0001").get(0).path("quantity").asInt()).isEqualTo(2);
        List<JsonNode> movements = movementsOfSku(afterSecond, "SKU-0001");
        assertThat(movements).hasSize(3);
        assertThat(movements.stream().mapToInt(item -> item.path("quantityDelta").asInt()).sum()).isEqualTo(48);
        JsonNode chain = detail("PO-0001", "op-owner").path("quantityChain");
        assertThat(chain.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(chain.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(chain.path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(chain.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(chain.path("listedSellableQuantity").asInt()).isZero();

        // 已全部验收后再验收：409 BATCH_ALREADY_ACCEPTED，无新增验收/流水/差异/成本。
        ResponseEntity<String> extra = accept("op-warehouse", "SHIP-0001", "WH-SZ", 1, 0);
        assertError(extra, HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_ALREADY_ACCEPTED");
        JsonNode afterExtra = worklist("op-warehouse", "WH-SZ");
        assertThat(acceptancesOfBatch(afterExtra, "SHIP-0001")).hasSize(2);
        assertThat(movementsOfSku(afterExtra, "SKU-0001")).hasSize(3);
        assertThat(discrepanciesOfBatch(afterExtra, "SHIP-0001")).hasSize(1);
        assertThat(afterExtra.path("acceptedCost").asText()).isEqualTo("634.80");
        assertThat(bucket(afterExtra, "SKU-0001").path("sellableQuantity").asInt()).isZero();
    }

    @Test
    @Order(2)
    void invalid_inputs_wrong_role_wrong_warehouse_wrong_batch_and_over_acceptance_are_distinguished_and_leave_no_side_effects() {
        assertThat(confirmSource("SKU-0007", "867078101893").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = createOrder(orderBody("SKU-0007", "867078101893", 2));
        JsonNode order = created.path("purchaseOrder");
        assertThat(order.path("purchaseOrderId").asText()).isEqualTo("PO-0002");
        long lineId = order.path("lines").get(0).path("lineId").asLong();
        String unitPrice = order.path("lines").get(0).path("unitPrice").asText();
        assertThat(simulate("op-purchaser", "PO-0002").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0002").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ship("op-purchaser", "PO-0002", shipmentBody(lineId, "WH-SZ", 2)).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // 尚未实收：409 BATCH_NOT_RECEIVED（错误状态），无验收记录。
        assertError(accept("op-warehouse", "SHIP-0002", "WH-SZ", 1, 0),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_NOT_RECEIVED");
        assertThat(acceptancesOfBatch(worklist("op-warehouse", "WH-SZ"), "SHIP-0002")).isEmpty();

        assertThat(receive("op-warehouse", "SHIP-0002", "WH-SZ", 2).getStatusCode()).isEqualTo(HttpStatus.OK);
        int initialSellable = bucket(worklist("op-warehouse", "WH-SZ"), "SKU-0007")
                .path("sellableQuantity").asInt();

        // 错误角色：403 PERMISSION，且不产生验收/差异/库存/成本。
        for (String operator : List.of("op-owner", "op-purchaser", "op-finance", "op-store")) {
            assertError(accept(operator, "SHIP-0002", "WH-SZ", 1, 0),
                    HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
        }
        // 错误仓库上下文：403 WAREHOUSE_CONTEXT_MISMATCH。
        assertError(accept("op-warehouse", "SHIP-0002", "WH-YW", 1, 0),
                HttpStatus.FORBIDDEN, "PERMISSION", "WAREHOUSE_CONTEXT_MISMATCH");
        // 未知批次：404；未知仓库：422；缺少仓库上下文：422。
        assertError(accept("op-warehouse", "SHIP-9999", "WH-SZ", 1, 0),
                HttpStatus.NOT_FOUND, "NOT_FOUND", "RESOURCE_NOT_FOUND");
        assertError(accept("op-warehouse", "SHIP-0002", "WH-NOPE", 1, 0),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "UNKNOWN_WAREHOUSE");
        assertError(accept("op-warehouse", "SHIP-0002", "{\"qualifiedQuantity\":1}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "WAREHOUSE_CONTEXT_REQUIRED");

        // 负输入、小数、合计为 0：422 INVALID_ACCEPTANCE_QUANTITY / ACCEPTANCE_QUANTITY_REQUIRED。
        assertError(accept("op-warehouse", "SHIP-0002", "WH-SZ", -1, 0),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_ACCEPTANCE_QUANTITY");
        assertError(accept("op-warehouse", "SHIP-0002", "WH-SZ", 0, -1),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_ACCEPTANCE_QUANTITY");
        assertError(accept("op-warehouse", "SHIP-0002",
                        "{\"warehouseId\":\"WH-SZ\",\"qualifiedQuantity\":1.5,\"defectiveQuantity\":0}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_ACCEPTANCE_QUANTITY");
        assertError(accept("op-warehouse", "SHIP-0002", "WH-SZ", 0, 0),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "ACCEPTANCE_QUANTITY_REQUIRED");

        // 客户端不能提交已验收成本、累计量、库存或差异结果。
        for (String field : List.of("acceptedCost", "acceptedQualifiedQuantity", "pendingListingQuantity",
                "defectiveQuantityTotal", "inventory", "discrepancyId", "status")) {
            assertError(accept("op-warehouse", "SHIP-0002", "{\"warehouseId\":\"WH-SZ\","
                            + "\"qualifiedQuantity\":1,\"defectiveQuantity\":0,\"" + field + "\":1}"),
                    HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "CLIENT_RESULT_NOT_ACCEPTED");
        }

        // 超量：实收 2，本次 2 合格 + 1 残次 = 3 > 未验收 2，409 BATCH_ACCEPTANCE_EXCEEDED。
        JsonNode exceeded = assertError(accept("op-warehouse", "SHIP-0002", "WH-SZ", 2, 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_ACCEPTANCE_EXCEEDED");
        assertThat(exceeded.path("details").path("batchPendingAcceptanceQuantity").asInt()).isEqualTo(2);
        assertThat(exceeded.path("details").path("requestedTotalQuantity").asInt()).isEqualTo(3);
        JsonNode afterErrors = worklist("op-warehouse", "WH-SZ");
        assertThat(acceptancesOfBatch(afterErrors, "SHIP-0002")).isEmpty();
        assertThat(discrepanciesOfBatch(afterErrors, "SHIP-0002")).isEmpty();
        assertThat(movementsOfSku(afterErrors, "SKU-0007")).isEmpty();
        JsonNode untouchedBucket = bucket(afterErrors, "SKU-0007");
        assertThat(untouchedBucket.path("pendingListingQuantity").asInt()).isZero();
        // 背景库存（种子 SELLABLE）不是验收产物；验收失败不得改变它。
        assertThat(untouchedBucket.path("sellableQuantity").asInt()).isEqualTo(initialSellable);
        assertThat(untouchedBucket.path("defectiveQuantity").asInt()).isZero();
        JsonNode untouchedDetail = detail("PO-0002", "op-owner");
        assertThat(untouchedDetail.path("quantityChain").path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(untouchedDetail.path("acceptedCost").asText()).isEqualTo("0.00");
        assertThat(financeDetail("op-finance", "PO-0002").path("acceptedCost").asText()).isEqualTo("0.00");

        // 先验收 1 合格（部分验收），再验收超过剩余 1 的 2 合格，409；再验收剩余 1 残次成功。
        assertThat(accept("op-warehouse", "SHIP-0002", "WH-SZ", 1, 0).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertError(accept("op-warehouse", "SHIP-0002", "WH-SZ", 2, 0),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_ACCEPTANCE_EXCEEDED");
        JsonNode afterPartial = worklist("op-warehouse", "WH-SZ");
        JsonNode partialBatch = list(afterPartial.path("batches")).stream()
                .filter(item -> "SHIP-0002".equals(item.path("shipmentBatchId").asText()))
                .findFirst().orElseThrow();
        assertThat(partialBatch.path("pendingAcceptanceQuantity").asInt()).isEqualTo(1);
        assertThat(partialBatch.path("acceptedQualifiedQuantity").asInt()).isEqualTo(1);
        assertThat(partialBatch.path("acceptanceStatus").asText()).isEqualTo("PARTIALLY_ACCEPTED");
        ResponseEntity<String> remainder = accept("op-warehouse", "SHIP-0002", "WH-SZ", 0, 1);
        assertThat(remainder.getStatusCode()).as("只验收残次：%s", remainder.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode remainderJson = json(remainder);
        assertThat(remainderJson.path("acceptance").path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(remainderJson.path("acceptance").path("defectiveQuantity").asInt()).isEqualTo(1);
        assertThat(remainderJson.path("createdDiscrepancy").path("quantity").asInt()).isEqualTo(1);
        assertThat(remainderJson.path("createdDiscrepancy").path("discrepancyId").asText()).isEqualTo("DIFF-0002");

        // 残次不计入已验收成本：只按 1 个合格 × 冻结单价；残次 1 进入残次品桶，可卖仍 0。
        BigDecimal expectedCost = new BigDecimal(unitPrice).multiply(BigDecimal.valueOf(1))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        JsonNode finalDetail = detail("PO-0002", "op-owner");
        assertThat(finalDetail.path("quantityChain").path("acceptedQualifiedQuantity").asInt()).isEqualTo(1);
        assertThat(finalDetail.path("quantityChain").path("defectiveQuantity").asInt()).isEqualTo(1);
        assertThat(finalDetail.path("quantityChain").path("pendingListingQuantity").asInt()).isEqualTo(1);
        assertThat(finalDetail.path("quantityChain").path("listedSellableQuantity").asInt()).isZero();
        assertThat(finalDetail.path("qualifiedAcceptedQuantity").isMissingNode()).isTrue();
        assertThat(finalDetail.path("acceptedCost").asText()).isEqualTo(expectedCost.toPlainString());
        JsonNode finance = financeDetail("op-finance", "PO-0002");
        assertThat(finance.path("acceptedCost").asText()).isEqualTo(expectedCost.toPlainString());
        assertThat(finance.path("acceptedQualifiedQuantity").asInt()).isEqualTo(1);
        assertThat(finance.path("defectiveQuantity").asInt()).isEqualTo(1);
        JsonNode finalWorklist = worklist("op-warehouse", "WH-SZ");
        JsonNode finalBucket = bucket(finalWorklist, "SKU-0007");
        assertThat(finalBucket.path("pendingListingQuantity").asInt()).isEqualTo(1);
        assertThat(finalBucket.path("defectiveQuantity").asInt()).isEqualTo(1);
        assertThat(finalBucket.path("sellableQuantity").asInt()).isEqualTo(initialSellable);
        assertThat(movementsOfSku(finalWorklist, "SKU-0007")).hasSize(2);
        assertThat(acceptancesOfBatch(finalWorklist, "SHIP-0002")).hasSize(2);
        assertThat(discrepanciesOfBatch(finalWorklist, "SHIP-0002")).hasSize(1);
        assertThat(list(finalDetail.path("discrepancyItems"))).hasSize(1);
        assertThat(list(finalDetail.path("discrepancyItems")).get(0).path("status").asText()).isEqualTo("PENDING");
    }
}
