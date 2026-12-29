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
 * T9：验收、残次与已验收成本。
 * HTTP API 接缝：真实 Spring 上下文、同一套 Flyway 迁移、内存 H2、真实领域服务；
 * 所有断言只读取公开 HTTP 响应，不 mock 内部领域服务、不直接查库。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t9-acceptance-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class WarehouseAcceptanceApiTest extends ApiTestSupport {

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

    private String mainOrderBody(int quantity, int shenzhen, int yiwu) {
        return "{\"lines\":[{\"skuCode\":\"SKU-0001\",\"offerId\":\"962583634459\",\"quantity\":"
                + quantity + ",\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":" + shenzhen
                + "},{\"warehouseId\":\"WH-YW\",\"quantity\":" + yiwu + "}]}]}";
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

    private JsonNode worklist(String operator, String warehouseId) {
        ResponseEntity<String> response = get(WAREHOUSE_PATH + "/receipt-batches", operator,
                Map.of("warehouseId", warehouseId));
        assertThat(response.getStatusCode()).as("GET 仓库工作台 %s：%s", warehouseId, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode storeOverview() {
        ResponseEntity<String> response = get("/api/store/overview", "op-store");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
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

    private static JsonNode bucket(JsonNode worklist, String skuCode) {
        return list(worklist.path("inventoryBuckets")).stream()
                .filter(item -> skuCode.equals(item.path("skuCode").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("工作台缺少库存桶：" + skuCode));
    }

    private void prepareMainOrderAndReceipts() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = createOrder(mainOrderBody(100, 50, 50));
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
    }

    @Test
    @Order(1)
    void main_flow_accepts_46_plus_2_and_47_then_93_qualified_2_defective_cost_1283_40_prepayment_unchanged_store_out_of_stock() {
        prepareMainOrderAndReceipts();

        // 验收前：实收 95 全部为未验收，没有验收合格、残次、待上架或已验收成本。
        JsonNode beforeDetail = detail("PO-0001", "op-owner");
        JsonNode beforeChain = beforeDetail.path("quantityChain");
        assertThat(beforeChain.path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(beforeChain.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(95);
        assertThat(beforeChain.path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(beforeChain.path("defectiveQuantity").asInt()).isZero();
        assertThat(financeDetail("op-finance", "PO-0001").path("acceptedCost").asText()).isEqualTo("0.00");

        // 深圳仓验收 48 个为 46 合格 + 2 残次。
        ResponseEntity<String> szAcceptance = accept("op-warehouse", "SHIP-0001", "WH-SZ", 46, 2);
        assertThat(szAcceptance.getStatusCode()).as("深圳仓验收：%s", szAcceptance.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode szResult = json(szAcceptance);
        JsonNode szAcceptanceView = szResult.path("acceptance");
        assertThat(szAcceptanceView.path("acceptanceId").asText()).isEqualTo("ACC-0001");
        assertThat(szAcceptanceView.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(szAcceptanceView.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(szAcceptanceView.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(szAcceptanceView.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(szAcceptanceView.path("acceptedBy").path("operatorName").asText()).isEqualTo("吴仓管");
        assertThat(szAcceptanceView.path("acceptedAt").asText()).isNotBlank();

        // 验收只更新数量事实：自动生成 2 个的待处理到货破损差异。
        JsonNode createdDiscrepancy = szResult.path("createdDiscrepancy");
        assertThat(createdDiscrepancy.path("discrepancyId").asText()).isEqualTo("DIFF-0001");
        assertThat(createdDiscrepancy.path("discrepancyType").asText()).isEqualTo("DAMAGED");
        assertThat(createdDiscrepancy.path("quantity").asInt()).isEqualTo(2);
        assertThat(createdDiscrepancy.path("status").asText()).isEqualTo("PENDING");
        assertThat(createdDiscrepancy.path("statusLabel").asText()).isEqualTo("待处理");
        assertThat(createdDiscrepancy.path("sourceAcceptanceId").asText()).isEqualTo("ACC-0001");

        // 深圳仓待验收 0、待上架 46、残次 2、已验收成本 46 × 13.80 = 634.80、可卖仍 0。
        JsonNode szWorklist = worklist("op-warehouse", "WH-SZ");
        assertThat(szWorklist.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(szWorklist.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(szWorklist.path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(szWorklist.path("listedSellableQuantity").asInt()).isZero();
        assertThat(szWorklist.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(szWorklist.path("acceptedCost").asText()).isEqualTo("634.80");
        JsonNode szBucket = bucket(szWorklist, "SKU-0001");
        assertThat(szBucket.path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(szBucket.path("sellableQuantity").asInt()).isZero();
        assertThat(szBucket.path("defectiveQuantity").asInt()).isEqualTo(2);
        JsonNode szBatch = list(szWorklist.path("batches")).stream()
                .filter(item -> "SHIP-0001".equals(item.path("shipmentBatchId").asText()))
                .findFirst().orElseThrow();
        assertThat(szBatch.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(szBatch.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(szBatch.path("pendingAcceptanceQuantity").asInt()).isZero();
        assertThat(szBatch.path("acceptanceStatus").asText()).isEqualTo("ACCEPTED");
        List<JsonNode> szMovements = list(szWorklist.path("inventoryMovements"));
        assertThat(szMovements).hasSize(2);
        assertThat(szMovements).anySatisfy(item -> {
            assertThat(item.path("bucketCode").asText()).isEqualTo("PENDING_LISTING");
            assertThat(item.path("quantityDelta").asInt()).isEqualTo(46);
            assertThat(item.path("reasonCode").asText()).isEqualTo("GOODS_ACCEPTED_QUALIFIED");
            assertThat(item.path("relatedObjectId").asText()).isEqualTo("ACC-0001");
        });
        assertThat(szMovements).anySatisfy(item -> {
            assertThat(item.path("bucketCode").asText()).isEqualTo("DEFECTIVE");
            assertThat(item.path("quantityDelta").asInt()).isEqualTo(2);
            assertThat(item.path("reasonCode").asText()).isEqualTo("GOODS_ACCEPTED_DEFECTIVE");
            assertThat(item.path("relatedObjectId").asText()).isEqualTo("ACC-0001");
        });
        // 验收只进入对应仓库的库存桶：义乌仓此时仍只有未验收 47，待上架/残次/可卖均为 0。
        JsonNode ywBeforeAcceptance = worklist("op-warehouse", "WH-YW");
        assertThat(ywBeforeAcceptance.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(47);
        assertThat(ywBeforeAcceptance.path("pendingListingQuantity").asInt()).isZero();
        assertThat(ywBeforeAcceptance.path("defectiveQuantity").asInt()).isZero();
        JsonNode ywBucketBefore = bucket(ywBeforeAcceptance, "SKU-0001");
        assertThat(ywBucketBefore.path("pendingListingQuantity").asInt()).isZero();
        assertThat(ywBucketBefore.path("defectiveQuantity").asInt()).isZero();
        assertThat(ywBucketBefore.path("sellableQuantity").asInt()).isZero();

        // 采购单数量链：未验收 47（义乌仓）、验收合格 46、待上架 46、残次 2、可卖 0、已验收成本 634.80。
        JsonNode afterSzDetail = detail("PO-0001", "op-owner");
        JsonNode afterSzChain = afterSzDetail.path("quantityChain");
        assertThat(afterSzChain.path("receivedNotAcceptedQuantity").asInt()).isEqualTo(47);
        assertThat(afterSzChain.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(afterSzChain.path("pendingListingQuantity").asInt()).isEqualTo(46);
        assertThat(afterSzChain.path("listedSellableQuantity").asInt()).isZero();
        assertThat(afterSzChain.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(afterSzDetail.path("acceptedCost").asText()).isEqualTo("634.80");
        assertThat(list(afterSzDetail.path("discrepancyItems"))).hasSize(1);
        assertThat(list(afterSzDetail.path("acceptances"))).hasSize(1);

        // 义乌仓验收 47 个全部合格。
        ResponseEntity<String> ywAcceptance = accept("op-warehouse", "SHIP-0002", "WH-YW", 47, 0);
        assertThat(ywAcceptance.getStatusCode()).as("义乌仓验收：%s", ywAcceptance.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode ywResult = json(ywAcceptance);
        assertThat(ywResult.path("acceptance").path("acceptanceId").asText()).isEqualTo("ACC-0002");
        assertThat(ywResult.path("acceptance").path("acceptedQualifiedQuantity").asInt()).isEqualTo(47);
        assertThat(ywResult.path("acceptance").path("defectiveQuantity").asInt()).isZero();
        assertThat(ywResult.path("createdDiscrepancy").isNull()).isTrue();

        JsonNode ywWorklist = worklist("op-warehouse", "WH-YW");
        assertThat(ywWorklist.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(ywWorklist.path("acceptedQualifiedQuantity").asInt()).isEqualTo(47);
        assertThat(ywWorklist.path("pendingListingQuantity").asInt()).isEqualTo(47);
        assertThat(ywWorklist.path("defectiveQuantity").asInt()).isZero();
        assertThat(ywWorklist.path("acceptedCost").asText()).isEqualTo("648.60");
        assertThat(ywWorklist.path("listedSellableQuantity").asInt()).isZero();

        // 最终：仓库实收 95、未验收 0、验收合格 93、待上架 93、残次 2、可卖 0、已验收成本 1283.40。
        JsonNode finalDetail = detail("PO-0001", "op-owner");
        JsonNode finalChain = finalDetail.path("quantityChain");
        assertThat(finalChain.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(finalChain.path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(finalChain.path("inTransitQuantity").asInt()).isZero();
        assertThat(finalChain.path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(finalChain.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(finalChain.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(finalChain.path("pendingListingQuantity").asInt()).isEqualTo(93);
        assertThat(finalChain.path("listedSellableQuantity").asInt()).isZero();
        assertThat(finalChain.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(finalChain.path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(finalChain.path("settledQuantity").asInt()).isZero();
        assertThat(finalDetail.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(finalDetail.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(list(finalDetail.path("acceptances"))).hasSize(2);
        List<JsonNode> discrepancies = list(finalDetail.path("discrepancyItems"));
        assertThat(discrepancies).hasSize(1);
        assertThat(discrepancies.get(0).path("discrepancyType").asText()).isEqualTo("DAMAGED");
        assertThat(discrepancies.get(0).path("quantity").asInt()).isEqualTo(2);
        assertThat(discrepancies.get(0).path("status").asText()).isEqualTo("PENDING");

        // 财务：已验收成本 93 × 13.80 = 1283.40，预付款仍 1380.00，未验收 0。
        JsonNode finance = financeDetail("op-finance", "PO-0001");
        assertThat(finance.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(finance.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(finance.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(finance.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(finance.path("prepayment").path("amount").asText()).isEqualTo("1380.00");

        // 店铺仍断货、可卖库存 0、无恢复事件；上架是 T10 唯一入口。
        JsonNode store = storeOverview();
        assertThat(store.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(store.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(list(store.path("recoveryEvents"))).isEmpty();

        // 补货：已采购未验收入库 = 100 - 93 - 2 = 5，建议 = max(0, 100 - 0 - 5) = 95。
        JsonNode replenishment = suggestion("SKU-0001");
        assertThat(replenishment.path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(5);
        assertThat(replenishment.path("inputs").path("sellableStock").asInt()).isZero();
        assertThat(replenishment.path("suggestion").asInt()).isEqualTo(95);

        // 审计：两次验收各记录仓库、批次、合格量、残次量、操作人与时间。
        List<JsonNode> acceptanceAudits = auditEventsByAction("WAREHOUSE_ACCEPTANCE_RECORDED");
        assertThat(acceptanceAudits).hasSize(2);
        JsonNode szAudit = acceptanceAudits.stream()
                .filter(item -> "SHIP-0001".equals(item.path("objectId").asText()))
                .findFirst().orElseThrow();
        assertThat(szAudit.path("operator").path("name").asText()).isEqualTo("吴仓管");
        assertThat(szAudit.path("operator").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(szAudit.path("occurredAt").asText()).isNotBlank();
        JsonNode szAuditDetails = szAudit.path("details");
        assertThat(szAuditDetails.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(szAuditDetails.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(szAuditDetails.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(szAuditDetails.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(szAuditDetails.path("acceptedCostDelta").asText()).isEqualTo("634.80");
        assertThat(szAuditDetails.path("damagedDiscrepancyId").asText()).isEqualTo("DIFF-0001");
        JsonNode ywAudit = acceptanceAudits.stream()
                .filter(item -> "SHIP-0002".equals(item.path("objectId").asText()))
                .findFirst().orElseThrow();
        assertThat(ywAudit.path("details").path("warehouseId").asText()).isEqualTo("WH-YW");
        assertThat(ywAudit.path("details").path("acceptedQualifiedQuantity").asInt()).isEqualTo(47);
        assertThat(ywAudit.path("details").path("defectiveQuantity").asInt()).isZero();
        assertThat(auditEventsByAction("DAMAGED_DISCREPANCY_CREATED")).hasSize(1);
    }
}
