package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T4：补货建议计算、公式输入与来源标识、采购覆盖数量的权限/输入/状态错误与审计。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReplenishmentApiTest extends ApiTestSupport {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final String OVERRIDE_PATH = "/api/replenishment/suggestions/SKU-0001/override";

    private JsonNode suggestion(String operator) {
        ResponseEntity<String> response = get("/api/replenishment/suggestions/SKU-0001", operator);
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

    private void assertInputError(String operator, String body, String expectedCode) {
        ResponseEntity<String> response = send(HttpMethod.POST, OVERRIDE_PATH, operator, null, body);
        assertThat(response.getStatusCode()).as("请求体 %s 应返回 422", body)
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        JsonNode error = json(response);
        assertThat(error.path("category").asText()).as("请求体 %s 的错误大类", body).isEqualTo("INPUT");
        assertThat(error.path("code").asText()).as("请求体 %s 的错误代码", body).isEqualTo(expectedCode);
        assertThat(error.path("message").asText()).containsPattern("[\\u4e00-\\u9fa5]");
        assertThat(error.path("path").asText()).isEqualTo(OVERRIDE_PATH);
    }

    @Test
    @Order(1)
    void replenishment_suggestion_for_main_sku_shows_100_with_formula_inputs_and_internal_simulation_labels() {
        ResponseEntity<String> response = get("/api/replenishment/suggestions", "op-purchaser");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        LocalDate today = LocalDate.now(SHANGHAI);
        assertThat(body.path("asOfDate").asText()).isEqualTo(today.toString());
        assertThat(body.path("timeZone").asText()).isEqualTo("Asia/Shanghai");
        assertThat(body.path("monitoredCount").asInt()).isEqualTo(1);
        JsonNode items = body.path("items");
        // 只有主内部 SKU 进入当前补货告警；其余 116 个内部 SKU 的背景库存不制造额外告警。
        assertThat(items).hasSize(1);
        JsonNode suggestion = items.get(0);
        assertThat(suggestion.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(suggestion.path("skuName").asText()).contains("316 不锈钢卡通吸管保温杯");
        assertThat(suggestion.path("isMainSku").asBoolean()).isTrue();
        assertThat(suggestion.path("monitored").asBoolean()).isTrue();
        assertThat(suggestion.path("needsReplenishment").asBoolean()).isTrue();
        assertThat(suggestion.path("alertLabel").asText()).isEqualTo("需补货");
        assertThat(suggestion.path("suggestion").asInt()).isEqualTo(100);
        assertThat(suggestion.path("effectiveQuantity").asInt()).isEqualTo(100);
        assertThat(suggestion.path("override").isNull()).isTrue();

        JsonNode inputs = suggestion.path("inputs");
        assertThat(inputs.path("salesTotal").asInt()).isEqualTo(35);
        assertThat(inputs.path("salesWindowDays").asInt()).isEqualTo(7);
        assertThat(inputs.path("averageDailySales").asText()).isEqualTo("5.00");
        assertThat(inputs.path("averageDailySalesBasis").asText()).isEqualTo("35 ÷ 7 = 5.00");
        assertThat(inputs.path("leadTimeDays").asInt()).isEqualTo(7);
        assertThat(inputs.path("coverageDays").asInt()).isEqualTo(13);
        assertThat(inputs.path("sellableStock").asInt()).isZero();
        assertThat(inputs.path("incomingNotAccepted").asInt()).isZero();
        assertThat(inputs.path("targetInventory").asInt()).isEqualTo(100);
        assertThat(inputs.path("targetInventoryBasis").asText()).isEqualTo("ceil(5.00 ×（7 + 13）) = 100");

        assertThat(suggestion.path("formula").asText())
                .isEqualTo("max(0, ceil(日均销量 ×（交期天数 + 覆盖天数）− 可卖库存 − 已采购未验收入库数量))");
        assertThat(suggestion.path("formulaExpanded").asText())
                .isEqualTo("max(0, ceil(5.00 ×（7 + 13）− 0 − 0)) = 100");

        JsonNode window = suggestion.path("salesWindow");
        assertThat(window.path("windowDays").asInt()).isEqualTo(7);
        assertThat(window.path("fromDate").asText()).isEqualTo(today.minusDays(7).toString());
        assertThat(window.path("toDate").asText()).isEqualTo(today.minusDays(1).toString());
        assertThat(window.path("completeDaysOnly").asBoolean()).isTrue();
        assertThat(window.path("timeZone").asText()).isEqualTo("Asia/Shanghai");

        JsonNode history = suggestion.path("salesHistory");
        assertThat(history).hasSize(7);
        int[] expected = {7, 7, 7, 7, 7, 0, 0};
        for (int index = 0; index < expected.length; index += 1) {
            JsonNode day = history.get(index);
            assertThat(day.path("date").asText())
                    .as("第 %d 天日期应为最近 7 个完整日之一", index + 1)
                    .isEqualTo(today.minusDays(7 - index).toString());
            assertThat(day.path("quantity").asInt()).isEqualTo(expected[index]);
            assertThat(day.path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
        }
        assertThat(suggestion.path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
        assertThat(suggestion.path("dataSourceLabel").asText()).isEqualTo("内部模拟数据");

        JsonNode notes = suggestion.path("notes");
        assertThat(notes.path("sales").asText()).contains("内部模拟销量").contains("不排除断货日");
        assertThat(notes.path("leadTime").asText()).contains("内部模拟").contains("不是 1688 平台字段");
        assertThat(notes.path("coverage").asText()).contains("内部模拟").contains("不是 1688 平台字段");
        assertThat(notes.path("sellable").asText()).contains("全仓").contains("SELLABLE");
        assertThat(notes.path("incoming").asText()).contains("未关闭采购单").contains("只由服务端计算");
        assertThat(notes.path("override").asText()).contains("不自动生成采购单");

        // 补货建议包含商品真实来源信息（真实商品图来自主货源快照），与内部模拟计算输入明确区分。
        JsonNode product = suggestion.path("product");
        assertThat(product.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(product.path("primaryOfferId").asText()).isEqualTo("962583634459");
        assertThat(product.path("imagePath").asText()).isEqualTo("/images/1688/962583634459.jpg");
        assertThat(product.path("imageCached").asBoolean()).isTrue();
        assertThat(product.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");

        // 单个 SKU 详情接口与列表项一致；五个角色均可只读查看。
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            ResponseEntity<String> detail = get("/api/replenishment/suggestions/SKU-0001", operator);
            assertThat(detail.getStatusCode()).as("角色 %s 只读查看补货建议", operator).isEqualTo(HttpStatus.OK);
            assertThat(json(detail).path("suggestion").asInt()).isEqualTo(100);
        }
    }

    @Test
    @Order(2)
    void only_purchaser_can_override_other_roles_receive_permission_errors_and_are_audited() {
        String body = "{\"quantity\":120,\"reason\":\"促销备货\"}";
        JsonNode before = suggestion("op-purchaser");

        // 老板与店铺是只读角色：授权守卫在路由前拒绝并写审计。
        for (String operator : List.of("op-owner", "op-store")) {
            ResponseEntity<String> response = send(HttpMethod.POST, OVERRIDE_PATH, operator, null, body);
            assertThat(response.getStatusCode()).as("只读角色 %s 不能覆盖补货数量", operator)
                    .isEqualTo(HttpStatus.FORBIDDEN);
            JsonNode error = json(response);
            assertThat(error.path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(error.path("category").asText()).isEqualTo("PERMISSION");
            assertThat(error.path("message").asText()).contains("只读");
            assertThat(error.path("timestamp").asText()).endsWith("+08:00");
        }

        // 仓库与财务可写但不属于采购职责：服务端角色校验拒绝，错误大类仍是权限。
        Map<String, String> labels = Map.of("op-warehouse", "仓库", "op-finance", "财务");
        for (Map.Entry<String, String> entry : labels.entrySet()) {
            ResponseEntity<String> response = send(HttpMethod.POST, OVERRIDE_PATH, entry.getKey(), null, body);
            assertThat(response.getStatusCode()).as("角色 %s 不能覆盖补货数量", entry.getKey())
                    .isEqualTo(HttpStatus.FORBIDDEN);
            JsonNode error = json(response);
            assertThat(error.path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(error.path("category").asText()).isEqualTo("PERMISSION");
            assertThat(error.path("message").asText()).contains("采购").contains(entry.getValue());
            assertThat(error.path("path").asText()).isEqualTo(OVERRIDE_PATH);
        }

        // 每次越权尝试都写入审计事件，记录操作人、角色与请求路径。
        List<JsonNode> events = allAuditEvents();
        for (String operator : List.of("op-owner", "op-store", "op-warehouse", "op-finance")) {
            String expectedRole = switch (operator) {
                case "op-owner" -> "OWNER";
                case "op-store" -> "STORE";
                case "op-warehouse" -> "WAREHOUSE";
                default -> "FINANCE";
            };
            JsonNode recorded = events.stream()
                    .filter(item -> "PERMISSION_DENIED_WRITE".equals(item.path("action").asText()))
                    .filter(item -> ("POST " + OVERRIDE_PATH).equals(item.path("objectId").asText()))
                    .filter(item -> operator.equals(item.path("operator").path("id").asText()))
                    .findFirst()
                    .orElse(null);
            assertThat(recorded).as("角色 %s 的越权尝试应写入审计", operator).isNotNull();
            assertThat(recorded.path("operator").path("role").asText()).isEqualTo(expectedRole);
            assertThat(recorded.path("details").path("method").asText()).isEqualTo("POST");
            assertThat(recorded.path("details").path("path").asText()).isEqualTo(OVERRIDE_PATH);
            assertThat(recorded.path("source").asText()).isEqualTo("SERVER_POLICY");
        }

        // 越权请求没有产生任何补货覆盖。
        JsonNode after = suggestion("op-purchaser");
        assertThat(after.path("override")).isEqualTo(before.path("override"));
        assertThat(after.path("effectiveQuantity").asInt()).isEqualTo(before.path("effectiveQuantity").asInt());
    }

    @Test
    @Order(3)
    void invalid_quantity_empty_reason_unknown_sku_and_non_monitored_sku_return_distinguishable_errors_without_side_effects() {
        JsonNode before = suggestion("op-purchaser");
        int overrideEventsBefore = auditEventsByAction("REPLENISHMENT_OVERRIDE").size();

        // 非法数量：0、负数、小数、非数字文本、缺失。
        assertInputError("op-purchaser", "{\"quantity\":0,\"reason\":\"测试原因\"}", "INVALID_REPLENISHMENT_QUANTITY");
        assertInputError("op-purchaser", "{\"quantity\":-3,\"reason\":\"测试原因\"}", "INVALID_REPLENISHMENT_QUANTITY");
        assertInputError("op-purchaser", "{\"quantity\":1.5,\"reason\":\"测试原因\"}", "INVALID_REPLENISHMENT_QUANTITY");
        assertInputError("op-purchaser", "{\"quantity\":\"abc\",\"reason\":\"测试原因\"}", "INVALID_REPLENISHMENT_QUANTITY");
        assertInputError("op-purchaser", "{\"reason\":\"测试原因\"}", "INVALID_REPLENISHMENT_QUANTITY");
        assertInputError("op-purchaser", "{\"quantity\":1000001,\"reason\":\"测试原因\"}", "INVALID_REPLENISHMENT_QUANTITY");
        assertInputError("op-purchaser", "{\"quantity\":0,\"reason\":\"\"}", "INVALID_REPLENISHMENT_QUANTITY");

        // 空原因、缺失原因、非文本原因、超长原因。
        assertInputError("op-purchaser", "{\"quantity\":120,\"reason\":\"   \"}", "REASON_REQUIRED");
        assertInputError("op-purchaser", "{\"quantity\":120}", "REASON_REQUIRED");
        assertInputError("op-purchaser", "{\"quantity\":120,\"reason\":123}", "REASON_REQUIRED");
        assertInputError("op-purchaser", "{\"quantity\":120,\"reason\":\"" + "x".repeat(301) + "\"}",
                "REASON_TOO_LONG");

        // 损坏的 JSON：仍是输入错误，不是 500。
        ResponseEntity<String> malformed = send(HttpMethod.POST, OVERRIDE_PATH, "op-purchaser", null,
                "{\"quantity\":");
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(malformed).path("category").asText()).isEqualTo("INPUT");
        assertThat(json(malformed).path("message").asText()).contains("请求体");

        // 未知 SKU 是 404；已知但未纳入补货告警的背景 SKU 是 409 业务状态错误。
        ResponseEntity<String> unknown = send(HttpMethod.POST,
                "/api/replenishment/suggestions/SKU-9999/override", "op-purchaser", null,
                "{\"quantity\":120,\"reason\":\"测试原因\"}");
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(unknown).path("category").asText()).isEqualTo("NOT_FOUND");
        assertThat(json(unknown).path("code").asText()).isEqualTo("RESOURCE_NOT_FOUND");

        ResponseEntity<String> unmonitored = send(HttpMethod.POST,
                "/api/replenishment/suggestions/SKU-0002/override", "op-purchaser", null,
                "{\"quantity\":120,\"reason\":\"测试原因\"}");
        assertThat(unmonitored.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode stateError = json(unmonitored);
        assertThat(stateError.path("category").asText()).isEqualTo("BUSINESS_STATE");
        assertThat(stateError.path("code").asText()).isEqualTo("REPLENISHMENT_NOT_MONITORED");
        assertThat(stateError.path("message").asText()).contains("不在当前补货告警");
        assertThat(stateError.path("path").asText())
                .isEqualTo("/api/replenishment/suggestions/SKU-0002/override");

        ResponseEntity<String> getUnmonitored = get("/api/replenishment/suggestions/SKU-0002", "op-purchaser");
        assertThat(getUnmonitored.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(getUnmonitored).path("code").asText()).isEqualTo("REPLENISHMENT_NOT_MONITORED");
        ResponseEntity<String> getUnknown = get("/api/replenishment/suggestions/SKU-9999", "op-owner");
        assertThat(getUnknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 失败的输入/状态请求不产生覆盖、不改变建议或输入，也不写入覆盖审计。
        JsonNode after = suggestion("op-purchaser");
        assertThat(after.path("suggestion").asInt()).isEqualTo(before.path("suggestion").asInt());
        assertThat(after.path("effectiveQuantity").asInt()).isEqualTo(before.path("effectiveQuantity").asInt());
        assertThat(after.path("override")).isEqualTo(before.path("override"));
        assertThat(after.path("inputs")).isEqualTo(before.path("inputs"));
        assertThat(auditEventsByAction("REPLENISHMENT_OVERRIDE")).hasSize(overrideEventsBefore);
    }

    @Test
    @Order(4)
    void purchaser_override_persists_latest_override_and_audits_original_suggestion_new_quantity_and_reason_without_creating_purchase_order() {
        JsonNode before = suggestion("op-purchaser");
        int beforeSuggestion = before.path("suggestion").asInt();
        int overrideEventsBefore = auditEventsByAction("REPLENISHMENT_OVERRIDE").size();
        JsonNode storeBefore = json(get("/api/store/overview", "op-purchaser"));

        String reason = "下周促销备货，按运营计划上调 20 个。";
        ResponseEntity<String> response = send(HttpMethod.POST, OVERRIDE_PATH, "op-purchaser", null,
                "{\"quantity\":120,\"reason\":\"" + reason + "\"}");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode result = json(response);
        assertThat(result.path("overrideId").asLong()).isPositive();
        assertThat(result.path("auditEventId").asLong()).isPositive();
        assertThat(result.path("message").asText()).contains("不会自动生成采购单");
        assertThat(result.has("purchaseOrder")).isFalse();

        JsonNode updated = result.path("suggestion");
        // 建议本身仍由公式计算；覆盖只改变生效数量，不改变公式输入或原始建议。
        assertThat(updated.path("suggestion").asInt()).isEqualTo(beforeSuggestion).isEqualTo(100);
        assertThat(updated.path("effectiveQuantity").asInt()).isEqualTo(120);
        assertThat(updated.path("inputs").path("salesTotal").asInt()).isEqualTo(35);
        assertThat(updated.path("inputs").path("leadTimeDays").asInt()).isEqualTo(7);
        assertThat(updated.path("inputs").path("coverageDays").asInt()).isEqualTo(13);
        assertThat(updated.path("inputs").path("sellableStock").asInt()).isZero();
        assertThat(updated.path("inputs").path("incomingNotAccepted").asInt()).isZero();
        assertThat(updated.path("formulaExpanded").asText())
                .isEqualTo("max(0, ceil(5.00 ×（7 + 13）− 0 − 0)) = 100");

        JsonNode override = updated.path("override");
        assertThat(override.path("overrideId").asLong()).isEqualTo(result.path("overrideId").asLong());
        assertThat(override.path("quantity").asInt()).isEqualTo(120);
        assertThat(override.path("originalSuggestion").asInt()).isEqualTo(beforeSuggestion);
        assertThat(override.path("reason").asText()).isEqualTo(reason);
        assertThat(override.path("operatorId").asText()).isEqualTo("op-purchaser");
        assertThat(override.path("operatorName").asText()).isEqualTo("林采购");
        assertThat(override.path("role").asText()).isEqualTo("PURCHASER");
        assertThat(override.path("roleLabel").asText()).isEqualTo("采购");
        assertThat(override.path("createdAt").asText()).endsWith("+08:00");
        assertThat(override.path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
        assertThat(override.path("dataSourceLabel").asText()).isEqualTo("内部模拟数据");

        // 覆盖持久化：再次读取补货建议时生效数量为 120，原始建议仍为 100。
        JsonNode after = suggestion("op-purchaser");
        assertThat(after.path("override")).isEqualTo(override);
        assertThat(after.path("effectiveQuantity").asInt()).isEqualTo(120);
        assertThat(after.path("suggestion").asInt()).isEqualTo(100);

        // 审计事件：原建议、新数量、原因、操作人/角色、公式输入与来源。
        JsonNode audit = allAuditEvents().stream()
                .filter(item -> item.path("id").asLong() == result.path("auditEventId").asLong())
                .findFirst().orElse(null);
        assertThat(audit).as("覆盖成功后应写入审计事件").isNotNull();
        assertThat(audit.path("action").asText()).isEqualTo("REPLENISHMENT_OVERRIDE");
        // 审计 API 直接返回服务端统一标签/分类（此前前端本地映射与 TimelinePresenter 已漂移）。
        assertThat(audit.path("actionLabel").asText()).isEqualTo("采购覆盖补货数量");
        assertThat(audit.path("category").asText()).isEqualTo("REPLENISHMENT");
        assertThat(audit.path("categoryLabel").asText()).isEqualTo("补货建议");
        JsonNode timeline = json(get("/api/timeline", "op-owner",
                Map.of("action", "REPLENISHMENT_OVERRIDE", "size", "100")));
        JsonNode timelineEvent = null;
        for (JsonNode item : timeline.path("items")) {
            if (item.path("id").asLong() == audit.path("id").asLong()) {
                timelineEvent = item;
            }
        }
        assertThat(timelineEvent).as("审计事件应出现在统一时间线中").isNotNull();
        assertThat(timelineEvent.path("actionLabel").asText()).isEqualTo(audit.path("actionLabel").asText());
        assertThat(timelineEvent.path("category").asText()).isEqualTo(audit.path("category").asText());
        assertThat(timelineEvent.path("categoryLabel").asText()).isEqualTo(audit.path("categoryLabel").asText());
        assertThat(audit.path("objectType").asText()).isEqualTo("REPLENISHMENT_SUGGESTION");
        assertThat(audit.path("objectId").asText()).isEqualTo("SKU-0001");
        assertThat(audit.path("operator").path("id").asText()).isEqualTo("op-purchaser");
        assertThat(audit.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(audit.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(audit.path("operator").path("roleLabel").asText()).isEqualTo("采购");
        assertThat(audit.path("occurredAt").asText()).endsWith("+08:00");
        assertThat(audit.path("source").asText()).isEqualTo("PURCHASER_DECISION");
        assertThat(audit.path("summary").asText()).contains("100").contains("120").contains(reason);
        JsonNode details = audit.path("details");
        assertThat(details.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(details.path("overrideId").asLong()).isEqualTo(result.path("overrideId").asLong());
        assertThat(details.path("originalSuggestion").asInt()).isEqualTo(beforeSuggestion);
        assertThat(details.path("newQuantity").asInt()).isEqualTo(120);
        assertThat(details.path("reason").asText()).isEqualTo(reason);
        assertThat(details.path("formula").asText()).contains("max(0, ceil(");
        assertThat(details.path("inputs").path("salesTotal").asInt()).isEqualTo(35);
        assertThat(details.path("inputs").path("salesWindowDays").asInt()).isEqualTo(7);
        assertThat(details.path("inputs").path("averageDailySales").asText()).isEqualTo("5.00");
        assertThat(details.path("inputs").path("leadTimeDays").asInt()).isEqualTo(7);
        assertThat(details.path("inputs").path("coverageDays").asInt()).isEqualTo(13);
        assertThat(details.path("inputs").path("sellableStock").asInt()).isZero();
        assertThat(details.path("inputs").path("incomingNotAccepted").asInt()).isZero();
        assertThat(details.path("inputs").path("targetInventory").asInt()).isEqualTo(100);
        assertThat(details.path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");

        // 覆盖不修改销量、库存与建议输入；店铺仍为断货、可卖库存 0。
        JsonNode storeAfter = json(get("/api/store/overview", "op-purchaser"));
        assertThat(storeAfter.path("inventory").path("sellableStock").asInt()).isZero();
        assertThat(storeAfter.path("inventory")).isEqualTo(storeBefore.path("inventory"));
        assertThat(storeAfter.path("sales")).isEqualTo(storeBefore.path("sales"));
        assertThat(after.path("suggestion").asInt()).isEqualTo(100);
        assertThat(after.path("inputs")).isEqualTo(before.path("inputs"));

        // 修改不自动创建采购单：没有采购单审计事件，审计仅增加一条补货覆盖。
        List<JsonNode> overrideEvents = auditEventsByAction("REPLENISHMENT_OVERRIDE");
        assertThat(overrideEvents).hasSize(overrideEventsBefore + 1);
        assertThat(allAuditEvents().stream()
                .filter(item -> item.path("action").asText().contains("PURCHASE_ORDER"))).isEmpty();

        // 再次覆盖：最新覆盖生效，历史审计保留，原始建议仍为 100。
        String secondReason = "仓储备货计划下调。";
        ResponseEntity<String> second = send(HttpMethod.POST, OVERRIDE_PATH, "op-purchaser", null,
                "{\"quantity\":80,\"reason\":\"" + secondReason + "\"}");
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode secondResult = json(second);
        assertThat(secondResult.path("suggestion").path("suggestion").asInt()).isEqualTo(100);
        assertThat(secondResult.path("suggestion").path("effectiveQuantity").asInt()).isEqualTo(80);
        assertThat(secondResult.path("suggestion").path("override").path("quantity").asInt()).isEqualTo(80);
        assertThat(secondResult.path("suggestion").path("override").path("originalSuggestion").asInt())
                .isEqualTo(100);
        assertThat(secondResult.path("suggestion").path("override").path("reason").asText())
                .isEqualTo(secondReason);
        assertThat(secondResult.path("overrideId").asLong()).isGreaterThan(result.path("overrideId").asLong());
        assertThat(auditEventsByAction("REPLENISHMENT_OVERRIDE")).hasSize(overrideEventsBefore + 2);
        assertThat(suggestion("op-purchaser").path("effectiveQuantity").asInt()).isEqualTo(80);
    }
}
