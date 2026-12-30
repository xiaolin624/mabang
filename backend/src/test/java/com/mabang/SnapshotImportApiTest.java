package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T14：真实 1688 快照刷新（运维/演示导入入口）的 HTTP API 接缝。
 * 使用独立内存库，全部通过公开 HTTP 接口/运维入口断言，不 mock 领域服务、不直接查库。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mabang-t14-import-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class SnapshotImportApiTest extends ApiTestSupport {

    private static final String OPS_TOKEN = "local-demo-ops-token";
    private static final String OPS_PATH = "/ops/snapshots/import";
    private static final String IMPORTS_PATH = "/api/catalog/snapshot-imports";
    private static final String BASELINE_SNAPSHOT = "1688-public-seo-2026-12-29";

    private Path locateBaselineFile() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 5 && current != null; depth += 1) {
            Path candidate = current.resolve("data").resolve("snapshots").resolve("1688-offers.json");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new AssertionError("找不到基线快照 data/snapshots/1688-offers.json（user.dir="
                + System.getProperty("user.dir") + "）");
    }

    private String baselineBody() {
        try {
            return Files.readString(locateBaselineFile(), StandardCharsets.UTF_8);
        } catch (Exception error) {
            throw new AssertionError("读取基线快照失败", error);
        }
    }

    private ObjectNode baselineTree() {
        try {
            return (ObjectNode) objectMapper.readTree(baselineBody());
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

    private ObjectNode newSnapshotTree(String snapshotId) {
        ObjectNode tree = baselineTree();
        tree.put("snapshotId", snapshotId);
        tree.put("capturedAt", "2026-12-30T09:30:00+08:00");
        for (JsonNode offer : tree.withArray("offers")) {
            ((ObjectNode) offer.get("provenance")).put("capturedAt", "2026-12-30T09:30:00+08:00");
        }
        return tree;
    }

    private ObjectNode findOffer(ObjectNode snapshot, String offerId) {
        for (JsonNode offer : snapshot.withArray("offers")) {
            if (offerId.equals(offer.path("offerId").asText())) {
                return (ObjectNode) offer;
            }
        }
        throw new AssertionError("快照中没有货源 " + offerId);
    }

    private ObjectNode copyOfferWithId(String offerId) {
        ObjectNode source = baselineTree().withArray("offers").get(0).deepCopy();
        source.put("platform", "1688");
        source.put("offerId", offerId);
        source.put("title", "测试用真实货源结构新增杯 " + offerId);
        source.put("url", "https://detail.1688.com/offer/" + offerId + ".html");
        source.put("imageUrl", "https://cbu01.alicdn.com/img/ibank/test-" + offerId + ".jpg");
        return source;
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

    private ObjectNode refreshedSnapshotTree(String snapshotId) {
        ObjectNode tree = newSnapshotTree(snapshotId);
        ObjectNode updated = findOffer(tree, "1055156460227");
        updated.put("title", "测试刷新标题 定制款 316 不锈钢吸管保温杯");
        updated.put("listPrice", "13.10");
        ((ObjectNode) updated.get("supplier")).put("name", "永康市测试刷新工贸有限公司");
        ((ObjectNode) updated.get("supplier")).put("yearsOnPlatform", 4);

        findOffer(tree, "1080236710938").put("imageUrl",
                "https://cbu01.alicdn.com/img/ibank/refreshed-1080236710938.jpg");

        ObjectNode added = copyOfferWithId("9990000000001");
        ((ObjectNode) added.get("supplier")).put("name", "测试新增供应商");
        tree.withArray("offers").add(added);

        removeOffer(tree, "1091495901844");
        tree.put("offerCount", tree.withArray("offers").size());
        return tree;
    }

    private ResponseEntity<String> postOps(String token, String sourceName, String body) {
        Map<String, String> headers = new java.util.LinkedHashMap<>();
        if (token != null) {
            headers.put("X-Ops-Token", token);
        }
        headers.put("X-Ops-Source", sourceName == null ? "test-snapshot.json" : sourceName);
        return send(HttpMethod.POST, OPS_PATH, null, headers, body);
    }

    private JsonNode imports(String operator) {
        ResponseEntity<String> response = get(IMPORTS_PATH, operator);
        assertThat(response.getStatusCode()).as("GET 导入记录：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode summary(String operator) {
        ResponseEntity<String> response = get("/api/catalog/summary", operator);
        assertThat(response.getStatusCode()).as("GET 目录概览：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private JsonNode getOk(String path, String operator) {
        ResponseEntity<String> response = get(path, operator);
        assertThat(response.getStatusCode()).as("GET %s：%s", path, response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private List<JsonNode> auditEvents(String action) {
        List<JsonNode> events = new ArrayList<>();
        int page = 1;
        while (true) {
            ResponseEntity<String> response = get("/api/audit-events", "op-owner",
                    Map.of("page", String.valueOf(page), "size", "100"));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode body = json(response);
            body.path("items").forEach(item -> {
                if (action.equals(item.path("action").asText())) {
                    events.add(item);
                }
            });
            if (page >= body.path("totalPages").asInt()) {
                break;
            }
            page += 1;
        }
        return events;
    }

    private void assertError(ResponseEntity<String> response, HttpStatus status, String category, String code) {
        assertThat(response.getStatusCode()).as("响应体：%s", response.getBody()).isEqualTo(status);
        JsonNode error = json(response);
        assertThat(error.path("category").asText()).as("错误大类：%s", error).isEqualTo(category);
        assertThat(error.path("code").asText()).as("错误代码：%s", error).isEqualTo(code);
        assertThat(error.path("message").asText()).containsPattern("[\\u4e00-\\u9fa5]");
        assertThat(error.path("path").asText()).isEqualTo(OPS_PATH);
    }

    @Test
    @Order(1)
    void ops_import_requires_token_rejects_bad_snapshots_atomically_and_replays_baseline_idempotently() {
        // 基线读取入口：只读列表对所有演示角色可用，并已记录 120 条基线种子导入。
        JsonNode initial = imports("op-owner");
        assertThat(initial.path("total").asInt()).isEqualTo(1);
        JsonNode baselineImport = initial.path("items").get(0);
        assertThat(baselineImport.path("snapshotId").asText()).isEqualTo(BASELINE_SNAPSHOT);
        assertThat(baselineImport.path("offersInSnapshot").asInt()).isEqualTo(120);
        assertThat(baselineImport.path("totalOffersAfter").asInt()).isEqualTo(120);
        assertThat(baselineImport.path("addedCount").asInt()).isEqualTo(120);
        assertThat(baselineImport.path("importedAt").asText()).isNotBlank();
        assertThat(imports("op-store").path("total").asInt()).isEqualTo(1);

        // 运维导入入口只接受受控令牌：缺失/错误令牌为权限错误（403），不是业务角色流程接口。
        assertError(postOps(null, null, baselineBody()), HttpStatus.FORBIDDEN, "PERMISSION", "OPS_TOKEN_REQUIRED");
        assertError(postOps("wrong-token", null, baselineBody()), HttpStatus.FORBIDDEN, "PERMISSION",
                "OPS_TOKEN_INVALID");

        // 采购角色不能通过普通流程接口导入：/api 下只有只读 GET；POST 不被支持（非导入动作）。
        ResponseEntity<String> purchaserPost = send(HttpMethod.POST, IMPORTS_PATH, "op-purchaser", null, "{}");
        assertThat(purchaserPost.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            ResponseEntity<String> me = get("/api/me", operator);
            assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(json(me).path("permissions").toString()).doesNotContain("OPS").doesNotContain("IMPORT");
        }

        // 坏文件：不是合法 JSON，返回可识别的输入错误。
        assertError(postOps(OPS_TOKEN, "broken.json", "{ this is not json"), HttpStatus.UNPROCESSABLE_ENTITY,
                "INPUT", "INVALID_SNAPSHOT_JSON");

        // 缺失必填字段、重复平台商品标识、来源元数据坏、来源链接与商品标识不一致都在写入前被拒绝。
        ObjectNode missingField = newSnapshotTree("1688-public-seo-2026-12-30-bad-title");
        findOffer(missingField, "962583634459").remove("title");
        ResponseEntity<String> missingResponse = postOps(OPS_TOKEN, "missing-title.json", write(missingField));
        assertError(missingResponse, HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_SNAPSHOT");
        JsonNode missingBody = json(missingResponse);
        assertThat(missingBody.path("details").path("errors").toString()).contains("offers").contains("title");

        ObjectNode duplicateId = newSnapshotTree("1688-public-seo-2026-12-30-duplicate");
        duplicateId.withArray("offers").add(copyOfferWithId("962583634459"));
        duplicateId.put("offerCount", 121);
        ResponseEntity<String> duplicateResponse = postOps(OPS_TOKEN, "duplicate.json", write(duplicateId));
        assertError(duplicateResponse, HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_SNAPSHOT");
        assertThat(json(duplicateResponse).path("details").path("errors").toString())
                .contains("offerId").contains("重复");

        ObjectNode badSource = newSnapshotTree("1688-public-seo-2026-12-30-bad-source");
        ((ObjectNode) badSource.withArray("sourceSummaries").get(0)).put("sha256", "not-a-sha256");
        ResponseEntity<String> badSourceResponse = postOps(OPS_TOKEN, "bad-source.json", write(badSource));
        assertError(badSourceResponse, HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_SNAPSHOT");
        assertThat(json(badSourceResponse).path("details").path("errors").toString())
                .contains("sourceSummaries").contains("sha256");

        ObjectNode badIdentity = newSnapshotTree("1688-public-seo-2026-12-30-bad-identity");
        findOffer(badIdentity, "962583634459").put("url", "https://detail.1688.com/offer/1111111111111.html");
        ResponseEntity<String> badIdentityResponse = postOps(OPS_TOKEN, "bad-identity.json", write(badIdentity));
        assertError(badIdentityResponse, HttpStatus.UNPROCESSABLE_ENTITY, "INPUT", "INVALID_SNAPSHOT");
        assertThat(json(badIdentityResponse).path("details").path("errors").toString())
                .contains("offers").contains("url");

        // 失败不留下半成品：同一份快照里先放一条合法新增货源、再放一条缺标题的坏货源，整体拒绝。
        ObjectNode mixed = newSnapshotTree("1688-public-seo-2026-12-30-mixed");
        ArrayNode mixedOffers = mixed.withArray("offers");
        mixedOffers.insert(0, copyOfferWithId("9990000000001"));
        ((ObjectNode) mixedOffers.get(1)).remove("title");
        mixed.put("offerCount", 121);
        assertError(postOps(OPS_TOKEN, "mixed.json", write(mixed)), HttpStatus.UNPROCESSABLE_ENTITY,
                "INPUT", "INVALID_SNAPSHOT");
        assertThat(get("/api/catalog/offers/9990000000001", "op-owner").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        // 所有失败后目录与导入记录保持原样。
        JsonNode afterFailures = summary("op-owner");
        assertThat(afterFailures.path("counts").path("offers").asInt()).isEqualTo(120);
        assertThat(afterFailures.path("snapshot").path("snapshotId").asText()).isEqualTo(BASELINE_SNAPSHOT);
        assertThat(afterFailures.path("sources").size()).isEqualTo(2);
        assertThat(imports("op-owner").path("total").asInt()).isEqualTo(1);

        // 幂等导入：重复提交同一份基线快照版本不新增/重复写入，返回既有导入记录。
        ResponseEntity<String> replay = postOps(OPS_TOKEN, "data/snapshots/1688-offers.json", baselineBody());
        assertThat(replay.getStatusCode()).as("幂等重放：%s", replay.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode replayBody = json(replay);
        assertThat(replayBody.path("status").asText()).isEqualTo("IDEMPOTENT_REPLAY");
        assertThat(replayBody.path("idempotentReplay").asBoolean()).isTrue();
        assertThat(replayBody.path("changed").asBoolean()).isFalse();
        assertThat(replayBody.path("importRecord").path("snapshotId").asText()).isEqualTo(BASELINE_SNAPSHOT);
        assertThat(replayBody.path("importRecord").path("importId").asLong())
                .isEqualTo(baselineImport.path("importId").asLong());
        assertThat(summary("op-owner").path("counts").path("offers").asInt()).isEqualTo(120);
        assertThat(imports("op-owner").path("total").asInt()).isEqualTo(1);

        // 幂等重放也留下审计来源（运维来源，不是业务角色）。
        List<JsonNode> replayAudits = auditEvents("SNAPSHOT_IMPORT_REPLAYED");
        assertThat(replayAudits).isNotEmpty();
        assertThat(replayAudits.get(0).path("source").asText()).isEqualTo("DEMO_OPERATIONS");
        assertThat(replayAudits.get(0).path("operator").path("role").asText()).isEqualTo("DEMO_OPS");

        // 同一快照版本仅 JSON 排版不同（重新序列化基线快照，字段语义一致）：仍幂等重放，不误报版本冲突。
        ResponseEntity<String> semanticReplay = postOps(OPS_TOKEN, "reformatted-baseline.json",
                write(baselineTree()));
        assertThat(semanticReplay.getStatusCode()).as("语义重放：%s", semanticReplay.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode semanticBody = json(semanticReplay);
        assertThat(semanticBody.path("status").asText()).isEqualTo("IDEMPOTENT_REPLAY");
        assertThat(semanticBody.path("idempotentReplay").asBoolean()).isTrue();
        assertThat(semanticBody.path("changed").asBoolean()).isFalse();
        assertThat(semanticBody.path("importRecord").path("importId").asLong())
                .isEqualTo(baselineImport.path("importId").asLong());
        assertThat(summary("op-owner").path("counts").path("offers").asInt()).isEqualTo(120);
        assertThat(imports("op-owner").path("total").asInt()).isEqualTo(1);
    }

    @Test
    @Order(2)
    void import_adds_updates_deactivates_by_platform_id_with_summary_read_only_records_and_idempotent_replay() {
        String snapshotId = "1688-public-seo-2026-12-30";
        ObjectNode tree = refreshedSnapshotTree(snapshotId);
        String body = write(tree);

        ResponseEntity<String> response = postOps(OPS_TOKEN, "data/snapshots/" + snapshotId + ".json", body);
        assertThat(response.getStatusCode()).as("导入响应：%s", response.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode result = json(response);
        assertThat(result.path("status").asText()).isEqualTo("IMPORTED");
        assertThat(result.path("idempotentReplay").asBoolean()).isFalse();
        assertThat(result.path("changed").asBoolean()).isTrue();
        assertThat(result.path("auditEventId").isNumber()).isTrue();
        JsonNode record = result.path("importRecord");
        long importId = record.path("importId").asLong();
        assertThat(record.path("snapshotId").asText()).isEqualTo(snapshotId);
        assertThat(record.path("offersInSnapshot").asInt()).isEqualTo(120);
        assertThat(record.path("totalOffersAfter").asInt()).isEqualTo(121);
        assertThat(record.path("addedCount").asInt()).isEqualTo(1);
        assertThat(record.path("updatedCount").asInt()).isEqualTo(2);
        assertThat(record.path("deactivatedCount").asInt()).isEqualTo(1);
        assertThat(record.path("unchangedCount").asInt()).isEqualTo(117);
        assertThat(record.path("importedAt").asText()).isNotBlank();
        assertThat(record.path("importedByName").asText()).isEqualTo("演示运维导入");
        assertThat(record.path("changes").size()).isEqualTo(4);
        assertThat(record.path("changes").toString())
                .contains("ADDED").contains("UPDATED").contains("DEACTIVATED")
                .contains("9990000000001").contains("1055156460227")
                .contains("1091495901844").contains("listPrice")
                .contains("\"before\":\"13.00\"").contains("\"after\":\"13.10\"")
                .contains("图片未缓存/不可用");

        // 目录按平台商品标识更新或新增；更新后的货源带新快照来源元数据。
        JsonNode updated = getOk("/api/catalog/offers/1055156460227", "op-owner").path("offer");
        assertThat(updated.path("title").asText()).isEqualTo("测试刷新标题 定制款 316 不锈钢吸管保温杯");
        assertThat(updated.path("listPrice").asText()).isEqualTo("13.10");
        assertThat(updated.path("supplier").path("name").asText()).isEqualTo("永康市测试刷新工贸有限公司");
        assertThat(updated.path("supplier").path("yearsOnPlatform").asInt()).isEqualTo(4);
        assertThat(updated.path("provenance").path("snapshotId").asText()).isEqualTo(snapshotId);
        assertThat(updated.path("provenance").path("capturedAt").asText()).isEqualTo("2026-12-30T09:30:00+08:00");
        assertThat(updated.path("activeForNewPurchase").asBoolean()).isTrue();
        // 主 SKU 仍绑定原有 4 条货源（只停用不删除绑定）。
        JsonNode sku = getOk("/api/catalog/skus/SKU-0001", "op-owner");
        assertThat(sku.path("offers").size()).isEqualTo(4);

        // 新货源可见，新增但本地未缓存图片 → imageCached=false，不使用替代图，也不让导入失败。
        JsonNode added = getOk("/api/catalog/offers/9990000000001", "op-owner").path("offer");
        assertThat(added.path("title").asText()).contains("新增杯");
        assertThat(added.path("imageCached").asBoolean()).isFalse();
        assertThat(added.path("activeForNewPurchase").asBoolean()).isTrue();
        assertThat(added.path("skuCode").isNull() || added.path("skuCode").isMissingNode()).isTrue();
        assertThat(json(get("/api/catalog/offers", "op-owner", Map.of("keyword", "9990000000001")))
                .path("total").asInt()).isEqualTo(1);
        // 图片 URL 变更的已有货源：旧本地图不能再冒充新图，标记未缓存/不可用。
        JsonNode imageChanged = getOk("/api/catalog/offers/1080236710938", "op-owner").path("offer");
        assertThat(imageChanged.path("imageCached").asBoolean()).isFalse();
        assertThat(imageChanged.path("activeForNewPurchase").asBoolean()).isTrue();

        // 新快照中缺失的货源保留、停用为不可用于新采购，来源证据仍指向其原基线快照。
        JsonNode deactivated = getOk("/api/catalog/offers/1091495901844", "op-owner").path("offer");
        assertThat(deactivated.path("title").asText()).isNotBlank();
        assertThat(deactivated.path("activeForNewPurchase").asBoolean()).isFalse();
        assertThat(deactivated.path("provenance").path("snapshotId").asText()).isEqualTo(BASELINE_SNAPSHOT);
        assertThat(deactivated.path("listPrice").asText()).isEqualTo("13.50");
        assertThat(deactivated.path("imageCached").asBoolean()).isTrue();
        assertThat(deactivated.path("skuCode").asText()).isEqualTo("SKU-0001");

        // 目录概览：当前快照为最新导入版本，来源证据切换为该快照提供的元数据；总货源数含保留的停用货源。
        JsonNode summary = summary("op-owner");
        assertThat(summary.path("counts").path("offers").asInt()).isEqualTo(121);
        assertThat(summary.path("counts").path("internalSkus").asInt()).isEqualTo(117);
        assertThat(summary.path("counts").path("cachedImages").asInt()).isEqualTo(118);
        assertThat(summary.path("counts").path("missingImages").asInt()).isEqualTo(3);
        assertThat(summary.path("snapshot").path("snapshotId").asText()).isEqualTo(snapshotId);
        assertThat(summary.path("snapshot").path("offerCount").asInt()).isEqualTo(120);
        assertThat(summary.path("sources").size()).isEqualTo(2);

        // 只读导入记录：展示快照版本、导入时间、货源总数与变更摘要；所有演示角色只读可见。
        JsonNode imports = imports("op-owner");
        assertThat(imports.path("total").asInt()).isEqualTo(2);
        assertThat(imports.path("currentSnapshotId").asText()).isEqualTo(snapshotId);
        JsonNode newest = imports.path("items").get(0);
        assertThat(newest.path("importId").asLong()).isEqualTo(importId);
        assertThat(newest.path("snapshotId").asText()).isEqualTo(snapshotId);
        assertThat(newest.path("offersInSnapshot").asInt()).isEqualTo(120);
        assertThat(newest.path("totalOffersAfter").asInt()).isEqualTo(121);
        assertThat(newest.path("importedAt").asText()).isNotBlank();
        assertThat(newest.path("changes").size()).isEqualTo(4);
        assertThat(imports.path("items").get(1).path("snapshotId").asText()).isEqualTo(BASELINE_SNAPSHOT);
        for (String operator : List.of("op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            assertThat(imports(operator).path("total").asInt()).isEqualTo(2);
        }

        // 导入审计：明确来源（运维导入）、操作身份、变更计数与边界；不是任何业务角色动作。
        List<JsonNode> importAudits = auditEvents("SNAPSHOT_IMPORTED");
        assertThat(importAudits).isNotEmpty();
        JsonNode audit = importAudits.get(0);
        assertThat(audit.path("source").asText()).isEqualTo("DEMO_OPERATIONS");
        assertThat(audit.path("operator").path("id").asText()).isEqualTo("ops-import");
        assertThat(audit.path("operator").path("role").asText()).isEqualTo("DEMO_OPS");
        assertThat(audit.path("objectId").asText()).isEqualTo(snapshotId);
        assertThat(audit.path("details").path("addedCount").asInt()).isEqualTo(1);
        assertThat(audit.path("details").path("updatedCount").asInt()).isEqualTo(2);
        assertThat(audit.path("details").path("deactivatedCount").asInt()).isEqualTo(1);
        assertThat(audit.path("details").path("doesNotFetch1688").asBoolean()).isTrue();

        // 幂等重放同一新快照：不新增导入记录、不重复变更。
        ResponseEntity<String> replay = postOps(OPS_TOKEN, "replayed.json", body);
        assertThat(replay.getStatusCode()).as("幂等重放：%s", replay.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode replayBody = json(replay);
        assertThat(replayBody.path("status").asText()).isEqualTo("IDEMPOTENT_REPLAY");
        assertThat(replayBody.path("idempotentReplay").asBoolean()).isTrue();
        assertThat(replayBody.path("changed").asBoolean()).isFalse();
        assertThat(replayBody.path("importRecord").path("importId").asLong()).isEqualTo(importId);
        assertThat(imports("op-owner").path("total").asInt()).isEqualTo(2);
        assertThat(summary("op-owner").path("counts").path("offers").asInt()).isEqualTo(121);

        // 同版本不同内容：业务状态冲突 409，不覆盖既有版本、不产生半成品。
        ObjectNode conflicting = refreshedSnapshotTree(snapshotId);
        findOffer(conflicting, "9990000000001").put("listPrice", "1.23");
        ResponseEntity<String> conflict = postOps(OPS_TOKEN, "conflict.json", write(conflicting));
        assertThat(conflict.getStatusCode()).as("版本冲突：%s", conflict.getBody()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode conflictError = json(conflict);
        assertThat(conflictError.path("category").asText()).isEqualTo("BUSINESS_STATE");
        assertThat(conflictError.path("code").asText()).isEqualTo("SNAPSHOT_VERSION_CONFLICT");
        assertThat(conflictError.path("path").asText()).isEqualTo(OPS_PATH);
        assertThat(getOk("/api/catalog/offers/9990000000001", "op-owner").path("offer").path("listPrice").asText())
                .isNotEqualTo("1.23");
        assertThat(imports("op-owner").path("total").asInt()).isEqualTo(2);
        assertThat(summary("op-owner").path("counts").path("offers").asInt()).isEqualTo(121);
    }

    @Test
    @Order(3)
    void snapshot_refresh_invalidates_ai_index_and_uncached_or_changed_images_are_skipped_not_faked() {
        // 刷新后首次检索：索引按当前 121 条货源重建；旧图缓存失效的新货源与新增货源明确跳过，不伪造替代图。
        ResponseEntity<String> firstSearch = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "tiny.webp", "image/webp", classpathBytes("/ai/tiny.webp"));
        assertThat(firstSearch.getStatusCode()).as("AI 检索：%s", firstSearch.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode first = json(firstSearch);
        assertThat(first.path("index").path("state").asText()).isEqualTo("READY");
        assertThat(first.path("index").path("totalOffers").asInt()).isEqualTo(121);
        assertThat(first.path("index").path("indexedOffers").asInt()).isEqualTo(118);
        assertThat(first.path("index").path("skippedOffers").size()).isEqualTo(3);
        assertThat(first.path("index").path("skippedOffers").toString())
                .contains("1043822428588").contains("9990000000001").contains("1080236710938");
        assertThat(first.toString()).doesNotContain("fakeImage").doesNotContain("placeholder");
        JsonNode statusBefore = getOk("/api/ai/status", "op-owner");
        assertThat(statusBefore.path("index").path("state").asText()).isEqualTo("READY");
        assertThat(statusBefore.path("index").path("totalOffers").asInt()).isEqualTo(121);

        // 再导入一个新增货源的新快照：货源集合变化，T2 索引必须失效/可重建。
        String snapshotId = "1688-public-seo-2027-01-01";
        ObjectNode tree = refreshedSnapshotTree(snapshotId);
        ObjectNode extra = copyOfferWithId("9990000000003");
        ((ObjectNode) extra.get("supplier")).put("name", "测试新增供应商三");
        tree.withArray("offers").add(extra);
        tree.put("offerCount", tree.withArray("offers").size());
        ResponseEntity<String> imported = postOps(OPS_TOKEN, "data/snapshots/" + snapshotId + ".json", write(tree));
        assertThat(imported.getStatusCode()).as("导入新快照：%s", imported.getBody()).isEqualTo(HttpStatus.OK);
        JsonNode importedRecord = json(imported).path("importRecord");
        assertThat(importedRecord.path("addedCount").asInt()).isEqualTo(1);
        assertThat(importedRecord.path("updatedCount").asInt()).isZero();
        assertThat(importedRecord.path("deactivatedCount").asInt()).isZero();
        assertThat(importedRecord.path("unchangedCount").asInt()).isEqualTo(120);
        assertThat(importedRecord.path("totalOffersAfter").asInt()).isEqualTo(122);

        JsonNode staleStatus = getOk("/api/ai/status", "op-owner");
        assertThat(staleStatus.path("index").path("state").asText()).isEqualTo("NOT_BUILT");
        assertThat(staleStatus.path("index").path("totalOffers").asInt()).isEqualTo(122);
        assertThat(staleStatus.path("index").path("indexedOffers").asInt()).isZero();
        assertThat(staleStatus.path("index").path("skippedOffers").size()).isEqualTo(4);

        // 索引可重建：新增但未缓存图片的货源、图片源变化后旧缓存失效的货源均明确跳过（无外网下载）。
        ResponseEntity<String> rebuiltSearch = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "tiny.webp", "image/webp", classpathBytes("/ai/tiny.webp"));
        assertThat(rebuiltSearch.getStatusCode()).as("重建后检索：%s", rebuiltSearch.getBody())
                .isEqualTo(HttpStatus.OK);
        JsonNode rebuilt = json(rebuiltSearch);
        assertThat(rebuilt.path("index").path("state").asText()).isEqualTo("READY");
        assertThat(rebuilt.path("index").path("totalOffers").asInt()).isEqualTo(122);
        assertThat(rebuilt.path("index").path("indexedOffers").asInt()).isEqualTo(118);
        JsonNode skipped = rebuilt.path("index").path("skippedOffers");
        assertThat(skipped.size()).isEqualTo(4);
        Map<String, String> reasonById = new java.util.LinkedHashMap<>();
        skipped.forEach(item -> reasonById.put(item.path("offerId").asText(), item.path("reason").asText()));
        assertThat(reasonById).containsEntry("1043822428588", "IMAGE_NOT_CACHED")
                .containsEntry("9990000000001", "IMAGE_NOT_CACHED")
                .containsEntry("9990000000003", "IMAGE_NOT_CACHED")
                .containsEntry("1080236710938", "IMAGE_CACHE_STALE");
    }
}
