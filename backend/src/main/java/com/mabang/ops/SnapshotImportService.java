package com.mabang.ops;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mabang.ai.AiRepository;
import com.mabang.audit.AuditService;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.common.DemoClock;
import com.mabang.common.ErrorCategory;
import com.mabang.common.TimeSupport;
import com.mabang.ops.SnapshotImportDtos.ImportRecordView;
import com.mabang.ops.SnapshotImportDtos.SnapshotImportList;
import com.mabang.ops.SnapshotImportDtos.SnapshotImportResult;
import com.mabang.ops.SnapshotImportRepository.ImportRow;
import com.mabang.ops.SnapshotImportRepository.OfferStateRow;
import com.mabang.ops.SnapshotImportRepository.SupplierRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * T14：真实 1688 快照刷新（演示/运维导入）与历史价格保留。
 * <ul>
 *   <li>导入入口是独立运维能力（受控令牌），不是采购/仓库/财务/店铺/老板的流程动作，也不新增第六个业务角色。</li>
 *   <li>先整份校验必填字段、来源元数据与平台商品标识，再在单个事务内按平台商品标识新增/更新货源。</li>
 *   <li>新快照中不存在的货源只标记为不可用于新采购，不删除；绑定、确认记录、基线原始证据与历史采购单全部保留。</li>
 *   <li>不进行真实 1688 抓取、登录或绕过验证码；新增/刷新但本地未缓存图片的货源明确标记“未缓存/不可用”。</li>
 *   <li>不触碰采购单、采购行、分配、库存或财务表；采购单行冻结的标题、供应商、来源、数量、单价不因刷新变化。</li>
 * </ul>
 */
@Service
public class SnapshotImportService {

