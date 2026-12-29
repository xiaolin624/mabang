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
 * T9：同一批次多张实收单合并验收与并发验收的未验收量上限。
 * HTTP API 接缝：真实 Spring 上下文、内存 H2、真实领域服务；只读公开响应。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t9-acceptance-batch-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class WarehouseAcceptanceBatchApiTest extends ApiTestSupport {

    private static final String ORDERS_PATH = "/api/purchase-orders";
    private static final String WAREHOUSE_PATH = "/api/warehouse";

    private ResponseEntity<String> confirmSource(String skuCode, String offerId) {
        return send(HttpMethod.POST, "/api/sourcing/skus/" + skuCode + "/confirm", "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\"}");
    }

    private ResponseEntity<String> create(String body) {
        return send(HttpMethod.POST, ORDERS_PATH, "op-purchaser", null, body);
    }

    private ResponseEntity<String> simulate(String purchaseOrderId) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/simulate-order", "op-purchaser",
                null, "{}");
    }

    private ResponseEntity<String> pull(String purchaseOrderId) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/pull-order", "op-purchaser",
                null, "{}");
    }

    private ResponseEntity<String> ship(String purchaseOrderId, long lineId, String warehouseId, int quantity) {
        return send(HttpMethod.POST, ORDERS_PATH + "/" + purchaseOrderId + "/shipments", "op-purchaser", null,
                "{\"lineId\":" + lineId + ",\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}");
    }

    private ResponseEntity<String> receive(String shipmentBatchId, String warehouseId, int quantity) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + shipmentBatchId + "/receipts",
                "op-warehouse", null, "{\"warehouseId\":\"" + warehouseId + "\",\"quantity\":" + quantity + "}");
    }

    private ResponseEntity<String> accept(String shipmentBatchId, String warehouseId, int qualified, int defective) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + shipmentBatchId + "/acceptances",
                "op-warehouse", null, "{\"warehouseId\":\"" + warehouseId + "\",\"qualifiedQuantity\":" + qualified
                        + ",\"defectiveQuantity\":" + defective + "}");
    }

    private JsonNode detail(String purchaseOrderId) {
        ResponseEntity<String> response = get(ORDERS_PATH + "/" + purchaseOrderId, "op-owner");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode worklist(String warehouseId) {
        ResponseEntity<String> response = get(WAREHOUSE_PATH + "/receipt-batches", "op-owner",
                Map.of("warehouseId", warehouseId));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> items = new ArrayList<>();
        array.forEach(items::add);
        return items;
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

    private record ConcurrentHttpResult(int status, String body) {
    }

    private List<ConcurrentHttpResult> concurrentAccepts(String path, int count, String body) throws Exception {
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
                            .header("X-Demo-Operator", "op-warehouse")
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

    @Test
    @Order(1)
    void one_batch_with_multiple_receipt_records_can_be_accepted_against_total_unaccepted_received_quantity() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = json(create("{\"lines\":[{\"skuCode\":\"SKU-0001\",\"offerId\":\"962583634459\","
                + "\"quantity\":100,\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":50},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":50}]}]}"));
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("PO-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ship("PO-0001", lineId, "WH-SZ", 48).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(receive("SHIP-0001", "WH-SZ", 20).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(receive("SHIP-0001", "WH-SZ", 28).getStatusCode()).isEqualTo(HttpStatus.OK);

        JsonNode before = worklist("WH-SZ");
        JsonNode batch = list(before.path("batches")).stream()
                .filter(item -> "SHIP-0001".equals(item.path("shipmentBatchId").asText()))
                .findFirst().orElseThrow();
        assertThat(batch.path("warehouseReceivedQuantity").asInt()).isEqualTo(48);
        assertThat(batch.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(48);
        assertThat(batch.path("pendingAcceptanceQuantity").asInt()).isEqualTo(48);
        assertThat(batch.path("acceptanceStatus").asText()).isEqualTo("PENDING_ACCEPTANCE");
        assertThat(before.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(48);

        // 两张实收单合并为批次未验收 48；验收 30 合格 + 2 残次后待验收 16。
        ResponseEntity<String> first = accept("SHIP-0001", "WH-SZ", 30, 2);
        assertThat(first.getStatusCode()).as("合并验收：%s", first.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(json(first).path("shipmentBatch").path("pendingAcceptanceQuantity").asInt()).isEqualTo(16);
        JsonNode afterFirst = worklist("WH-SZ");
        assertThat(afterFirst.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(16);
        assertThat(afterFirst.path("acceptedQualifiedQuantity").asInt()).isEqualTo(30);
        assertThat(afterFirst.path("pendingListingQuantity").asInt()).isEqualTo(30);
        assertThat(afterFirst.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(afterFirst.path("acceptedCost").asText()).isEqualTo("414.00");

        ResponseEntity<String> exceeded = accept("SHIP-0001", "WH-SZ", 16, 1);
        assertThat(exceeded.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(exceeded).path("code").asText()).isEqualTo("BATCH_ACCEPTANCE_EXCEEDED");
        assertThat(json(exceeded).path("details").path("batchPendingAcceptanceQuantity").asInt()).isEqualTo(16);

        ResponseEntity<String> remaining = accept("SHIP-0001", "WH-SZ", 16, 0);
        assertThat(remaining.getStatusCode()).as("剩余验收：%s", remaining.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode afterAll = worklist("WH-SZ");
        assertThat(afterAll.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(afterAll.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(afterAll.path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(afterAll.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(afterAll.path("listedSellableQuantity").asInt()).isZero();
        assertThat(afterAll.path("acceptedCost").asText()).isEqualTo("634.80");
        assertThat(acceptancesOfBatch(afterAll, "SHIP-0001")).hasSize(2);
        assertThat(movementsOfSku(afterAll, "SKU-0001")).hasSize(3);
        assertThat(movementsOfSku(afterAll, "SKU-0001").stream()
                .mapToInt(item -> item.path("quantityDelta").asInt()).sum()).isEqualTo(48);
        JsonNode chain = detail("PO-0001").path("quantityChain");
        assertThat(chain.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(chain.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(chain.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(chain.path("listedSellableQuantity").asInt()).isZero();
    }

    @Test
    @Order(2)
    void concurrent_acceptances_on_same_batch_are_serialized_so_only_unaccepted_quantity_is_accepted_once() throws Exception {
        assertThat(confirmSource("SKU-0007", "867078101893").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = json(create("{\"lines\":[{\"skuCode\":\"SKU-0007\",\"offerId\":\"867078101893\","
                + "\"quantity\":10,\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":10}]}]}"));
        long lineId = created.path("purchaseOrder").path("lines").get(0).path("lineId").asLong();
        assertThat(simulate("PO-0002").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pull("PO-0002").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ship("PO-0002", lineId, "WH-SZ", 10).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(receive("SHIP-0002", "WH-SZ", 10).getStatusCode()).isEqualTo(HttpStatus.OK);

        List<ConcurrentHttpResult> results = concurrentAccepts(
                WAREHOUSE_PATH + "/receipt-batches/SHIP-0002/acceptances", 4,
                "{\"warehouseId\":\"WH-SZ\",\"qualifiedQuantity\":10,\"defectiveQuantity\":0}");
        long successes = results.stream().filter(result -> result.status() == 200).count();
        long conflicts = results.stream().filter(result -> result.status() == 409).count();
        assertThat(successes).as("并发验收成功数：%s", results).isEqualTo(1);
        assertThat(conflicts).as("并发验收被拒绝数：%s", results).isEqualTo(3);
        for (ConcurrentHttpResult result : results) {
            if (result.status() == 409) {
                JsonNode error = objectMapper.readTree(result.body());
                assertThat(error.path("category").asText()).isEqualTo("BUSINESS_STATE");
                assertThat(error.path("code").asText()).isIn("BATCH_ALREADY_ACCEPTED", "BATCH_ACCEPTANCE_EXCEEDED");
            }
        }
        JsonNode finalWorklist = worklist("WH-SZ");
        assertThat(acceptancesOfBatch(finalWorklist, "SHIP-0002")).hasSize(1);
        assertThat(movementsOfSku(finalWorklist, "SKU-0007")).hasSize(1);
        JsonNode finalDetail = detail("PO-0002");
        assertThat(finalDetail.path("quantityChain").path("acceptedQualifiedQuantity").asInt()).isEqualTo(10);
        assertThat(finalDetail.path("quantityChain").path("defectiveQuantity").asInt()).isZero();
        assertThat(finalDetail.path("quantityChain").path("listedSellableQuantity").asInt()).isZero();
    }
}
