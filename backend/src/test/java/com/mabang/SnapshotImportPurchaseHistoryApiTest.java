package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T14 + T5：快照刷新不改写历史采购单冻结值；新快照缺失货源停用后，新采购单复用 T5 检查拒绝该货源；
 * 新采购单使用新快照价格/供应商/标题，旧采购单仍显示冻结值。独立内存库，仅通过公开 HTTP API 与运维入口断言。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t14-history-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class SnapshotImportPurchaseHistoryApiTest extends ApiTestSupport {

    private static final String OPS_TOKEN = "local-demo-ops-token";
    private static final String MAIN_SKU = "SKU-0001";
    private static final String MAIN_OFFER = "962583634459";
    private static final String OTHER_OFFER = "1055156460227";
    private static final String REFRESHED_SNAPSHOT = "1688-public-seo-2026-12-31";

    private static JsonNode detailBeforeRefresh;
    private static JsonNode creationBeforeRefresh;

    private Path locateBaselineFile() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 5 && current != null; depth += 1) {
            Path candidate = current.resolve("data").resolve("snapshots").resolve("1688-offers.json");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new AssertionError("找不到基线快照 data/snapshots/1688-offers.json");
    }

    private ObjectNode baselineTree() {
        try {
            return (ObjectNode) objectMapper.readTree(Files.readString(locateBaselineFile(), StandardCharsets.UTF_8));
        } catch (Exception error) {
            throw new AssertionError("解析基线快照失败", error);
        }
    }

    private String write(ObjectNode tree) {
        try {
            return objectMapper.writeValueAsString(tree);
        } catch (Exception error) {
            throw new AssertionError("序列化快照失败", error);
        }
    }

    /** 递归反转 JSON 对象字段顺序（业务语义不变，文件字节与字段顺序变化）。 */
    private JsonNode reverseFields(JsonNode node) {
        if (node.isObject()) {
            ObjectNode reversed = objectMapper.createObjectNode();
            List<String> names = new ArrayList<>();
            node.fieldNames().forEachRemaining(names::add);
            for (int index = names.size() - 1; index >= 0; index -= 1) {
                String name = names.get(index);
                reversed.set(name, reverseFields(node.get(name)));
            }
            return reversed;
        }
        if (node.isArray()) {
            ArrayNode reversed = objectMapper.createArrayNode();
            for (JsonNode item : node) {
                reversed.add(reverseFields(item));
            }
            return reversed;
        }
        return node;
    }

    private ObjectNode findOffer(ObjectNode snapshot, String offerId) {
        for (JsonNode offer : snapshot.withArray("offers")) {
            if (offerId.equals(offer.path("offerId").asText())) {
                return (ObjectNode) offer;
            }
        }
        throw new AssertionError("快照中没有货源 " + offerId);
    }

    private void removeOffer(ObjectNode snapshot, String offerId) {
        ArrayNode offers = snapshot.withArray("offers");
        for (int i = 0; i < offers.size(); i += 1) {
            if (offerId.equals(offers.get(i).path("offerId").asText())) {
                offers.remove(i);
                return;
            }
        }
        throw new AssertionError("快照中没有货源 " + offerId);
    }

    private ResponseEntity<String> postOps(String body) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Ops-Token", OPS_TOKEN);
        headers.put("X-Ops-Source", "test-history-snapshot.json");
        return send(HttpMethod.POST, "/ops/snapshots/import", null, headers, body);
    }

    private ResponseEntity<String> confirmSource(String offerId) {
        return send(HttpMethod.POST, "/api/sourcing/skus/" + MAIN_SKU + "/confirm", "op-purchaser", null,
                "{\"offerId\":\"" + offerId + "\"}");
    }

    private ResponseEntity<String> overrideSuggestion(int quantity, String reason) {
        return send(HttpMethod.POST, "/api/replenishment/suggestions/" + MAIN_SKU + "/override", "op-purchaser",
                null, "{\"quantity\":" + quantity + ",\"reason\":\"" + reason + "\"}");
    }

    private String orderBody(String offerId, int quantity) {
        return "{\"lines\":[{\"skuCode\":\"" + MAIN_SKU + "\",\"offerId\":\"" + offerId + "\",\"quantity\":"
                + quantity + ",\"allocations\":[{\"warehouseId\":\"WH-SZ\",\"quantity\":50},"
                + "{\"warehouseId\":\"WH-YW\",\"quantity\":50}]}]}";
    }

    private ResponseEntity<String> createOrder(String offerId, int quantity) {
        return send(HttpMethod.POST, "/api/purchase-orders", "op-purchaser", null, orderBody(offerId, quantity));
    }

    private JsonNode orderDetail(String purchaseOrderId) {
        ResponseEntity<String> response = get("/api/purchase-orders/" + purchaseOrderId, "op-owner");
        assertThat(response.getStatusCode()).as("GET 采购单：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private ResponseEntity<String> getOrder(String purchaseOrderId) {
        return get("/api/purchase-orders/" + purchaseOrderId, "op-owner");
    }

    @Test
    @Order(1)
    void refreshed_snapshot_keeps_frozen_purchase_order_values_and_blocks_deactivated_offer_for_new_orders() {
        // 基线：采购人工确认主货源并创建 PO-0001（100 × ¥13.80 = ¥1,380.00，深圳 50 / 义乌 50）。
        ResponseEntity<String> confirm = confirmSource(MAIN_OFFER);
        assertThat(confirm.getStatusCode()).as("确认主货源：%s", confirm.getBody()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> created = createOrder(MAIN_OFFER, 100);
        assertThat(created.getStatusCode()).as("创建 PO-0001：%s", created.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode createdBody = json(created);
        String firstOrderId = createdBody.path("purchaseOrder").path("purchaseOrderId").asText();
        assertThat(firstOrderId).isEqualTo("PO-0001");
        detailBeforeRefresh = orderDetail(firstOrderId);
        JsonNode firstLine = detailBeforeRefresh.path("lines").get(0);
        assertThat(firstLine.path("offerTitle").asText()).contains("定制");
        assertThat(firstLine.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(firstLine.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(firstLine.path("sourceSnapshot").path("snapshotId").asText())
                .isEqualTo("1688-public-seo-2026-12-29");
        assertThat(detailBeforeRefresh.path("totalAmount").asText()).isEqualTo("1380.00");
        ResponseEntity<String> optionsBefore = get("/api/purchase-orders/creation-options", "op-purchaser");
        assertThat(optionsBefore.getStatusCode()).isEqualTo(HttpStatus.OK);
        creationBeforeRefresh = json(optionsBefore);
        assertThat(creationBeforeRefresh.path("confirmedSources").toString()).contains(MAIN_OFFER);

        // 采购已确认其他货源、补货覆盖 100；随后运维导入新快照：
        // 主货源标题/价格/供应商变化；OTHER_OFFER 从新快照缺失（停用）；新增一条货源。
        assertThat(overrideSuggestion(100, "快照刷新前备货").getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<String> confirmOther = confirmSource(OTHER_OFFER);
        assertThat(confirmOther.getStatusCode()).as("确认其他货源：%s", confirmOther.getBody()).isEqualTo(HttpStatus.OK);

        ObjectNode tree = baselineTree();
        tree.put("snapshotId", REFRESHED_SNAPSHOT);
        tree.put("capturedAt", "2026-12-31T08:00:00+08:00");
        for (JsonNode offer : tree.withArray("offers")) {
            ((ObjectNode) offer.get("provenance")).put("capturedAt", "2026-12-31T08:00:00+08:00");
        }
        ObjectNode mainOffer = findOffer(tree, MAIN_OFFER);
        mainOffer.put("title", "2026-12-31 刷新后的主杯标题 定制款 316 不锈钢吸管保温杯");
        mainOffer.put("listPrice", "15.80");
        ((ObjectNode) mainOffer.get("supplier")).put("name", "永康市刷新后供应商有限公司");
        ((ObjectNode) mainOffer.get("supplier")).put("yearsOnPlatform", 11);
        removeOffer(tree, OTHER_OFFER);
        ObjectNode added = baselineTree().withArray("offers").get(0).deepCopy();
        added.put("offerId", "9990000000002");
        added.put("title", "测试用新增杯 9990000000002");
        added.put("url", "https://detail.1688.com/offer/9990000000002.html");
        added.put("imageUrl", "https://cbu01.alicdn.com/img/ibank/test-9990000000002.jpg");
        ((ObjectNode) added.get("supplier")).put("name", "测试新增供应商二");
        ((ObjectNode) added.get("provenance")).put("capturedAt", "2026-12-31T08:00:00+08:00");
        tree.withArray("offers").add(added);
        tree.put("offerCount", tree.withArray("offers").size());

        ResponseEntity<String> imported = postOps(write(tree));
        assertThat(imported.getStatusCode()).as("导入新快照：%s", imported.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode importRecord = json(imported).path("importRecord");
        assertThat(importRecord.path("snapshotId").asText()).isEqualTo(REFRESHED_SNAPSHOT);
        assertThat(importRecord.path("addedCount").asInt()).isEqualTo(1);
        assertThat(importRecord.path("updatedCount").asInt()).isEqualTo(1);
        assertThat(importRecord.path("deactivatedCount").asInt()).isEqualTo(1);
        assertThat(importRecord.path("unchangedCount").asInt()).isEqualTo(118);
        assertThat(importRecord.path("totalOffersAfter").asInt()).isEqualTo(121);

        // 历史采购单详情与刷新前完全一致：行、数量、单价、标题、供应商、来源快照、总额都未变化。
        JsonNode detailAfterRefresh = orderDetail(firstOrderId);
        assertThat(detailAfterRefresh).as("快照刷新不得改写历史采购单详情").isEqualTo(detailBeforeRefresh);
        JsonNode frozenLine = detailAfterRefresh.path("lines").get(0);
        assertThat(frozenLine.path("offerTitle").asText())
                .isEqualTo(detailBeforeRefresh.path("lines").get(0).path("offerTitle").asText())
                .contains("定制");
        assertThat(frozenLine.path("unitPrice").asText()).isEqualTo("13.80");
        assertThat(frozenLine.path("orderedQuantity").asInt()).isEqualTo(100);
        assertThat(frozenLine.path("lineAmount").asText()).isEqualTo("1380.00");
        assertThat(frozenLine.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(frozenLine.path("offerId").asText()).isEqualTo(MAIN_OFFER);
        assertThat(frozenLine.path("sourceSnapshot").path("snapshotId").asText())
                .isEqualTo("1688-public-seo-2026-12-29");
        assertThat(frozenLine.path("sourceSnapshot").path("capturedAt").asText())
                .isEqualTo("2026-12-29T18:02:53+08:00");
        assertThat(detailAfterRefresh.path("totalAmount").asText()).isEqualTo("1380.00");
        assertThat(detailAfterRefresh.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(detailAfterRefresh.path("lines").get(0).path("allocations").toString())
                .contains("WH-SZ").contains("WH-YW");

        // 目录中的货源已更新为新快照值；历史采购单仍冻结旧值。
        ResponseEntity<String> catalogOffer = get("/api/catalog/offers/" + MAIN_OFFER, "op-owner");
        assertThat(catalogOffer.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode offer = json(catalogOffer).path("offer");
        assertThat(offer.path("title").asText()).contains("2026-12-31 刷新后的主杯标题");
        assertThat(offer.path("listPrice").asText()).isEqualTo("15.80");
        assertThat(offer.path("supplier").path("name").asText()).isEqualTo("永康市刷新后供应商有限公司");
        assertThat(offer.path("provenance").path("snapshotId").asText()).isEqualTo(REFRESHED_SNAPSHOT);
        assertThat(offer.path("activeForNewPurchase").asBoolean()).isTrue();
        ResponseEntity<String> deactivated = get("/api/catalog/offers/" + OTHER_OFFER, "op-owner");
        assertThat(deactivated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(deactivated).path("offer").path("activeForNewPurchase").asBoolean()).isFalse();
        assertThat(json(deactivated).path("offer").path("skuCode").asText()).isEqualTo(MAIN_SKU);

        // 新采购单不能选择已停用货源：创建选项标为不可用，创建接口返回 409（复用 T5 检查）。
        ResponseEntity<String> optionsAfter = get("/api/purchase-orders/creation-options", "op-owner");
        assertThat(optionsAfter.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode otherOption = null;
        for (JsonNode option : json(optionsAfter).path("confirmedSources")) {
            if (OTHER_OFFER.equals(option.path("offerId").asText())) {
                otherOption = option;
            }
        }
        assertThat(otherOption).isNotNull();
        assertThat(otherOption.path("activeForNewPurchase").asBoolean()).isFalse();
        assertThat(otherOption.path("eligible").asBoolean()).isFalse();
        assertThat(otherOption.path("unavailableReason").asText()).contains("不可用于新采购");

        ResponseEntity<String> rejected = createOrder(OTHER_OFFER, 100);
        assertThat(rejected.getStatusCode()).as("停用货源创建采购单：%s", rejected.getBody())
                .isEqualTo(HttpStatus.CONFLICT);
        JsonNode rejectedError = json(rejected);
        assertThat(rejectedError.path("category").asText()).isEqualTo("BUSINESS_STATE");
        assertThat(rejectedError.path("code").asText()).isEqualTo("OFFER_INACTIVE_FOR_NEW_PURCHASE");
        assertThat(orderDetail(firstOrderId)).isEqualTo(detailBeforeRefresh);
        assertThat(orderDetail(firstOrderId).get("lines").size()).isEqualTo(1);

        // 重新人工确认仍可用于新采购的主货源后，新采购单使用新快照的标题/价格/供应商/来源。
        ResponseEntity<String> reconfirm = confirmSource(MAIN_OFFER);
        assertThat(reconfirm.getStatusCode()).as("重新确认主货源：%s", reconfirm.getBody())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<String> secondCreated = createOrder(MAIN_OFFER, 100);
        assertThat(secondCreated.getStatusCode()).as("创建 PO-0002：%s", secondCreated.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode secondBody = json(secondCreated);
        String secondOrderId = secondBody.path("purchaseOrder").path("purchaseOrderId").asText();
        assertThat(secondOrderId).isEqualTo("PO-0002");
        JsonNode secondLine = secondBody.path("purchaseOrder").path("lines").get(0);
        assertThat(secondLine.path("unitPrice").asText()).isEqualTo("15.80");
        assertThat(secondLine.path("lineAmount").asText()).isEqualTo("1580.00");
        assertThat(secondLine.path("offerTitle").asText()).contains("2026-12-31 刷新后的主杯标题");
        assertThat(secondLine.path("supplierName").asText()).isEqualTo("永康市刷新后供应商有限公司");
        assertThat(secondLine.path("sourceSnapshot").path("snapshotId").asText()).isEqualTo(REFRESHED_SNAPSHOT);
        assertThat(secondBody.path("purchaseOrder").path("totalAmount").asText()).isEqualTo("1580.00");
        // 旧采购单依然保持冻结值（没有被新采购单或刷新改写）。
        assertThat(orderDetail(firstOrderId)).isEqualTo(detailBeforeRefresh);
        assertThat(detailBeforeRefresh.path("lines").get(0).path("unitPrice").asText()).isEqualTo("13.80");
        // 采购单列表包含两张单，旧单金额仍为 1380.00。
        JsonNode list = json(get("/api/purchase-orders", "op-owner"));
        assertThat(list.path("total").asInt()).isEqualTo(2);
        boolean sawOld = false;
        for (JsonNode item : list.path("items")) {
            if (firstOrderId.equals(item.path("purchaseOrderId").asText())) {
                sawOld = true;
                assertThat(item.path("totalAmount").asText()).isEqualTo("1380.00");
                assertThat(item.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
            }
        }
        assertThat(sawOld).isTrue();

        // 再次导入一份不包含原主货源与其他货源的新快照：主货源也被停用（只停用、不删除），
        // 两张历史采购单仍完整显示各自创建时冻结的标题、供应商、来源、数量与单价。
        JsonNode secondDetailBeforeDeactivation = orderDetail(secondOrderId);
        ObjectNode removalTree = baselineTree();
        removalTree.put("snapshotId", "1688-public-seo-2027-01-01");
        removalTree.put("capturedAt", "2027-01-01T09:00:00+08:00");
        for (JsonNode snapshotOffer : removalTree.withArray("offers")) {
            ((ObjectNode) snapshotOffer.get("provenance")).put("capturedAt", "2027-01-01T09:00:00+08:00");
        }
        removeOffer(removalTree, MAIN_OFFER);
        removeOffer(removalTree, OTHER_OFFER);
        removalTree.put("offerCount", removalTree.withArray("offers").size());
        ResponseEntity<String> removalImport = postOps(write(removalTree));
        assertThat(removalImport.getStatusCode()).as("导入停用主货源的快照：%s", removalImport.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode removalRecord = json(removalImport).path("importRecord");
        assertThat(removalRecord.path("offersInSnapshot").asInt()).isEqualTo(118);
        assertThat(removalRecord.path("totalOffersAfter").asInt()).isEqualTo(121);
        assertThat(removalRecord.path("addedCount").asInt()).isZero();
        assertThat(removalRecord.path("updatedCount").asInt()).isZero();
        assertThat(removalRecord.path("deactivatedCount").asInt()).isEqualTo(2);
        assertThat(removalRecord.path("unchangedCount").asInt()).isEqualTo(118);

        assertThat(orderDetail(firstOrderId)).isEqualTo(detailBeforeRefresh);
        assertThat(orderDetail(secondOrderId)).isEqualTo(secondDetailBeforeDeactivation);
        assertThat(orderDetail(secondOrderId).path("lines").get(0).path("unitPrice").asText())
                .isEqualTo("15.80");
        ResponseEntity<String> deactivatedMainResponse = get("/api/catalog/offers/" + MAIN_OFFER, "op-owner");
        assertThat(deactivatedMainResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode deactivatedMain = json(deactivatedMainResponse).path("offer");
        assertThat(deactivatedMain.path("activeForNewPurchase").asBoolean()).isFalse();
        assertThat(deactivatedMain.path("skuCode").asText()).isEqualTo(MAIN_SKU);
        assertThat(deactivatedMain.path("listPrice").asText()).isEqualTo("15.80");
        assertThat(deactivatedMain.path("provenance").path("snapshotId").asText()).isEqualTo(REFRESHED_SNAPSHOT);

        ResponseEntity<String> deactivatedMainRejected = createOrder(MAIN_OFFER, 100);
        assertThat(deactivatedMainRejected.getStatusCode())
                .as("主货源停用后创建采购单：%s", deactivatedMainRejected.getBody())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(deactivatedMainRejected).path("code").asText())
                .isEqualTo("OFFER_INACTIVE_FOR_NEW_PURCHASE");
        assertThat(json(get("/api/purchase-orders", "op-owner")).path("total").asInt()).isEqualTo(2);
    }

    @Test
    @Order(2)
    void replaying_an_older_semantically_equivalent_snapshot_after_a_newer_version_is_idempotent_and_does_not_pollute_history() {
        // 当前状态（Order 1 之后）：主货源已由 2026-12-31 快照更新为 15.80；历史 PO-0001/PO-0002 冻结各自值。
        JsonNode frozenPo1 = orderDetail("PO-0001");
        JsonNode frozenPo2 = orderDetail("PO-0002");
        assertThat(frozenPo1).isEqualTo(detailBeforeRefresh);
        assertThat(frozenPo2.path("lines").get(0).path("unitPrice").asText()).isEqualTo("15.80");

        String snapshotA = "1688-public-seo-2027-02-01";
        ObjectNode treeA = baselineTree();
        treeA.put("snapshotId", snapshotA);
        treeA.put("capturedAt", "2027-02-01T08:00:00+08:00");
        for (JsonNode offer : treeA.withArray("offers")) {
            ((ObjectNode) offer.get("provenance")).put("capturedAt", "2027-02-01T08:00:00+08:00");
        }
        ObjectNode mainA = findOffer(treeA, MAIN_OFFER);
        mainA.put("title", "A 版本主杯标题 定制款 316 不锈钢吸管保温杯");
        mainA.put("listPrice", "16.20");
        ((ObjectNode) mainA.get("supplier")).put("name", "A 版本供应商有限公司");
        String bodyA = write(treeA);
        ResponseEntity<String> importedA = postOps(bodyA);
        assertThat(importedA.getStatusCode()).as("导入 A：%s", importedA.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode recordA = json(importedA).path("importRecord");
        assertThat(recordA.path("snapshotId").asText()).isEqualTo(snapshotA);
        long importIdA = recordA.path("importId").asLong();
        JsonNode offerA = json(get("/api/catalog/offers/" + MAIN_OFFER, "op-owner")).path("offer");
        assertThat(offerA.path("listPrice").asText()).isEqualTo("16.20");
        assertThat(offerA.path("provenance").path("snapshotId").asText()).isEqualTo(snapshotA);

        // 后续更高版本 B 更新同一批货源（offers.snapshot_id 全部移动到 B）。
        String snapshotB = "1688-public-seo-2027-03-01";
        ObjectNode treeB = baselineTree();
        treeB.put("snapshotId", snapshotB);
        treeB.put("capturedAt", "2027-03-01T08:00:00+08:00");
        for (JsonNode offer : treeB.withArray("offers")) {
            ((ObjectNode) offer.get("provenance")).put("capturedAt", "2027-03-01T08:00:00+08:00");
        }
        ObjectNode mainB = findOffer(treeB, MAIN_OFFER);
        mainB.put("title", "B 版本主杯标题 定制款 316 不锈钢吸管保温杯");
        mainB.put("listPrice", "17.30");
        ((ObjectNode) mainB.get("supplier")).put("name", "B 版本供应商有限公司");
        ResponseEntity<String> importedB = postOps(write(treeB));
        assertThat(importedB.getStatusCode()).as("导入 B：%s", importedB.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode offerB = json(get("/api/catalog/offers/" + MAIN_OFFER, "op-owner")).path("offer");
        assertThat(offerB.path("listPrice").asText()).isEqualTo("17.30");
        assertThat(offerB.path("provenance").path("snapshotId").asText()).isEqualTo(snapshotB);

        int importsBeforeReplay = json(get("/api/catalog/snapshot-imports", "op-owner")).path("total").asInt();

        // 再次提交旧版本 A：仅 JSON 字段顺序与排版变化（语义等价）→ 仍幂等返回原 A 导入记录，而不是 409。
        String reorderedA = write((ObjectNode) reverseFields(treeA));
        assertThat(reorderedA).isNotEqualTo(bodyA);
        ResponseEntity<String> replayA = postOps(reorderedA);
        assertThat(replayA.getStatusCode()).as("重放旧版本 A：%s", replayA.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode replayBody = json(replayA);
        assertThat(replayBody.path("status").asText()).isEqualTo("IDEMPOTENT_REPLAY");
        assertThat(replayBody.path("idempotentReplay").asBoolean()).isTrue();
        assertThat(replayBody.path("changed").asBoolean()).isFalse();
        assertThat(replayBody.path("importRecord").path("snapshotId").asText()).isEqualTo(snapshotA);
        assertThat(replayBody.path("importRecord").path("importId").asLong()).isEqualTo(importIdA);
        assertThat(json(get("/api/catalog/snapshot-imports", "op-owner")).path("total").asInt())
                .isEqualTo(importsBeforeReplay);

        // 旧版本重放不得污染当前目录（仍是 B 的值），也不得改写历史采购单冻结值。
        JsonNode offerAfterReplay = json(get("/api/catalog/offers/" + MAIN_OFFER, "op-owner")).path("offer");
        assertThat(offerAfterReplay.path("title").asText()).contains("B 版本主杯标题");
        assertThat(offerAfterReplay.path("listPrice").asText()).isEqualTo("17.30");
        assertThat(offerAfterReplay.path("supplier").path("name").asText()).isEqualTo("B 版本供应商有限公司");
        assertThat(offerAfterReplay.path("provenance").path("snapshotId").asText()).isEqualTo(snapshotB);
        assertThat(orderDetail("PO-0001")).isEqualTo(frozenPo1);
        assertThat(orderDetail("PO-0002")).isEqualTo(frozenPo2);
        assertThat(json(get("/api/purchase-orders", "op-owner")).path("total").asInt()).isEqualTo(2);

        // 相同 snapshotId A 但业务内容不同（价格变化）：仍必须 409，且不覆盖目录、不新增导入记录。
        ObjectNode differentA = treeA.deepCopy();
        findOffer(differentA, MAIN_OFFER).put("listPrice", "99.99");
        ResponseEntity<String> conflict = postOps(write(differentA));
        assertThat(conflict.getStatusCode()).as("同版本不同内容：%s", conflict.getBody())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(conflict).path("code").asText()).isEqualTo("SNAPSHOT_VERSION_CONFLICT");
        assertThat(json(get("/api/catalog/offers/" + MAIN_OFFER, "op-owner")).path("offer").path("listPrice").asText())
                .isEqualTo("17.30");
        assertThat(json(get("/api/catalog/snapshot-imports", "op-owner")).path("total").asInt())
                .isEqualTo(importsBeforeReplay);
        assertThat(orderDetail("PO-0001")).isEqualTo(frozenPo1);
        assertThat(orderDetail("PO-0002")).isEqualTo(frozenPo2);
    }
}
