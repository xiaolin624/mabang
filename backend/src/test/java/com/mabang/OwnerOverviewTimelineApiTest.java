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
 * T13：老板总览、下钻与跨角色统一时间线。
 * HTTP API 接缝：真实 Spring 上下文、同一套 Flyway 迁移、内存 H2、真实领域服务；
 * 业务断言只读公开 HTTP 响应，不 mock 内部领域服务、不直接查库。
 * 主场景全部通过公开 HTTP 动作走通（以图找货 → 货源确认 → 采购单 → 模拟下单/订单拉取 → 两批发货 →
 * 两批实收 → 两批验收 → 两批上架 → 未发/破损差异 → 退款到账 → 关闭），并在此过程中验证总览数值与时间线。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t13-overview-timeline-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class OwnerOverviewTimelineApiTest extends ApiTestSupport {

    private static final String MAIN_SKU = "SKU-0001";
    private static final String MAIN_OFFER = "962583634459";
    private static final String ORDERS_PATH = "/api/purchase-orders";
    private static final String WAREHOUSE_PATH = "/api/warehouse";
    private static final String FINANCE_PATH = "/api/finance/purchase-orders";
    private static final String OVERVIEW_PATH = "/api/overview";
    private static final String TIMELINE_PATH = "/api/timeline";
    private static final List<String> OPERATORS = List.of(
            "op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store");

    private JsonNode overview(String operator) {
        ResponseEntity<String> response = get(OVERVIEW_PATH, operator);
        assertThat(response.getStatusCode()).as("GET 老板总览（%s）：%s", operator, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private static List<JsonNode> list(JsonNode array) {
        List<JsonNode> items = new ArrayList<>();
        array.forEach(items::add);
        return items;
    }

    private static JsonNode stageBucket(JsonNode overview, String stageCode) {
        return list(overview.path("purchaseOrders").path("stages")).stream()
                .filter(item -> stageCode.equals(item.path("stageCode").asText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少阶段摘要：" + stageCode));
    }

    private ResponseEntity<String> confirmSource(String skuCode, String offerId) {
        return send(HttpMethod.POST, "/api/sourcing/skus/" + skuCode + "/confirm", "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\"}");
    }

    private String orderBody(String skuCode, String offerId, int quantity, int shenzhen, int yiwu) {
        return "{\"lines\":[{\"skuCode\":\"" + skuCode + "\",\"offerId\":\"" + offerId + "\",\"quantity\":"
                + quantity + ",\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":" + shenzhen
                + "},{\"warehouseId\":\"WH-YW\",\"quantity\":" + yiwu + "}]}]}";
    }

    private JsonNode newOrder(String skuCode, String offerId, int quantity, int shenzhen, int yiwu) {
        ResponseEntity<String> response = send(HttpMethod.POST, ORDERS_PATH, "op-purchaser", null,
                orderBody(skuCode, offerId, quantity, shenzhen, yiwu));
        assertThat(response.getStatusCode()).as("创建采购单：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response).path("purchaseOrder");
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

    private ResponseEntity<String> listBatch(String batchId, String warehouseId, int quantity) {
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

    private JsonNode timeline(String path, String operator, Map<String, String> query) {
        ResponseEntity<String> response = get(path, operator, query);
        assertThat(response.getStatusCode()).as("GET 时间线 %s（%s）：%s", path, operator, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode orderTimeline(String purchaseOrderId, String operator, Map<String, String> query) {
        return timeline(ORDERS_PATH + "/" + purchaseOrderId + "/timeline", operator, query);
    }

    private static List<Long> ids(JsonNode timeline) {
        return list(timeline.path("items")).stream().map(item -> item.path("id").asLong()).toList();
    }

    private static List<JsonNode> eventsByAction(JsonNode timeline, String action) {
        return list(timeline.path("items")).stream()
                .filter(item -> action.equals(item.path("action").asText()))
                .toList();
    }

    private static JsonNode eventByAction(JsonNode timeline, String action) {
        List<JsonNode> events = eventsByAction(timeline, action);
        assertThat(events).as("动作 %s 的事件数", action).isNotEmpty();
        return events.get(0);
    }

    private static String quantity(JsonNode event, String label) {
        return list(event.path("quantities")).stream()
                .filter(item -> label.equals(item.path("label").asText()))
                .findFirst()
                .map(item -> item.path("value").asText())
                .orElseThrow(() -> new AssertionError("事件 " + event.path("action").asText()
                        + " 缺少数量口径 " + label + "：" + event.path("quantities")));
    }

    private static boolean hasSourceUrl(JsonNode event, String url) {
        return list(event.path("sources")).stream()
                .anyMatch(item -> url.equals(item.path("url").asText()));
    }

    private static boolean hasSourceValue(JsonNode event, String valuePart) {
        return list(event.path("sources")).stream()
                .anyMatch(item -> item.path("value").asText().contains(valuePart));
    }

    private void assertError(ResponseEntity<String> response, HttpStatus status, String category, String code) {
        assertThat(response.getStatusCode()).as("响应体：%s", response.getBody()).isEqualTo(status);
        JsonNode error = json(response);
        assertThat(error.path("category").asText()).as("错误大类：%s", error).isEqualTo(category);
        assertThat(error.path("code").asText()).as("错误代码：%s", error).isEqualTo(code);
        assertThat(error.path("message").asText()).containsPattern("[\\u4e00-\\u9fa5]");
    }

    @Test
    @Order(1)
    void overview_initially_reflects_real_out_of_stock_zero_flows_and_seven_stage_buckets_for_every_role() {
        JsonNode overview = overview("op-owner");

        assertThat(overview.path("dataSource").asText()).isEqualTo("SERVER_DERIVED");
        assertThat(overview.path("dataSourceLabel").asText()).isEqualTo("服务端派生");
        assertThat(overview.path("timeZone").asText()).isEqualTo("Asia/Shanghai");
        assertThat(overview.path("generatedAt").asText()).matches("\\d{4}-\\d{2}-\\d{2}T.*\\+08:00");

        // 缺货/店铺状态来自真实店铺与可卖库存：初始断货 2 天、可卖 0、店铺页可下钻。
        JsonNode store = overview.path("store");
        assertThat(store.path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(store.path("statusLabel").asText()).isEqualTo("断货");
        assertThat(store.path("sellableStock").asInt()).isZero();
        assertThat(store.path("outOfStockDays").asInt()).isEqualTo(2);
        assertThat(store.path("outOfStockSkuCount").asInt()).isEqualTo(1);
        assertThat(store.path("onSaleSkuCount").asInt()).isZero();
        assertThat(store.path("drillPath").asText()).isEqualTo("/store");
        assertThat(store.path("outOfStockItems").size()).isEqualTo(1);
        JsonNode shortage = store.path("outOfStockItems").get(0);
        assertThat(shortage.path("skuCode").asText()).isEqualTo(MAIN_SKU);
        assertThat(shortage.path("skuName").asText()).contains("保温杯");
        assertThat(shortage.path("sellableStock").asInt()).isZero();
        assertThat(shortage.path("outOfStockDays").asInt()).isEqualTo(2);
        assertThat(shortage.path("drillPath").asText()).isEqualTo("/store");
        assertThat(shortage.path("skuPath").asText()).isEqualTo("/catalog/skus/" + MAIN_SKU);

        // 无采购单/无在途/无差异/无待退。
        JsonNode inTransit = overview.path("inTransit");
        assertThat(inTransit.path("totalQuantity").asInt()).isZero();
        assertThat(inTransit.path("orderCount").asInt()).isZero();
        assertThat(inTransit.path("batchCount").asInt()).isZero();
        assertThat(inTransit.path("items").size()).isZero();
        assertThat(inTransit.path("note").asText()).contains("在途").contains("不计入可卖库存");

        JsonNode discrepancies = overview.path("pendingDiscrepancies");
        assertThat(discrepancies.path("count").asInt()).isZero();
        assertThat(discrepancies.path("totalQuantity").asInt()).isZero();
        assertThat(discrepancies.path("totalAmount").asText()).isEqualTo("0.00");
        assertThat(discrepancies.path("items").size()).isZero();

        JsonNode refunds = overview.path("pendingRefunds");
        assertThat(refunds.path("orderCount").asInt()).isZero();
        assertThat(refunds.path("outstandingAmount").asText()).isEqualTo("0.00");
        assertThat(refunds.path("outstandingQuantity").asInt()).isZero();
        assertThat(refunds.path("processedRefundAmount").asText()).isEqualTo("0.00");
        assertThat(refunds.path("refundArrivedAmount").asText()).isEqualTo("0.00");
        assertThat(refunds.path("items").size()).isZero();

        // 采购单阶段摘要：七个阶段桶由真实采购单事实派生，初始均为 0。
        JsonNode orders = overview.path("purchaseOrders");
        assertThat(orders.path("totalOrders").asInt()).isZero();
        assertThat(orders.path("openOrders").asInt()).isZero();
        assertThat(orders.path("closedOrders").asInt()).isZero();
        assertThat(orders.path("totalAmount").asText()).isEqualTo("0.00");
        assertThat(orders.path("totalQuantity").asInt()).isZero();
        assertThat(orders.path("orders").size()).isZero();
        List<String> expectedStages = List.of(
                "PENDING_SIMULATED_ORDER", "PENDING_ORDER_PULL", "PENDING_SHIPMENT",
                "PERFORMANCE_IN_PROGRESS", "PENDING_DISCREPANCY", "PENDING_REFUND_ARRIVAL", "CLOSED");
        List<String> expectedLabels = List.of(
                "待模拟下单", "待拉取订单", "待发货", "履约中", "待处理差异", "待退款到账", "已关闭");
        assertThat(list(orders.path("stages")).stream().map(item -> item.path("stageCode").asText()).toList())
                .containsExactlyElementsOf(expectedStages);
        assertThat(list(orders.path("stages")).stream().map(item -> item.path("stageLabel").asText()).toList())
                .containsExactlyElementsOf(expectedLabels);
        for (String stageCode : expectedStages) {
            JsonNode bucket = stageBucket(overview, stageCode);
            assertThat(bucket.path("orderCount").asInt()).as("阶段 %s 采购单数", stageCode).isZero();
            assertThat(bucket.path("totalAmount").asText()).isEqualTo("0.00");
            assertThat(bucket.path("totalQuantity").asInt()).isZero();
            assertThat(bucket.path("purchaseOrderIds").size()).isZero();
            assertThat(bucket.path("drillPath").asText()).isEqualTo("/purchase-orders?stage=" + stageCode);
        }

        // 统一时间线摘要：初始没有主线事件，可下钻到全局时间线。
        assertThat(overview.path("timeline").path("eventCount").asLong()).isZero();
        assertThat(overview.path("timeline").path("latestOccurredAt").isNull()).isTrue();
        assertThat(overview.path("timeline").path("drillPath").asText()).isEqualTo("/timeline");

        // 数据来源图例与说明由服务端提供，避免前端硬编码假数据。
        assertThat(overview.path("dataSourceLegend").size()).isEqualTo(5);
        assertThat(overview.path("notes").path("store").asText()).contains("可卖库存");
        assertThat(overview.path("notes").path("pendingRefunds").asText()).contains("供应商待退");

        // 五个演示角色都只能读取同一份真实总览（各自只读范围内的事实一致）。
        for (String operator : OPERATORS) {
            JsonNode roleView = overview(operator);
            assertThat(roleView.path("store").path("status").asText()).isEqualTo("OUT_OF_STOCK");
            assertThat(roleView.path("store").path("sellableStock").asInt()).isZero();
            assertThat(roleView.path("purchaseOrders").path("totalOrders").asInt()).isZero();
            assertThat(roleView.path("pendingDiscrepancies").path("count").asInt()).isZero();
            assertThat(roleView.path("pendingRefunds").path("outstandingAmount").asText()).isEqualTo("0.00");
        }
    }

    @Test
    @Order(2)
    void overview_values_follow_the_real_mainline_from_out_of_stock_to_closed() {
        // 以图找货只产生 AI 候选与审计事件，不改变任何业务事实。
        ResponseEntity<String> search = postMultipart("/api/ai/image-search", "op-purchaser", "image",
                "main-cup.jpg", "image/jpeg", classpathBytes("/static/images/1688/962583634459.jpg"));
        assertThat(search.getStatusCode()).as("以图找货：%s", search.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(json(search).path("skus").get(0).path("skuCode").asText()).isEqualTo(MAIN_SKU);
        JsonNode afterSearch = overview("op-owner");
        assertThat(afterSearch.path("purchaseOrders").path("totalOrders").asInt()).isZero();
        assertThat(afterSearch.path("store").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(afterSearch.path("timeline").path("eventCount").asLong()).isEqualTo(1);

        assertThat(confirmSource(MAIN_SKU, MAIN_OFFER).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode created = newOrder(MAIN_SKU, MAIN_OFFER, 100, 50, 50);
        assertThat(created.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        long lineId = created.path("lines").get(0).path("lineId").asLong();

        // 创建采购单：阶段待模拟下单；金额 ¥1,380.00、数量 100；无在途/差异/待退；店铺仍断货。
        JsonNode overview = overview("op-owner");
        JsonNode orders = overview.path("purchaseOrders");
        assertThat(orders.path("totalOrders").asInt()).isEqualTo(1);
        assertThat(orders.path("openOrders").asInt()).isEqualTo(1);
        assertThat(orders.path("closedOrders").asInt()).isZero();
        assertThat(orders.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(orders.path("totalQuantity").asInt()).isEqualTo(100);
        JsonNode simulatedStage = stageBucket(overview, "PENDING_SIMULATED_ORDER");
        assertThat(simulatedStage.path("orderCount").asInt()).isEqualTo(1);
        assertThat(simulatedStage.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(simulatedStage.path("totalQuantity").asInt()).isEqualTo(100);
        assertThat(simulatedStage.path("purchaseOrderIds").get(0).asText()).isEqualTo("PO-0001");
        JsonNode orderItem = orders.path("orders").get(0);
        assertThat(orderItem.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(orderItem.path("stageCode").asText()).isEqualTo("PENDING_SIMULATED_ORDER");
        assertThat(orderItem.path("platformPaidQuantity").asInt()).isZero();
        assertThat(orderItem.path("supplierDeclaredShippedQuantity").asInt()).isZero();
        assertThat(orderItem.path("inTransitQuantity").asInt()).isZero();
        assertThat(orderItem.path("drillPath").asText()).isEqualTo("/purchase-orders/PO-0001");
        assertThat(overview.path("store").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(overview.path("store").path("sellableStock").asInt()).isZero();
        assertThat(overview.path("inTransit").path("totalQuantity").asInt()).isZero();
        assertThat(overview.path("pendingDiscrepancies").path("count").asInt()).isZero();
        assertThat(overview.path("pendingRefunds").path("outstandingAmount").asText()).isEqualTo("0.00");
        assertThat(stageBucket(overview, "PENDING_ORDER_PULL").path("orderCount").asInt()).isZero();

        // 模拟下单：生成待拉取平台订单，不产生预付款、不可发货；阶段进入待拉取订单。
        assertThat(send(HttpMethod.POST, ORDERS_PATH + "/PO-0001/simulate-order", "op-purchaser", null,
                "{}").getStatusCode()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        assertThat(stageBucket(overview, "PENDING_ORDER_PULL").path("orderCount").asInt()).isEqualTo(1);
        assertThat(stageBucket(overview, "PENDING_SIMULATED_ORDER").path("orderCount").asInt()).isZero();
        assertThat(overview.path("inTransit").path("totalQuantity").asInt()).isZero();

        // 订单拉取：预付款 ¥1,380.00（模拟），阶段待发货；总览仍无在途。
        assertThat(send(HttpMethod.POST, ORDERS_PATH + "/PO-0001/pull-order", "op-purchaser", null,
                "{}").getStatusCode()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        assertThat(stageBucket(overview, "PENDING_SHIPMENT").path("orderCount").asInt()).isEqualTo(1);
        assertThat(overview.path("inTransit").path("totalQuantity").asInt()).isZero();
        assertThat(overview.path("purchaseOrders").path("orders").get(0).path("platformPaidQuantity").asInt())
                .isEqualTo(100);
        assertThat(overview.path("pendingRefunds").path("outstandingAmount").asText()).isEqualTo("0.00");

        // 两批发货：深圳 48 + 义乌 47 → 在途 95、阶段履约中；批次可直接下钻。
        String szBatch = shipAndGetBatch("PO-0001", lineId, "WH-SZ", 48);
        assertThat(szBatch).isEqualTo("SHIP-0001");
        overview = overview("op-owner");
        assertThat(overview.path("inTransit").path("totalQuantity").asInt()).isEqualTo(48);
        assertThat(overview.path("inTransit").path("orderCount").asInt()).isEqualTo(1);
        assertThat(overview.path("inTransit").path("batchCount").asInt()).isEqualTo(1);
        assertThat(stageBucket(overview, "PERFORMANCE_IN_PROGRESS").path("orderCount").asInt()).isEqualTo(1);
        JsonNode transitItem = overview.path("inTransit").path("items").get(0);
        assertThat(transitItem.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(transitItem.path("shipmentBatchId").asText()).isEqualTo("SHIP-0001");
        assertThat(transitItem.path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(transitItem.path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(transitItem.path("inTransitQuantity").asInt()).isEqualTo(48);
        assertThat(transitItem.path("drillPath").asText())
                .isEqualTo("/purchase-orders/PO-0001#batch-SHIP-0001");
        String ywBatch = shipAndGetBatch("PO-0001", lineId, "WH-YW", 47);
        assertThat(ywBatch).isEqualTo("SHIP-0002");
        overview = overview("op-owner");
        assertThat(overview.path("inTransit").path("totalQuantity").asInt()).isEqualTo(95);
        assertThat(overview.path("inTransit").path("batchCount").asInt()).isEqualTo(2);
        orderItem = overview.path("purchaseOrders").path("orders").get(0);
        assertThat(orderItem.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(orderItem.path("inTransitQuantity").asInt()).isEqualTo(95);
        assertThat(orderItem.path("warehouseReceivedQuantity").asInt()).isZero();

        // 两批实收 48/47：在途归零、仓库实收 95；仍无差异、仍断货。
        assertThat(receive(szBatch, "WH-SZ", 48).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(receive(ywBatch, "WH-YW", 47).getStatusCode()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        assertThat(overview.path("inTransit").path("totalQuantity").asInt()).isZero();
        assertThat(overview.path("inTransit").path("batchCount").asInt()).isZero();
        assertThat(overview.path("inTransit").path("items").size()).isZero();
        orderItem = overview.path("purchaseOrders").path("orders").get(0);
        assertThat(orderItem.path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(orderItem.path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(orderItem.path("listedSellableQuantity").asInt()).isZero();
        assertThat(overview.path("pendingDiscrepancies").path("count").asInt()).isZero();
        assertThat(overview.path("store").path("status").asText()).isEqualTo("OUT_OF_STOCK");

        // 验收 46+2 与 47：自动生成待处理破损差异 2（¥27.60）；未上架前店铺仍断货。
        assertThat(accept(szBatch, "WH-SZ", 46, 2).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accept(ywBatch, "WH-YW", 47, 0).getStatusCode()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        JsonNode discrepancies = overview.path("pendingDiscrepancies");
        assertThat(discrepancies.path("count").asInt()).isEqualTo(1);
        assertThat(discrepancies.path("totalQuantity").asInt()).isEqualTo(2);
        assertThat(discrepancies.path("totalAmount").asText()).isEqualTo("27.60");
        JsonNode diffItem = discrepancies.path("items").get(0);
        assertThat(diffItem.path("discrepancyId").asText()).isEqualTo("DIFF-0001");
        assertThat(diffItem.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(diffItem.path("discrepancyType").asText()).isEqualTo("DAMAGED");
        assertThat(diffItem.path("typeLabel").asText()).isEqualTo("到货破损");
        assertThat(diffItem.path("quantity").asInt()).isEqualTo(2);
        assertThat(diffItem.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(diffItem.path("amount").asText()).isEqualTo("27.60");
        assertThat(diffItem.path("amountBasis").asText()).contains("2 个 × ¥13.80");
        assertThat(diffItem.path("drillPath").asText())
                .isEqualTo("/purchase-orders/PO-0001#discrepancy-DIFF-0001");
        assertThat(stageBucket(overview, "PENDING_DISCREPANCY").path("orderCount").asInt()).isEqualTo(1);
        assertThat(overview.path("store").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(overview.path("store").path("sellableStock").asInt()).isZero();
        assertThat(overview.path("purchaseOrders").path("orders").get(0).path("acceptedCost").asText())
                .isEqualTo("1283.40");

        // 两批上架：可卖 46 → 93，店铺恢复在售；差异仍待处理，阶段仍待处理差异。
        assertThat(listBatch(szBatch, "WH-SZ", 46).getStatusCode()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        assertThat(overview.path("store").path("status").asText()).isEqualTo("ON_SALE");
        assertThat(overview.path("store").path("statusLabel").asText()).isEqualTo("在售");
        assertThat(overview.path("store").path("sellableStock").asInt()).isEqualTo(46);
        assertThat(overview.path("store").path("outOfStockDays").asInt()).isZero();
        assertThat(overview.path("store").path("outOfStockSkuCount").asInt()).isZero();
        assertThat(overview.path("store").path("onSaleSkuCount").asInt()).isEqualTo(1);
        assertThat(overview.path("store").path("outOfStockItems").size()).isZero();
        assertThat(overview.path("purchaseOrders").path("orders").get(0).path("listedSellableQuantity").asInt())
                .isEqualTo(46);
        assertThat(stageBucket(overview, "PENDING_DISCREPANCY").path("orderCount").asInt()).isEqualTo(1);
        assertThat(listBatch(ywBatch, "WH-YW", 47).getStatusCode()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        assertThat(overview.path("store").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(overview.path("purchaseOrders").path("orders").get(0).path("listedSellableQuantity").asInt())
                .isEqualTo(93);

        // 未发差异 5：待处理差异 2 条 7 个 ¥96.60；尚无供应商待退。
        assertThat(createShort("PO-0001", lineId, 5).getStatusCode()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        discrepancies = overview.path("pendingDiscrepancies");
        assertThat(discrepancies.path("count").asInt()).isEqualTo(2);
        assertThat(discrepancies.path("totalQuantity").asInt()).isEqualTo(7);
        assertThat(discrepancies.path("totalAmount").asText()).isEqualTo("96.60");
        JsonNode shortItem = list(discrepancies.path("items")).stream()
                .filter(item -> "DIFF-0002".equals(item.path("discrepancyId").asText()))
                .findFirst().orElseThrow();
        assertThat(shortItem.path("discrepancyType").asText()).isEqualTo("SHORT");
        assertThat(shortItem.path("quantity").asInt()).isEqualTo(5);
        assertThat(shortItem.path("amount").asText()).isEqualTo("69.00");
        assertThat(overview.path("pendingRefunds").path("orderCount").asInt()).isZero();
        assertThat(overview.path("purchaseOrders").path("orders").get(0).path("cancelledUnshippedQuantity").asInt())
                .isZero();

        // 处理破损差异 2（退款、不补发）：待处理剩未发 5，待退款 27.60（2 个），尚未到账。
        assertThat(process("PO-0001", "DIFF-0001").getStatusCode()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        assertThat(overview.path("pendingDiscrepancies").path("count").asInt()).isEqualTo(1);
        assertThat(overview.path("pendingDiscrepancies").path("totalAmount").asText()).isEqualTo("69.00");
        JsonNode refunds = overview.path("pendingRefunds");
        assertThat(refunds.path("orderCount").asInt()).isEqualTo(1);
        assertThat(refunds.path("outstandingAmount").asText()).isEqualTo("27.60");
        assertThat(refunds.path("outstandingQuantity").asInt()).isEqualTo(2);
        assertThat(refunds.path("processedRefundAmount").asText()).isEqualTo("27.60");
        assertThat(refunds.path("refundArrivedAmount").asText()).isEqualTo("0.00");
        JsonNode refundItem = refunds.path("items").get(0);
        assertThat(refundItem.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(refundItem.path("outstandingAmount").asText()).isEqualTo("27.60");
        assertThat(refundItem.path("outstandingQuantity").asInt()).isEqualTo(2);
        assertThat(refundItem.path("refundStatus").asText()).isEqualTo("PENDING_ARRIVAL");
        assertThat(refundItem.path("financePath").asText()).isEqualTo("/finance");
        assertThat(stageBucket(overview, "PENDING_DISCREPANCY").path("orderCount").asInt()).isEqualTo(1);

        // 处理未发差异 5：待处理 0，已取消未发 5，待退 96.60（7 个），阶段待退款到账。
        assertThat(process("PO-0001", "DIFF-0002").getStatusCode()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        assertThat(overview.path("pendingDiscrepancies").path("count").asInt()).isZero();
        assertThat(overview.path("pendingDiscrepancies").path("totalAmount").asText()).isEqualTo("0.00");
        refunds = overview.path("pendingRefunds");
        assertThat(refunds.path("outstandingAmount").asText()).isEqualTo("96.60");
        assertThat(refunds.path("outstandingQuantity").asInt()).isEqualTo(7);
        assertThat(refunds.path("processedRefundAmount").asText()).isEqualTo("96.60");
        assertThat(stageBucket(overview, "PENDING_REFUND_ARRIVAL").path("orderCount").asInt()).isEqualTo(1);
        orderItem = overview.path("purchaseOrders").path("orders").get(0);
        assertThat(orderItem.path("cancelledUnshippedQuantity").asInt()).isEqualTo(5);
        assertThat(orderItem.path("settledQuantity").asInt()).isZero();
        assertThat(orderItem.path("closed").asBoolean()).isFalse();

        // 财务确认退款到账 ¥96.60：待退款归零，采购单自动关闭，总览最终金额与数量精确一致。
        ResponseEntity<String> confirmed = confirmRefund("op-finance", "PO-0001", "{}");
        assertThat(confirmed.getStatusCode()).as("确认退款到账：%s", confirmed.getBody()).isEqualTo(HttpStatus.OK);
        overview = overview("op-owner");
        refunds = overview.path("pendingRefunds");
        assertThat(refunds.path("orderCount").asInt()).isZero();
        assertThat(refunds.path("outstandingAmount").asText()).isEqualTo("0.00");
        assertThat(refunds.path("outstandingQuantity").asInt()).isZero();
        assertThat(refunds.path("processedRefundAmount").asText()).isEqualTo("96.60");
        assertThat(refunds.path("refundArrivedAmount").asText()).isEqualTo("96.60");
        assertThat(overview.path("pendingDiscrepancies").path("count").asInt()).isZero();
        assertThat(overview.path("store").path("status").asText()).isEqualTo("ON_SALE");
        assertThat(overview.path("store").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(overview.path("purchaseOrders").path("closedOrders").asInt()).isEqualTo(1);
        assertThat(overview.path("purchaseOrders").path("openOrders").asInt()).isZero();
        JsonNode closedStage = stageBucket(overview, "CLOSED");
        assertThat(closedStage.path("orderCount").asInt()).isEqualTo(1);
        assertThat(closedStage.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(closedStage.path("purchaseOrderIds").get(0).asText()).isEqualTo("PO-0001");
        JsonNode finalOrder = overview.path("purchaseOrders").path("orders").get(0);
        assertThat(finalOrder.path("stageCode").asText()).isEqualTo("CLOSED");
        assertThat(finalOrder.path("stageLabel").asText()).isEqualTo("已关闭");
        assertThat(finalOrder.path("closed").asBoolean()).isTrue();
        assertThat(finalOrder.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(finalOrder.path("totalQuantity").asInt()).isEqualTo(100);
        assertThat(finalOrder.path("platformPaidQuantity").asInt()).isEqualTo(100);
        assertThat(finalOrder.path("supplierDeclaredShippedQuantity").asInt()).isEqualTo(95);
        assertThat(finalOrder.path("inTransitQuantity").asInt()).isZero();
        assertThat(finalOrder.path("warehouseReceivedQuantity").asInt()).isEqualTo(95);
        assertThat(finalOrder.path("acceptedQualifiedQuantity").asInt()).isEqualTo(93);
        assertThat(finalOrder.path("listedSellableQuantity").asInt()).isEqualTo(93);
        assertThat(finalOrder.path("defectiveQuantity").asInt()).isEqualTo(2);
        assertThat(finalOrder.path("cancelledUnshippedQuantity").asInt()).isEqualTo(5);
        assertThat(finalOrder.path("settledQuantity").asInt()).isEqualTo(7);
        assertThat(finalOrder.path("pendingDiscrepancyCount").asInt()).isZero();
        assertThat(finalOrder.path("acceptedCost").asText()).isEqualTo("1283.40");
        assertThat(finalOrder.path("supplierPendingRefund").asText()).isEqualTo("96.60");
        assertThat(finalOrder.path("refundArrivedAmount").asText()).isEqualTo("96.60");
        assertThat(finalOrder.path("supplierRefundOutstandingAmount").asText()).isEqualTo("0.00");
        assertThat(overview.path("timeline").path("eventCount").asLong()).isGreaterThanOrEqualTo(20);
        assertThat(overview.path("timeline").path("latestOccurredAt").asText()).isNotBlank();

        // 五个角色看到同一份最终总览事实。
        for (String operator : OPERATORS) {
            JsonNode roleView = overview(operator);
            assertThat(roleView.path("purchaseOrders").path("closedOrders").asInt()).isEqualTo(1);
            assertThat(roleView.path("store").path("sellableStock").asInt()).isEqualTo(93);
            assertThat(roleView.path("pendingRefunds").path("outstandingAmount").asText()).isEqualTo("0.00");
        }
    }

    @Test
    @Order(3)
    void purchase_order_timeline_and_global_timeline_share_the_same_audit_events_and_cover_the_full_mainline() {
        JsonNode timeline = orderTimeline("PO-0001", "op-owner", Map.of("size", "100"));
        assertThat(timeline.path("scope").asText()).isEqualTo("PURCHASE_ORDER");
        assertThat(timeline.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(timeline.path("total").asLong()).isEqualTo(20);
        assertThat(timeline.path("totalPages").asInt()).isEqualTo(1);
        assertThat(timeline.path("notes").toString()).contains("同一组审计事件");

        List<JsonNode> events = list(timeline.path("items"));
        assertThat(events).hasSize(20);
        // 时间线按 occurred_at + event_id 升序阅读，事件 ID 严格递增。
        for (int index = 1; index < events.size(); index += 1) {
            assertThat(events.get(index).path("id").asLong())
                    .isGreaterThan(events.get(index - 1).path("id").asLong());
            assertThat(events.get(index).path("occurredAt").asText())
                    .isGreaterThanOrEqualTo(events.get(index - 1).path("occurredAt").asText());
        }

        // 主线全部关键事件出现且次数与真实动作一致（两个发货批次、两批实收、两批验收、两批上架、两类差异）。
        Map<String, Integer> expectedCounts = new java.util.LinkedHashMap<>();
        expectedCounts.put("AI_IMAGE_SEARCH", 1);
        expectedCounts.put("SOURCE_CONFIRMED", 1);
        expectedCounts.put("PURCHASE_ORDER_CREATED", 1);
        expectedCounts.put("SIMULATED_PLATFORM_ORDER_PLACED", 1);
        expectedCounts.put("SIMULATED_PLATFORM_ORDER_PULLED", 1);
        expectedCounts.put("SIMULATED_SUPPLIER_SHIPMENT_DECLARED", 2);
        expectedCounts.put("WAREHOUSE_RECEIPT_CONFIRMED", 2);
        expectedCounts.put("WAREHOUSE_ACCEPTANCE_RECORDED", 2);
        expectedCounts.put("DAMAGED_DISCREPANCY_CREATED", 1);
        expectedCounts.put("WAREHOUSE_LISTING_RECORDED", 2);
        expectedCounts.put("STORE_INVENTORY_RECOVERED", 1);
        expectedCounts.put("SHORT_DISCREPANCY_CREATED", 1);
        expectedCounts.put("DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED", 2);
        expectedCounts.put("SUPPLIER_REFUND_ARRIVAL_CONFIRMED", 1);
        expectedCounts.put("PURCHASE_ORDER_CLOSED", 1);
        expectedCounts.forEach((action, count) -> assertThat(eventsByAction(timeline, action))
                .as("主线动作 %s 的事件数", action).hasSize(count));
        assertThat(events).hasSize(expectedCounts.values().stream().mapToInt(Integer::intValue).sum());

        // 每个事件都展示操作人、角色、时间、对象、关键数量与来源；有金额时必有金额依据。
        for (JsonNode event : events) {
            JsonNode operator = event.path("operator");
            assertThat(operator.path("id").asText()).as("操作人 ID：%s", event).isNotBlank();
            assertThat(operator.path("name").asText()).as("操作人姓名：%s", event).isNotBlank();
            assertThat(operator.path("role").asText()).as("角色代码：%s", event).isNotBlank();
            assertThat(operator.path("roleLabel").asText()).as("角色名称：%s", event).isNotBlank();
            assertThat(event.path("occurredAt").asText()).matches("\\d{4}-\\d{2}-\\d{2}T.*\\+08:00");
            assertThat(event.path("action").asText()).isNotBlank();
            assertThat(event.path("actionLabel").asText()).isNotBlank();
            assertThat(event.path("category").asText()).isNotBlank();
            assertThat(event.path("categoryLabel").asText()).isNotBlank();
            assertThat(event.path("objectType").asText()).isNotBlank();
            assertThat(event.path("objectId").asText()).isNotBlank();
            assertThat(event.path("objectLabel").asText()).isNotBlank();
            assertThat(event.path("summary").asText()).matches("(?s).*[\\u4e00-\\u9fa5].*");
            assertThat(event.path("source").asText()).isNotBlank();
            assertThat(event.path("sourceLabel").asText()).isNotBlank();
            assertThat(event.path("details").isObject()).isTrue();
            assertThat(event.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
            assertThat(event.path("drillPath").asText()).isNotBlank();
            assertThat(list(event.path("quantities"))).as("关键数量：%s", event).isNotEmpty();
            for (JsonNode quantity : event.path("quantities")) {
                assertThat(quantity.path("label").asText()).isNotBlank();
                assertThat(quantity.path("value").asText()).isNotBlank();
                assertThat(quantity.path("unit").asText()).isNotBlank();
            }
            for (JsonNode source : event.path("sources")) {
                assertThat(source.path("label").asText()).isNotBlank();
                assertThat(source.path("value").asText()).isNotBlank();
            }
            if (!event.path("amount").isNull()) {
                assertThat(event.path("amount").asText()).matches("\\d+\\.\\d{2}");
                assertThat(event.path("amountLabel").asText()).isNotBlank();
                assertThat(event.path("amountBasis").asText()).isNotBlank();
            }
        }

        // 以图找货及候选来源：AI 建议、候选内部 SKU/货源、候选货源真实链接与列表价，人工确认前不自动采用。
        JsonNode aiSearch = eventByAction(timeline, "AI_IMAGE_SEARCH");
        assertThat(aiSearch.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(aiSearch.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(aiSearch.path("source").asText()).isEqualTo("AI_SUGGESTION");
        assertThat(aiSearch.path("sourceLabel").asText()).isEqualTo("AI 建议");
        assertThat(aiSearch.path("category").asText()).isEqualTo("AI_SOURCING");
        assertThat(aiSearch.path("objectType").asText()).isEqualTo("IMAGE_UPLOAD");
        assertThat(aiSearch.path("skuCode").asText()).isEqualTo(MAIN_SKU);
        assertThat(quantity(aiSearch, "候选内部 SKU")).isEqualTo("5");
        assertThat(quantity(aiSearch, "候选 1688 货源")).isEqualTo("5");
        assertThat(aiSearch.path("amount").asText()).isEqualTo("13.80");
        assertThat(aiSearch.path("amountBasis").asText()).contains("列表展示价");
        assertThat(hasSourceUrl(aiSearch, "https://detail.1688.com/offer/962583634459.html")).isTrue();
        assertThat(aiSearch.path("details").path("candidateOffers").size()).isEqualTo(5);
        assertThat(aiSearch.path("details").path("candidateOffers").get(0).path("offerId").asText())
                .isEqualTo(MAIN_OFFER);
        assertThat(aiSearch.path("details").path("candidateOffers").get(0).path("sourceUrl").asText())
                .isEqualTo("https://detail.1688.com/offer/962583634459.html");
        assertThat(aiSearch.path("details").path("candidateSkus").get(0).path("skuCode").asText())
                .isEqualTo(MAIN_SKU);

        // 货源确认：采购人工确认，记录货源、供应商、真实链接与列表价（不自动选中）。
        JsonNode confirmed = eventByAction(timeline, "SOURCE_CONFIRMED");
        assertThat(confirmed.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(confirmed.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(confirmed.path("source").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(confirmed.path("objectType").asText()).isEqualTo("INTERNAL_SKU");
        assertThat(confirmed.path("objectId").asText()).isEqualTo(MAIN_SKU);
        assertThat(confirmed.path("skuCode").asText()).isEqualTo(MAIN_SKU);
        assertThat(confirmed.path("amount").asText()).isEqualTo("13.80");
        assertThat(confirmed.path("amountBasis").asText()).contains("1688");
        assertThat(hasSourceUrl(confirmed, "https://detail.1688.com/offer/962583634459.html")).isTrue();
        assertThat(hasSourceValue(confirmed, "永康市璟航工贸有限公司")).isTrue();
        assertThat(quantity(confirmed, "所选货源")).isEqualTo("1");
        assertThat(confirmed.path("drillPath").asText()).isEqualTo("/sourcing?sku=" + MAIN_SKU);

        // 采购单创建：下单 100 个、冻结总额 ¥1,380.00，来源快照与冻结单价依据可见。
        JsonNode created = eventByAction(timeline, "PURCHASE_ORDER_CREATED");
        assertThat(created.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(created.path("objectType").asText()).isEqualTo("PURCHASE_ORDER");
        assertThat(created.path("objectId").asText()).isEqualTo("PO-0001");
        assertThat(created.path("source").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(created.path("amount").asText()).isEqualTo("1380.00");
        assertThat(created.path("amountBasis").asText()).contains("冻结单价");
        assertThat(quantity(created, "下单合计")).isEqualTo("100");
        assertThat(quantity(created, "采购行")).isEqualTo("1");
        assertThat(hasSourceUrl(created, "https://detail.1688.com/offer/962583634459.html")).isTrue();
        assertThat(hasSourceValue(created, "1688-public-seo-2026-12-29")).isTrue();
        assertThat(created.path("drillPath").asText()).isEqualTo("/purchase-orders/PO-0001");

        // 模拟下单与订单拉取：模拟平台动作、金额/数量、预付款编号与来源。
        JsonNode placed = eventByAction(timeline, "SIMULATED_PLATFORM_ORDER_PLACED");
        assertThat(placed.path("simulated").asBoolean()).isTrue();
        assertThat(placed.path("simulationLabel").asText()).isEqualTo("模拟");
        assertThat(placed.path("source").asText()).isEqualTo("SIMULATED_PLATFORM_ACTION");
        assertThat(placed.path("amount").asText()).isEqualTo("1380.00");
        assertThat(quantity(placed, "平台订单数量")).isEqualTo("100");
        assertThat(placed.path("details").path("realTransaction").asBoolean()).isFalse();
        JsonNode pulled = eventByAction(timeline, "SIMULATED_PLATFORM_ORDER_PULLED");
        assertThat(pulled.path("simulated").asBoolean()).isTrue();
        assertThat(pulled.path("source").asText()).isEqualTo("SIMULATED_PLATFORM_ACTION");
        assertThat(pulled.path("amount").asText()).isEqualTo("1380.00");
        assertThat(pulled.path("amountBasis").asText()).contains("预付款");
        assertThat(quantity(pulled, "平台已付数量")).isEqualTo("100");
        assertThat(hasSourceValue(pulled, "PREPAY-PO-0001")).isTrue();

        // 两批发货：48 / 47，模拟平台动作，记录声明发货、仓配余量与未发余量。
        List<JsonNode> shipments = eventsByAction(timeline, "SIMULATED_SUPPLIER_SHIPMENT_DECLARED");
        assertThat(quantity(shipments.get(0), "供应商声明发货量")).isEqualTo("48");
        assertThat(quantity(shipments.get(0), "仓配余量")).isEqualTo("2");
        assertThat(quantity(shipments.get(0), "未发余量")).isEqualTo("52");
        assertThat(quantity(shipments.get(1), "供应商声明发货量")).isEqualTo("47");
        assertThat(quantity(shipments.get(1), "仓配余量")).isEqualTo("3");
        assertThat(quantity(shipments.get(1), "未发余量")).isEqualTo("5");
        for (JsonNode shipment : shipments) {
            assertThat(shipment.path("source").asText()).isEqualTo("SIMULATED_PLATFORM_ACTION");
            assertThat(shipment.path("simulated").asBoolean()).isTrue();
            assertThat(shipment.path("details").path("realLogistics").asBoolean()).isFalse();
            assertThat(hasSourceValue(shipment, "模拟物流")).isTrue();
        }

        // 两批实收：仓库吴仓管，48 / 47，对象为发货批次。
        List<JsonNode> receipts = eventsByAction(timeline, "WAREHOUSE_RECEIPT_CONFIRMED");
        assertThat(quantity(receipts.get(0), "本次实收")).isEqualTo("48");
        assertThat(quantity(receipts.get(1), "本次实收")).isEqualTo("47");
        assertThat(quantity(receipts.get(0), "批次累计实收")).isEqualTo("48");
        assertThat(receipts.get(0).path("operator").path("name").asText()).isEqualTo("吴仓管");
        assertThat(receipts.get(0).path("operator").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(receipts.get(0).path("objectType").asText()).isEqualTo("SHIPMENT_BATCH");
        assertThat(receipts.get(0).path("objectId").asText()).isEqualTo("SHIP-0001");
        assertThat(receipts.get(1).path("objectId").asText()).isEqualTo("SHIP-0002");
        assertThat(receipts.get(0).path("source").asText()).isEqualTo("WAREHOUSE_ACTION");

        // 两批验收：46 合格 + 2 残次（成本增量 ¥634.80）与 47 合格（成本增量 ¥648.60）。
        List<JsonNode> acceptances = eventsByAction(timeline, "WAREHOUSE_ACCEPTANCE_RECORDED");
        assertThat(quantity(acceptances.get(0), "验收合格")).isEqualTo("46");
        assertThat(quantity(acceptances.get(0), "残次")).isEqualTo("2");
        assertThat(acceptances.get(0).path("amount").asText()).isEqualTo("634.80");
        assertThat(acceptances.get(0).path("amountBasis").asText()).contains("验收合格量");
        assertThat(quantity(acceptances.get(1), "验收合格")).isEqualTo("47");
        assertThat(quantity(acceptances.get(1), "残次")).isEqualTo("0");
        assertThat(acceptances.get(1).path("amount").asText()).isEqualTo("648.60");
        assertThat(acceptances.get(0).path("source").asText()).isEqualTo("WAREHOUSE_ACCEPTANCE_ACTION");
        assertThat(acceptances.get(0).path("operator").path("role").asText()).isEqualTo("WAREHOUSE");

        // 破损差异由验收自动生成：2 个 × ¥13.80 = ¥27.60，待处理。
        JsonNode damaged = eventByAction(timeline, "DAMAGED_DISCREPANCY_CREATED");
        assertThat(damaged.path("objectType").asText()).isEqualTo("DISCREPANCY_ITEM");
        assertThat(damaged.path("objectId").asText()).isEqualTo("DIFF-0001");
        assertThat(damaged.path("amount").asText()).isEqualTo("27.60");
        assertThat(damaged.path("amountBasis").asText()).contains("2 个 × ¥13.80");
        assertThat(quantity(damaged, "差异数量")).isEqualTo("2");

        // 两批上架 46 / 47：记录上架数量与全仓可卖变化；店铺恢复为独立主线事件。
        List<JsonNode> listings = eventsByAction(timeline, "WAREHOUSE_LISTING_RECORDED");
        assertThat(quantity(listings.get(0), "本次上架")).isEqualTo("46");
        assertThat(quantity(listings.get(0), "全仓可卖")).isEqualTo("46");
        assertThat(quantity(listings.get(1), "本次上架")).isEqualTo("47");
        assertThat(quantity(listings.get(1), "全仓可卖")).isEqualTo("93");
        assertThat(listings.get(0).path("source").asText()).isEqualTo("WAREHOUSE_LISTING_ACTION");
        JsonNode recovered = eventByAction(timeline, "STORE_INVENTORY_RECOVERED");
        assertThat(recovered.path("objectType").asText()).isEqualTo("STORE");
        assertThat(recovered.path("objectId").asText()).isEqualTo("STORE-0001");
        assertThat(recovered.path("operator").path("name").asText()).isEqualTo("吴仓管");
        assertThat(recovered.path("operator").path("role").asText()).isEqualTo("WAREHOUSE");
        assertThat(quantity(recovered, "恢复前可卖")).isEqualTo("0");
        assertThat(quantity(recovered, "恢复后可卖")).isEqualTo("46");
        assertThat(recovered.path("source").asText()).isEqualTo("WAREHOUSE_LISTING_ACTION");
        assertThat(recovered.path("summary").asText()).contains("断货变为在售");
        assertThat(recovered.path("drillPath").asText()).isEqualTo("/store");

        // 未发差异创建：5 个 × ¥13.80 = ¥69.00，待处理预占。
        JsonNode shortCreated = eventByAction(timeline, "SHORT_DISCREPANCY_CREATED");
        assertThat(shortCreated.path("objectId").asText()).isEqualTo("DIFF-0002");
        assertThat(shortCreated.path("source").asText()).isEqualTo("PURCHASER_DISCREPANCY_ACTION");
        assertThat(shortCreated.path("amount").asText()).isEqualTo("69.00");
        assertThat(quantity(shortCreated, "未发差异数量")).isEqualTo("5");
        assertThat(quantity(shortCreated, "待处理预占")).isEqualTo("5");

        // 两类差异处理为退款、不补发：27.60 与 69.00，合计待退 96.60。
        List<JsonNode> processed = eventsByAction(timeline,
                "DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED");
        assertThat(processed.stream().map(item -> item.path("amount").asText()).toList())
                .containsExactly("27.60", "69.00");
        assertThat(processed.get(0).path("amountBasis").asText()).contains("退款、不补发");
        assertThat(quantity(processed.get(0), "差异数量")).isEqualTo("2");
        assertThat(quantity(processed.get(1), "差异数量")).isEqualTo("5");
        assertThat(processed.get(1).path("summary").asText()).contains("取消");

        // 财务确认退款到账 ¥96.60（7 个）；采购单自动关闭并记录触发动作与最终金额/数量。
        JsonNode refundArrival = eventByAction(timeline, "SUPPLIER_REFUND_ARRIVAL_CONFIRMED");
        assertThat(refundArrival.path("operator").path("name").asText()).isEqualTo("周财务");
        assertThat(refundArrival.path("operator").path("role").asText()).isEqualTo("FINANCE");
        assertThat(refundArrival.path("source").asText()).isEqualTo("FINANCE_REFUND_ACTION");
        assertThat(refundArrival.path("amount").asText()).isEqualTo("96.60");
        assertThat(refundArrival.path("amountBasis").asText()).contains("模拟");
        assertThat(quantity(refundArrival, "退款数量")).isEqualTo("7");
        JsonNode closed = eventByAction(timeline, "PURCHASE_ORDER_CLOSED");
        assertThat(closed.path("operator").path("name").asText()).isEqualTo("周财务");
        assertThat(closed.path("operator").path("role").asText()).isEqualTo("FINANCE");
        assertThat(closed.path("source").asText()).isEqualTo("SERVER_DERIVED");
        assertThat(closed.path("amount").asText()).isEqualTo("1380.00");
        assertThat(quantity(closed, "下单合计")).isEqualTo("100");
        assertThat(quantity(closed, "关闭条件")).isEqualTo("6/6");
        assertThat(closed.path("details").path("triggerAction").asText()).isEqualTo("CONFIRM_REFUND_ARRIVAL");

        // 全局时间线（按采购单过滤）与采购单详情时间线是同一组事件：ID 与顺序完全一致。
        JsonNode globalForOrder = timeline(TIMELINE_PATH, "op-owner",
                Map.of("size", "100", "purchaseOrderId", "PO-0001"));
        assertThat(globalForOrder.path("scope").asText()).isEqualTo("PURCHASE_ORDER");
        assertThat(globalForOrder.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(ids(globalForOrder)).containsExactlyElementsOf(ids(timeline));
        assertThat(globalForOrder.path("total").asLong()).isEqualTo(20);
        // 全局时间线包含采购单时间线全部核心事件；同一张审计事件表，不隐藏核心事实。
        JsonNode global = timeline(TIMELINE_PATH, "op-owner", Map.of("size", "100"));
        assertThat(global.path("scope").asText()).isEqualTo("GLOBAL");
        assertThat(global.path("total").asLong()).isEqualTo(20);
        assertThat(ids(global)).containsAll(ids(timeline));
        assertThat(global.path("notes").toString()).contains("同一张审计事件表");

        // 跨角色一致性：五个角色对同一采购单看到完全相同的 20 条事实（只读范围内）。
        List<JsonNode> ownerEvents = list(timeline.path("items"));
        for (String operator : OPERATORS) {
            JsonNode roleTimeline = orderTimeline("PO-0001", operator, Map.of("size", "100"));
            assertThat(ids(roleTimeline)).as("角色 %s 的采购单时间线事件 ID", operator)
                    .containsExactlyElementsOf(ids(timeline));
            List<JsonNode> roleEvents = list(roleTimeline.path("items"));
            for (int index = 0; index < ownerEvents.size(); index += 1) {
                JsonNode expected = ownerEvents.get(index);
                JsonNode actual = roleEvents.get(index);
                for (String field : List.of("id", "occurredAt", "action", "objectType", "objectId",
                        "summary", "source", "purchaseOrderId")) {
                    assertThat(actual.path(field).asText()).as("角色 %s 事件字段 %s", operator, field)
                            .isEqualTo(expected.path(field).asText());
                }
                assertThat(actual.path("operator")).isEqualTo(expected.path("operator"));
                assertThat(actual.path("details")).isEqualTo(expected.path("details"));
                assertThat(actual.path("quantities")).isEqualTo(expected.path("quantities"));
                assertThat(actual.path("amount").asText()).isEqualTo(expected.path("amount").asText());
                assertThat(actual.path("amountBasis").asText()).isEqualTo(expected.path("amountBasis").asText());
            }
        }

        // 按角色过滤：只显示该角色操作的事件，不修改事件内容；默认仍显示全部核心事实。
        JsonNode warehouseOnly = orderTimeline("PO-0001", "op-owner",
                Map.of("size", "100", "role", "WAREHOUSE"));
        assertThat(warehouseOnly.path("total").asLong()).isEqualTo(8);
        assertThat(warehouseOnly.path("appliedFilters").path("role").asText()).isEqualTo("WAREHOUSE");
        for (JsonNode event : list(warehouseOnly.path("items"))) {
            assertThat(event.path("operator").path("role").asText()).isEqualTo("WAREHOUSE");
        }
        assertThat(ids(warehouseOnly)).isSubsetOf(ids(timeline));
        assertThat(eventsByAction(warehouseOnly, "PURCHASE_ORDER_CLOSED")).isEmpty();

        // 按对象过滤：差异对象 4 条（2 条创建、2 条处理）；采购单对象 7 条（不含仓库/差异子对象）。
        JsonNode discrepancyOnly = orderTimeline("PO-0001", "op-owner",
                Map.of("size", "100", "objectType", "DISCREPANCY_ITEM"));
        assertThat(discrepancyOnly.path("total").asLong()).isEqualTo(4);
        for (JsonNode event : list(discrepancyOnly.path("items"))) {
            assertThat(event.path("objectType").asText()).isEqualTo("DISCREPANCY_ITEM");
        }
        JsonNode purchaseOrderOnly = timeline(TIMELINE_PATH, "op-owner",
                Map.of("size", "100", "objectType", "PURCHASE_ORDER", "objectId", "PO-0001"));
        assertThat(purchaseOrderOnly.path("total").asLong()).isEqualTo(7);
        for (JsonNode event : list(purchaseOrderOnly.path("items"))) {
            assertThat(event.path("objectType").asText()).isEqualTo("PURCHASE_ORDER");
            assertThat(event.path("objectId").asText()).isEqualTo("PO-0001");
        }
        // 过滤结果都是未过滤时间线的子集（过滤不会产生新事实）。
        assertThat(ids(discrepancyOnly)).isSubsetOf(ids(timeline));
        assertThat(ids(purchaseOrderOnly)).isSubsetOf(ids(timeline));

        // 分页：size=5 共 4 页，逐页拼接与完整时间线一致；order=desc 逆序。
        List<Long> paged = new ArrayList<>();
        for (int page = 1; page <= 4; page += 1) {
            JsonNode pageBody = orderTimeline("PO-0001", "op-owner",
                    Map.of("size", "5", "page", String.valueOf(page)));
            assertThat(pageBody.path("total").asLong()).isEqualTo(20);
            assertThat(pageBody.path("totalPages").asInt()).isEqualTo(4);
            paged.addAll(ids(pageBody));
        }
        assertThat(paged).containsExactlyElementsOf(ids(timeline));
        JsonNode descending = orderTimeline("PO-0001", "op-owner", Map.of("size", "100", "order", "desc"));
        List<Long> reversed = new ArrayList<>(ids(timeline));
        java.util.Collections.reverse(reversed);
        assertThat(ids(descending)).containsExactlyElementsOf(reversed);

        // 刷新/重复请求保持同一状态与同一时间线。
        JsonNode repeated = orderTimeline("PO-0001", "op-owner", Map.of("size", "100"));
        assertThat(ids(repeated)).containsExactlyElementsOf(ids(timeline));
        assertThat(repeated.path("items")).isEqualTo(timeline.path("items"));

        // 参数与资源错误契约：非法角色/排序/分页 422；未知采购单 404。
        assertError(get(TIMELINE_PATH, "op-owner", Map.of("role", "HACKER")),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_PARAMETER");
        assertError(get(TIMELINE_PATH, "op-owner", Map.of("order", "random")),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_PARAMETER");
        assertError(get(TIMELINE_PATH, "op-owner", Map.of("page", "0")),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_PARAMETER");
        assertError(get(TIMELINE_PATH, "op-owner", Map.of("size", "101")),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_PARAMETER");
        assertError(get(ORDERS_PATH + "/PO-9999/timeline", "op-owner", null),
                HttpStatus.NOT_FOUND, "NOT_FOUND", "RESOURCE_NOT_FOUND");
    }

    @Test
    @Order(4)
    void overview_and_timeline_are_read_only_and_stage_summary_drills_into_real_purchase_orders() {
        // 阶段摘要的下钻链接指向真实可用的筛选：已关闭 1 张；不存在的阶段 0 张；非法阶段 422。
        JsonNode closedOrders = json(get(ORDERS_PATH, "op-owner", Map.of("stage", "CLOSED")));
        assertThat(closedOrders.path("total").asLong()).isEqualTo(1);
        assertThat(closedOrders.path("items").size()).isEqualTo(1);
        assertThat(closedOrders.path("items").get(0).path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(closedOrders.path("items").get(0).path("stage").path("code").asText()).isEqualTo("CLOSED");
        JsonNode pendingShipment = json(get(ORDERS_PATH, "op-owner", Map.of("stage", "PENDING_SHIPMENT")));
        assertThat(pendingShipment.path("total").asLong()).isZero();
        assertThat(pendingShipment.path("items").size()).isZero();
        assertError(get(ORDERS_PATH, "op-owner", Map.of("stage", "NOT_A_STAGE")),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_PARAMETER");

        // 总览中的下钻路径都指向真实路由：SKU/店铺/采购单/阶段列表/时间线/差异批次锚点。
        JsonNode overview = overview("op-owner");
        assertThat(overview.path("store").path("drillPath").asText()).isEqualTo("/store");
        assertThat(overview.path("timeline").path("drillPath").asText()).isEqualTo("/timeline");
        assertThat(overview.path("purchaseOrders").path("orders").get(0).path("drillPath").asText())
                .isEqualTo("/purchase-orders/PO-0001");
        assertThat(stageBucket(overview, "CLOSED").path("drillPath").asText())
                .isEqualTo("/purchase-orders?stage=CLOSED");

        // 五个角色均可只读读取总览与时间线（含老板与店铺）。
        for (String operator : OPERATORS) {
            assertThat(get(OVERVIEW_PATH, operator).getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode roleTimeline = timeline(TIMELINE_PATH, operator, Map.of("size", "100"));
            assertThat(roleTimeline.path("total").asLong()).isGreaterThanOrEqualTo(20);
            assertThat(roleTimeline.path("items").size()).isGreaterThan(0);
        }

        // 老板/店铺为只读角色：对总览/时间线发起写请求被授权守卫 403 拒绝并写审计。
        assertError(send(HttpMethod.POST, OVERVIEW_PATH, "op-owner", null, "{}"),
                HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
        assertError(send(HttpMethod.POST, TIMELINE_PATH, "op-store", null, "{}"),
                HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
        // 采购/仓库/财务对只读端点没有写方法：405 而不是半成品写入。
        assertError(send(HttpMethod.POST, OVERVIEW_PATH, "op-purchaser", null, "{}"),
                HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "METHOD_NOT_ALLOWED");
        assertError(send(HttpMethod.POST, TIMELINE_PATH, "op-warehouse", null, "{}"),
                HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "METHOD_NOT_ALLOWED");
        assertError(send(HttpMethod.POST, ORDERS_PATH + "/PO-0001/timeline", "op-finance", null, "{}"),
                HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "METHOD_NOT_ALLOWED");

        // 被拒绝的写请求进入同一审计时间线（可观测、可追溯），但不改变采购单本身的事实。
        JsonNode denied = timeline(TIMELINE_PATH, "op-owner",
                Map.of("size", "100", "action", "PERMISSION_DENIED_WRITE"));
        assertThat(denied.path("total").asLong()).isGreaterThanOrEqualTo(2);
        for (JsonNode event : list(denied.path("items"))) {
            assertThat(event.path("operator").path("role").asText()).isIn("OWNER", "STORE");
            assertThat(event.path("source").asText()).isEqualTo("SERVER_POLICY");
            assertThat(event.path("summary").asText()).contains("只读角色");
        }
        JsonNode orderTimeline = orderTimeline("PO-0001", "op-owner", Map.of("size", "100"));
        assertThat(orderTimeline.path("total").asLong()).isEqualTo(20);
        JsonNode finalOverview = overview("op-owner");
        assertThat(finalOverview.path("purchaseOrders").path("closedOrders").asInt()).isEqualTo(1);
        assertThat(finalOverview.path("store").path("sellableStock").asInt()).isEqualTo(93);
        assertThat(finalOverview.path("pendingRefunds").path("outstandingAmount").asText()).isEqualTo("0.00");
    }
}
