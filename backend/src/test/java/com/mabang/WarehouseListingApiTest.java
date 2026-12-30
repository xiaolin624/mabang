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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T10：上架可卖与店铺恢复。
 * HTTP API 接缝：真实 Spring 上下文、同一套 Flyway 迁移、内存 H2、真实领域服务；
 * 所有断言只读取公开 HTTP 响应，不 mock 内部领域服务、不直接查库。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t10-listing-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class WarehouseListingApiTest extends ApiTestSupport {

    private static final String ORDERS_PATH = "/api/purchase-orders";
    private static final String WAREHOUSE_PATH = "/api/warehouse";
    private static final String FINANCE_PATH = "/api/finance/purchase-orders";
    private static final String STORE_PATH = "/api/store/overview";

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

    private ResponseEntity<String> accept(String operator, String shipmentBatchId, String warehouseId,
                                          int qualifiedQuantity, int defectiveQuantity) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + shipmentBatchId + "/acceptances",
                operator, null, "{\"warehouseId\":\"" + warehouseId
                        + "\",\"qualifiedQuantity\":" + qualifiedQuantity
                        + ",\"defectiveQuantity\":" + defectiveQuantity + "}");
    }

    private ResponseEntity<String> list(String operator, String shipmentBatchId, String body) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + shipmentBatchId + "/listings",
                operator, null, body);
    }

    private ResponseEntity<String> list(String operator, String shipmentBatchId, String warehouseId, int quantity) {
        return list(operator, shipmentBatchId, "{\"warehouseId\":\"" + warehouseId
                + "\",\"quantity\":" + quantity + "}");
    }

    private String shipmentBody(long lineId, String warehouseId, int quantity) {
        return "{\"lineId\":" + lineId + ",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}";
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

    private JsonNode createOrder(String body) {
        ResponseEntity<String> response = create("op-purchaser", body);
        assertThat(response.getStatusCode()).as("创建采购单：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private long createAndPrepareOrder(String purchaseOrderId, String skuCode, String offerId, int quantity,
                                       int shenzhen, int yiwu, String batchId, String batchWarehouse,
                                       int batchQuantity) {
        ResponseEntity<String> confirm = confirmSource(skuCode, offerId);
        assertThat(confirm.getStatusCode()).as("确认货源（重复确认可返回 409）：%s", confirm.getBody())
                .isIn(HttpStatus.OK, HttpStatus.CONFLICT);
        JsonNode created = createOrder(orderBody(skuCode, offerId, quantity, shenzhen, yiwu));
        JsonNode order = created.path("purchaseOrder");
        assertThat(order.path("purchaseOrderId").asText()).isEqualTo(purchaseOrderId);
        long lineId = order.path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", purchaseOrderId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", purchaseOrderId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ship("op-purchaser", purchaseOrderId, shipmentBody(lineId, batchWarehouse, batchQuantity))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(receive("op-warehouse", batchId, batchWarehouse, batchQuantity).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        return lineId;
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

    private JsonNode worklist(String operator, String warehouseId) {
        ResponseEntity<String> response = get(WAREHOUSE_PATH + "/receipt-batches", operator,
                Map.of("warehouseId", warehouseId));
        assertThat(response.getStatusCode()).as("GET 仓库工作台 %s：%s", warehouseId, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode storeOverview() {
        ResponseEntity<String> response = get(STORE_PATH, "op-store");
        assertThat(response.getStatusCode()).as("GET 店铺概览：%s", response.getBody()).isEqualTo(HttpStatus.OK);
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

    private static JsonNode bucket(JsonNode worklist, String skuCode) {
        return list(worklist.path("inventoryBuckets")).stream()
                .filter(item -> skuCode.equals(item.path("skuCode").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("工作台缺少库存桶：" + skuCode));
    }

    private static JsonNode batch(JsonNode worklist, String batchId) {
        return list(worklist.path("batches")).stream()
                .filter(item -> batchId.equals(item.path("shipmentBatchId").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("工作台缺少批次：" + batchId));
    }

    private static List<JsonNode> movementsOfSku(JsonNode worklist, String skuCode) {
        return list(worklist.path("inventoryMovements")).stream()
                .filter(item -> skuCode.equals(item.path("skuCode").asText()))
                .toList();
    }

    private static List<JsonNode> listingsOfOrder(JsonNode detail) {
        return list(detail.path("listings"));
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

    private void prepareMainOrderAndAcceptances() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = createOrder(orderBody("SKU-0001", "962583634459", 100, 50, 50));
        JsonNode createdOrder = created.path("purchaseOrder");
        assertThat(createdOrder.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        long lineId = createdOrder.path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("op-purchaser", "PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-SZ", 48)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(ship("op-purchaser", "PO-0001", shipmentBody(lineId, "WH-YW", 47)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(receive("op-warehouse", "SHIP-0001", "WH-SZ", 48).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(receive("op-warehouse", "SHIP-0002", "WH-YW", 47).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accept("op-warehouse", "SHIP-0001", "WH-SZ", 46, 2).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accept("op-warehouse", "SHIP-0002", "WH-YW", 47, 0).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @Order(1)
    void main_flow_lists_46_then_47_store_recovers_once_to_46_then_93_and_all_quantities_cost_prepayment_hold() {
        prepareMainOrderAndAcceptances();

        // 上架前：待上架 93、可卖 0、店铺断货 2 天、无恢复事件。
        JsonNode szBefore = worklist("op-warehouse", "WH-SZ");
        JsonNode ywBefore = worklist("op-warehouse", "WH-YW");
        assertThat(szBefore.path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(szBefore.path("listedSellableQuantity").asInt()).isZero();
        assertThat(ywBefore.path("pendingListingQuantity").asInt()).isEqualTo(47);
        assertThat(ywBefore.path("listedSellableQuantity").asInt()).isZero();
        JsonNode szBucketBefore = bucket(szBefore, "SKU-0001");
        assertThat(szBucketBefore.path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(szBucketBefore.path("sellableQuantity").asInt()).isZero();
        assertThat(szBucketBefore.path("defectiveQuantity").asInt()).isEqualTo(2);
        JsonNode chainBefore = detail("PO-0001", "op-owner").path("quantityChain");
        assertThat(chainBefore.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(chainBefore.path("pendingListingQuantity").asInt()).isEqualTo(93);
        assertThat(chainBefore.path("listedSellableQuantity").asInt()).isZero();
        JsonNode storeBefore = storeOverview();
        assertThat(storeBefore.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(storeBefore.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(storeBefore.path("inventory").path("outOfStockDays").asInt()).isEqualTo(2);
        assertThat(list(storeBefore.path("recoveryEvents"))).isEmpty();

        // 超过待上架（含 2 个残次，不是 48 可上架）：409，且无任何库存/流水/店铺/审计副作用。
        int listingsBefore = auditEventsByAction("WAREHOUSE_LISTING_RECORDED").size();
        ResponseEntity<String> over = list("op-warehouse", "SHIP-0001", "WH-SZ", 47);
        JsonNode overError = assertError(over, HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_LISTING_EXCEEDED");
        assertThat(overError.path("details").path("batchAcceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(overError.path("details").path("batchDefectiveQuantity").asInt()).isEqualTo(2);
        assertThat(overError.path("details").path("batchPendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(overError.path("details").path("requestedQuantity").asInt()).isEqualTo(47);
        assertThat(overError.path("message").asText()).contains("残次").contains("未写入上架记录");
        JsonNode szAfterOver = worklist("op-warehouse", "WH-SZ");
        assertThat(szAfterOver.path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(szAfterOver.path("listedSellableQuantity").asInt()).isZero();
        assertThat(bucket(szAfterOver, "SKU-0001").path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(bucket(szAfterOver, "SKU-0001").path("sellableQuantity").asInt()).isZero();
        assertThat(movementsOfSku(szAfterOver, "SKU-0001")).hasSize(2);
        assertThat(auditEventsByAction("WAREHOUSE_LISTING_RECORDED")).hasSize(listingsBefore);
        assertThat(storeOverview().path("inventory").path("sellableStock").asInt()).isZero();

        // 第一批：深圳仓上架 46 个。
        ResponseEntity<String> first = list("op-warehouse", "SHIP-0001", "WH-SZ", 46);
        assertThat(first.getStatusCode()).as("深圳仓上架：%s", first.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode firstJson = json(first);
        JsonNode firstListing = firstJson.path("listing");
        assertThat(firstListing.path("listingId").asText()).startsWith("LST-");
        assertThat(firstListing.path("listedQuantity").asInt()).isEqualTo(46);
        assertThat(firstListing.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(firstListing.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(firstListing.path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(firstListing.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(firstListing.path("status").asText()).isEqualTo("LISTED");
        assertThat(firstListing.path("statusLabel").asText()).isEqualTo("已上架可卖");
        assertThat(firstListing.path("listedAt").asText()).isNotBlank();
        assertThat(firstListing.path("listedBy").path("operatorName").asText()).isEqualTo("吴仓管");
        assertThat(firstListing.path("listedBy").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(firstListing.path("dataSource").asText()).isEqualTo("WAREHOUSE_LISTING_ACTION");
        assertThat(firstListing.path("dataSourceLabel").asText()).isEqualTo("仓库上架动作");
        assertThat(firstListing.path("storeRecoveryEventId").asLong()).isPositive();

        // 店铺恢复：在售、可卖 46、断货 0 天、恰好一条 INVENTORY_RECOVERED。
        JsonNode firstEvent = firstJson.path("storeRecoveryEvent");
        assertThat(firstEvent.path("eventType").asText()).isEqualTo("INVENTORY_RECOVERED");
        assertThat(firstEvent.path("eventLabel").asText()).isEqualTo("库存恢复");
        assertThat(firstEvent.path("sellableQuantity").asInt()).isEqualTo(46);
        assertThat(firstEvent.path("occurredAt").asText()).isNotBlank();
        assertThat(firstEvent.path("eventId").asLong()).isEqualTo(firstListing.path("storeRecoveryEventId").asLong());

        JsonNode storeAfterFirst = storeOverview();
        assertThat(storeAfterFirst.path("inventory").path("sellableStock").asInt()).isEqualTo(46);
        assertThat(storeAfterFirst.path("inventory").path("status").asText()).isEqualTo("ON_SALE");
        assertThat(storeAfterFirst.path("inventory").path("statusLabel").asText()).isEqualTo("在售");
        assertThat(storeAfterFirst.path("inventory").path("outOfStockDays").asInt()).isZero();
        List<JsonNode> storeWarehouses = list(storeAfterFirst.path("inventory").path("warehouses"));
        assertThat(storeWarehouses.stream().filter(item -> "WH-SZ".equals(item.path("warehouseId").asText()))
                .findFirst().orElseThrow().path("sellableQuantity").asInt()).isEqualTo(46);
        assertThat(storeWarehouses.stream().filter(item -> "WH-YW".equals(item.path("warehouseId").asText()))
                .findFirst().orElseThrow().path("sellableQuantity").asInt()).isZero();
        List<JsonNode> eventsAfterFirst = list(storeAfterFirst.path("recoveryEvents"));
        assertThat(eventsAfterFirst).hasSize(1);
        assertThat(eventsAfterFirst.get(0).path("sellableQuantity").asInt()).isEqualTo(46);

        // 深圳仓：待上架 0、可卖 46、残次 2 不变；待上架转可卖各写一条不可变流水。
        JsonNode szAfterFirst = worklist("op-warehouse", "WH-SZ");
        assertThat(szAfterFirst.path("pendingListingQuantity").asInt()).isZero();
        assertThat(szAfterFirst.path("listedSellableQuantity").asInt()).isEqualTo(46);
        assertThat(szAfterFirst.path("listingCount").asInt()).isEqualTo(1);
        JsonNode szBucketAfter = bucket(szAfterFirst, "SKU-0001");
        assertThat(szBucketAfter.path("pendingListingQuantity").asInt()).isZero();
        assertThat(szBucketAfter.path("sellableQuantity").asInt()).isEqualTo(46);
        assertThat(szBucketAfter.path("defectiveQuantity").asInt()).isEqualTo(2);
        JsonNode szBatchAfter = batch(szAfterFirst, "SHIP-0001");
        assertThat(szBatchAfter.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(szBatchAfter.path("listedSellableQuantity").asInt()).isEqualTo(46);
        assertThat(szBatchAfter.path("pendingListingQuantity").asInt()).isZero();
        assertThat(list(szAfterFirst.path("listings"))).hasSize(1);
        List<JsonNode> szMovements = movementsOfSku(szAfterFirst, "SKU-0001");
        assertThat(szMovements).hasSize(4);
        assertThat(szMovements.stream().mapToInt(item -> item.path("quantityDelta").asInt()).sum()).isEqualTo(48);
        assertThat(szMovements).anySatisfy(item -> {
            assertThat(item.path("bucketCode").asText()).isEqualTo("PENDING_LISTING");
            assertThat(item.path("quantityDelta").asInt()).isEqualTo(-46);
            assertThat(item.path("reasonCode").asText()).isEqualTo("GOODS_LISTED_OUT_OF_PENDING");
            assertThat(item.path("relatedObjectType").asText()).isEqualTo("GOODS_LISTING");
            assertThat(item.path("relatedObjectId").asText()).isEqualTo(firstListing.path("listingId").asText());
            assertThat(item.path("operatorName").asText()).isEqualTo("吴仓管");
            assertThat(item.path("occurredAt").asText()).isNotBlank();
            assertThat(item.path("dataSource").asText()).isEqualTo("WAREHOUSE_LISTING_ACTION");
        });
        assertThat(szMovements).anySatisfy(item -> {
            assertThat(item.path("bucketCode").asText()).isEqualTo("SELLABLE");
            assertThat(item.path("quantityDelta").asInt()).isEqualTo(46);
            assertThat(item.path("reasonCode").asText()).isEqualTo("GOODS_LISTED_SELLABLE");
            assertThat(item.path("relatedObjectId").asText()).isEqualTo(firstListing.path("listingId").asText());
        });
        // 库存守恒：PENDING_LISTING 46-46=0、SELLABLE 0+46=46、DEFECTIVE 2 不变。
        assertThat(szBucketAfter.path("pendingListingQuantity").asInt() + szBucketAfter.path("sellableQuantity").asInt()
                + szBucketAfter.path("defectiveQuantity").asInt()).isEqualTo(48);

        // 义乌仓不受深圳仓上架影响：仍待上架 47、可卖 0。
        JsonNode ywAfterFirst = worklist("op-warehouse", "WH-YW");
        assertThat(ywAfterFirst.path("pendingListingQuantity").asInt()).isEqualTo(47);
        assertThat(ywAfterFirst.path("listedSellableQuantity").asInt()).isZero();
        assertThat(bucket(ywAfterFirst, "SKU-0001").path("sellableQuantity").asInt()).isZero();

        // 采购单/财务/补货：上架 46 后待上架 47、可卖 46；已验收成本与预付款不变。
        JsonNode afterFirstDetail = detail("PO-0001", "op-owner");
        JsonNode chainAfterFirst = afterFirstDetail.path("quantityChain");
        assertThat(chainAfterFirst.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(chainAfterFirst.path("pendingListingQuantity").asInt()).isEqualTo(47);
        assertThat(chainAfterFirst.path("listedSellableQuantity").asInt()).isEqualTo(46);
        assertThat(chainAfterFirst.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(afterFirstDetail.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(afterFirstDetail.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(listingsOfOrder(afterFirstDetail)).hasSize(1);
        assertThat(afterFirstDetail.path("lines").get(0).path("quantityChain")
                .path("pendingListingQuantity").asInt()).isEqualTo(47);
        assertThat(afterFirstDetail.path("lines").get(0).path("quantityChain")
                .path("listedSellableQuantity").asInt()).isEqualTo(46);
        JsonNode financeAfterFirst = financeDetail("op-finance", "PO-0001");
        assertThat(financeAfterFirst.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(financeAfterFirst.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(financeAfterFirst.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(financeAfterFirst.path("pendingListingQuantity").asInt()).isEqualTo(47);
        assertThat(financeAfterFirst.path("listedSellableQuantity").asInt()).isEqualTo(46);
        assertThat(financeAfterFirst.path("defectiveQuantity").asInt()).isEqualTo(2);
        JsonNode replenishmentAfterFirst = suggestion("SKU-0001");
        assertThat(replenishmentAfterFirst.path("inputs").path("sellableStock").asInt()).isEqualTo(46);
        assertThat(replenishmentAfterFirst.path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(5);
        assertThat(replenishmentAfterFirst.path("suggestion").asInt()).isEqualTo(49);

        // 第二批：义乌仓上架 47 个；不重复写店铺恢复事件。
        ResponseEntity<String> second = list("op-warehouse", "SHIP-0002", "WH-YW", 47);
        assertThat(second.getStatusCode()).as("义乌仓上架：%s", second.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode secondJson = json(second);
        assertThat(secondJson.path("listing").path("listedQuantity").asInt()).isEqualTo(47);
        assertThat(secondJson.path("listing").path("warehouseId").asText()).isEqualTo("WH-YW");
        assertThat(secondJson.path("listing").path("storeRecoveryEventId").isNull()).isTrue();
        assertThat(secondJson.path("storeRecoveryEvent").isNull()).isTrue();

        JsonNode storeAfterSecond = storeOverview();
        assertThat(storeAfterSecond.path("inventory").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(storeAfterSecond.path("inventory").path("status").asText()).isEqualTo("ON_SALE");
        assertThat(storeAfterSecond.path("inventory").path("statusLabel").asText()).isEqualTo("在售");
        assertThat(list(storeAfterSecond.path("inventory").path("warehouses")).stream()
                .filter(item -> "WH-SZ".equals(item.path("warehouseId").asText()))
                .findFirst().orElseThrow().path("sellableQuantity").asInt()).isEqualTo(46);
        assertThat(list(storeAfterSecond.path("inventory").path("warehouses")).stream()
                .filter(item -> "WH-YW".equals(item.path("warehouseId").asText()))
                .findFirst().orElseThrow().path("sellableQuantity").asInt()).isEqualTo(47);
        List<JsonNode> eventsAfterSecond = list(storeAfterSecond.path("recoveryEvents"));
        assertThat(eventsAfterSecond).hasSize(1);
        assertThat(eventsAfterSecond.get(0).path("sellableQuantity").asInt()).isEqualTo(46);

        JsonNode ywAfterSecond = worklist("op-warehouse", "WH-YW");
        assertThat(ywAfterSecond.path("pendingListingQuantity").asInt()).isZero();
        assertThat(ywAfterSecond.path("listedSellableQuantity").asInt()).isEqualTo(47);
        JsonNode ywBucketAfter = bucket(ywAfterSecond, "SKU-0001");
        assertThat(ywBucketAfter.path("pendingListingQuantity").asInt()).isZero();
        assertThat(ywBucketAfter.path("sellableQuantity").asInt()).isEqualTo(47);
        assertThat(ywBucketAfter.path("defectiveQuantity").asInt()).isZero();
        // 义乌仓验收 47 全部合格只写 1 条入待上架流水；上架另写转出待上架与转入可卖 2 条，共 3 条。
        List<JsonNode> ywMovements = movementsOfSku(ywAfterSecond, "SKU-0001");
        assertThat(ywMovements).hasSize(3);
        assertThat(ywMovements.stream().mapToInt(item -> item.path("quantityDelta").asInt()).sum()).isEqualTo(47);

        // 最终：验收合格 93、待上架 0、上架可卖 93、残次 2、已验收成本 1283.40、预付款 1380.00。
        JsonNode finalDetail = detail("PO-0001", "op-owner");
        JsonNode finalChain = finalDetail.path("quantityChain");
        assertThat(finalChain.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(finalChain.path("pendingListingQuantity").asInt()).isZero();
        assertThat(finalChain.path("listedSellableQuantity").asInt()).isEqualTo(93);
        assertThat(finalChain.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(finalChain.path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(finalChain.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(finalDetail.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(finalDetail.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(listingsOfOrder(finalDetail)).hasSize(2);
        assertThat(finalDetail.path("lines").get(0).path("quantityChain").path("pendingListingQuantity").asInt())
                .isZero();
        assertThat(finalDetail.path("lines").get(0).path("quantityChain").path("listedSellableQuantity").asInt())
                .isEqualTo(93);
        JsonNode finance = financeDetail("op-finance", "PO-0001");
        assertThat(finance.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(finance.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(finance.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(finance.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(finance.path("pendingListingQuantity").asInt()).isZero();
        assertThat(finance.path("listedSellableQuantity").asInt()).isEqualTo(93);
        ResponseEntity<String> listResponse = get(ORDERS_PATH, "op-owner", Map.of("page", "1", "size", "10"));
        assertThat(listResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode listItem = list(json(listResponse).path("items")).stream()
                .filter(item -> "PO-0001".equals(item.path("purchaseOrderId").asText()))
                .findFirst().orElseThrow();
        assertThat(listItem.path("quantityChain").path("pendingListingQuantity").asInt()).isZero();
        assertThat(listItem.path("quantityChain").path("listedSellableQuantity").asInt()).isEqualTo(93);
        JsonNode replenishmentFinal = suggestion("SKU-0001");
        assertThat(replenishmentFinal.path("inputs").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(replenishmentFinal.path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(5);
        assertThat(replenishmentFinal.path("suggestion").asInt()).isEqualTo(2);

        // 店铺只读不占用/不扣减：多次读取后库存不变。
        assertThat(storeOverview().path("inventory").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(storeOverview().path("inventory").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(worklist("op-warehouse", "WH-SZ").path("listedSellableQuantity").asInt()).isEqualTo(46);
        assertThat(worklist("op-warehouse", "WH-YW").path("listedSellableQuantity").asInt()).isEqualTo(47);

        // 审计：两次上架各记录仓库、数量、操作人与时间，第一次关联恢复事件，第二次不重复。
        List<JsonNode> listingAudits = auditEventsByAction("WAREHOUSE_LISTING_RECORDED");
        assertThat(listingAudits).hasSize(2);
        JsonNode szAudit = listingAudits.stream()
                .filter(item -> "SHIP-0001".equals(item.path("objectId").asText()))
                .findFirst().orElseThrow();
        assertThat(szAudit.path("operator").path("name").asText()).isEqualTo("吴仓管");
        assertThat(szAudit.path("operator").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(szAudit.path("occurredAt").asText()).isNotBlank();
        JsonNode szAuditDetails = szAudit.path("details");
        assertThat(szAuditDetails.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(szAuditDetails.path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(szAuditDetails.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(szAuditDetails.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(szAuditDetails.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(szAuditDetails.path("listedQuantity").asInt()).isEqualTo(46);
        assertThat(szAuditDetails.path("storeRecoveryEventId").asLong()).isPositive();
        JsonNode ywAudit = listingAudits.stream()
                .filter(item -> "SHIP-0002".equals(item.path("objectId").asText()))
                .findFirst().orElseThrow();
        assertThat(ywAudit.path("operator").path("name").asText()).isEqualTo("吴仓管");
        assertThat(ywAudit.path("details").path("warehouseId").asText()).isEqualTo("WH-YW");
        assertThat(ywAudit.path("details").path("listedQuantity").asInt()).isEqualTo(47);
        assertThat(ywAudit.path("details").path("storeRecoveryEventId").isNull()).isTrue();
    }

    @Test
    @Order(2)
    void qualified_quantity_can_be_listed_in_partial_rounds_and_extra_listing_is_rejected_without_side_effects() {
        createAndPrepareOrder("PO-0002", "SKU-0007", "867078101893", 2, 2, 0, "SHIP-0003", "WH-SZ", 2);
        ResponseEntity<String> accepted = accept("op-warehouse", "SHIP-0003", "WH-SZ", 2, 0);
        assertThat(accepted.getStatusCode()).as("部分上架前验收：%s", accepted.getBody()).isEqualTo(HttpStatus.OK);

        JsonNode before = worklist("op-warehouse", "WH-SZ");
        int initialSellable = bucket(before, "SKU-0007").path("sellableQuantity").asInt();
        int initialListed = before.path("listedSellableQuantity").asInt();
        assertThat(batch(before, "SHIP-0003").path("pendingListingQuantity").asInt()).isEqualTo(2);

        // 部分上架 1 个：批次待上架 1，在库存桶中 PENDING_LISTING -1、SELLABLE +1。
        ResponseEntity<String> first = list("op-warehouse", "SHIP-0003", "WH-SZ", 1);
        assertThat(first.getStatusCode()).as("分批上架第 1 批：%s", first.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode afterFirst = worklist("op-warehouse", "WH-SZ");
        assertThat(batch(afterFirst, "SHIP-0003").path("listedSellableQuantity").asInt()).isEqualTo(1);
        assertThat(batch(afterFirst, "SHIP-0003").path("pendingListingQuantity").asInt()).isEqualTo(1);
        assertThat(bucket(afterFirst, "SKU-0007").path("sellableQuantity").asInt()).isEqualTo(initialSellable + 1);
        assertThat(afterFirst.path("listedSellableQuantity").asInt()).isEqualTo(initialListed + 1);
        JsonNode partialChain = detail("PO-0002", "op-owner").path("quantityChain");
        assertThat(partialChain.path("acceptedQualifiedQuantity").asInt()).isEqualTo(2);
        assertThat(partialChain.path("pendingListingQuantity").asInt()).isEqualTo(1);
        assertThat(partialChain.path("listedSellableQuantity").asInt()).isEqualTo(1);
        // 上架其他 SKU 不改变主推 SKU 的店铺可卖与恢复事件。
        assertThat(storeOverview().path("inventory").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(list(storeOverview().path("recoveryEvents"))).hasSize(1);

        // 再上架剩余 1 个：这是全部关闭条件中的最后一项（本单无差异、无未发、无待退），采购单自动关闭；
        // 关闭后第三次上架由 409 PURCHASE_ORDER_CLOSED 拒绝，无副作用（T12 更新原 BATCH_ALREADY_LISTED 断言）。
        ResponseEntity<String> second = list("op-warehouse", "SHIP-0003", "WH-SZ", 1);
        assertThat(second.getStatusCode()).as("分批上架第 2 批：%s", second.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(json(second).path("purchaseOrder").path("closed").asBoolean()).isTrue();
        assertThat(json(second).path("purchaseOrder").path("stage").path("label").asText()).isEqualTo("已关闭");
        assertThat(detail("PO-0002", "op-owner").path("closed").asBoolean()).isTrue();
        JsonNode afterSecond = worklist("op-warehouse", "WH-SZ");
        assertThat(batch(afterSecond, "SHIP-0003").path("pendingListingQuantity").asInt()).isZero();
        assertThat(bucket(afterSecond, "SKU-0007").path("sellableQuantity").asInt()).isEqualTo(initialSellable + 2);
        int movementsAfter = movementsOfSku(afterSecond, "SKU-0007").size();
        int auditsAfter = auditEventsByAction("WAREHOUSE_LISTING_RECORDED").size();

        JsonNode alreadyError = assertError(list("op-warehouse", "SHIP-0003", "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "PURCHASE_ORDER_CLOSED");
        assertThat(alreadyError.path("message").asText()).contains("已关闭");
        JsonNode afterThird = worklist("op-warehouse", "WH-SZ");
        assertThat(bucket(afterThird, "SKU-0007").path("sellableQuantity").asInt()).isEqualTo(initialSellable + 2);
        assertThat(movementsOfSku(afterThird, "SKU-0007")).hasSize(movementsAfter);
        assertThat(auditEventsByAction("WAREHOUSE_LISTING_RECORDED")).hasSize(auditsAfter);
        JsonNode finalChain = detail("PO-0002", "op-owner").path("quantityChain");
        assertThat(finalChain.path("pendingListingQuantity").asInt()).isZero();
        assertThat(finalChain.path("listedSellableQuantity").asInt()).isEqualTo(2);
        JsonNode finalBucketAfter = bucket(afterThird, "SKU-0007");
        assertThat(finalBucketAfter.path("pendingListingQuantity").asInt()).isZero();
        assertThat(finalBucketAfter.path("defectiveQuantity").asInt()).isZero();
        assertThat(movementsOfSku(afterThird, "SKU-0007")).anySatisfy(item -> {
            assertThat(item.path("reasonCode").asText()).isEqualTo("GOODS_LISTED_OUT_OF_PENDING");
            assertThat(item.path("quantityDelta").asInt()).isEqualTo(-1);
        });
    }

    @Test
    @Order(3)
    void unaccepted_defective_wrong_role_wrong_warehouse_wrong_batch_and_over_listing_are_rejected_without_side_effects() {
        createAndPrepareOrder("PO-0003", "SKU-0007", "867078101893", 2, 2, 0, "SHIP-0004", "WH-SZ", 2);

        JsonNode before = worklist("op-warehouse", "WH-SZ");
        JsonNode beforeBucket = bucket(before, "SKU-0007");
        int sellableBefore = beforeBucket.path("sellableQuantity").asInt();
        int pendingListingBefore = beforeBucket.path("pendingListingQuantity").asInt();
        int movementsBefore = movementsOfSku(before, "SKU-0007").size();
        int listingAuditsBefore = auditEventsByAction("WAREHOUSE_LISTING_RECORDED").size();

        // 未验收：409 BATCH_NOT_ACCEPTED，不写库存/流水/店铺事件。
        JsonNode notAccepted = assertError(list("op-warehouse", "SHIP-0004", "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_NOT_ACCEPTED");
        assertThat(notAccepted.path("message").asText()).contains("未验收").contains("未写入上架记录");
        JsonNode afterNotAccepted = worklist("op-warehouse", "WH-SZ");
        assertThat(bucket(afterNotAccepted, "SKU-0007").path("sellableQuantity").asInt()).isEqualTo(sellableBefore);
        assertThat(bucket(afterNotAccepted, "SKU-0007").path("pendingListingQuantity").asInt())
                .isEqualTo(pendingListingBefore);
        assertThat(movementsOfSku(afterNotAccepted, "SKU-0007")).hasSize(movementsBefore);
        assertThat(storeOverview().path("inventory").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(list(storeOverview().path("recoveryEvents"))).hasSize(1);

        // 错误角色：老板/店铺只读由授权守卫 403 并写 PERMISSION_DENIED_WRITE；
        // 采购/财务 403 并写 RECORD_WAREHOUSE_LISTING 越权审计。
        int deniedBefore = permissionDeniedFor("RECORD_WAREHOUSE_LISTING").size();
        int deniedWriteBefore = auditEventsByAction("PERMISSION_DENIED_WRITE").size();
        for (String operator : List.of("op-owner", "op-store")) {
            JsonNode error = assertError(list(operator, "SHIP-0004", "WH-SZ", 1),
                    HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
            assertThat(error.path("message").asText()).contains("只读");
        }
        assertThat(auditEventsByAction("PERMISSION_DENIED_WRITE")).hasSize(deniedWriteBefore + 2);
        for (String operator : List.of("op-purchaser", "op-finance")) {
            JsonNode error = assertError(list(operator, "SHIP-0004", "WH-SZ", 1),
                    HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
            assertThat(error.path("message").asText()).contains("仓库").contains("不能代替仓库上架");
        }
        assertThat(permissionDeniedFor("RECORD_WAREHOUSE_LISTING")).hasSize(deniedBefore + 2);

        // 错误仓库上下文（跨仓）：403 WAREHOUSE_CONTEXT_MISMATCH，并记录越权审计。
        assertError(list("op-warehouse", "SHIP-0004", "WH-YW", 1),
                HttpStatus.FORBIDDEN, "PERMISSION", "WAREHOUSE_CONTEXT_MISMATCH");
        assertThat(permissionDeniedFor("RECORD_WAREHOUSE_LISTING")).hasSize(deniedBefore + 3);
        // 未知批次 404；未知仓库 422；缺少仓库上下文 422；非法数量 422。
        assertError(list("op-warehouse", "SHIP-9999", "WH-SZ", 1),
                HttpStatus.NOT_FOUND, "NOT_FOUND", "RESOURCE_NOT_FOUND");
        assertError(list("op-warehouse", "SHIP-0004", "WH-NOPE", 1),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "UNKNOWN_WAREHOUSE");
        assertError(list("op-warehouse", "SHIP-0004", "{\"quantity\":1}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "WAREHOUSE_CONTEXT_REQUIRED");
        for (String body : List.of(
                "{\"warehouseId\":\"WH-SZ\"}",
                "{\"warehouseId\":\"WH-SZ\",\"quantity\":0}",
                "{\"warehouseId\":\"WH-SZ\",\"quantity\":-1}",
                "{\"warehouseId\":\"WH-SZ\",\"quantity\":1.5}",
                "{\"warehouseId\":\"WH-SZ\",\"quantity\":\"1\"}",
                "{\"warehouseId\":\"WH-SZ\",\"quantity\":1000001}")) {
            assertError(list("op-warehouse", "SHIP-0004", body),
                    HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_LISTING_QUANTITY");
        }
        // 客户端不能提交库存余额、累计数量、店铺恢复事件或结果字段。
        for (String field : List.of("listedSellableQuantity", "pendingListingQuantity", "sellableQuantity",
                "inventoryBalances", "inventoryMovements", "storeRecoveryEvent", "storeEvent", "status",
                "storeRecoveryEventId", "acceptedQualifiedQuantity")) {
            assertError(list("op-warehouse", "SHIP-0004",
                            "{\"warehouseId\":\"WH-SZ\",\"quantity\":1,\"" + field + "\":1}"),
                    HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "CLIENT_RESULT_NOT_ACCEPTED");
        }
        assertThat(auditEventsByAction("WAREHOUSE_LISTING_RECORDED")).hasSize(listingAuditsBefore);

        // 验收 1 合格 + 1 残次：待上架只有 1；尝试上架 2（把残次当可上架）被 409 拒绝。
        assertThat(accept("op-warehouse", "SHIP-0004", "WH-SZ", 1, 1).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode beforeOver = worklist("op-warehouse", "WH-SZ");
        int movementsBeforeOver = movementsOfSku(beforeOver, "SKU-0007").size();
        JsonNode over = assertError(list("op-warehouse", "SHIP-0004", "WH-SZ", 2),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_LISTING_EXCEEDED");
        assertThat(over.path("message").asText()).contains("残次").contains("待上架").contains("未写入上架记录");
        assertThat(over.path("details").path("batchAcceptedQualifiedQuantity").asInt()).isEqualTo(1);
        assertThat(over.path("details").path("batchDefectiveQuantity").asInt()).isEqualTo(1);
        assertThat(over.path("details").path("batchPendingListingQuantity").asInt()).isEqualTo(1);
        assertThat(over.path("details").path("requestedQuantity").asInt()).isEqualTo(2);
        JsonNode afterOver = worklist("op-warehouse", "WH-SZ");
        JsonNode afterOverBucket = bucket(afterOver, "SKU-0007");
        assertThat(afterOverBucket.path("pendingListingQuantity").asInt()).isEqualTo(1);
        assertThat(afterOverBucket.path("defectiveQuantity").asInt()).isEqualTo(1);
        assertThat(afterOverBucket.path("sellableQuantity").asInt()).isEqualTo(sellableBefore);
        assertThat(movementsOfSku(afterOver, "SKU-0007")).hasSize(movementsBeforeOver);
        assertThat(auditEventsByAction("WAREHOUSE_LISTING_RECORDED")).hasSize(listingAuditsBefore);
        JsonNode chainBeforeList = detail("PO-0003", "op-owner").path("quantityChain");
        assertThat(chainBeforeList.path("acceptedQualifiedQuantity").asInt()).isEqualTo(1);
        assertThat(chainBeforeList.path("defectiveQuantity").asInt()).isEqualTo(1);
        assertThat(chainBeforeList.path("pendingListingQuantity").asInt()).isEqualTo(1);
        assertThat(chainBeforeList.path("listedSellableQuantity").asInt()).isZero();
        // 已验收成本不因上架/被拒而改变（1 × 冻结单价）；预付款不变。
        String acceptedCostBefore = detail("PO-0003", "op-owner").path("acceptedCost").asText();
        String prepaymentBefore = detail("PO-0003", "op-owner").path("prepayment").path("amount").asText();

        // 只上架合格 1 个：成功，待上架 0、可卖 +1、残次 1 保留；不触发店铺恢复。
        ResponseEntity<String> valid = list("op-warehouse", "SHIP-0004", "WH-SZ", 1);
        assertThat(valid.getStatusCode()).as("上架合格 1 个：%s", valid.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode validJson = json(valid);
        assertThat(validJson.path("listing").path("listedQuantity").asInt()).isEqualTo(1);
        assertThat(validJson.path("listing").path("storeRecoveryEventId").isNull()).isTrue();
        assertThat(validJson.path("storeRecoveryEvent").isNull()).isTrue();
        JsonNode afterValid = worklist("op-warehouse", "WH-SZ");
        JsonNode afterValidBucket = bucket(afterValid, "SKU-0007");
        assertThat(afterValidBucket.path("pendingListingQuantity").asInt()).isZero();
        assertThat(afterValidBucket.path("sellableQuantity").asInt()).isEqualTo(sellableBefore + 1);
        assertThat(afterValidBucket.path("defectiveQuantity").asInt()).isEqualTo(1);
        // 库存守恒：测试开始时 SKU-0007 有 sellableBefore + 0 待上架；本次验收 1 合格 + 1 残次，
        // 上架 1 个后为 (sellableBefore + 1) 可卖 + 0 待上架 + 1 残次 = sellableBefore + 2。
        assertThat(afterValidBucket.path("pendingListingQuantity").asInt()
                + afterValidBucket.path("sellableQuantity").asInt()
                + afterValidBucket.path("defectiveQuantity").asInt())
                .isEqualTo(sellableBefore + 2);
        JsonNode chainAfterList = detail("PO-0003", "op-owner").path("quantityChain");
        assertThat(chainAfterList.path("pendingListingQuantity").asInt()).isZero();
        assertThat(chainAfterList.path("listedSellableQuantity").asInt()).isEqualTo(1);
        assertThat(chainAfterList.path("defectiveQuantity").asInt()).isEqualTo(1);
        assertThat(detail("PO-0003", "op-owner").path("acceptedCost").asText()).isEqualTo(acceptedCostBefore);
        assertThat(detail("PO-0003", "op-owner").path("prepayment").path("amount").asText())
                .isEqualTo(prepaymentBefore);
        // 店铺主推 SKU 与恢复事件不受其他 SKU 上架影响。
        assertThat(storeOverview().path("inventory").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(list(storeOverview().path("recoveryEvents"))).hasSize(1);
        List<JsonNode> audits = auditEventsByAction("WAREHOUSE_LISTING_RECORDED");
        assertThat(audits).hasSize(listingAuditsBefore + 1);
        JsonNode newAudit = audits.stream()
                .filter(item -> "SHIP-0004".equals(item.path("objectId").asText()))
                .findFirst().orElseThrow();
        assertThat(newAudit.path("details").path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(newAudit.path("details").path("listedQuantity").asInt()).isEqualTo(1);
        assertThat(newAudit.path("operator").path("name").asText()).isEqualTo("吴仓管");
        assertThat(newAudit.path("occurredAt").asText()).isNotBlank();
    }

    @Test
    @Order(4)
    void defective_only_batch_has_no_qualified_stock_to_list_and_rejects_without_side_effects() {
        createAndPrepareOrder("PO-0004", "SKU-0007", "867078101893", 2, 2, 0, "SHIP-0005", "WH-SZ", 2);
        assertThat(accept("op-warehouse", "SHIP-0005", "WH-SZ", 0, 2).getStatusCode())
                .as("只验收残次 2 个").isEqualTo(HttpStatus.OK);

        JsonNode before = worklist("op-warehouse", "WH-SZ");
        int sellableBefore = bucket(before, "SKU-0007").path("sellableQuantity").asInt();
        int defectiveBefore = bucket(before, "SKU-0007").path("defectiveQuantity").asInt();
        int movementsBefore = movementsOfSku(before, "SKU-0007").size();
        int listingAuditsBefore = auditEventsByAction("WAREHOUSE_LISTING_RECORDED").size();
        int storeStockBefore = storeOverview().path("inventory").path("sellableStock").asInt();
        int storeEventsBefore = list(storeOverview().path("recoveryEvents")).size();

        JsonNode error = assertError(list("op-warehouse", "SHIP-0005", "WH-SZ", 1),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "BATCH_NO_QUALIFIED_GOODS");
        assertThat(error.path("message").asText()).contains("残次").contains("不能上架")
                .contains("未写入上架记录");
        JsonNode after = worklist("op-warehouse", "WH-SZ");
        assertThat(bucket(after, "SKU-0007").path("sellableQuantity").asInt()).isEqualTo(sellableBefore);
        assertThat(bucket(after, "SKU-0007").path("defectiveQuantity").asInt()).isEqualTo(defectiveBefore);
        assertThat(bucket(after, "SKU-0007").path("pendingListingQuantity").asInt()).isZero();
        assertThat(movementsOfSku(after, "SKU-0007")).hasSize(movementsBefore);
        assertThat(auditEventsByAction("WAREHOUSE_LISTING_RECORDED")).hasSize(listingAuditsBefore);
        assertThat(storeOverview().path("inventory").path("sellableStock").asInt()).isEqualTo(storeStockBefore);
        assertThat(list(storeOverview().path("recoveryEvents"))).hasSize(storeEventsBefore);
        JsonNode chain = detail("PO-0004", "op-owner").path("quantityChain");
        assertThat(chain.path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(chain.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(chain.path("pendingListingQuantity").asInt()).isZero();
        assertThat(chain.path("listedSellableQuantity").asInt()).isZero();
        assertThat(detail("PO-0004", "op-owner").path("acceptedCost").asText()).isEqualTo("0.00");
    }
}