    public static final int MAX_BODY_CHARS = 20_000_000;
    public static final int MAX_OFFERS = 10_000;
    public static final int MAX_ERRORS = 50;
    public static final String BASELINE_SNAPSHOT_ID = "1688-public-seo-2026-12-29";

    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern SNAPSHOT_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,79}");
    private static final Pattern OFFER_ID = Pattern.compile("\\d{1,30}");

    private final OpsProperties opsProperties;
    private final SnapshotImportRepository repository;
    private final AiRepository aiRepository;
    private final AuditService auditService;
    private final DemoClock clock;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public SnapshotImportService(OpsProperties opsProperties, SnapshotImportRepository repository,
                                 AiRepository aiRepository, AuditService auditService, DemoClock clock,
                                 ObjectMapper objectMapper, PlatformTransactionManager transactionManager) {
        this.opsProperties = opsProperties;
        this.repository = repository;
        this.aiRepository = aiRepository;
        this.auditService = auditService;
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ---------------------------------------------------------------- read-only history

    public SnapshotImportList listImports() {
        List<ImportRecordView> items = repository.findAllImports().stream().map(this::toView).toList();
        String current = repository.findLatestImport().map(ImportRow::snapshotId).orElse(BASELINE_SNAPSHOT_ID);
        return new SnapshotImportList(items, items.size(), current,
                "快照导入是独立的演示/运维入口（受控令牌），不属于采购、仓库、财务、店铺或老板的流程动作；本页只读，展示快照版本、导入时间、货源总数与变更摘要。"
                        + "导入不会修改已有采购单冻结的标题、供应商、来源、数量或单价；新快照中缺失的货源只标记为不可用于新采购，不删除历史引用。");
    }

    // ---------------------------------------------------------------- import entry

    /**
     * 受控运维导入入口。令牌错误为权限错误（403），快照校验/坏文件为输入错误（422），
     * 同版本不同内容为业务状态错误（409）；任何失败都不留下半成品。
     */
    public SnapshotImportResult importSnapshot(String opsToken, String sourceName, String rawBody) {
        requireOpsToken(opsToken, sourceName);
        if (rawBody == null || rawBody.isBlank()) {
            throw ApiException.input("INVALID_SNAPSHOT_JSON", "快照请求体为空，无法解析为 JSON；未写入任何数据。");
        }
        if (rawBody.length() > MAX_BODY_CHARS) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("maxChars", MAX_BODY_CHARS);
            details.put("actualChars", rawBody.length());
            throw ApiException.input("SNAPSHOT_TOO_LARGE", "快照文件过大，不能超过 " + MAX_BODY_CHARS + " 个字符；未写入任何数据。",
                    details);
        }
        String contentHash = sha256Hex(normalizeBody(rawBody));
        ParsedSnapshot snapshot = parseSnapshot(rawBody);
        String cleanSourceName = normalizeSourceName(sourceName);
        SnapshotImportResult result = transactionTemplate.execute(status ->
                importInTransaction(snapshot, contentHash, cleanSourceName));
        if (result == null) {
            throw new IllegalStateException("快照导入事务未返回结果");
        }
        return result;
    }

    private void requireOpsToken(String token, String sourceName) {
        String configured = opsProperties.getImportToken();
        boolean blankToken = token == null || token.isBlank();
        boolean valid = !blankToken && configured != null && !configured.isBlank()
                && MessageDigest.isEqual(configured.getBytes(StandardCharsets.UTF_8),
                token.trim().getBytes(StandardCharsets.UTF_8));
        if (valid) {
            return;
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sourceName", safeSourceName(sourceName));
        details.put("requiredHeader", "X-Ops-Token");
        details.put("reason", blankToken ? "OPS_TOKEN_REQUIRED" : "OPS_TOKEN_INVALID");
        try {
            auditService.recordOperationsDenied("OPS_IMPORT_DENIED", safeSourceName(sourceName),
                    "未授权或令牌错误的快照导入尝试被拒绝：" + (blankToken ? "缺少运维令牌" : "运维令牌不正确") + "；未读取或写入任何快照数据。",
                    details, "SERVER_POLICY");
        } catch (RuntimeException ignored) {
            // 审计写入失败不改变权限拒绝的结果；仍然不读取/写入快照数据。
        }
        if (blankToken) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCategory.PERMISSION, "OPS_TOKEN_REQUIRED",
                    "快照导入是独立的演示/运维入口，请求头必须提供受控的 X-Ops-Token；业务角色不能通过普通流程接口导入。", details);
        }
        throw new ApiException(HttpStatus.FORBIDDEN, ErrorCategory.PERMISSION, "OPS_TOKEN_INVALID",
                "运维导入令牌不正确，快照导入被拒绝；未读取或写入任何快照数据。", details);
    }

    private static String normalizeBody(String rawBody) {
        return rawBody.replace("\r\n", "\n").replace('\r', '\n').strip();
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException("SHA-256 不可用", error);
        }
    }

    private static String safeSourceName(String sourceName) {
        if (sourceName == null || sourceName.isBlank()) {
            return "ops-api";
        }
        String trimmed = sourceName.trim();
        return trimmed.length() > 300 ? trimmed.substring(0, 300) : trimmed;
    }

    private static String normalizeSourceName(String sourceName) {
        return safeSourceName(sourceName);
    }

    // ---------------------------------------------------------------- validation

    private ParsedSnapshot parseSnapshot(String rawBody) {
        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception error) {
            throw ApiException.input("INVALID_SNAPSHOT_JSON",
                    "快照文件不是合法的 JSON，无法解析；未写入任何数据。请提交符合约定的 1688 快照 JSON 文件。",
                    Map.of("reason", "JSON_PARSE_FAILED"));
        }
        if (root == null || !root.isObject()) {
            throw invalidSnapshot(List.of(error("$", "快照必须是 JSON 对象。")), 1);
        }
        Validation v = new Validation();
        String snapshotId = v.requiredText(root, "snapshotId", "$.snapshotId", 80);
        if (snapshotId != null && !SNAPSHOT_ID.matcher(snapshotId).matches()) {
            v.add("$.snapshotId", "snapshotId 只能包含字母、数字、点、下划线和连字符，以字母或数字开头，最长 80 个字符。");
        }
        String platform = v.requiredText(root, "platform", "$.platform", 20);
        if (platform != null && !"1688".equals(platform)) {
            v.add("$.platform", "仅接受 1688 平台快照（platform 必须为 1688）。");
        }
        String sourceKind = v.requiredText(root, "sourceKind", "$.sourceKind", 60);
        String capturedAt = v.requiredTimestamp(root, "capturedAt", "$.capturedAt");

        List<String> caveats = v.stringArray(root, "caveats", "$.caveats", 500, false);

        List<ParsedSource> sources = new ArrayList<>();
        JsonNode sourcesNode = root.get("sourceSummaries");
        if (sourcesNode == null || !sourcesNode.isArray() || sourcesNode.isEmpty()) {
            v.add("$.sourceSummaries", "sourceSummaries 必须是非空数组，包含原始来源元数据。");
        } else {
            Set<String> sourceFiles = new HashSet<>();
            for (int i = 0; i < sourcesNode.size(); i += 1) {
                String base = "$.sourceSummaries[" + i + "]";
                JsonNode node = sourcesNode.get(i);
                if (node == null || !node.isObject()) {
                    v.add(base, "来源元数据必须是 JSON 对象。");
                    continue;
                }
                String file = v.requiredText(node, "file", base + ".file", 200);
                if (file != null && !sourceFiles.add(file)) {
                    v.add(base + ".file", "同一快照的来源文件重复：" + file + "。");
                }
                String sha256 = v.requiredSha256(node, "sha256", base + ".sha256");
                String channelKeyword = v.requiredText(node, "channelKeyword", base + ".channelKeyword", 100);
                String channelUrl = v.requiredText(node, "channelUrl", base + ".channelUrl", 400);
                if (channelUrl != null && !is1688ChannelUrl(channelUrl)) {
                    v.add(base + ".channelUrl", "来源频道 URL 必须是 1688 平台（1688.com）的 http/https 地址。");
                }
                String sourceCapturedAt = v.requiredTimestamp(node, "capturedAt", base + ".capturedAt");
                Integer cardCount = v.requiredInt(node, "cardCount", base + ".cardCount", 0, 10_000_000);
                Integer parsedCount = v.requiredInt(node, "parsedCount", base + ".parsedCount", 0, 10_000_000);
                Integer duplicateCount = v.requiredInt(node, "duplicateCount", base + ".duplicateCount", 0, 10_000_000);
                String note = v.optionalText(node, "note", base + ".note", 600);
                sources.add(new ParsedSource(file, sha256 == null ? null : sha256.toLowerCase(), channelKeyword,
                        channelUrl, sourceCapturedAt, cardCount == null ? 0 : cardCount,
                        parsedCount == null ? 0 : parsedCount, duplicateCount == null ? 0 : duplicateCount, note));
            }
        }

        JsonNode offersNode = root.get("offers");
        List<ParsedOffer> offers = new ArrayList<>();
        if (offersNode == null || !offersNode.isArray() || offersNode.isEmpty()) {
            v.add("$.offers", "offers 必须是非空数组，包含至少一条真实 1688 货源。");
        } else {
            if (offersNode.size() > MAX_OFFERS) {
                v.add("$.offers", "offers 数量不能超过 " + MAX_OFFERS + " 条。");
            }
            Set<String> offerIds = new HashSet<>();
            for (int i = 0; i < offersNode.size(); i += 1) {
                offers.add(parseOffer(offersNode.get(i), "$.offers[" + i + "]", v, offerIds));
            }
        }
        Integer offerCount = v.requiredInt(root, "offerCount", "$.offerCount", 1, MAX_OFFERS);
        if (offerCount != null && offersNode != null && offersNode.isArray() && offerCount != offersNode.size()) {
            v.add("$.offerCount", "offerCount 必须等于 offers 数组长度（" + offersNode.size() + "）。");
        }
        if (v.hasErrors()) {
            throw invalidSnapshot(v.errors, v.totalErrors);
        }
        return new ParsedSnapshot(snapshotId, "1688", sourceKind, capturedAt, offerCount,
                sources, caveats, offers);
    }

    private ParsedOffer parseOffer(JsonNode node, String base, Validation v, Set<String> offerIds) {
        if (node == null || !node.isObject()) {
            v.add(base, "货源必须是 JSON 对象。");
            return new ParsedOffer(null, null, null, null, null, null, null, null, null, null, null, null,
                    List.of(), null, null, null, null, null, null);
        }
        String platform = v.requiredText(node, "platform", base + ".platform", 20);
        if (platform != null && !"1688".equals(platform)) {
            v.add(base + ".platform", "货源 platform 必须为 1688。");
        }
        String offerId = v.requiredText(node, "offerId", base + ".offerId", 30);
        if (offerId != null) {
            if (!OFFER_ID.matcher(offerId).matches()) {
                v.add(base + ".offerId", "平台商品标识必须为 1–30 位数字。");
            }
            if (!offerIds.add(offerId)) {
                v.add(base + ".offerId", "平台商品标识重复：" + offerId + "；同一快照中每个 1688 商品标识只能出现一次。");
            }
        }
        String title = v.requiredText(node, "title", base + ".title", 500);
        String url = v.requiredText(node, "url", base + ".url", 400);
        if (url != null && offerId != null && !isOfferUrl(url, offerId)) {
            v.add(base + ".url", "货源来源链接必须为 https://detail.1688.com/offer/<平台商品标识>.html 且与 offerId 一致。");
        }
        String imageUrl = v.requiredText(node, "imageUrl", base + ".imageUrl", 600);
        if (imageUrl != null && !isHttpUrl(imageUrl)) {
            v.add(base + ".imageUrl", "商品图 URL 必须是合法的 http/https 地址。");
        }
        BigDecimal listPrice = v.requiredPrice(node, "listPrice", base + ".listPrice");
        String currency = v.requiredText(node, "currency", base + ".currency", 8);
        if (currency != null && !"CNY".equals(currency)) {
            v.add(base + ".currency", "币种必须为 CNY。");
        }
        String moqText = v.requiredText(node, "moqText", base + ".moqText", 100);
        Integer moqQuantity = v.optionalInt(node, "moqQuantity", base + ".moqQuantity", 1, 1_000_000);
        String moqUnit = v.optionalText(node, "moqUnit", base + ".moqUnit", 30);

        String supplierName = null;
        Integer supplierYears = null;
        JsonNode supplier = node.get("supplier");
        if (supplier == null || !supplier.isObject()) {
            v.add(base + ".supplier", "supplier 必须是包含供应商名称的 JSON 对象。");
        } else {
            supplierName = v.requiredText(supplier, "name", base + ".supplier.name", 200);
            supplierYears = v.optionalInt(supplier, "yearsOnPlatform", base + ".supplier.yearsOnPlatform",
                    0, 200);
        }
        List<String> serviceTags = v.stringArray(node, "serviceTags", base + ".serviceTags", 100, true);

        String channelKeyword = null;
        String channelUrl = null;
        JsonNode channel = node.get("channel");
        if (channel == null || !channel.isObject()) {
            v.add(base + ".channel", "channel 必须是包含来源频道关键词与 URL 的 JSON 对象。");
        } else {
            channelKeyword = v.requiredText(channel, "keyword", base + ".channel.keyword", 100);
            channelUrl = v.requiredText(channel, "url", base + ".channel.url", 400);
            if (channelUrl != null && !is1688ChannelUrl(channelUrl)) {
                v.add(base + ".channel.url", "来源频道 URL 必须是 1688 平台（1688.com）的 http/https 地址。");
            }
        }

        String provenanceCapturedAt = null;
        String rawFile = null;
        String rawSha256 = null;
        String extraction = null;
        JsonNode provenance = node.get("provenance");
        if (provenance == null || !provenance.isObject()) {
            v.add(base + ".provenance", "provenance 必须包含采集时间、原始页文件、SHA-256 与抽取方式。");
        } else {
            provenanceCapturedAt = v.requiredTimestamp(provenance, "capturedAt", base + ".provenance.capturedAt");
            rawFile = v.requiredText(provenance, "rawFile", base + ".provenance.rawFile", 200);
            rawSha256 = v.requiredSha256(provenance, "rawSha256", base + ".provenance.rawSha256");
            extraction = v.requiredText(provenance, "extraction", base + ".provenance.extraction", 400);
        }
        return new ParsedOffer("1688", offerId, title, url, imageUrl, listPrice, currency, moqText,
                moqQuantity, moqUnit, supplierName, supplierYears, serviceTags, channelKeyword, channelUrl,
                provenanceCapturedAt, rawFile, rawSha256 == null ? null : rawSha256.toLowerCase(), extraction);
    }

    private ApiException invalidSnapshot(List<Map<String, Object>> errors, int totalErrors) {
        String first = errors.isEmpty() ? "未知校验错误" : String.valueOf(errors.get(0).get("field")) + " "
                + String.valueOf(errors.get(0).get("message"));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("errorCount", totalErrors);
        details.put("errors", errors);
        return ApiException.input("INVALID_SNAPSHOT",
                "1688 快照校验失败：共 " + totalErrors + " 项问题（" + first + "）；未写入任何数据。", details);
    }

    private static Map<String, Object> error(String field, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("field", field);
        error.put("message", message);
        return error;
    }

    private final class Validation {
        private final List<Map<String, Object>> errors = new ArrayList<>();
        private int totalErrors = 0;

        boolean hasErrors() {
            return totalErrors > 0;
        }

        void add(String field, String message) {
            totalErrors += 1;
            if (errors.size() < MAX_ERRORS) {
                errors.add(error(field, message));
            }
        }

        String requiredText(JsonNode parent, String field, String path, int maxLength) {
            JsonNode node = parent == null ? null : parent.get(field);
            if (node == null || node.isNull()) {
                add(path, "缺少必填字段。");
                return null;
            }
            if (!node.isTextual()) {
                add(path, "必须是字符串。");
                return null;
            }
            String value = node.asText().trim();
            if (value.isEmpty()) {
                add(path, "不能为空。");
                return null;
            }
            if (value.length() > maxLength) {
                add(path, "长度不能超过 " + maxLength + " 个字符。");
                return null;
            }
            return value;
        }

        String optionalText(JsonNode parent, String field, String path, int maxLength) {
            JsonNode node = parent == null ? null : parent.get(field);
            if (node == null || node.isNull()) {
                return null;
            }
            if (!node.isTextual()) {
                add(path, "必须是字符串。");
                return null;
            }
            String value = node.asText().trim();
            if (value.isEmpty()) {
                add(path, "不能为空字符串（缺失请写 null）。");
                return null;
            }
            if (value.length() > maxLength) {
                add(path, "长度不能超过 " + maxLength + " 个字符。");
                return null;
            }
            return value;
        }

        String requiredTimestamp(JsonNode parent, String field, String path) {
            String value = requiredText(parent, field, path, 40);
            if (value == null) {
                return null;
            }
            try {
                OffsetDateTime.parse(value);
                return value;
            } catch (DateTimeParseException error) {
                add(path, "必须是带时区的 ISO-8601 时间（例如 2026-12-29T18:02:53+08:00）。");
                return null;
            }
        }

        String requiredSha256(JsonNode parent, String field, String path) {
            String value = requiredText(parent, field, path, 64);
            if (value != null && !SHA256.matcher(value).matches()) {
                add(path, "必须是 64 位十六进制 SHA-256。");
                return null;
            }
            return value;
        }

        Integer requiredInt(JsonNode parent, String field, String path, int min, int max) {
            Integer value = optionalInt(parent, field, path, min, max);
            JsonNode node = parent == null ? null : parent.get(field);
            if (node == null || node.isNull()) {
                add(path, "缺少必填字段。");
            }
            return value;
        }

        Integer optionalInt(JsonNode parent, String field, String path, int min, int max) {
            JsonNode node = parent == null ? null : parent.get(field);
            if (node == null || node.isNull()) {
                return null;
            }
            if (!node.isIntegralNumber() || !node.canConvertToInt()) {
                add(path, "必须是整数。");
                return null;
            }
            int value = node.asInt();
            if (value < min || value > max) {
                add(path, "必须在 " + min + " 到 " + max + " 之间。");
                return null;
            }
            return value;
        }

        BigDecimal requiredPrice(JsonNode parent, String field, String path) {
            JsonNode node = parent == null ? null : parent.get(field);
            if (node == null || node.isNull()) {
                add(path, "缺少必填字段（1688 列表展示价）。");
                return null;
            }
            String text;
            if (node.isTextual()) {
                text = node.asText().trim();
            } else if (node.isNumber()) {
                text = node.decimalValue().toPlainString();
            } else {
                add(path, "必须是十进制金额字符串或数字（最多两位小数）。");
                return null;
            }
            if (text.isEmpty()) {
                add(path, "不能为空。");
                return null;
            }
            try {
                BigDecimal price = new BigDecimal(text);
                if (price.signum() < 0) {
                    add(path, "不能为负数。");
                    return null;
                }
                if (price.scale() > 2) {
                    add(path, "最多两位小数。");
                    return null;
                }
                if (price.compareTo(new BigDecimal("99999999999.99")) > 0) {
                    add(path, "超出金额上限。");
                    return null;
                }
                return price.setScale(2, RoundingMode.UNNECESSARY);
            } catch (NumberFormatException | ArithmeticException error) {
                add(path, "不是合法的十进制金额（最多两位小数）。");
                return null;
            }
        }

        List<String> stringArray(JsonNode parent, String field, String path, int maxItemLength,
                                 boolean optional) {
            JsonNode node = parent == null ? null : parent.get(field);
            List<String> values = new ArrayList<>();
            if (node == null || node.isNull()) {
                if (!optional) {
                    add(path, "必须是字符串数组（缺失时写 []）。");
                }
                return values;
            }
            if (!node.isArray()) {
                add(path, "必须是字符串数组。");
                return values;
            }
            for (int i = 0; i < node.size(); i += 1) {
                JsonNode item = node.get(i);
                if (item == null || !item.isTextual() || item.asText().isBlank()) {
                    add(path + "[" + i + "]", "必须是非空字符串。");
                    continue;
                }
                String value = item.asText().trim();
                if (value.length() > maxItemLength) {
                    add(path + "[" + i + "]", "长度不能超过 " + maxItemLength + " 个字符。");
                    continue;
                }
                values.add(value);
            }
            return values;
        }
    }

    private static boolean isHttpUrl(String value) {
        try {
            URI uri = new URI(value);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (Exception error) {
            return false;
        }
    }

    private static boolean isOfferUrl(String value, String offerId) {
        try {
            URI uri = new URI(value);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && "detail.1688.com".equalsIgnoreCase(uri.getHost())
                    && ("/offer/" + offerId + ".html").equals(uri.getPath());
        } catch (Exception error) {
            return false;
        }
    }

    private static boolean is1688ChannelUrl(String value) {
        try {
            URI uri = new URI(value);
            String host = uri.getHost();
            boolean scheme = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            return scheme && host != null
                    && ("1688.com".equalsIgnoreCase(host) || host.toLowerCase().endsWith(".1688.com"));
        } catch (Exception error) {
            return false;
        }
    }

    // ---------------------------------------------------------------- apply in transaction

    private SnapshotImportResult importInTransaction(ParsedSnapshot snapshot, String contentHash,
                                                     String sourceName) {
        String semanticHash = semanticHash(snapshot);
        Optional<ImportRow> existing = repository.findImportBySnapshotId(snapshot.snapshotId());
        if (existing.isPresent()) {
            ImportRow row = existing.get();
            // 同一 snapshotId 的重复提交：文件内容一致，或按字段语义与已导入版本一致（仅 JSON 排版/序列化差异），
            // 都视为幂等重放；优先比较导入时保存的规范化语义哈希，即使后续更高版本已把 offers.snapshot_id
            // 移到新版本，旧版本语义等价的重新提交仍能幂等成功。同版本不同业务内容才返回版本冲突。
            boolean sameSemantics = row.semanticSha256() != null
                    ? row.semanticSha256().equals(semanticHash)
                    : semanticallyMatches(snapshot, row.snapshotId());
            if (!row.contentSha256().equals(contentHash) && !sameSemantics) {
                throw versionConflict(snapshot.snapshotId(),
                        "该快照版本已导入过，但本次文件内容与既有记录不一致；快照版本不可覆盖，请使用新的 snapshotId。");
            }
            Map<String, Object> details = baseAuditDetails("IDEMPOTENT_REPLAY");
            details.put("importId", row.importId());
            details.put("contentSha256", contentHash);
            details.put("sourceName", sourceName);
            long auditId = auditService.recordOperations("SNAPSHOT_IMPORT_REPLAYED", "SNAPSHOT",
                    row.snapshotId(),
                    "重复提交已导入的快照版本 " + row.snapshotId() + "：幂等重放，沿用导入记录 #" + row.importId()
                            + "；未修改货源、采购单或库存。",
                    details, DataSourceKinds.DEMO_OPERATIONS);
            return new SnapshotImportResult(toView(row), "IDEMPOTENT_REPLAY", true, false, auditId,
                    "快照版本 " + row.snapshotId() + " 已导入过且内容一致；幂等重放导入记录 #" + row.importId()
                            + "，未新增或修改任何货源、采购单或库存。");
        }

        boolean snapshotExists = repository.snapshotExists(snapshot.snapshotId());
        if (!snapshotExists) {
            repository.insertSnapshot(snapshot.snapshotId(), snapshot.platform(), snapshot.sourceKind(),
                    snapshot.capturedAt(), snapshot.offerCount(), writeJson(snapshot.caveats()),
                    DataSourceKinds.REAL_1688_SNAPSHOT);
            for (ParsedSource source : snapshot.sources()) {
                repository.insertSnapshotSource(snapshot.snapshotId(), source.file(), source.sha256(),
                        source.channelKeyword(), source.channelUrl(), source.capturedAt(), source.cardCount(),
                        source.parsedCount(), source.duplicateCount(), source.note());
            }
        }

        List<OfferStateRow> currentOffers = repository.findOfferStates();
        Map<String, OfferStateRow> currentById = new LinkedHashMap<>();
        for (OfferStateRow row : currentOffers) {
            currentById.put(row.offerId(), row);
        }
        Map<String, String> supplierIdByName = new LinkedHashMap<>();
        int maxSupplierNumber = 0;
        for (SupplierRow supplier : repository.findSuppliers()) {
            supplierIdByName.put(supplier.name(), supplier.supplierId());
            maxSupplierNumber = Math.max(maxSupplierNumber, numericSuffix(supplier.supplierId(), "SUP-"));
        }
        int nextDisplayOrder = repository.maxDisplayOrder() + 1;

        int added = 0;
        int updated = 0;
        int deactivated = 0;
        int unchanged = 0;
        List<Map<String, Object>> changes = new ArrayList<>();
        Set<String> presentIds = new LinkedHashSet<>();

        for (ParsedOffer offer : snapshot.offers()) {
            presentIds.add(offer.offerId());
            String supplierId = supplierIdByName.get(offer.supplierName());
            if (supplierId == null) {
                maxSupplierNumber += 1;
                supplierId = String.format("SUP-%04d", maxSupplierNumber);
                repository.insertSupplier(supplierId, offer.supplierName());
                supplierIdByName.put(offer.supplierName(), supplierId);
            }
            String serviceTagsJson = writeJson(offer.serviceTags());
            OfferStateRow old = currentById.get(offer.offerId());
            if (old == null) {
                repository.insertOffer(offer.offerId(), snapshot.snapshotId(), "1688", offer.title(),
                        offer.url(), offer.imageUrl(), offer.listPrice(), offer.currency(), offer.moqText(),
                        offer.moqQuantity(), offer.moqUnit(), supplierId, offer.supplierYears(),
                        serviceTagsJson, offer.channelKeyword(), offer.channelUrl(), offer.capturedAt(),
                        offer.rawFile(), offer.rawSha256(), offer.extraction(),
                        DataSourceKinds.REAL_1688_SNAPSHOT, true, nextDisplayOrder, false);
                nextDisplayOrder += 1;
                added += 1;
                changes.add(addedChange(offer));
                continue;
            }

            boolean imageChanged = !Objects.equals(old.imageUrl(), offer.imageUrl());
            boolean imageStale = old.imageCacheStale() || imageChanged;
            Map<String, Map<String, Object>> fieldChanges = new LinkedHashMap<>();
            compare(fieldChanges, "title", old.title(), offer.title());
            compare(fieldChanges, "sourceUrl", old.sourceUrl(), offer.url());
            compare(fieldChanges, "imageUrl", old.imageUrl(), offer.imageUrl());
            compareMoney(fieldChanges, "listPrice", old.listPrice(), offer.listPrice());
            compare(fieldChanges, "currency", old.currency(), offer.currency());
            compare(fieldChanges, "moqText", old.moqText(), offer.moqText());
            compare(fieldChanges, "moqQuantity", old.moqQuantity(), offer.moqQuantity());
            compare(fieldChanges, "moqUnit", old.moqUnit(), offer.moqUnit());
            compare(fieldChanges, "supplierName", old.supplierName(), offer.supplierName());
            compare(fieldChanges, "supplierYearsOnPlatform", old.supplierYears(), offer.supplierYears());
            compare(fieldChanges, "serviceTags", parseStringList(old.serviceTagsJson()), offer.serviceTags());
            compare(fieldChanges, "channelKeyword", old.channelKeyword(), offer.channelKeyword());
            compare(fieldChanges, "channelUrl", old.channelUrl(), offer.channelUrl());
            if (!old.activeForNewPurchase()) {
                Map<String, Object> change = new LinkedHashMap<>();
                change.put("before", false);
                change.put("after", true);
                fieldChanges.put("activeForNewPurchase", change);
            }

            repository.updateOffer(offer.offerId(), snapshot.snapshotId(), offer.title(), offer.url(),
                    offer.imageUrl(), offer.listPrice(), offer.currency(), offer.moqText(),
                    offer.moqQuantity(), offer.moqUnit(), supplierId, offer.supplierYears(),
                    serviceTagsJson, offer.channelKeyword(), offer.channelUrl(), offer.capturedAt(),
                    offer.rawFile(), offer.rawSha256(), offer.extraction(),
                    DataSourceKinds.REAL_1688_SNAPSHOT, true, imageStale);

            if (fieldChanges.isEmpty()) {
                unchanged += 1;
            } else {
                updated += 1;
                changes.add(updatedChange(offer, old, fieldChanges, imageStale && imageChanged));
            }
        }

        for (OfferStateRow old : currentOffers) {
            if (!presentIds.contains(old.offerId()) && old.activeForNewPurchase()) {
                repository.deactivateOffer(old.offerId());
                deactivated += 1;
                changes.add(deactivatedChange(old));
            }
        }

        int changeCount = added + updated + deactivated;
        if (snapshotExists && changeCount > 0) {
            throw versionConflict(snapshot.snapshotId(),
                    "快照版本已在基线中存在且本次文件会改变目录数据；快照版本不可覆盖，请使用新的 snapshotId。");
        }

        int totalAfter = repository.countOffers();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("addedCount", added);
        summary.put("updatedCount", updated);
        summary.put("deactivatedCount", deactivated);
        summary.put("unchangedCount", unchanged);
        summary.put("changes", changes);
        String summaryJson = writeJson(summary);

        OffsetDateTime now = clock.now();
        String note = "变更摘要：新增 " + added + " 条，更新 " + updated + " 条，停用 " + deactivated + " 条，未变 "
                + unchanged + " 条；货源总数 " + totalAfter + "。停用仅表示不可用于新采购，不删除货源、绑定、来源证据或历史采购单引用。";
        repository.insertImport(snapshot.snapshotId(), contentHash, semanticHash, now,
                AuditService.SnapshotOperationsIdentity.OPERATOR_ID,
                AuditService.SnapshotOperationsIdentity.OPERATOR_NAME, sourceName, snapshot.capturedAt(),
                snapshot.offerCount(), totalAfter, added, updated, deactivated, unchanged, summaryJson, note);
        ImportRow inserted = repository.findImportBySnapshotId(snapshot.snapshotId())
                .orElseThrow(() -> new IllegalStateException("快照导入记录写入后无法读取：" + snapshot.snapshotId()));

        if (changeCount > 0) {
            // 货源集合或快照字段发生变化时，使 T2 AI 索引失效，下次检索重建；新增/图片变化的货源无本地缓存时不参与索引。
            aiRepository.deleteAllIndex();
        }

        Map<String, Object> details = baseAuditDetails("IMPORTED");
        details.put("importId", inserted.importId());
        details.put("contentSha256", contentHash);
        details.put("sourceName", sourceName);
        details.put("snapshotCapturedAt", snapshot.capturedAt());
        details.put("offersInSnapshot", snapshot.offerCount());
        details.put("totalOffersAfter", totalAfter);
        details.put("addedCount", added);
        details.put("updatedCount", updated);
        details.put("deactivatedCount", deactivated);
        details.put("unchangedCount", unchanged);
        details.put("changedOfferIds", changes.stream().map(change -> change.get("offerId")).toList());
        String auditSummary = "演示/运维导入真实 1688 快照 " + snapshot.snapshotId() + "（来源 " + sourceName
                + "）：快照内 " + snapshot.offerCount() + " 条货源；新增 " + added + "、更新 " + updated
                + "、停用 " + deactivated + "、未变 " + unchanged + "；货源总数 " + totalAfter
                + "；不修改已有采购单冻结值，不进行真实 1688 抓取/登录/验证码绕过。";
        long auditId = auditService.recordOperations("SNAPSHOT_IMPORTED", "SNAPSHOT", snapshot.snapshotId(),
                auditSummary, details, DataSourceKinds.DEMO_OPERATIONS);

        String message = "已导入快照 " + snapshot.snapshotId() + "：快照内 " + snapshot.offerCount()
                + " 条货源；新增 " + added + " 条、更新 " + updated + " 条、停用 " + deactivated + " 条、未变 "
                + unchanged + " 条；当前货源总数 " + totalAfter
                + "。已停用货源不删除历史引用，已有采购单冻结值保持不变。";
        return new SnapshotImportResult(toView(inserted), "IMPORTED", false, changeCount > 0, auditId, message);
    }

    /**
     * 判断提交的快照是否与同版本已导入的货源语义一致：逐条按平台商品标识比较当前仍归属于该快照版本的货源
     * 的业务字段与来源字段（忽略 JSON 排版、字段顺序、空白与文件内容哈希差异）。
     */
    private boolean semanticallyMatches(ParsedSnapshot snapshot, String snapshotId) {
        Map<String, OfferStateRow> rowsByOfferId = new LinkedHashMap<>();
        for (OfferStateRow row : repository.findOfferStates()) {
            if (snapshotId.equals(row.snapshotId())) {
                rowsByOfferId.put(row.offerId(), row);
            }
        }
        if (rowsByOfferId.size() != snapshot.offers().size()) {
            return false;
        }
        for (ParsedOffer offer : snapshot.offers()) {
            OfferStateRow row = rowsByOfferId.get(offer.offerId());
            if (row == null) {
                return false;
            }
            if (!Objects.equals(row.title(), offer.title())
                    || !Objects.equals(row.sourceUrl(), offer.url())
                    || !Objects.equals(row.imageUrl(), offer.imageUrl())
                    || !Objects.equals(row.currency(), offer.currency())
                    || !Objects.equals(row.moqText(), offer.moqText())
                    || !Objects.equals(row.moqQuantity(), offer.moqQuantity())
                    || !Objects.equals(row.moqUnit(), offer.moqUnit())
                    || !Objects.equals(row.supplierName(), offer.supplierName())
                    || !Objects.equals(row.supplierYears(), offer.supplierYears())
                    || !Objects.equals(parseStringList(row.serviceTagsJson()), offer.serviceTags())
                    || !Objects.equals(row.channelKeyword(), offer.channelKeyword())
                    || !Objects.equals(row.channelUrl(), offer.channelUrl())
                    || !Objects.equals(row.capturedAt(), offer.capturedAt())
                    || !Objects.equals(row.rawFile(), offer.rawFile())
                    || !Objects.equals(row.rawSha256(), offer.rawSha256())
                    || !Objects.equals(row.extraction(), offer.extraction())) {
                return false;
            }
            BigDecimal rowPrice = row.listPrice();
            BigDecimal offerPrice = offer.listPrice();
            if (rowPrice == null ? offerPrice != null : (offerPrice == null || rowPrice.compareTo(offerPrice) != 0)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 规范化语义哈希：只覆盖快照版本、来源元数据与逐条货源的业务字段，固定字段顺序、按 offerId 排序；
     * 忽略 JSON 文件排版、字段顺序、空白以及等价价格表示（如 13.1 与 13.10）。来源文件名称/请求方
     * 不属于业务语义，不参与哈希（与既有幂等重放口径一致）。
     */
    private String semanticHash(ParsedSnapshot snapshot) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("snapshotId", snapshot.snapshotId());
        canonical.put("platform", snapshot.platform());
        canonical.put("sourceKind", snapshot.sourceKind());
        canonical.put("capturedAt", snapshot.capturedAt());
        canonical.put("offerCount", snapshot.offerCount());
        canonical.put("caveats", snapshot.caveats());
        List<Map<String, Object>> sources = new ArrayList<>();
        for (ParsedSource source : snapshot.sources()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("file", source.file());
            item.put("sha256", source.sha256());
            item.put("channelKeyword", source.channelKeyword());
            item.put("channelUrl", source.channelUrl());
            item.put("capturedAt", source.capturedAt());
            item.put("cardCount", source.cardCount());
            item.put("parsedCount", source.parsedCount());
            item.put("duplicateCount", source.duplicateCount());
            item.put("note", source.note());
            sources.add(item);
        }
        canonical.put("sources", sources);
        List<ParsedOffer> sortedOffers = new ArrayList<>(snapshot.offers());
        sortedOffers.sort(Comparator.comparing(ParsedOffer::offerId));
        List<Map<String, Object>> offers = new ArrayList<>();
        for (ParsedOffer offer : sortedOffers) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("platform", offer.platform());
            item.put("offerId", offer.offerId());
            item.put("title", offer.title());
            item.put("url", offer.url());
            item.put("imageUrl", offer.imageUrl());
            item.put("listPrice", normalizedPrice(offer.listPrice()));
            item.put("currency", offer.currency());
            item.put("moqText", offer.moqText());
            item.put("moqQuantity", offer.moqQuantity());
            item.put("moqUnit", offer.moqUnit());
            item.put("supplierName", offer.supplierName());
            item.put("supplierYears", offer.supplierYears());
            item.put("serviceTags", offer.serviceTags());
            item.put("channelKeyword", offer.channelKeyword());
            item.put("channelUrl", offer.channelUrl());
            item.put("capturedAt", offer.capturedAt());
            item.put("rawFile", offer.rawFile());
            item.put("rawSha256", offer.rawSha256());
            item.put("extraction", offer.extraction());
            offers.add(item);
        }
        canonical.put("offers", offers);
        return sha256Hex(writeJson(canonical));
    }

    private static String normalizedPrice(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0);
        }
        return stripped.toPlainString();
    }

    private ApiException versionConflict(String snapshotId, String message) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("snapshotId", snapshotId);
        return new ApiException(HttpStatus.CONFLICT, ErrorCategory.BUSINESS_STATE, "SNAPSHOT_VERSION_CONFLICT",
                message, details);
    }

    private static int numericSuffix(String value, String prefix) {
        if (value == null || !value.startsWith(prefix)) {
            return 0;
        }
        try {
            return Integer.parseInt(value.substring(prefix.length()));
        } catch (NumberFormatException error) {
            return 0;
        }
    }

    private Map<String, Object> baseAuditDetails(String event) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("event", event);
        details.put("doesNotWrite", List.of("PURCHASE_ORDER", "PURCHASE_ORDER_LINE", "INVENTORY", "FINANCE"));
        details.put("doesNotFetch1688", true);
        details.put("dataSource", DataSourceKinds.DEMO_OPERATIONS);
        return details;
    }

    private static void compare(Map<String, Map<String, Object>> changes, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("before", before);
            change.put("after", after);
            changes.put(field, change);
        }
    }

    private static void compareMoney(Map<String, Map<String, Object>> changes, String field,
                                     BigDecimal before, BigDecimal after) {
        if (before == null ? after != null : (after == null || before.compareTo(after) != 0)) {
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("before", before == null ? null : before.setScale(2, RoundingMode.HALF_UP).toPlainString());
            change.put("after", after == null ? null : after.setScale(2, RoundingMode.HALF_UP).toPlainString());
            changes.put(field, change);
        }
    }

    private Map<String, Object> addedChange(ParsedOffer offer) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("offerId", offer.offerId());
        change.put("changeType", "ADDED");
        change.put("title", offer.title());
        change.put("supplierName", offer.supplierName());
        change.put("listPrice", offer.listPrice() == null ? null : offer.listPrice().toPlainString());
        change.put("summary", "新增货源 " + offer.offerId() + "（" + offer.title() + "，供应商 "
                + offer.supplierName() + "，列表价 ¥"
                + (offer.listPrice() == null ? "—" : offer.listPrice().toPlainString())
                + "）；图片未本地缓存时按“未缓存/不可用”标识。");
        return change;
    }

    private Map<String, Object> updatedChange(ParsedOffer offer, OfferStateRow old,
                                              Map<String, Map<String, Object>> fieldChanges,
                                              boolean imageSourceChanged) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("offerId", offer.offerId());
        change.put("changeType", "UPDATED");
        change.put("title", offer.title());
        change.put("changedFields", new LinkedHashMap<>(fieldChanges));
        List<String> labels = new ArrayList<>();
        for (String field : fieldChanges.keySet()) {
            labels.add(fieldLabel(field));
        }
        String summary = "更新货源 " + offer.offerId() + "：" + String.join("、", labels);
        if (imageSourceChanged) {
            summary += "；源图 URL 已变化，本地未下载新图，按“图片未缓存/不可用”标识";
        }
        summary += "。";
        change.put("summary", summary);
        change.put("imageCachedAfter", !imageSourceChanged && !old.imageCacheStale());
        return change;
    }

    private Map<String, Object> deactivatedChange(OfferStateRow old) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("offerId", old.offerId());
        change.put("changeType", "DEACTIVATED");
        change.put("title", old.title());
        change.put("supplierName", old.supplierName());
        change.put("listPrice", old.listPrice() == null ? null : old.listPrice().setScale(2, RoundingMode.HALF_UP).toPlainString());
        change.put("summary", "新快照未包含货源 " + old.offerId() + "（" + old.title() + "）：标记为不可用于新采购，不删除；"
                + "历史采购单、绑定关系与基线来源证据保留。");
        return change;
    }

    private static String fieldLabel(String field) {
        return switch (field) {
            case "title" -> "标题";
            case "sourceUrl" -> "来源链接";
            case "imageUrl" -> "图片来源";
            case "listPrice" -> "列表价";
            case "currency" -> "币种";
            case "moqText" -> "起订量原文";
            case "moqQuantity" -> "起订量";
            case "moqUnit" -> "起订量单位";
            case "supplierName" -> "供应商";
            case "supplierYearsOnPlatform" -> "平台年限";
            case "serviceTags" -> "服务标签";
            case "channelKeyword" -> "来源频道";
            case "channelUrl" -> "来源频道链接";
            case "activeForNewPurchase" -> "重新启用（新快照再次包含）";
            default -> field;
        };
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception error) {
            return List.of();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception error) {
            throw new IllegalStateException("无法序列化快照导入数据", error);
        }
    }

    private ImportRecordView toView(ImportRow row) {
        List<Map<String, Object>> changes = new ArrayList<>();
        if (row.changeSummaryJson() != null && !row.changeSummaryJson().isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(row.changeSummaryJson());
                JsonNode changesNode = root.get("changes");
                if (changesNode != null && changesNode.isArray()) {
                    for (JsonNode change : changesNode) {
                        changes.add(objectMapper.convertValue(change, new TypeReference<LinkedHashMap<String, Object>>() {
                        }));
                    }
                }
            } catch (Exception ignored) {
                // 历史记录解析失败时不阻塞只读展示；计数仍由导入记录列提供。
            }
        }
        String importedAt = row.importedAt() == null ? null
                : TimeSupport.format(row.importedAt().atZoneSameInstant(TimeSupport.SHANGHAI).toOffsetDateTime());
        return new ImportRecordView(row.importId(), row.snapshotId(), row.contentSha256(), importedAt,
                row.importedById(), row.importedByName(), row.sourceName(), row.snapshotCapturedAt(),
                row.offersInSnapshot(), row.totalOffersAfter(), row.addedCount(), row.updatedCount(),
                row.deactivatedCount(), row.unchangedCount(), changes, row.note());
    }

    // ---------------------------------------------------------------- parsed snapshot model

    private record ParsedSnapshot(String snapshotId, String platform, String sourceKind, String capturedAt,
                                  Integer offerCount, List<ParsedSource> sources, List<String> caveats,
                                  List<ParsedOffer> offers) {
    }

    private record ParsedSource(String file, String sha256, String channelKeyword, String channelUrl,
                                String capturedAt, int cardCount, int parsedCount, int duplicateCount,
                                String note) {
    }

    private record ParsedOffer(String platform, String offerId, String title, String url, String imageUrl,
                               BigDecimal listPrice, String currency, String moqText, Integer moqQuantity,
                               String moqUnit, String supplierName, Integer supplierYears,
                               List<String> serviceTags, String channelKeyword, String channelUrl,
                               String capturedAt, String rawFile, String rawSha256, String extraction) {
    }
}
