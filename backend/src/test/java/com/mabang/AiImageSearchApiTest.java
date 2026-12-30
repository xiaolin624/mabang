package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T2：本地 AI 以图找货的 HTTP API 接缝。
 * 业务测试使用 application-test 中的确定性 AI 替身（固定向量），只验证契约与证据，不断言真实模型质量。
 */
class AiImageSearchApiTest extends ApiTestSupport {

    private static final String MAIN_IMAGE = "/static/images/1688/962583634459.jpg";

    @Test
    void purchaser_uploads_main_cup_image_and_receives_reliable_sku_and_offer_candidates_with_traceable_evidence() {
        ResponseEntity<String> response = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "main-cup.jpg", "image/jpeg", classpathBytes(MAIN_IMAGE));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);

        // 只返回 AI 建议：候选与证据，不会自动确认任何 SKU 或货源。
        assertThat(body.path("dataSource").asText()).isEqualTo("AI_SUGGESTION");
        assertThat(body.path("dataSourceLabel").asText()).isEqualTo("AI 建议");
        assertThat(body.path("threshold").asDouble()).isEqualTo(0.90);
        assertThat(body.path("topK").asInt()).isEqualTo(5);
        assertThat(body.path("reliableMatch").asBoolean()).isTrue();
        assertThat(body.path("status").asText()).isEqualTo("RELIABLE_MATCH");
        assertThat(body.path("statusLabel").asText()).isEqualTo("已可靠匹配");
        assertThat(body.path("latencyMs").asLong()).isLessThan(5000);

        // 模型与索引元数据：测试替身必须明确标识，不能冒充真实模型。
        JsonNode model = body.path("model");
        assertThat(model.path("provider").asText()).isEqualTo("DETERMINISTIC_STANDIN");
        assertThat(model.path("providerLabel").asText()).contains("确定性").contains("替身");
        assertThat(model.path("dimension").asInt()).isPositive();
        assertThat(model.path("preprocessVersion").asText()).isNotBlank();
        JsonNode index = body.path("index");
        assertThat(index.path("state").asText()).isEqualTo("READY");
        assertThat(index.path("totalOffers").asInt()).isEqualTo(120);
        assertThat(index.path("indexedOffers").asInt()).isEqualTo(119);
        assertThat(index.path("skippedOffers").size()).isEqualTo(1);
        assertThat(index.path("skippedOffers").get(0).path("offerId").asText()).isEqualTo("1043822428588");
        assertThat(index.path("skippedOffers").get(0).path("reason").asText()).isEqualTo("IMAGE_NOT_CACHED");

        // 最多 Top-5 内部 SKU 候选，主内部 SKU 排第 1，带相似分与最佳命中货源。
        JsonNode skus = body.path("skus");
        assertThat(skus.isArray()).isTrue();
        assertThat(skus.size()).isBetween(1, 5);
        JsonNode topSku = skus.get(0);
        assertThat(topSku.path("rank").asInt()).isEqualTo(1);
        assertThat(topSku.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(topSku.path("name").asText()).isEqualTo("客户定制款 316 不锈钢卡通吸管保温杯");
        assertThat(topSku.path("isMainSku").asBoolean()).isTrue();
        assertThat(topSku.path("dataSource").asText()).isEqualTo("INTERNAL_CATALOG");
        assertThat(topSku.path("dataSourceLabel").asText()).isEqualTo("内部目录主数据");
        assertThat(topSku.path("reliable").asBoolean()).isTrue();
        assertThat(topSku.path("reliabilityLabel").asText()).isEqualTo("已可靠匹配");
        assertThat(topSku.path("score").asDouble()).isGreaterThanOrEqualTo(0.90);
        JsonNode skuEvidence = topSku.path("evidence");
        assertThat(skuEvidence.path("metric").asText()).isEqualTo("COSINE_SIMILARITY");
        assertThat(skuEvidence.path("bestOfferId").asText()).isEqualTo("962583634459");
        assertThat(skuEvidence.path("bestOfferScore").asDouble()).isGreaterThanOrEqualTo(0.90);
        assertThat(skuEvidence.path("memberOffers").size()).isEqualTo(4);
        for (JsonNode member : skuEvidence.path("memberOffers")) {
            assertThat(member.path("offerId").asText()).isNotBlank();
            assertThat(member.path("score").asDouble()).isBetween(-1.0, 1.0);
            assertThat(member.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
            assertThat(member.path("phash").asText()).matches("[0-9a-f]{16}");
            assertThat(member.path("phashDistance").asInt()).isBetween(0, 64);
        }

        // 最多 Top-5 1688 货源候选；首个是主货源，携带真实来源、价格、起订量、供应商与数据来源。
        JsonNode offers = body.path("offers");
        assertThat(offers.isArray()).isTrue();
        assertThat(offers.size()).isBetween(1, 5);
        JsonNode topOfferCandidate = offers.get(0);
        assertThat(topOfferCandidate.path("rank").asInt()).isEqualTo(1);
        assertThat(topOfferCandidate.path("reliable").asBoolean()).isTrue();
        assertThat(topOfferCandidate.path("reliabilityLabel").asText()).isEqualTo("已可靠匹配");
        JsonNode offer = topOfferCandidate.path("offer");
        assertThat(offer.path("offerId").asText()).isEqualTo("962583634459");
        assertThat(offer.path("url").asText()).isEqualTo("https://detail.1688.com/offer/962583634459.html");
        assertThat(offer.path("listPrice").asText()).isEqualTo("13.80");
        assertThat(offer.path("currency").asText()).isEqualTo("CNY");
        assertThat(offer.path("moqQuantity").asInt()).isEqualTo(50);
        assertThat(offer.path("moqLabel").asText()).isEqualTo("50个起订");
        assertThat(offer.path("supplier").path("name").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(offer.path("imagePath").asText()).isEqualTo("/images/1688/962583634459.jpg");
        assertThat(offer.path("imageCached").asBoolean()).isTrue();
        assertThat(offer.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(offer.path("dataSourceLabel").asText()).isEqualTo("真实 1688 快照");
        assertThat(offer.path("provenance").path("capturedAt").asText()).isEqualTo("2026-12-29T18:02:53+08:00");
        assertThat(offer.path("provenance").path("rawFile").asText()).isEqualTo("data/raw/1688/chanpin-B1A3CEF1B1AD.html");

        JsonNode offerEvidence = topOfferCandidate.path("evidence");
        assertThat(offerEvidence.path("metric").asText()).isEqualTo("COSINE_SIMILARITY");
        assertThat(offerEvidence.path("cosineSimilarity").asDouble()).isGreaterThanOrEqualTo(0.90);
        assertThat(offerEvidence.path("phash").asText()).matches("[0-9a-f]{16}");
        assertThat(offerEvidence.path("phashDistance").asInt()).isEqualTo(0);
        assertThat(offerEvidence.path("nearDuplicate").asBoolean()).isTrue();
        assertThat(offerEvidence.path("matchedSkuCode").asText()).isEqualTo("SKU-0001");
        assertThat(offerEvidence.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");

        // 查询图信息：哈希、尺寸、格式、pHash。
        JsonNode query = body.path("query");
        assertThat(query.path("fileName").asText()).isEqualTo("main-cup.jpg");
        assertThat(query.path("format").asText()).isEqualTo("JPEG");
        assertThat(query.path("width").asInt()).isEqualTo(1920);
        assertThat(query.path("height").asInt()).isEqualTo(1920);
        assertThat(query.path("sha256").asText()).hasSize(64);
        assertThat(query.path("phash").asText()).matches("[0-9a-f]{16}");
        assertThat(query.path("byteSize").asLong()).isGreaterThan(10000);
    }

    @Test
    void unrelated_valid_image_below_threshold_is_labeled_no_reliable_match_and_never_as_deterministic_sku() {
        // 使用确定性替身：只有主杯子主图命中固定高相似向量；任意其他有效图片得到低相似固定向量。
        ResponseEntity<String> response = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "other-cup.jpg", "image/jpeg", classpathBytes("/static/images/1688/1102741032048.jpg"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        assertThat(body.path("reliableMatch").asBoolean()).isFalse();
        assertThat(body.path("status").asText()).isEqualTo("NO_RELIABLE_MATCH");
        assertThat(body.path("statusLabel").asText()).isEqualTo("未可靠匹配");
        assertThat(body.path("reliabilityNote").asText()).contains("未可靠匹配").contains("0.90");
        assertThat(body.path("threshold").asDouble()).isEqualTo(0.90);
        assertThat(body.path("model").path("provider").asText()).isEqualTo("DETERMINISTIC_STANDIN");

        // 仍返回原始候选与证据供人工核对，但不能有任何候选被标记为可靠匹配。
        assertThat(body.path("skus").size()).isBetween(1, 5);
        assertThat(body.path("offers").size()).isBetween(1, 5);
        for (JsonNode sku : body.path("skus")) {
            assertThat(sku.path("score").asDouble()).isLessThan(0.90);
            assertThat(sku.path("reliable").asBoolean()).isFalse();
            assertThat(sku.path("reliabilityLabel").asText()).isEqualTo("未可靠匹配");
            assertThat(sku.path("evidence").path("cosineSimilarity").asDouble()).isLessThan(0.90);
        }
        for (JsonNode offer : body.path("offers")) {
            assertThat(offer.path("score").asDouble()).isLessThan(0.90);
            assertThat(offer.path("reliable").asBoolean()).isFalse();
            assertThat(offer.path("reliabilityLabel").asText()).isEqualTo("未可靠匹配");
            assertThat(offer.path("evidence").path("cosineSimilarity").asDouble()).isLessThan(0.90);
            assertThat(offer.path("evidence").path("phash").asText()).matches("[0-9a-f]{16}");
            assertThat(offer.path("evidence").path("phashDistance").asInt()).isBetween(0, 64);
        }
    }

    @Test
    void derived_real_cup_photo_is_a_stable_positive_query_for_the_deterministic_browser_standin() throws Exception {
        // T15 浏览器主线上传真实主杯图的派生照片（中心 70% 裁剪，data/ai-eval/queries/pos-crop.jpg）。
        // 确定性替身只用于测试/浏览器验证，必须让该派生照片稳定命中主内部 SKU 与主货源，
        // 这样浏览器主线才能继续人工确认与后续采购流程；真实模型质量仍由独立评测报告验证。
        byte[] derivedBytes = repoFile("data/ai-eval/queries/pos-crop.jpg");

        ResponseEntity<String> response = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "pos-crop.jpg", "image/jpeg", derivedBytes);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        assertThat(body.path("model").path("provider").asText()).isEqualTo("DETERMINISTIC_STANDIN");
        assertThat(body.path("reliableMatch").asBoolean()).isTrue();
        assertThat(body.path("status").asText()).isEqualTo("RELIABLE_MATCH");
        assertThat(body.path("skus").get(0).path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(body.path("skus").get(0).path("reliable").asBoolean()).isTrue();
        assertThat(body.path("offers").get(0).path("offer").path("offerId").asText())
                .isEqualTo("962583634459");
        assertThat(body.path("offers").get(0).path("reliable").asBoolean()).isTrue();
        assertThat(body.path("query").path("sha256").asText())
                .isEqualTo("75395f4ce277fb019a94b2db3d9885272b05d68c07d87a4137ed41a6ec762397");
        assertThat(body.path("query").path("format").asText()).isEqualTo("JPEG");
        assertThat(body.path("query").path("width").asInt()).isEqualTo(1344);
        assertThat(body.path("query").path("height").asInt()).isEqualTo(1344);
    }

    private static byte[] repoFile(String relativePath) throws Exception {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 5 && current != null; depth += 1) {
            Path candidate = current.resolve(relativePath);
            if (Files.isRegularFile(candidate)) {
                return Files.readAllBytes(candidate);
            }
            current = current.getParent();
        }
        throw new AssertionError("找不到仓库文件 " + relativePath);
    }

    @Test
    void status_exposes_local_model_index_and_explicitly_skipped_missing_image_without_creating_candidates() {
        // 一次检索触发索引构建并缓存；索引只覆盖 119 张已缓存真实图，1043822428588 明确跳过。
        ResponseEntity<String> search = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "main-cup.jpg", "image/jpeg", classpathBytes(MAIN_IMAGE));
        assertThat(search.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode searchBody = json(search);
        assertThat(searchBody.path("index").path("indexedOffers").asInt()).isEqualTo(119);
        assertThat(searchBody.path("index").path("skippedOffers").size()).isEqualTo(1);
        String fingerprint = searchBody.path("index").path("fingerprint").asText();
        assertThat(fingerprint).hasSize(64);

        // 只读角色也可查看模型/索引状态（不触发推理、不返回候选）。
        ResponseEntity<String> statusResponse = get("/api/ai/status", "op-owner");
        assertThat(statusResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode status = json(statusResponse);
        assertThat(status.path("available").asBoolean()).isTrue();
        assertThat(status.path("provider").asText()).isEqualTo("DETERMINISTIC_STANDIN");
        assertThat(status.path("dataSource").asText()).isEqualTo("AI_SUGGESTION");
        assertThat(status.path("dataSourceLabel").asText()).isEqualTo("AI 建议");
        assertThat(status.path("threshold").asDouble()).isEqualTo(0.90);
        assertThat(status.path("topK").asInt()).isEqualTo(5);
        assertThat(status.has("skus")).isFalse();
        assertThat(status.has("offers")).isFalse();
        assertThat(status.path("policyNotes").toString()).contains("不自动创建内部 SKU").contains("采购角色");
        JsonNode model = status.path("model");
        assertThat(model.path("provider").asText()).isEqualTo("DETERMINISTIC_STANDIN");
        assertThat(model.path("providerLabel").asText()).contains("确定性").contains("替身");
        assertThat(model.path("weightsInRepo").asBoolean()).isFalse();
        JsonNode index = status.path("index");
        assertThat(index.path("state").asText()).isEqualTo("READY");
        assertThat(index.path("fingerprint").asText()).isEqualTo(fingerprint);
        assertThat(index.path("totalOffers").asInt()).isEqualTo(120);
        assertThat(index.path("indexedOffers").asInt()).isEqualTo(119);
        assertThat(index.path("skippedOffers").size()).isEqualTo(1);
        assertThat(index.path("skippedOffers").get(0).path("offerId").asText()).isEqualTo("1043822428588");
        assertThat(index.path("skippedOffers").get(0).path("reason").asText()).isEqualTo("IMAGE_NOT_CACHED");
        assertThat(index.path("skippedOffers").get(0).path("detail").asText()).contains("未使用替代图");

        // 状态查询不产生任何候选确认或业务写入；搜索后目录计数保持不变。
        JsonNode summary = json(get("/api/catalog/summary", "op-owner"));
        assertThat(summary.path("counts").path("offers").asInt()).isEqualTo(120);
        assertThat(summary.path("counts").path("internalSkus").asInt()).isEqualTo(117);
    }

    @Test
    void search_is_audited_as_ai_suggestion_and_does_not_write_any_catalog_or_business_state() {
        JsonNode summaryBefore = json(get("/api/catalog/summary", "op-owner"));
        long auditBefore = json(get("/api/audit-events", "op-owner", java.util.Map.of("size", "1")))
                .path("total").asLong();
        byte[] image = classpathBytes(MAIN_IMAGE);
        String expectedSha = com.mabang.ai.Hashing.sha256Hex(image);

        ResponseEntity<String> response = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "main-cup.jpg", "image/jpeg", image);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 目录计数没有变化，审计总数只增加一条 AI 检索事件（没有内部 SKU、采购单、库存或财务写入）。
        JsonNode summaryAfter = json(get("/api/catalog/summary", "op-owner"));
        assertThat(summaryAfter.path("counts")).isEqualTo(summaryBefore.path("counts"));
        ResponseEntity<String> auditResponse = get("/api/audit-events", "op-owner",
                java.util.Map.of("page", "1", "size", "10"));
        assertThat(auditResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode audit = json(auditResponse);
        assertThat(audit.path("total").asLong()).isEqualTo(auditBefore + 1);
        List<JsonNode> aiEvents = new ArrayList<>();
        audit.path("items").forEach(item -> {
            if ("AI_IMAGE_SEARCH".equals(item.path("action").asText())) {
                aiEvents.add(item);
            }
        });
        assertThat(aiEvents).isNotEmpty();
        JsonNode event = aiEvents.get(0);
        assertThat(event.path("operator").path("id").asText()).isEqualTo("op-purchaser");
        assertThat(event.path("operator").path("name").asText()).isEqualTo("林采购");
        assertThat(event.path("operator").path("role").asText()).isEqualTo("PURCHASER");
        assertThat(event.path("operator").path("roleLabel").asText()).isEqualTo("采购");
        assertThat(event.path("objectType").asText()).isEqualTo("IMAGE_UPLOAD");
        assertThat(event.path("objectId").asText()).isEqualTo(expectedSha);
        assertThat(event.path("source").asText()).isEqualTo("AI_SUGGESTION");
        assertThat(event.path("summary").asText()).contains("未创建任何业务记录").contains("已可靠匹配");
        assertThat(event.path("occurredAt").asText()).endsWith("+08:00");
        JsonNode details = event.path("details");
        assertThat(details.path("provider").asText()).isEqualTo("DETERMINISTIC_STANDIN");
        assertThat(details.path("modelId").asText()).isEqualTo("mabang-deterministic-standin");
        assertThat(details.path("threshold").asDouble()).isEqualTo(0.90);
        assertThat(details.path("reliableMatch").asBoolean()).isTrue();
        assertThat(details.path("topSkuCode").asText()).isEqualTo("SKU-0001");
        assertThat(details.path("topSkuScore").asDouble()).isEqualTo(1.0);
        assertThat(details.path("topOfferId").asText()).isEqualTo("962583634459");
        assertThat(details.path("topOfferScore").asDouble()).isEqualTo(1.0);
        assertThat(details.path("querySha256").asText()).isEqualTo(expectedSha);
        assertThat(details.path("queryPhash").asText()).matches("[0-9a-f]{16}");
        assertThat(details.path("candidateSkuCodes").toString()).contains("SKU-0001");
        assertThat(details.path("candidateOfferIds").toString()).contains("962583634459");
        assertThat(details.path("indexFingerprint").asText()).hasSize(64);
        assertThat(details.path("indexedOffers").asInt()).isEqualTo(119);
        assertThat(details.path("latencyMs").asLong()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void only_purchaser_can_run_image_search_and_denied_roles_receive_403_without_candidates()
            throws Exception {
        byte[] image = tinyPng();

        // 仓库、财务可以登录工作台，但以图找货是采购动作：服务端返回 403 + 中文原因，并记录越权审计。
        for (String operator : List.of("op-warehouse", "op-finance")) {
            ResponseEntity<String> response = postMultipart("/api/ai/image-search", operator,
                    "image", "main-cup.jpg", "image/jpeg", image);
            assertThat(response.getStatusCode()).as("角色 %s", operator).isEqualTo(HttpStatus.FORBIDDEN);
            JsonNode error = json(response);
            assertThat(error.path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(error.path("category").asText()).isEqualTo("PERMISSION");
            assertThat(error.path("message").asText()).contains("采购动作").contains("仅采购角色");
            assertThat(error.path("path").asText()).isEqualTo("/api/ai/image-search");
            assertThat(error.path("timestamp").asText()).endsWith("+08:00");
            assertThat(error.has("skus")).isFalse();
            assertThat(error.has("offers")).isFalse();
        }
        // 老板、店铺为只读角色：由 T1 授权守卫直接拒绝写方法。
        for (String operator : List.of("op-owner", "op-store")) {
            ResponseEntity<String> response = postMultipart("/api/ai/image-search", operator,
                    "image", "main-cup.jpg", "image/jpeg", image);
            assertThat(response.getStatusCode()).as("角色 %s", operator).isEqualTo(HttpStatus.FORBIDDEN);
            JsonNode error = json(response);
            assertThat(error.path("code").asText()).isEqualTo("PERMISSION_DENIED");
            assertThat(error.path("category").asText()).isEqualTo("PERMISSION");
            assertThat(error.path("message").asText()).contains("只读");
            assertThat(error.has("skus")).isFalse();
            assertThat(error.has("offers")).isFalse();
        }
        // 缺少身份仍按 401 认证契约优先。
        ResponseEntity<String> anonymous = postMultipart("/api/ai/image-search", null,
                "image", "main-cup.jpg", "image/jpeg", image);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(json(anonymous).path("code").asText()).isEqualTo("OPERATOR_REQUIRED");

        // 仓库/财务越权尝试进入审计；只读角色的写拒绝仍由过滤器的 PERMISSION_DENIED_WRITE 记录。
        JsonNode audit = json(get("/api/audit-events", "op-owner", java.util.Map.of("size", "100")));
        List<JsonNode> deniedActions = new ArrayList<>();
        audit.path("items").forEach(item -> {
            if ("PERMISSION_DENIED_ACTION".equals(item.path("action").asText())
                    && "AI_IMAGE_SEARCH".equals(item.path("details").path("action").asText())) {
                deniedActions.add(item);
            }
        });
        assertThat(deniedActions).extracting(item -> item.path("operator").path("id").asText())
                .contains("op-warehouse", "op-finance");
        for (JsonNode event : deniedActions) {
            assertThat(event.path("source").asText()).isEqualTo("SERVER_POLICY");
            assertThat(event.path("objectId").asText()).isEqualTo("POST /api/ai/image-search");
            assertThat(event.path("details").path("reason").asText()).isEqualTo("ROLE_NOT_ALLOWED");
            assertThat(event.path("details").path("role").asText()).isIn("WAREHOUSE", "FINANCE");
            assertThat(event.path("summary").asText()).contains("越权").contains("AI_IMAGE_SEARCH");
        }
        // 只读拒绝事件已记录，且不产生候选。
        List<JsonNode> readOnlyDenied = new ArrayList<>();
        audit.path("items").forEach(item -> {
            if ("PERMISSION_DENIED_WRITE".equals(item.path("action").asText())
                    && "POST /api/ai/image-search".equals(item.path("objectId").asText())) {
                readOnlyDenied.add(item);
            }
        });
        assertThat(readOnlyDenied).extracting(item -> item.path("operator").path("id").asText())
                .contains("op-owner", "op-store");
    }

    @Test
    void missing_empty_corrupted_unsupported_and_oversized_images_return_clear_422_errors_without_candidates()
            throws Exception {
        // 缺少 multipart 字段 image
        ResponseEntity<String> missingPart = postMultipart("/api/ai/image-search", "op-purchaser",
                "file", "main-cup.jpg", "image/jpeg", classpathBytes(MAIN_IMAGE));
        assertError(missingPart, "IMAGE_REQUIRED", "image");

        // 空文件
        ResponseEntity<String> empty = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "empty.jpg", "image/jpeg", new byte[0]);
        assertError(empty, "EMPTY_IMAGE", "为空");

        // 文本冒充图片：按内容识别，返回 INVALID_IMAGE 而不是尝试解码
        ResponseEntity<String> corrupted = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "fake.jpg", "image/jpeg", "这不是一张图片".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertError(corrupted, "INVALID_IMAGE", "有效的图片");

        // 合法但不受支持的 GIF 格式
        ByteArrayOutputStream gif = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "gif", gif);
        ResponseEntity<String> unsupported = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "tiny.gif", "image/gif", gif.toByteArray());
        assertError(unsupported, "UNSUPPORTED_IMAGE_FORMAT", "JPEG、PNG、WebP");
        assertThat(json(unsupported).path("details").path("format").asText()).isEqualTo("GIF");

        // 超过文件字节上限：11 MB，不进入图片解码
        byte[] oversized = new byte[11 * 1024 * 1024];
        ResponseEntity<String> tooLarge = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "huge.bin", "image/jpeg", oversized);
        assertError(tooLarge, "IMAGE_TOO_LARGE", "大小上限");

        // 声明 9000×9000 的 PNG（解压前按 IHDR 拒绝，不进行完整解码）
        ResponseEntity<String> dimensionBomb = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "bomb.png", "image/png", pngHeader(9000, 9000));
        assertError(dimensionBomb, "IMAGE_TOO_LARGE", "尺寸过大");
        assertThat(json(dimensionBomb).path("details").path("limitType").asText()).isEqualTo("DIMENSIONS");
        assertThat(json(dimensionBomb).path("details").path("width").asInt()).isEqualTo(9000);
        assertThat(json(dimensionBomb).path("details").path("height").asInt()).isEqualTo(9000);

        // 合法 PNG 可以正常上传（确定性替身下为低相似、未可靠匹配），格式支持不是只看扩展名。
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB), "png", png);
        ResponseEntity<String> validPng = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "tiny.png", "image/png", png.toByteArray());
        assertThat(validPng.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(validPng).path("query").path("format").asText()).isEqualTo("PNG");
        assertThat(json(validPng).path("reliableMatch").asBoolean()).isFalse();

        // 合法 WebP 由 TwelveMonkeys ImageIO 解码（测试资源为极小的真实 WebP 文件）。
        ResponseEntity<String> validWebp = postMultipart("/api/ai/image-search", "op-purchaser",
                "image", "tiny.webp", "image/webp", classpathBytes("/ai/tiny.webp"));
        assertThat(validWebp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(validWebp).path("query").path("format").asText()).isEqualTo("WEBP");
        assertThat(json(validWebp).path("reliableMatch").asBoolean()).isFalse();
    }

    private void assertError(ResponseEntity<String> response, String code, String messagePart) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        JsonNode body = json(response);
        assertThat(body.path("code").asText()).isEqualTo(code);
        assertThat(body.path("category").asText()).isEqualTo("INPUT");
        assertThat(body.path("message").asText()).contains(messagePart).containsPattern("[\\u4e00-\\u9fa5]");
        assertThat(body.path("path").asText()).isEqualTo("/api/ai/image-search");
        assertThat(body.path("timestamp").asText()).endsWith("+08:00");
        assertThat(body.has("skus")).isFalse();
        assertThat(body.has("offers")).isFalse();
        assertThat(body.toString()).doesNotContain("org.springframework").doesNotContain("java.lang.")
                .doesNotContain("Exception");
    }

    /** 构造只含 PNG 签名 + IHDR（声明尺寸）+ IEND 的最小 PNG，用于测试解码前尺寸防护。 */
    private static byte[] pngHeader(int width, int height) {
        byte[] signature = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        byte[] ihdrData = ByteBuffer.allocate(13)
                .putInt(width).putInt(height)
                .put((byte) 8)   // bit depth
                .put((byte) 2)   // color type: truecolor
                .put((byte) 0)   // compression
                .put((byte) 0)   // filter
                .put((byte) 0)   // interlace
                .array();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(signature);
        writePngChunk(out, "IHDR", ihdrData);
        writePngChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) {
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        byte[] typeBytes = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        out.writeBytes(typeBytes);
        out.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    private static byte[] tinyPng() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB), "png", png);
        return png.toByteArray();
    }
}
