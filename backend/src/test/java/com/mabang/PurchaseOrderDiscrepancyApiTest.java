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
 * T11：未发（SHORT）与到货破损（DAMAGED）差异，只能处理为「退款、不补发」。
 * HTTP API 接缝：真实 Spring 上下文、同一套 Flyway 迁移、内存 H2、真实领域服务；
 * 所有业务断言只读公开 HTTP 响应，不 mock 内部服务、不直接查库。
 */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t11-discrepancy-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class PurchaseOrderDiscrepancyApiTest extends ApiTestSupport {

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

    private ResponseEntity<String> accept(String operator, String shipmentBatchId, String warehouseId,
                                          int qualifiedQuantity, int defectiveQuantity) {
        return send(HttpMethod.POST, WAREHOUSE_PATH + "/receipt-batches/" + shipmentBatchId + "/acceptances",
                operator, null, "{\"warehouseId\":\"" + warehouseId + "\",\"qualifiedQuantity\":"
                        + qualifiedQuantity + ",\"defectiveQuantity\":" + defectiveQuantity + "}");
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

    private JsonNode suggestion(String skuCode) {
        ResponseEntity<String> response = get("/api/replenishment/suggestions/" + skuCode, "op-purchaser");
        assertThat(response.getStatusCode()).as("GET 补货建议：%s", response.getBody()).isEqualTo(HttpStatus.OK);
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

    @Test
    void main_flow_short_5_and_damaged_2_refund_no_reshipment_cancel_5_pending_refund_96_60_not_closed() {
        assertThat(confirmSource("SKU-0001", "962583634459").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> createResponse = create("op-purchaser", mainOrderBody(100, 50, 50));
        assertThat(createResponse.getStatusCode()).as("创建采购单：%s", createResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode createdOrder = json(createResponse).path("purchaseOrder");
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
        assertThat(accept("op-warehouse", "SHIP-0001", "WH-SZ", 46, 2).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(accept("op-warehouse", "SHIP-0002", "WH-YW", 47, 0).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // T9 自动产生的破损差异 2 仍在待处理；此时未发余量 5、已取消未发 0。
        JsonNode before = detail("PO-0001", "op-owner");
        assertThat(before.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(before.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isZero();
        List<JsonNode> beforeDiscrepancies = list(before.path("discrepancyItems"));
        assertThat(beforeDiscrepancies).hasSize(1);
        assertThat(beforeDiscrepancies.get(0).path("discrepancyId").asText()).isEqualTo("DIFF-0001");
        assertThat(beforeDiscrepancies.get(0).path("discrepancyType").asText()).isEqualTo("DAMAGED");
        assertThat(beforeDiscrepancies.get(0).path("status").asText()).isEqualTo("PENDING");
        JsonNode financeBefore = financeDetail("op-finance", "PO-0001");
        assertThat(financeBefore.path("supplierPendingRefund").asText()).isEqualTo("0.00");
        assertThat(financeBefore.path("supplierPendingRefundQuantity").asInt()).isZero();
        assertThat(list(financeBefore.path("supplierRefundLines"))).isEmpty();
        assertThat(financeBefore.path("closed").asBoolean()).isFalse();

        // 超未发余量创建 SHORT 被拒绝且无副作用。
        ResponseEntity<String> overCreate = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":6}");
        assertThat(overCreate.getStatusCode()).as("超未发创建：%s", overCreate.getBody())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(overCreate).path("code").asText()).isEqualTo("UNSHIPPED_QUANTITY_EXCEEDED");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems"))).hasSize(1);

        // 为未发 5 创建 SHORT 未发差异：待处理，不立即取消、不立即形成待退。
        ResponseEntity<String> createShortResponse = createShort("op-purchaser", "PO-0001",
                "{\"lineId\":" + lineId + ",\"quantity\":5,\"discrepancyType\":\"SHORT\"}");
        assertThat(createShortResponse.getStatusCode()).as("创建未发差异：%s", createShortResponse.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode createShortResult = json(createShortResponse);
        JsonNode shortView = createShortResult.path("discrepancy");
        assertThat(shortView.path("discrepancyId").asText()).isEqualTo("DIFF-0002");
        assertThat(shortView.path("discrepancyType").asText()).isEqualTo("SHORT");
        assertThat(shortView.path("typeLabel").asText()).isEqualTo("未发");
        assertThat(shortView.path("quantity").asInt()).isEqualTo(5);
        assertThat(shortView.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(shortView.path("amount").asText()).isEqualTo("69.00");
        assertThat(shortView.path("currency").asText()).isEqualTo("CNY");
        assertThat(shortView.path("status").asText()).isEqualTo("PENDING");
        assertThat(shortView.path("statusLabel").asText()).isEqualTo("待处理");
        assertThat(shortView.path("shipmentBatchId").isNull()).isTrue();
        assertThat(shortView.path("warehouseId").isNull()).isTrue();
        assertThat(shortView.path("sourceAcceptanceId").isNull()).isTrue();
        assertThat(shortView.path("createdBy").path("operatorName").asText()).isEqualTo("林采购");
        assertThat(shortView.path("createdBy").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(shortView.path("createdBy").path("roleLabel").asText()).isEqualTo("采购");
        assertThat(shortView.path("createdAt").asText()).isNotBlank();
        assertThat(shortView.path("dataSource").asText()).isEqualTo("PURCHASER_DISCREPANCY_ACTION");
        assertThat(shortView.path("processingType").isNull()).isTrue();
        assertThat(shortView.path("refundAmount").isNull()).isTrue();
        assertThat(shortView.path("processedAt").isNull()).isTrue();
        assertThat(shortView.path("processedBy").isNull()).isTrue();
        assertThat(createShortResult.path("auditEventId").asLong()).isPositive();
        JsonNode afterCreate = detail("PO-0001", "op-owner");
        assertThat(afterCreate.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(5);
        assertThat(afterCreate.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(afterCreate.path("pendingDiscrepancyCount").asInt()).isEqualTo(2);
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText())
                .isEqualTo("0.00");

        // 财务不能处理差异：403，差异仍待处理，无待退。
        ResponseEntity<String> financeProcess = process("op-finance", "PO-0001", "DIFF-0001", "{}");
        assertThat(financeProcess.getStatusCode()).as("财务处理差异：%s", financeProcess.getBody())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(json(financeProcess).path("category").asText()).isEqualTo("PERMISSION");
        JsonNode stillPending = detail("PO-0001", "op-owner");
        assertThat(list(stillPending.path("discrepancyItems")).get(0).path("status").asText())
                .isEqualTo("PENDING");
        assertThat(financeDetail("op-finance", "PO-0001").path("supplierPendingRefund").asText())
                .isEqualTo("0.00");

        // 客户端不能提交金额结果（试算金额被拒绝 422）。
        ResponseEntity<String> clientAmount = process("op-purchaser", "PO-0001", "DIFF-0001",
                "{\"amount\":\"27.60\"}");
        assertThat(clientAmount.getStatusCode()).as("客户端提交金额：%s", clientAmount.getBody())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(clientAmount).path("code").asText()).isEqualTo("CLIENT_RESULT_NOT_ACCEPTED");
        assertThat(list(detail("PO-0001", "op-owner").path("discrepancyItems")).get(0).path("status").asText())
                .isEqualTo("PENDING");

        // 处理破损 2 为退款、不补发：残次品库存仍为 2，不写库存流水，待退 27.60。
        int szMovementsBefore = list(worklist("op-warehouse", "WH-SZ").path("inventoryMovements")).size();
        ResponseEntity<String> processDamaged = process("op-purchaser", "PO-0001", "DIFF-0001",
                "{\"processingType\":\"REFUND_NO_REPLACEMENT\"}");
        assertThat(processDamaged.getStatusCode()).as("处理破损差异：%s", processDamaged.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode damagedProcessed = json(processDamaged).path("discrepancy");
        assertThat(damagedProcessed.path("status").asText()).isEqualTo("PROCESSED");
        assertThat(damagedProcessed.path("statusLabel").asText()).isEqualTo("已处理（退款、不补发）");
        assertThat(damagedProcessed.path("processingType").asText()).isEqualTo("REFUND_NO_REPLACEMENT");
        assertThat(damagedProcessed.path("processingTypeLabel").asText()).isEqualTo("退款、不补发");
        assertThat(damagedProcessed.path("refundAmount").asText()).isEqualTo("27.60");
        assertThat(damagedProcessed.path("processedAt").asText()).isNotBlank();
        assertThat(damagedProcessed.path("processedBy").path("operatorName").asText()).isEqualTo("林采购");
        assertThat(damagedProcessed.path("processedBy").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(damagedProcessed.path("processAuditEventId").asLong()).isPositive();
        assertThat(damagedProcessed.path("note").asText()).contains("残次品仍保留在残次品库存桶")
                .contains("不能撤回").contains("不补发");
        JsonNode afterDamagedProcess = detail("PO-0001", "op-owner");
        assertThat(afterDamagedProcess.path("quantityChain").path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(afterDamagedProcess.path("quantityChain").path("cancelledUnshippedQuantity").asInt())
                .isZero();
        assertThat(afterDamagedProcess.path("quantityChain").path("unshippedQuantity").asInt()).isEqualTo(5);
        JsonNode szAfterDamaged = worklist("op-warehouse", "WH-SZ");
        assertThat(szAfterDamaged.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(bucket(szAfterDamaged, "SKU-0001").path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(list(szAfterDamaged.path("inventoryMovements"))).hasSize(szMovementsBefore);
        JsonNode financeAfterDamaged = financeDetail("op-finance", "PO-0001");
        assertThat(financeAfterDamaged.path("supplierPendingRefund").asText()).isEqualTo("27.60");
        assertThat(financeAfterDamaged.path("supplierPendingRefundQuantity").asInt()).isEqualTo(2);
        List<JsonNode> damagedLines = list(financeAfterDamaged.path("supplierRefundLines"));
        assertThat(damagedLines).hasSize(1);
        assertThat(damagedLines.get(0).path("discrepancyId").asText()).isEqualTo("DIFF-0001");
        assertThat(damagedLines.get(0).path("discrepancyType").asText()).isEqualTo("DAMAGED");
        assertThat(damagedLines.get(0).path("quantity").asInt()).isEqualTo(2);
        assertThat(damagedLines.get(0).path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(damagedLines.get(0).path("refundAmount").asText()).isEqualTo("27.60");
        assertThat(damagedLines.get(0).path("formula").asText()).isEqualTo("2 × ¥13.80 = ¥27.60");
        assertThat(financeAfterDamaged.path("closed").asBoolean()).isFalse();
        assertThat(financeAfterDamaged.path("stage").path("code").asText())
                .isEqualTo("PENDING_DISCREPANCY");

        // 处理未发 5 为退款、不补发：取消 5 个未发，未发余量 0、可收余量 0，其他口径不倒改。
        ResponseEntity<String> processShort = process("op-purchaser", "PO-0001", "DIFF-0002",
                "{\"processingType\":\"REFUND_NO_REPLACEMENT\"}");
        assertThat(processShort.getStatusCode()).as("处理未发差异：%s", processShort.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode shortProcessed = json(processShort).path("discrepancy");
        assertThat(shortProcessed.path("status").asText()).isEqualTo("PROCESSED");
        assertThat(shortProcessed.path("processingType").asText()).isEqualTo("REFUND_NO_REPLACEMENT");
        assertThat(shortProcessed.path("refundAmount").asText()).isEqualTo("69.00");
        assertThat(shortProcessed.path("note").asText()).contains("对应数量已记为已取消未发")
                .contains("不能撤回").contains("不补发");
        JsonNode after = detail("PO-0001", "op-owner");
        JsonNode chain = after.path("quantityChain");
        assertThat(chain.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(chain.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(chain.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(chain.path("inTransitQuantity").asInt()).isZero();
        assertThat(chain.path("unshippedQuantity").asInt()).isZero();
        assertThat(chain.path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(chain.path("receivedNotAcceptedQuantity").asInt()).isZero();
        assertThat(chain.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(chain.path("pendingListingQuantity").asInt()).isEqualTo(93);
        assertThat(chain.path("listedSellableQuantity").asInt()).isZero();
        assertThat(chain.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(chain.path("cancelledUnshippedQuantity").asInt()).isEqualTo(5);
        assertThat(chain.path("settledQuantity").asInt()).isZero();
        assertThat(after.path("shipmentSummary").path("unshippedRemainingQuantity").asInt()).isZero();
        assertThat(after.path("fulfillmentBoundary").path("shipmentAllowed").asBoolean()).isFalse();
        assertThat(after.path("fulfillmentBoundary").path("receiptAllowed").asBoolean()).isFalse();
        JsonNode line = after.path("lines").get(0);
        assertThat(line.path("quantityChain").path("unshippedQuantity").asInt()).isZero();
        assertThat(line.path("quantityChain").path("cancelledUnshippedQuantity").asInt()).isEqualTo(5);
        assertThat(line.path("shipmentSummary").path("unshippedRemainingQuantity").asInt()).isZero();
        for (JsonNode batch : list(line.path("shipmentBatches"))) {
            assertThat(batch.path("lineReceivableRemainingQuantity").asInt()).isZero();
            assertThat(batch.path("remainingReceivableQuantity").asInt()).isZero();
        }
        assertThat(after.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(after.path("prepayment").path("amount").asText()).isEqualTo("1380.00");
        assertThat(after.path("stage").path("code").asText()).isEqualTo("PENDING_REFUND_ARRIVAL");
        assertThat(after.path("stage").path("label").asText()).isEqualTo("待退款到账");
        assertThat(after.path("closed").asBoolean()).isFalse();
        assertThat(after.path("supplierPendingRefund").asText()).isEqualTo("96.60");
        assertThat(after.path("supplierPendingRefundQuantity").asInt()).isEqualTo(7);
        assertThat(list(after.path("supplierRefundLines"))).hasSize(2);
        assertThat(after.path("pendingDiscrepancyCount").asInt()).isZero();

        // 仓库侧可收余量同样反映取消 5；残次品仍 2、验收合格仍 93，库存流水不因差异处理增加。
        JsonNode szAfter = worklist("op-warehouse", "WH-SZ");
        assertThat(szAfter.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(szAfter.path("acceptedQualifiedQuantity").asInt()).isEqualTo(46);
        assertThat(szAfter.path("listedSellableQuantity").asInt()).isZero();
        assertThat(list(szAfter.path("inventoryMovements"))).hasSize(szMovementsBefore);
        JsonNode szBatch = list(szAfter.path("batches")).stream()
                .filter(item -> "SHIP-0001".equals(item.path("shipmentBatchId").asText()))
                .findFirst().orElseThrow();
        assertThat(szBatch.path("lineReceivableRemainingQuantity").asInt()).isZero();
        JsonNode ywAfter = worklist("op-warehouse", "WH-YW");
        JsonNode ywBatch = list(ywAfter.path("batches")).stream()
                .filter(item -> "SHIP-0002".equals(item.path("shipmentBatchId").asText()))
                .findFirst().orElseThrow();
        assertThat(ywBatch.path("lineReceivableRemainingQuantity").asInt()).isZero();
        assertThat(ywAfter.path("defectiveQuantity").asInt()).isZero();
        assertThat(ywAfter.path("acceptedQualifiedQuantity").asInt()).isEqualTo(47);

        // 财务只读：待退 96.60 及明细（未发 5、破损 2），采购单仍未关闭，无退款到账记录。
        JsonNode financeAfter = financeDetail("op-finance", "PO-0001");
        assertThat(financeAfter.path("supplierPendingRefund").asText()).isEqualTo("96.60");
        assertThat(financeAfter.path("supplierPendingRefundQuantity").asInt()).isEqualTo(7);
        assertThat(financeAfter.path("supplierPendingRefundNote").asText())
                .contains("尚未确认退款到账").contains("T12");
        assertThat(financeAfter.path("closed").asBoolean()).isFalse();
        assertThat(financeAfter.path("closedAt").isNull()).isTrue();
        assertThat(financeAfter.path("stage").path("code").asText()).isEqualTo("PENDING_REFUND_ARRIVAL");
        assertThat(financeAfter.path("stage").path("label").asText()).isEqualTo("待退款到账");
        List<JsonNode> refundLines = list(financeAfter.path("supplierRefundLines"));
        assertThat(refundLines).hasSize(2);
        JsonNode shortRefund = refundLines.stream()
                .filter(item -> "SHORT".equals(item.path("discrepancyType").asText()))
                .findFirst().orElseThrow();
        assertThat(shortRefund.path("discrepancyId").asText()).isEqualTo("DIFF-0002");
        assertThat(shortRefund.path("typeLabel").asText()).isEqualTo("未发");
        assertThat(shortRefund.path("quantity").asInt()).isEqualTo(5);
        assertThat(shortRefund.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(shortRefund.path("refundAmount").asText()).isEqualTo("69.00");
        assertThat(shortRefund.path("formula").asText()).isEqualTo("5 × ¥13.80 = ¥69.00");
        assertThat(shortRefund.path("processingType").asText()).isEqualTo("REFUND_NO_REPLACEMENT");
        assertThat(shortRefund.path("processingTypeLabel").asText()).isEqualTo("退款、不补发");
        assertThat(shortRefund.path("processedBy").path("operatorName").asText()).isEqualTo("林采购");
        JsonNode damagedRefund = refundLines.stream()
                .filter(item -> "DAMAGED".equals(item.path("discrepancyType").asText()))
                .findFirst().orElseThrow();
        assertThat(damagedRefund.path("discrepancyId").asText()).isEqualTo("DIFF-0001");
        assertThat(damagedRefund.path("typeLabel").asText()).isEqualTo("到货破损");
        assertThat(damagedRefund.path("quantity").asInt()).isEqualTo(2);
        assertThat(damagedRefund.path("refundAmount").asText()).isEqualTo("27.60");
        assertThat(damagedRefund.path("formula").asText()).isEqualTo("2 × ¥13.80 = ¥27.60");
        assertThat(financeAfter.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(financeAfter.path("prepayment").path("amount").asText()).isEqualTo("1380.00");

        // 补货：取消 5 后已采购未验收入库 0，建议 = max(0, 100 - 0 - 0) = 100。
        JsonNode replenishment = suggestion("SKU-0001");
        assertThat(replenishment.path("inputs").path("incomingNotAccepted").asInt()).isZero();
        assertThat(replenishment.path("inputs").path("sellableStock").asInt()).isZero();
        assertThat(replenishment.path("suggestion").asInt()).isEqualTo(100);

        // 店铺仍断货、可卖库存 0；取消未发不倒改可卖或已验收成本。
        JsonNode store = storeOverview();
        assertThat(store.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(store.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(list(store.path("recoveryEvents"))).isEmpty();

        // 已处理不能重复处理、不能撤回；待退不重复、金额不变。
        for (String discrepancyId : List.of("DIFF-0001", "DIFF-0002")) {
            ResponseEntity<String> duplicate = process("op-purchaser", "PO-0001", discrepancyId, "{}");
            assertThat(duplicate.getStatusCode()).as("重复处理 %s：%s", discrepancyId, duplicate.getBody())
                    .isEqualTo(HttpStatus.CONFLICT);
            assertThat(json(duplicate).path("code").asText()).isEqualTo("DISCREPANCY_ALREADY_PROCESSED");
            ResponseEntity<String> withdrawProcessed = withdraw("op-purchaser", "PO-0001", discrepancyId);
            assertThat(withdrawProcessed.getStatusCode())
                    .as("撤回已处理 %s：%s", discrepancyId, withdrawProcessed.getBody())
                    .isEqualTo(HttpStatus.CONFLICT);
            assertThat(json(withdrawProcessed).path("code").asText())
                    .isEqualTo("DISCREPANCY_WITHDRAW_NOT_ALLOWED");
        }
        JsonNode afterDuplicates = financeDetail("op-finance", "PO-0001");
        assertThat(afterDuplicates.path("supplierPendingRefund").asText()).isEqualTo("96.60");
        assertThat(list(afterDuplicates.path("supplierRefundLines"))).hasSize(2);
        JsonNode afterDuplicatesDetail = detail("PO-0001", "op-owner");
        assertThat(afterDuplicatesDetail.path("quantityChain").path("cancelledUnshippedQuantity").asInt())
                .isEqualTo(5);
        assertThat(afterDuplicatesDetail.path("quantityChain").path("defectiveQuantity").asInt()).isEqualTo(2);

        // 没有退款到账或采购单关闭动作/记录（T12 才实现）。
        List<JsonNode> audits = allAuditEvents();
        assertThat(audits.stream().filter(item -> {
            String action = item.path("action").asText();
            return action.contains("REFUND_ARRIVED") || action.contains("REFUND_RECEIVED")
                    || action.contains("REFUND_CONFIRMED_ARRIVAL") || action.contains("PURCHASE_ORDER_CLOSED");
        }).count()).isZero();
        assertThat(afterDuplicates.path("closed").asBoolean()).isFalse();

        // 审计：SHORT 创建与两类差异处理都记录操作人、角色、时间、数量、单价、金额、处理类型与来源。
        List<JsonNode> shortCreateAudits = auditEventsByAction("SHORT_DISCREPANCY_CREATED");
        assertThat(shortCreateAudits).hasSize(1);
        JsonNode shortAudit = shortCreateAudits.get(0);
        assertThat(shortAudit.path("objectId").asText()).isEqualTo("DIFF-0002");
        assertThat(shortAudit.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(shortAudit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(shortAudit.path("occurredAt").asText()).isNotBlank();
        assertThat(shortAudit.path("source").asText()).isEqualTo("PURCHASER_DISCREPANCY_ACTION");
        JsonNode shortAuditDetails = shortAudit.path("details");
        assertThat(shortAuditDetails.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(shortAuditDetails.path("discrepancyId").asText()).isEqualTo("DIFF-0002");
        assertThat(shortAuditDetails.path("discrepancyType").asText()).isEqualTo("SHORT");
        assertThat(shortAuditDetails.path("quantity").asInt()).isEqualTo(5);
        assertThat(shortAuditDetails.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(shortAuditDetails.path("amount").asText()).isEqualTo("69.00");
        assertThat(shortAuditDetails.path("unshippedRemainingBeforeQuantity").asInt()).isEqualTo(5);
        assertThat(shortAuditDetails.path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(shortAuditDetails.path("processingConstraint").asText()).isEqualTo("REFUND_NO_REPLACEMENT");

        List<JsonNode> processAudits = auditEventsByAction("DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED");
        assertThat(processAudits).hasSize(2);
        JsonNode damagedAudit = processAudits.stream()
                .filter(item -> "DIFF-0001".equals(item.path("objectId").asText()))
                .findFirst().orElseThrow();
        assertThat(damagedAudit.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(damagedAudit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(damagedAudit.path("occurredAt").asText()).isNotBlank();
        assertThat(damagedAudit.path("source").asText()).isEqualTo("PURCHASER_DISCREPANCY_ACTION");
        JsonNode damagedAuditDetails = damagedAudit.path("details");
        assertThat(damagedAuditDetails.path("discrepancyType").asText()).isEqualTo("DAMAGED");
        assertThat(damagedAuditDetails.path("quantity").asInt()).isEqualTo(2);
        assertThat(damagedAuditDetails.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(damagedAuditDetails.path("amount").asText()).isEqualTo("27.60");
        assertThat(damagedAuditDetails.path("processingType").asText()).isEqualTo("REFUND_NO_REPLACEMENT");
        assertThat(damagedAuditDetails.path("processingTypeLabel").asText()).isEqualTo("退款、不补发");
        assertThat(damagedAuditDetails.path("sourceAcceptanceId").asText()).isEqualTo("ACC-0001");
        assertThat(damagedAuditDetails.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(damagedAuditDetails.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(damagedAuditDetails.path("inventoryEffect").asText()).isEqualTo("DEFECTIVE_RETAINED");
        assertThat(damagedAuditDetails.path("supplierPendingRefundAfterAmount").asText()).isEqualTo("27.60");
        assertThat(damagedAuditDetails.path("doesNotWrite").toString())
                .contains("RESHIPMENT").contains("RETURN_LOGISTICS").contains("REPLACEMENT");
        JsonNode shortAuditProcess = processAudits.stream()
                .filter(item -> "DIFF-0002".equals(item.path("objectId").asText()))
                .findFirst().orElseThrow();
        assertThat(shortAuditProcess.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(shortAuditProcess.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(shortAuditProcess.path("occurredAt").asText()).isNotBlank();
        assertThat(shortAuditProcess.path("source").asText()).isEqualTo("PURCHASER_DISCREPANCY_ACTION");
        JsonNode shortProcessDetails = shortAuditProcess.path("details");
        assertThat(shortProcessDetails.path("discrepancyType").asText()).isEqualTo("SHORT");
        assertThat(shortProcessDetails.path("quantity").asInt()).isEqualTo(5);
        assertThat(shortProcessDetails.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(shortProcessDetails.path("amount").asText()).isEqualTo("69.00");
        assertThat(shortProcessDetails.path("processingType").asText()).isEqualTo("REFUND_NO_REPLACEMENT");
        assertThat(shortProcessDetails.path("processingTypeLabel").asText()).isEqualTo("退款、不补发");
        assertThat(shortProcessDetails.path("cancelledUnshippedBeforeQuantity").asInt()).isZero();
        assertThat(shortProcessDetails.path("cancelledUnshippedAfterQuantity").asInt()).isEqualTo(5);
        assertThat(shortProcessDetails.path("unshippedRemainingAfterQuantity").asInt()).isZero();
        assertThat(shortProcessDetails.path("supplierPendingRefundAfterAmount").asText()).isEqualTo("96.60");
        assertThat(shortProcessDetails.path("doesNotWrite").toString())
                .contains("RESHIPMENT").contains("RETURN_LOGISTICS").contains("REPLACEMENT");
    }
}
