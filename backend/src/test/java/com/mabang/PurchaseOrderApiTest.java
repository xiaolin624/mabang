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
 * T5：采购单创建、起订量与仓库分配校验、货源冻结、权限、审计与独立数量链。
 * 使用独立内存库，避免采购单写入影响 T1–T4 的共享测试数据；全部通过公开 HTTP 接口断言，不直接查库。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t5-order-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class PurchaseOrderApiTest extends ApiTestSupport {

    private static final String ORDERS_PATH = "/api/purchase-orders";
    private static final String MAIN_SKU = "SKU-0001";
    private static final String MAIN_OFFER = "962583634459";

    private ResponseEntity<String> confirmSource(String skuCode, String offerId) {
        return send(HttpMethod.POST, "/api/sourcing/skus/" + skuCode + "/confirm", "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\"}");
    }

    private ResponseEntity<String> create(String operator, String body) {
        return send(HttpMethod.POST, ORDERS_PATH, operator, null, body);
    }

    private ResponseEntity<String> overrideSuggestion(int quantity, String reason) {
        return send(HttpMethod.POST, "/api/replenishment/suggestions/SKU-0001/override", "op-purchaser", null,
                "{\"quantity\":" + quantity + ",\"reason\":\"" + reason + "\"}");
    }

    private String allocations(int shenzhen, int yiwu) {
        return "[{\"warehouseId\":\"WH-SZ\",\"quantity\":" + shenzhen + "},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":" + yiwu + "}]";
    }

    private String mainLine(int quantity, int shenzhen, int yiwu) {
        return "{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER + "\",\"quantity\":"
                + quantity + ",\"allocations\":" + allocations(shenzhen, yiwu) + "}";
    }

    private String mainOrderBody(int quantity, int shenzhen, int yiwu) {
        return "{\"lines\":[" + mainLine(quantity, shenzhen, yiwu) + "]}";
    }

    private String line(String skuCode, String offerId, int quantity, int shenzhen, int yiwu) {
        return "{\"skuCode\":\"" + skuCode + "\",\"offerId\":\"" + offerId + "\",\"quantity\":"
                + quantity + ",\"allocations\":" + allocations(shenzhen, yiwu) + "}";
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

    private JsonNode assertError(ResponseEntity<String> response, HttpStatus status, String category, String code) {
        assertThat(response.getStatusCode()).as("响应体：%s", response.getBody()).isEqualTo(status);
        JsonNode error = json(response);
        assertThat(error.path("category").asText()).as("错误大类：%s", error).isEqualTo(category);
        assertThat(error.path("code").asText()).as("错误代码：%s", error).isEqualTo(code);
        assertThat(error.path("message").asText()).containsPattern("[\\u4e00-\\u9fa5]");
        assertThat(error.path("path").asText()).isEqualTo(ORDERS_PATH);
        return error;
    }

    private void assertInputError(String body, String code) {
        ResponseEntity<String> response = create("op-purchaser", body);
        assertError(response, HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", code);
    }

    private JsonNode orderDetail(String purchaseOrderId, String operator) {
        ResponseEntity<String> response = get(ORDERS_PATH + "/" + purchaseOrderId, operator);
        assertThat(response.getStatusCode()).as("GET 采购单 %s：%s", purchaseOrderId, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode listOrders(String operator, Map<String, String> query) {
        ResponseEntity<String> response = get(ORDERS_PATH, operator, query);
        assertThat(response.getStatusCode()).as("GET 采购单列表：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    @Test
    @Order(1)
    void initial_state_read_access_permissions_and_creation_options_are_available_to_all_roles() {
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            JsonNode page = listOrders(operator, null);
            assertThat(page.path("total").asInt()).isZero();
            assertThat(page.path("items")).isEmpty();
        }

        assertThat(get(ORDERS_PATH + "/PO-9999", "op-owner").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(ORDERS_PATH + "/PO-9999", "op-owner").getBody()).contains("RESOURCE_NOT_FOUND");

        // 参数校验与目录接口保持同一错误契约。
        ResponseEntity<String> badPage = get(ORDERS_PATH, "op-owner", Map.of("page", "0"));
        assertThat(badPage.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(badPage).path("code").asText()).isEqualTo("INVALID_PARAMETER");
        ResponseEntity<String> badSize = get(ORDERS_PATH, "op-owner", Map.of("size", "101"));
        assertThat(badSize.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(badSize).path("code").asText()).isEqualTo("INVALID_PARAMETER");

        ResponseEntity<String> optionsResponse = get(ORDERS_PATH + "/creation-options", "op-owner");
        assertThat(optionsResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode options = json(optionsResponse);
        assertThat(options.path("warehouses")).hasSize(2);
        assertThat(options.path("warehouses").get(0).path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(options.path("warehouses").get(0).path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(options.path("warehouses").get(1).path("warehouseId").asText()).isEqualTo("WH-YW");
        assertThat(options.path("warehouses").get(1).path("warehouseName").asText()).isEqualTo("义乌仓");
        // T3 尚未人工确认货源：创建选项不得自动选中或伪造确认。
        assertThat(options.path("confirmedSources")).isEmpty();
        assertThat(options.path("dataSourceLegend")).hasSize(5);
        assertThat(options.path("notes").path("confirmedSources").asText()).contains("不会自动选择货源");
        assertThat(options.path("notes").path("boundary").asText()).contains("不会创建 1688 平台订单");
        assertThat(options.path("generatedAt").asText()).endsWith("+08:00");

        // /api/me 权限：所有角色可查看采购单，只有采购可创建。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            JsonNode me = json(get("/api/me", operator));
            assertThat(me.path("permissions").toString()).contains("PURCHASE_ORDER_VIEW");
            if ("op-purchaser".equals(operator)) {
                assertThat(me.path("permissions").toString()).contains("PURCHASE_ORDER_CREATE");
            } else {
                assertThat(me.path("permissions").toString()).doesNotContain("PURCHASE_ORDER_CREATE");
            }
        }

        // 尚未创建采购单：已采购未验收入库 0、建议 100。
        JsonNode suggestion = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        assertThat(suggestion.path("inputs").path("incomingNotAccepted").asInt()).isZero();
        assertThat(suggestion.path("suggestion").asInt()).isEqualTo(100);
        assertThat(suggestion.path("effectiveQuantity").asInt()).isEqualTo(100);

        assertThat(auditEventsByAction("PURCHASE_ORDER_CREATED")).isEmpty();
    }

    @Test
    @Order(2)
    void only_purchaser_can_create_and_unconfirmed_or_unbound_sources_are_rejected_with_audit() {
        String validBody = mainOrderBody(100, 50, 50);

        // 老板与店铺是只读角色：授权守卫在路由前拒绝并写审计。
        for (String operator : List.of("op-owner", "op-store")) {
            ResponseEntity<String> response = create(operator, validBody);
            assertError(response, HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
            assertThat(json(response).path("message").asText()).contains("只读");
        }
        // 仓库与财务可写但不属于采购职责：服务端角色校验拒绝并写越权审计。
        Map<String, String> labels = Map.of("op-warehouse", "仓库", "op-finance", "财务");
        for (Map.Entry<String, String> entry : labels.entrySet()) {
            ResponseEntity<String> response = create(entry.getKey(), validBody);
            JsonNode error = assertError(response, HttpStatus.FORBIDDEN, "PERMISSION", "PERMISSION_DENIED");
            assertThat(error.path("message").asText()).contains("采购").contains(entry.getValue());
        }

        List<JsonNode> auditAfterDenied = allAuditEvents();
        for (String operator : List.of("op-owner", "op-store", "op-warehouse", "op-finance")) {
            String expectedRole = switch (operator) {
                case "op-owner" -> "OWNER";
                case "op-store" -> "STORE";
                case "op-warehouse" -> "WAREHOUSE";
                default -> "FINANCE";
            };
            JsonNode recorded = auditAfterDenied.stream()
                    .filter(item -> operator.equals(item.path("operator").path("id").asText()))
                    .filter(item -> ("POST " + ORDERS_PATH).equals(item.path("objectId").asText())
                            || ("POST " + ORDERS_PATH).equals(item.path("details").path("path").asText()))
                    .filter(item -> item.path("action").asText().startsWith("PERMISSION_DENIED"))
                    .findFirst().orElse(null);
            assertThat(recorded).as("角色 %s 的越权创建尝试应写入审计", operator).isNotNull();
            assertThat(recorded.path("operator").path("role").asText()).isEqualTo(expectedRole);
            assertThat(recorded.path("source").asText()).isEqualTo("SERVER_POLICY");
            if ("WAREHOUSE".equals(expectedRole) || "FINANCE".equals(expectedRole)) {
                assertThat(recorded.path("action").asText()).isEqualTo("PERMISSION_DENIED_ACTION");
                assertThat(recorded.path("details").path("action").asText()).isEqualTo("CREATE_PURCHASE_ORDER");
            }
        }

        // 未人工确认货源：409 业务状态错误，不自动选择，不落任何采购单。
        JsonNode notConfirmed = assertError(create("op-purchaser", validBody),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "SOURCE_NOT_CONFIRMED");
        assertThat(notConfirmed.path("message").asText()).contains("尚未由采购人工确认货源").contains("不会自动选择货源");
        assertThat(listOrders("op-owner", null).path("total").asInt()).isZero();

        // T3 人工确认主货源。
        ResponseEntity<String> confirm = confirmSource(MAIN_SKU, MAIN_OFFER);
        assertThat(confirm.getStatusCode()).as("确认主货源：%s", confirm.getBody()).isEqualTo(HttpStatus.OK);

        // 未绑定到该 SKU 的真实货源：409 OFFER_NOT_BOUND_TO_SKU。
        JsonNode unbound = assertError(create("op-purchaser",
                        "{\"lines\":[" + line(MAIN_SKU, "1102741032048", 100, 50, 50) + "]}"),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "OFFER_NOT_BOUND_TO_SKU");
        assertThat(unbound.path("message").asText()).contains("未绑定");

        // 同 SKU 已绑定但未人工确认的备选货源：不得自动采用，409 SOURCE_NOT_CONFIRMED。
        JsonNode otherOffer = assertError(create("op-purchaser",
                        "{\"lines\":[" + line(MAIN_SKU, "1055156460227", 100, 50, 50) + "]}"),
                HttpStatus.CONFLICT, "BUSINESS_STATE", "SOURCE_NOT_CONFIRMED");
        assertThat(otherOffer.path("message").asText()).contains(MAIN_OFFER).contains("人工确认改选");

        // 未知 SKU / 货源：404。
        ResponseEntity<String> unknownSku = create("op-purchaser",
                "{\"lines\":[" + line("SKU-9999", MAIN_OFFER, 100, 50, 50) + "]}");
        assertThat(unknownSku.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(unknownSku).path("code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
        ResponseEntity<String> unknownOffer = create("op-purchaser",
                "{\"lines\":[" + line(MAIN_SKU, "999999999999", 100, 50, 50) + "]}");
        assertThat(unknownOffer.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(listOrders("op-owner", null).path("total").asInt()).isZero();
        assertThat(auditEventsByAction("PURCHASE_ORDER_CREATED")).isEmpty();
    }

    @Test
    @Order(3)
    void input_moq_allocation_supplier_and_client_controlled_field_validation_reject_without_side_effects() {
        // 非法采购数量：0、负数、小数、文本、缺失、超过上限。
        assertInputError(mainOrderBody(0, 0, 0), "INVALID_PURCHASE_QUANTITY");
        assertInputError(mainOrderBody(-1, 0, 0), "INVALID_PURCHASE_QUANTITY");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":1.5,\"allocations\":" + allocations(1, 0) + "}]}", "INVALID_PURCHASE_QUANTITY");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":\"100\",\"allocations\":" + allocations(50, 50) + "}]}", "INVALID_PURCHASE_QUANTITY");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"allocations\":" + allocations(50, 50) + "}]}", "INVALID_PURCHASE_QUANTITY");
        assertInputError(mainOrderBody(1_000_001, 1_000_001, 0), "INVALID_PURCHASE_QUANTITY");

        // 采购行结构。
        assertInputError("{}", "INVALID_PURCHASE_LINES");
        assertInputError("{\"lines\":[]}", "INVALID_PURCHASE_LINES");
        assertInputError("{\"lines\":\"x\"}", "INVALID_PURCHASE_LINES");
        assertInputError("{\"lines\":[\"x\"]}", "INVALID_PURCHASE_LINE");
        assertInputError("{\"lines\":[{\"skuCode\":\"\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":100,\"allocations\":" + allocations(50, 50) + "}]}", "INVALID_SKU_CODE");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"\",\"quantity\":100,\"allocations\":"
                + allocations(50, 50) + "}]}", "INVALID_OFFER_ID");
        assertInputError("[]", "INVALID_REQUEST_BODY");

        // 损坏的 JSON 仍是输入错误，不是 500。
        ResponseEntity<String> malformed = create("op-purchaser", "{\"lines\":[");
        assertError(malformed, HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_REQUEST_BODY");

        // 仓库分配：缺失、空、合计不等于下单数量、非正整数、重复仓库、未知仓库。
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":100}]}", "ALLOCATIONS_REQUIRED");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":100,\"allocations\":[]}]}", "ALLOCATIONS_REQUIRED");
        JsonNode sumMismatch = assertError(
                create("op-purchaser", mainOrderBody(100, 50, 49)),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "ALLOCATION_SUM_MISMATCH");
        assertThat(sumMismatch.path("message").asText()).contains("99").contains("100");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":100,\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":0},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":100}]}]}", "INVALID_ALLOCATION");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":100,\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":-1},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":101}]}]}", "INVALID_ALLOCATION");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":100,\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":50},"
                + "{\"warehouseId\":\"WH-SZ\",\"quantity\":50}]}]}", "DUPLICATE_WAREHOUSE_ALLOCATION");
        ResponseEntity<String> unknownWarehouse = create("op-purchaser",
                "{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                        + "\",\"quantity\":100,\"allocations\":[{\"warehouseId\":\"WH-XX\",\"quantity\":50},"
                        + "{\"warehouseId\":\"WH-YW\",\"quantity\":50}]}]}");
        assertThat(unknownWarehouse.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(unknownWarehouse).path("code").asText()).isEqualTo("RESOURCE_NOT_FOUND");

        // 供应商一致性：请求声明的供应商与货源不一致；非法 supplierId 类型。
        JsonNode supplierMismatch = assertError(
                create("op-purchaser", "{\"supplierId\":\"SUP-0002\",\"lines\":["
                        + mainLine(100, 50, 50) + "]}"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "SUPPLIER_MISMATCH");
        assertThat(supplierMismatch.path("message").asText()).contains("只能对应一个供应商");
        assertInputError("{\"supplierId\":123,\"lines\":[" + mainLine(100, 50, 50) + "]}", "INVALID_SUPPLIER_ID");

        // 起订量：49 低于主货源 50，拒绝并说明原因；不落任何采购单。
        JsonNode belowMoq = assertError(create("op-purchaser", mainOrderBody(49, 25, 24)),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "QUANTITY_BELOW_MOQ");
        assertThat(belowMoq.path("message").asText()).contains("49").contains("50").contains("起订量");
        assertThat(belowMoq.path("details").path("moqQuantity").asInt()).isEqualTo(50);

        // 客户端不能改写单价、总额或提交数量链结果。
        assertInputError("{\"unitPrice\":\"0.01\",\"lines\":[" + mainLine(100, 50, 50) + "]}",
                "UNIT_PRICE_NOT_OVERRIDABLE");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":100,\"unitPrice\":\"0.01\",\"allocations\":" + allocations(50, 50) + "}]}",
                "UNIT_PRICE_NOT_OVERRIDABLE");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":100,\"price\":\"0.01\",\"allocations\":" + allocations(50, 50) + "}]}",
                "UNIT_PRICE_NOT_OVERRIDABLE");
        assertInputError("{\"totalAmount\":\"1.00\",\"lines\":[" + mainLine(100, 50, 50) + "]}",
                "TOTAL_AMOUNT_NOT_OVERRIDABLE");
        assertInputError("{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + MAIN_OFFER
                + "\",\"quantity\":100,\"lineAmount\":\"1.00\",\"allocations\":" + allocations(50, 50) + "}]}",
                "TOTAL_AMOUNT_NOT_OVERRIDABLE");
        for (String field : List.of("quantityChain", "platformPaidQuantity", "platformPaidQuantity",
                "supplierDeclaredShippedQuantity", "warehouseReceivedQuantity", "acceptedQualifiedQuantity",
                "listedSellableQuantity", "defectiveQuantity", "cancelledUnshippedQuantity", "settledQuantity",
                "incomingNotAccepted", "stage", "totalQuantity", "replenishment")) {
            assertInputError("{\"" + field + "\":0,\"lines\":[" + mainLine(100, 50, 50) + "]}",
                    "CLIENT_RESULT_NOT_ACCEPTED");
        }

        // 重复采购行（同一 SKU + 同一货源）。
        assertInputError("{\"lines\":[" + mainLine(100, 50, 50) + "," + mainLine(100, 50, 50) + "]}",
                "DUPLICATE_PURCHASE_LINE");

        // 所有失败请求没有留下采购单或创建审计。
        assertThat(listOrders("op-owner", null).path("total").asInt()).isZero();
        assertThat(auditEventsByAction("PURCHASE_ORDER_CREATED")).isEmpty();
    }

    @Test
    @Order(4)
    void purchaser_creates_main_order_with_frozen_price_snapshot_quantity_chain_stage_audit_and_no_other_records() {
        JsonNode storeBefore = json(get("/api/store/overview", "op-purchaser"));
        List<JsonNode> auditBefore = allAuditEvents();

        JsonNode suggestionBefore = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        assertThat(suggestionBefore.path("effectiveQuantity").asInt()).isEqualTo(100);
        assertThat(suggestionBefore.path("inputs").path("incomingNotAccepted").asInt()).isZero();

        ResponseEntity<String> response = create("op-purchaser", mainOrderBody(100, 50, 50));
        assertThat(response.getStatusCode()).as("创建主场景采购单：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode result = json(response);
        assertThat(result.path("auditEventId").asLong()).isPositive();
        assertThat(result.path("message").asText()).contains("已创建采购单 PO-0001")
                .contains("不会生成 1688 平台订单");
        JsonNode order = result.path("purchaseOrder");
        assertThat(order.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(order.path("supplierId").asText()).isEqualTo("SUP-0007");
        assertThat(order.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(order.path("currency").asText()).isEqualTo("CNY");
        assertThat(order.path("totalQuantity").asInt()).isEqualTo(100);
        assertThat(order.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(order.path("lineCount").asInt()).isEqualTo(1);
        assertThat(order.path("closed").asBoolean()).isFalse();
        assertThat(order.path("closedAt").isNull()).isTrue();
        assertThat(order.path("createdAt").asText()).endsWith("+08:00");
        assertThat(order.path("createdBy").path("operatorId").asText()).isEqualTo("op-purchaser");
        assertThat(order.path("createdBy").path("operatorName").asText()).isEqualTo("林采购");
        assertThat(order.path("createdBy").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(order.path("createdBy").path("roleLabel").asText()).isEqualTo("采购");
        assertThat(order.path("creationDataSource").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(order.path("creationDataSourceLabel").asText()).isEqualTo("采购人工确认");

        // 阶段：待模拟下单；不得显示已发/已收/已验/可卖进度。
        JsonNode stage = order.path("stage");
        assertThat(stage.path("code").asText()).isEqualTo("PENDING_SIMULATED_ORDER");
        assertThat(stage.path("label").asText()).isEqualTo("待模拟下单");
        assertThat(stage.path("dataSource").asText()).isEqualTo("SERVER_DERIVED");
        assertThat(stage.path("note").asText()).contains("不表示已发货").contains("已收货").contains("已验收").contains("可卖");

        // 独立数量链：下单量 100，其余口径全部为 0。
        JsonNode chain = order.path("quantityChain");
        assertThat(chain.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(chain.path("platformPaidQuantity").asInt()).isZero();
        assertThat(chain.path("supplierDeclaredShippedQuantity").asInt()).isZero();
        assertThat(chain.path("inTransitQuantity").asInt()).isZero();
        assertThat(chain.path("warehouseReceivedQuantity").asInt()).isZero();
        assertThat(chain.path("acceptedQualifiedQuantity").asInt()).isZero();
        assertThat(chain.path("listedSellableQuantity").asInt()).isZero();
        assertThat(chain.path("defectiveQuantity").asInt()).isZero();
        assertThat(chain.path("cancelledUnshippedQuantity").asInt()).isZero();
        assertThat(chain.path("settledQuantity").asInt()).isZero();
        assertThat(chain.path("dataSource").asText()).isEqualTo("SERVER_DERIVED");
        assertThat(chain.path("dataSourceLabel").asText()).isEqualTo("服务端派生");

        JsonNode line = order.path("lines").get(0);
        assertThat(line.path("lineNo").asInt()).isEqualTo(1);
        assertThat(line.path("skuCode").asText()).isEqualTo(MAIN_SKU);
        assertThat(line.path("skuName").asText()).contains("316 不锈钢卡通吸管保温杯");
        assertThat(line.path("offerId").asText()).isEqualTo(MAIN_OFFER);
        assertThat(line.path("offerTitle").asText()).isEqualTo(
                "316不锈钢浮球吸管保温杯女高颜值便携提绳卡通可爱便携水杯定制");
        assertThat(line.path("supplierId").asText()).isEqualTo("SUP-0007");
        assertThat(line.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(line.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(line.path("currency").asText()).isEqualTo("CNY");
        assertThat(line.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(line.path("lineAmount").asText()).isEqualTo("1380.00");
        assertThat(line.path("moq").path("quantity").asInt()).isEqualTo(50);
        assertThat(line.path("moq").path("missing").asBoolean()).isFalse();
        assertThat(line.path("moq").path("label").asText()).isEqualTo("50个起订");
        assertThat(line.path("moqMissingAcknowledged").asBoolean()).isFalse();
        assertThat(line.path("creationQuantitySource").asText()).isEqualTo("REPLENISHMENT_SUGGESTION");
        assertThat(line.path("creationQuantitySourceLabel").asText()).isEqualTo("补货建议");

        // 来源快照信息冻结在采购行。
        JsonNode snapshot = line.path("sourceSnapshot");
        assertThat(snapshot.path("snapshotId").asText()).isEqualTo("1688-public-seo-2026-12-29");
        assertThat(snapshot.path("capturedAt").asText()).isEqualTo("2026-12-29T18:02:53+08:00");
        assertThat(snapshot.path("rawFile").asText()).isEqualTo("data/raw/1688/chanpin-B1A3CEF1B1AD.html");
        assertThat(snapshot.path("rawSha256").asText()).hasSize(64);
        assertThat(snapshot.path("sourceUrl").asText())
                .isEqualTo("https://detail.1688.com/offer/962583634459.html");
        assertThat(snapshot.path("channelKeyword").asText()).isEqualTo("保务杯");
        assertThat(snapshot.path("channelUrl").asText())
                .isEqualTo("https://www.1688.com/chanpin/-B1A3CEF1B1AD.html");
        assertThat(snapshot.path("extraction").asText()).contains("JSON-LD");
        assertThat(snapshot.path("imagePath").asText()).isEqualTo("/images/1688/962583634459.jpg");
        assertThat(snapshot.path("imageCached").asBoolean()).isTrue();
        assertThat(snapshot.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(snapshot.path("dataSourceLabel").asText()).isEqualTo("真实 1688 快照");
        assertThat(snapshot.path("priceBasis").asText()).isEqualTo("LIST_PRICE");
        assertThat(snapshot.path("priceNote").asText()).contains("列表展示价");

        // T4 补货建议快照随采购行保存。
        JsonNode replenishment = line.path("replenishment");
        assertThat(replenishment.path("skuCode").asText()).isEqualTo(MAIN_SKU);
        assertThat(replenishment.path("suggestedQuantity").asInt()).isEqualTo(100);
        assertThat(replenishment.path("effectiveQuantity").asInt()).isEqualTo(100);
        assertThat(replenishment.path("quantitySource").asText()).isEqualTo("REPLENISHMENT_SUGGESTION");
        assertThat(replenishment.path("override").isNull()).isTrue();
        assertThat(replenishment.path("inputs").path("salesTotal").asInt()).isEqualTo(35);
        assertThat(replenishment.path("inputs").path("averageDailySales").asText()).isEqualTo("5.00");
        assertThat(replenishment.path("inputs").path("leadTimeDays").asInt()).isEqualTo(7);
        assertThat(replenishment.path("inputs").path("coverageDays").asInt()).isEqualTo(13);
        assertThat(replenishment.path("inputs").path("sellableStock").asInt()).isZero();
        assertThat(replenishment.path("inputs").path("incomingNotAccepted").asInt()).isZero();
        assertThat(replenishment.path("inputs").path("targetInventory").asInt()).isEqualTo(100);
        assertThat(replenishment.path("formulaExpanded").asText())
                .isEqualTo("max(0, ceil(5.00 ×（7 + 13）− 0 − 0)) = 100");

        // 仓库分配：深圳仓 50 / 义乌仓 50。
        assertThat(line.path("allocations")).hasSize(2);
        assertThat(line.path("allocations").get(0).path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(line.path("allocations").get(0).path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(line.path("allocations").get(0).path("quantity").asInt()).isEqualTo(50);
        assertThat(line.path("allocations").get(1).path("warehouseId").asText()).isEqualTo("WH-YW");
        assertThat(line.path("allocations").get(1).path("warehouseName").asText()).isEqualTo("义乌仓");
        assertThat(line.path("allocations").get(1).path("quantity").asInt()).isEqualTo(50);
        assertThat(line.path("quantityChain").path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(line.path("quantityChain").path("platformPaidQuantity").asInt()).isZero();
        assertThat(line.path("quantityChain").path("listedSellableQuantity").asInt()).isZero();

        // 审计：操作人、角色、对象、金额、冻结价、分配、来源快照与边界。
        JsonNode audit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == result.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(audit).as("创建采购单必须写入审计事件").isNotNull();
        assertThat(audit.path("action").asText()).isEqualTo("PURCHASE_ORDER_CREATED");
        assertThat(audit.path("objectType").asText()).isEqualTo("PURCHASE_ORDER");
        assertThat(audit.path("objectId").asText()).isEqualTo("PO-0001");
        assertThat(audit.path("operator").path("id").asText()).isEqualTo("op-purchaser");
        assertThat(audit.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(audit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(audit.path("occurredAt").asText()).endsWith("+08:00");
        assertThat(audit.path("source").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(audit.path("summary").asText()).contains("PO-0001").contains("100")
                .contains("1380.00").contains("待模拟下单");
        JsonNode details = audit.path("details");
        assertThat(details.path("supplierId").asText()).isEqualTo("SUP-0007");
        assertThat(details.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(details.path("totalQuantity").asInt()).isEqualTo(100);
        assertThat(details.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(details.path("stage").asText()).isEqualTo("PENDING_SIMULATED_ORDER");
        assertThat(details.path("priceFrozenFrom").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(details.path("clientSuppliedPriceAccepted").asBoolean()).isFalse();
        assertThat(details.path("clientSuppliedAmountAccepted").asBoolean()).isFalse();
        assertThat(details.path("doesNotWrite").toString())
                .contains("PLATFORM_ORDER").contains("PREPAYMENT").contains("INVENTORY")
                .contains("ACCEPTANCE").contains("FINANCE");
        JsonNode auditLine = details.path("lines").get(0);
        assertThat(auditLine.path("skuCode").asText()).isEqualTo(MAIN_SKU);
        assertThat(auditLine.path("offerId").asText()).isEqualTo(MAIN_OFFER);
        assertThat(auditLine.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(auditLine.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(auditLine.path("lineAmount").asText()).isEqualTo("1380.00");
        assertThat(auditLine.path("allocations")).hasSize(2);
        assertThat(auditLine.path("allocations").get(0).path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(auditLine.path("allocations").get(0).path("quantity").asInt()).isEqualTo(50);
        assertThat(auditLine.path("sourceSnapshot").path("snapshotId").asText())
                .isEqualTo("1688-public-seo-2026-12-29");
        assertThat(auditLine.path("sourceSnapshot").path("rawSha256").asText()).hasSize(64);
        assertThat(details.path("replenishmentOverrides")).isEmpty();

        // 详情与列表对所有角色可读；列表可看到阶段、总额与数量链。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            JsonNode detail = orderDetail("PO-0001", operator);
            assertThat(detail.path("totalAmount").asText()).isEqualTo("1380.00");
            assertThat(detail.path("stage").path("label").asText()).isEqualTo("待模拟下单");
            assertThat(detail.path("lines")).hasSize(1);
        }
        JsonNode list = listOrders("op-owner", null);
        assertThat(list.path("total").asInt()).isEqualTo(1);
        JsonNode item = list.path("items").get(0);
        assertThat(item.path("purchaseOrderId").asText()).isEqualTo("PO-0001");
        assertThat(item.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(item.path("totalQuantity").asInt()).isEqualTo(100);
        assertThat(item.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(item.path("stage").path("label").asText()).isEqualTo("待模拟下单");
        assertThat(item.path("quantityChain").path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(item.path("quantityChain").path("platformPaidQuantity").asInt()).isZero();
        assertThat(item.path("skuCodes").toString()).contains(MAIN_SKU);

        // 不创建平台订单、预付款、库存、验收或财务记录：店铺与销量不变，采购单外无新业务动作。
        JsonNode storeAfter = json(get("/api/store/overview", "op-purchaser"));
        assertThat(storeAfter.path("inventory")).isEqualTo(storeBefore.path("inventory"));
        assertThat(storeAfter.path("sales")).isEqualTo(storeBefore.path("sales"));
        assertThat(storeAfter.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(storeAfter.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        List<JsonNode> newAudit = allAuditEvents().stream()
                .filter(event -> auditBefore.stream()
                        .noneMatch(before -> before.path("id").asLong() == event.path("id").asLong()))
                .toList();
        assertThat(newAudit).hasSize(1);
        assertThat(newAudit.get(0).path("action").asText()).isEqualTo("PURCHASE_ORDER_CREATED");
        assertThat(allAuditEvents().stream().map(event -> event.path("action").asText())
                .filter(action -> action.matches(".*(PLATFORM_ORDER|PREPAYMENT|SHIPMENT|RECEIPT|ACCEPTANCE|LISTING|REFUND|FINANCE).*")))
                .isEmpty();

        // 补货联动：已采购未验收入库 100，建议 0。
        JsonNode suggestionAfter = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        assertThat(suggestionAfter.path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(100);
        assertThat(suggestionAfter.path("suggestion").asInt()).isZero();
        assertThat(suggestionAfter.path("effectiveQuantity").asInt()).isZero();
        assertThat(suggestionAfter.path("needsReplenishment").asBoolean()).isFalse();
        assertThat(suggestionAfter.path("alertLabel").asText()).isEqualTo("无需补货");
        assertThat(suggestionAfter.path("formulaExpanded").asText())
                .isEqualTo("max(0, ceil(5.00 ×（7 + 13）− 0 − 100)) = 0");
        assertThat(suggestionAfter.path("notes").path("incoming").asText())
                .contains("未关闭采购单").contains("只由服务端计算");
    }

    @Test
    @Order(5)
    void replenishment_override_quantity_and_reason_are_preserved_and_monitored_quantity_must_match_effective() {
        // 覆盖为 49：仍低于主货源起订量 50，MOQ 校验优先拒绝。
        ResponseEntity<String> override49 = overrideSuggestion(49, "测试：按 49 个采购但不满足起订量");
        assertThat(override49.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode belowMoq = assertError(create("op-purchaser", mainOrderBody(49, 25, 24)),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "QUANTITY_BELOW_MOQ");
        assertThat(belowMoq.path("message").asText()).contains("49").contains("50");

        // 覆盖为 120 并保留原因。
        String reason = "下周促销备货，按运营计划上调 20 个。";
        ResponseEntity<String> override120 = overrideSuggestion(120, reason);
        assertThat(override120.getStatusCode()).as("覆盖 120：%s", override120.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode overrideResult = json(override120);
        long overrideId = overrideResult.path("overrideId").asLong();

        // 当前生效数量是 120：请求 100 被 422 拒绝，不落采购单。
        JsonNode mismatch = assertError(create("op-purchaser", mainOrderBody(100, 50, 50)),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "REPLENISHMENT_QUANTITY_MISMATCH");
        assertThat(mismatch.path("message").asText()).contains("120").contains("100").contains("补货建议中覆盖数量");
        assertThat(mismatch.path("details").path("effectiveQuantity").asInt()).isEqualTo(120);
        assertThat(mismatch.path("details").path("requestedQuantity").asInt()).isEqualTo(100);
        assertThat(listOrders("op-owner", null).path("total").asInt()).isEqualTo(1);

        // 使用覆盖数量 120 创建：补货覆盖原因保留在采购行与审计中。
        ResponseEntity<String> response = create("op-purchaser", mainOrderBody(120, 60, 60));
        assertThat(response.getStatusCode()).as("按覆盖 120 创建：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode result = json(response);
        JsonNode order = result.path("purchaseOrder");
        assertThat(order.path("purchaseOrderId").asText()).isEqualTo("PO-0002");
        assertThat(order.path("totalQuantity").asInt()).isEqualTo(120);
        assertThat(order.path("totalAmount").asText()).isEqualTo("1656.00");
        assertThat(order.path("stage").path("label").asText()).isEqualTo("待模拟下单");
        JsonNode line = order.path("lines").get(0);
        assertThat(line.path("orderedQuantity").asInt()).isEqualTo(120);
        assertThat(line.path("lineAmount").asText()).isEqualTo("1656.00");
        assertThat(line.path("creationQuantitySource").asText()).isEqualTo("REPLENISHMENT_OVERRIDE");
        assertThat(line.path("creationQuantitySourceLabel").asText()).isEqualTo("采购覆盖");
        JsonNode replenishment = line.path("replenishment");
        assertThat(replenishment.path("suggestedQuantity").asInt()).isZero();
        assertThat(replenishment.path("effectiveQuantity").asInt()).isEqualTo(120);
        assertThat(replenishment.path("quantitySource").asText()).isEqualTo("REPLENISHMENT_OVERRIDE");
        JsonNode override = replenishment.path("override");
        assertThat(override.path("overrideId").asLong()).isEqualTo(overrideId);
        assertThat(override.path("quantity").asInt()).isEqualTo(120);
        assertThat(override.path("reason").asText()).isEqualTo(reason);
        assertThat(override.path("operatorName").asText()).isEqualTo("林采购");
        assertThat(override.path("createdAt").asText()).endsWith("+08:00");

        // 刷新详情仍保留覆盖原因（持久化，不是只在创建响应中出现）。
        JsonNode detail = orderDetail("PO-0002", "op-owner");
        assertThat(detail.path("lines").get(0).path("replenishment").path("override").path("reason").asText())
                .isEqualTo(reason);
        assertThat(detail.path("lines").get(0).path("allocations").get(0).path("quantity").asInt()).isEqualTo(60);
        assertThat(detail.path("lines").get(0).path("allocations").get(1).path("quantity").asInt()).isEqualTo(60);

        // 审计可追溯 T4 覆盖原因、原建议、覆盖数量与生效数量。
        JsonNode audit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == result.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(audit).isNotNull();
        assertThat(audit.path("objectId").asText()).isEqualTo("PO-0002");
        assertThat(audit.path("summary").asText()).contains("1656.00").contains("120").contains(reason);
        JsonNode auditOverride = audit.path("details").path("replenishmentOverrides").get(0);
        assertThat(auditOverride.path("skuCode").asText()).isEqualTo(MAIN_SKU);
        assertThat(auditOverride.path("overrideId").asLong()).isEqualTo(overrideId);
        assertThat(auditOverride.path("originalSuggestion").asInt()).isZero();
        assertThat(auditOverride.path("overriddenQuantity").asInt()).isEqualTo(120);
        assertThat(auditOverride.path("effectiveQuantity").asInt()).isEqualTo(120);
        assertThat(auditOverride.path("reason").asText()).isEqualTo(reason);
        assertThat(auditOverride.path("operatorName").asText()).isEqualTo("林采购");
        assertThat(audit.path("details").path("lines").get(0).path("replenishment").path("override")
                .path("reason").asText()).isEqualTo(reason);

        // 两张采购单都计入已采购未验收入库：100 + 120 = 220；建议仍为 0。
        JsonNode suggestionAfter = json(get("/api/replenishment/suggestions/SKU-0001", "op-purchaser"));
        assertThat(suggestionAfter.path("inputs").path("incomingNotAccepted").asInt()).isEqualTo(220);
        assertThat(suggestionAfter.path("suggestion").asInt()).isZero();
        assertThat(listOrders("op-owner", null).path("total").asInt()).isEqualTo(2);
        assertThat(auditEventsByAction("PURCHASE_ORDER_CREATED")).hasSize(2);
    }

    @Test
    @Order(6)
    void missing_moq_requires_explicit_list_not_shown_acknowledgement_for_unmonitored_sku() {
        // SKU-0009 的唯一真实货源 985478552803 起订量缺失（原始文案“已售100+件”）。
        ResponseEntity<String> confirm = confirmSource("SKU-0009", "985478552803");
        assertThat(confirm.getStatusCode()).as("确认 SKU-0009 货源：%s", confirm.getBody()).isEqualTo(HttpStatus.OK);

        JsonNode options = json(get(ORDERS_PATH + "/creation-options", "op-purchaser"));
        JsonNode option = null;
        for (JsonNode candidate : options.path("confirmedSources")) {
            if ("SKU-0009".equals(candidate.path("skuCode").asText())) {
                option = candidate;
            }
        }
        assertThat(option).as("创建选项应包含已确认的 SKU-0009 货源").isNotNull();
        assertThat(option.path("offerId").asText()).isEqualTo("985478552803");
        assertThat(option.path("unitPrice").asText()).isEqualTo("7.30");
        assertThat(option.path("supplierName").asText()).isEqualTo("永康市锐硕工贸有限公司");
        assertThat(option.path("moq").path("missing").asBoolean()).isTrue();
        assertThat(option.path("moq").path("label").asText()).isEqualTo("平台列表未展示");
        assertThat(option.path("moq").path("text").asText()).isEqualTo("已售100+件");
        assertThat(option.path("eligible").asBoolean()).isTrue();
        assertThat(option.path("replenishment").path("monitored").asBoolean()).isFalse();
        assertThat(option.path("replenishment").path("note").asText()).contains("手工采购数量");

        String lineNoAck = "{\"lines\":[{\"skuCode\":\"SKU-0009\",\"offerId\":\"985478552803\","
                + "\"quantity\":8,\"allocations\":" + allocations(4, 4) + "}]}";
        JsonNode missingAck = assertError(create("op-purchaser", lineNoAck),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "MOQ_CONFIRMATION_REQUIRED");
        assertThat(missingAck.path("message").asText()).contains("未展示起订量")
                .contains("列表未展示起订量").contains("显式确认").contains("已售100+件");
        assertThat(missingAck.path("details").path("moqMissing").asBoolean()).isTrue();

        // 确认字段必须是布尔值。
        assertInputError("{\"lines\":[{\"skuCode\":\"SKU-0009\",\"offerId\":\"985478552803\","
                        + "\"quantity\":8,\"moqMissingAcknowledged\":\"yes\",\"allocations\":" + allocations(4, 4) + "}]}",
                "INVALID_MOQ_ACKNOWLEDGEMENT");

        assertThat(listOrders("op-owner", null).path("total").asInt()).isEqualTo(2);

        String ackBody = "{\"lines\":[{\"skuCode\":\"SKU-0009\",\"offerId\":\"985478552803\","
                + "\"quantity\":8,\"moqMissingAcknowledged\":true,\"allocations\":" + allocations(4, 4) + "}]}";
        ResponseEntity<String> response = create("op-purchaser", ackBody);
        assertThat(response.getStatusCode()).as("显式确认后创建：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode result = json(response);
        JsonNode order = result.path("purchaseOrder");
        assertThat(order.path("purchaseOrderId").asText()).isEqualTo("PO-0003");
        assertThat(order.path("supplierName").asText()).isEqualTo("永康市锐硕工贸有限公司");
        assertThat(order.path("totalQuantity").asInt()).isEqualTo(8);
        assertThat(order.path("totalAmount").asText()).isEqualTo("58.40");
        JsonNode line = order.path("lines").get(0);
        assertThat(line.path("unitPrice").asText()).isEqualTo("7.30");
        assertThat(line.path("lineAmount").asText()).isEqualTo("58.40");
        assertThat(line.path("moq").path("missing").asBoolean()).isTrue();
        assertThat(line.path("moq").path("label").asText()).isEqualTo("平台列表未展示");
        assertThat(line.path("moq").path("note").asText()).contains("显式确认");
        assertThat(line.path("moqMissingAcknowledged").asBoolean()).isTrue();
        assertThat(line.path("creationQuantitySource").asText()).isEqualTo("MANUAL");
        assertThat(line.path("creationQuantitySourceLabel").asText()).isEqualTo("手工数量");
        assertThat(line.path("replenishment").isNull()).isTrue();
        assertThat(line.path("allocations").get(0).path("quantity").asInt()).isEqualTo(4);
        assertThat(line.path("allocations").get(1).path("quantity").asInt()).isEqualTo(4);

        JsonNode audit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == result.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(audit).isNotNull();
        assertThat(audit.path("objectId").asText()).isEqualTo("PO-0003");
        assertThat(audit.path("details").path("lines").get(0).path("moqMissing").asBoolean()).isTrue();
        assertThat(audit.path("details").path("lines").get(0).path("moqMissingAcknowledged").asBoolean()).isTrue();
        assertThat(audit.path("details").path("replenishmentOverrides")).isEmpty();
        assertThat(listOrders("op-owner", null).path("total").asInt()).isEqualTo(3);
    }

    @Test
    @Order(7)
    void one_supplier_per_order_supports_multiple_lines_and_rejects_mixed_suppliers() {
        // 同一供应商 SUP-0002（中山市曼烁灯饰有限公司）的两个 SKU 货源。
        assertThat(confirmSource("SKU-0003", "957977468941").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(confirmSource("SKU-0005", "948512997557").getStatusCode()).isEqualTo(HttpStatus.OK);

        String twoLines = "{\"supplierId\":\"SUP-0002\",\"lines\":["
                + line("SKU-0003", "957977468941", 10, 5, 5) + ","
                + line("SKU-0005", "948512997557", 10, 7, 3) + "]}";
        ResponseEntity<String> response = create("op-purchaser", twoLines);
        assertThat(response.getStatusCode()).as("同一供应商多采购行：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode result = json(response);
        JsonNode order = result.path("purchaseOrder");
        assertThat(order.path("purchaseOrderId").asText()).isEqualTo("PO-0004");
        assertThat(order.path("supplierId").asText()).isEqualTo("SUP-0002");
        assertThat(order.path("supplierName").asText()).isEqualTo("中山市曼烁灯饰有限公司");
        assertThat(order.path("lineCount").asInt()).isEqualTo(2);
        assertThat(order.path("totalQuantity").asInt()).isEqualTo(20);
        // 10 × 16.00 + 10 × 14.50 = 305.00。
        assertThat(order.path("totalAmount").asText()).isEqualTo("305.00");
        assertThat(order.path("quantityChain").path("orderedQuantity").asInt()).isEqualTo(20);
        assertThat(order.path("quantityChain").path("platformPaidQuantity").asInt()).isZero();
        JsonNode lines = order.path("lines");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).path("lineNo").asInt()).isEqualTo(1);
        assertThat(lines.get(0).path("skuCode").asText()).isEqualTo("SKU-0003");
        assertThat(lines.get(0).path("offerId").asText()).isEqualTo("957977468941");
        assertThat(lines.get(0).path("unitPrice").asText()).isEqualTo("16.00");
        assertThat(lines.get(0).path("orderedQuantity").asInt()).isEqualTo(10);
        assertThat(lines.get(0).path("lineAmount").asText()).isEqualTo("160.00");
        assertThat(lines.get(0).path("allocations").get(0).path("quantity").asInt()).isEqualTo(5);
        assertThat(lines.get(0).path("allocations").get(1).path("quantity").asInt()).isEqualTo(5);
        assertThat(lines.get(1).path("lineNo").asInt()).isEqualTo(2);
        assertThat(lines.get(1).path("skuCode").asText()).isEqualTo("SKU-0005");
        assertThat(lines.get(1).path("offerId").asText()).isEqualTo("948512997557");
        assertThat(lines.get(1).path("unitPrice").asText()).isEqualTo("14.50");
        assertThat(lines.get(1).path("orderedQuantity").asInt()).isEqualTo(10);
        assertThat(lines.get(1).path("lineAmount").asText()).isEqualTo("145.00");
        assertThat(lines.get(1).path("allocations").get(0).path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(lines.get(1).path("allocations").get(0).path("quantity").asInt()).isEqualTo(7);
        assertThat(lines.get(1).path("allocations").get(1).path("quantity").asInt()).isEqualTo(3);
        for (JsonNode lineNode : lines) {
            assertThat(lineNode.path("creationQuantitySource").asText()).isEqualTo("MANUAL");
            assertThat(lineNode.path("replenishment").isNull()).isTrue();
            assertThat(lineNode.path("quantityChain").path("orderedQuantity").asInt()).isEqualTo(10);
            assertThat(lineNode.path("quantityChain").path("acceptedQualifiedQuantity").asInt()).isZero();
        }
        JsonNode audit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == result.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(audit).isNotNull();
        assertThat(audit.path("details").path("lines")).hasSize(2);
        assertThat(audit.path("details").path("lines").get(1).path("skuCode").asText()).isEqualTo("SKU-0005");

        // SKU-0002 的货源 1102741032048 属于另一个供应商 SUP-0001：与 SKU-0003 混在一张采购单必须拒绝。
        assertThat(confirmSource("SKU-0002", "1102741032048").getStatusCode()).isEqualTo(HttpStatus.OK);
        String mixed = "{\"lines\":[" + line("SKU-0003", "957977468941", 10, 5, 5) + ","
                + line("SKU-0002", "1102741032048", 10, 5, 5) + "]}";
        JsonNode mismatch = assertError(create("op-purchaser", mixed),
                HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "SUPPLIER_MISMATCH");
        assertThat(mismatch.path("message").asText()).contains("一张采购单只能对应一个供应商")
                .contains("中山市曼烁灯饰有限公司").contains("唐山鸿凯陶瓷有限公司");
        assertThat(mismatch.path("details").path("supplierIds").toString())
                .contains("SUP-0002").contains("SUP-0001");

        // 失败的混合请求不落采购单。
        assertThat(listOrders("op-owner", null).path("total").asInt()).isEqualTo(4);
        assertThat(auditEventsByAction("PURCHASE_ORDER_CREATED")).hasSize(4);
    }

    @Test
    @Order(8)
    void list_pagination_is_stable_and_creation_never_produces_platform_inventory_or_finance_records() {
        JsonNode firstPage = listOrders("op-owner", Map.of("page", "1", "size", "2"));
        assertThat(firstPage.path("total").asInt()).isEqualTo(4);
        assertThat(firstPage.path("totalPages").asInt()).isEqualTo(2);
        assertThat(firstPage.path("items")).hasSize(2);
        assertThat(firstPage.path("items").get(0).path("purchaseOrderId").asText()).isEqualTo("PO-0004");
        assertThat(firstPage.path("items").get(1).path("purchaseOrderId").asText()).isEqualTo("PO-0003");

        JsonNode secondPage = listOrders("op-owner", Map.of("page", "2", "size", "2"));
        assertThat(secondPage.path("items")).hasSize(2);
        assertThat(secondPage.path("items").get(0).path("purchaseOrderId").asText()).isEqualTo("PO-0002");
        assertThat(secondPage.path("items").get(1).path("purchaseOrderId").asText()).isEqualTo("PO-0001");

        // 所有角色都能看到完整的采购单列表；创建后店铺仍为断货、可卖库存 0（未产生库存）。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            assertThat(listOrders(operator, null).path("total").asInt()).isEqualTo(4);
        }
        JsonNode store = json(get("/api/store/overview", "op-store"));
        assertThat(store.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(store.path("inventory").path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(store.path("recoveryEvents")).isEmpty();

        // 业务审计事件只有采购单创建；没有任何平台订单、预付款、发货、收货、验收、上架、退款或财务事件。
        List<String> businessActions = allAuditEvents().stream()
                .map(item -> item.path("action").asText())
                .filter(action -> !action.startsWith("PERMISSION_DENIED"))
                .distinct()
                .toList();
        assertThat(businessActions).contains("PURCHASE_ORDER_CREATED").contains("SOURCE_CONFIRMED");
        assertThat(businessActions.stream()
                .filter(action -> action.matches(".*(PLATFORM_ORDER|PREPAYMENT|SHIPMENT|RECEIPT|ACCEPTANCE|LISTING|REFUND|FINANCE).*")))
                .isEmpty();

        // 未知采购单 404。
        ResponseEntity<String> unknown = get(ORDERS_PATH + "/PO-9999", "op-store");
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(unknown).path("category").asText()).isEqualTo("NOT_FOUND");
    }
}
