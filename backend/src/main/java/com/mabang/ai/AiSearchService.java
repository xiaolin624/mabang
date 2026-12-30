package com.mabang.ai;

import com.mabang.ai.AiDtos.AiStatusView;
import com.mabang.ai.AiDtos.IndexView;
import com.mabang.ai.AiDtos.MemberOfferEvidence;
import com.mabang.ai.AiDtos.OfferCandidate;
import com.mabang.ai.AiDtos.OfferEvidence;
import com.mabang.ai.AiDtos.QueryImageView;
import com.mabang.ai.AiDtos.SkuCandidate;
import com.mabang.ai.AiDtos.SkuEvidence;
import com.mabang.audit.AuditService;
import com.mabang.catalog.CatalogDtos.OfferView;
import com.mabang.catalog.CatalogRepository;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.identity.OperatorContext;
import com.mabang.identity.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 以图找货用例：校验采购角色与上传图片，运行本地嵌入，按余弦相似度返回 Top-5 内部 SKU 与 1688 货源候选，
 * 并附 pHash 近重复辅助证据。检索只给出 AI 建议，不创建内部 SKU、采购单、库存或财务记录。
 */
@Service
public class AiSearchService {

    private static final Logger log = LoggerFactory.getLogger(AiSearchService.class);
    private static final int MAX_CONCURRENT_SEARCHES = 2;
    private static final long QUEUE_TIMEOUT_SECONDS = 30;

    private final AiProperties properties;
    private final ImageEmbeddingProvider provider;
    private final AiIndexService indexService;
    private final AiRepository aiRepository;
    private final CatalogRepository catalogRepository;
    private final ImageInputDecoder imageInputDecoder;
    private final AuditService auditService;
    private final Semaphore inferencePermits = new Semaphore(MAX_CONCURRENT_SEARCHES, true);

    public AiSearchService(AiProperties properties, ImageEmbeddingProvider provider, AiIndexService indexService,
                           AiRepository aiRepository, CatalogRepository catalogRepository,
                           ImageInputDecoder imageInputDecoder, AuditService auditService) {
        this.properties = properties;
        this.provider = provider;
        this.indexService = indexService;
        this.aiRepository = aiRepository;
        this.catalogRepository = catalogRepository;
        this.imageInputDecoder = imageInputDecoder;
        this.auditService = auditService;
    }

    private record ScoredOffer(AiRepository.VectorRow row, double rawScore, long phash) {
    }

    private record ScoredSku(String skuCode, double rawScore, ScoredOffer bestOffer) {
    }

    public AiStatusView status() {
        ModelDescriptor descriptor = provider.descriptor();
        IndexView index = indexService.status(provider);
        Runtime runtime = Runtime.getRuntime();
        long usedHeap = runtime.totalMemory() - runtime.freeMemory();
        AiDtos.MemoryView memory = new AiDtos.MemoryView(
                usedHeap,
                runtime.totalMemory(),
                runtime.maxMemory(),
                runtime.availableProcessors(),
                System.getProperty("java.version"),
                System.getProperty("java.vendor"));
        return new AiStatusView(
                descriptor.available(),
                descriptor.available() ? null : descriptor.unavailableCode(),
                descriptor.available() ? null : descriptor.unavailableMessage(),
                descriptor.provider(),
                descriptor,
                properties.getThreshold(),
                properties.effectiveTopK(),
                DataSourceKinds.AI_SUGGESTION,
                DataSourceKinds.label(DataSourceKinds.AI_SUGGESTION),
                policyNotes(),
                index,
                memory);
    }

    public AiDtos.ImageSearchResult search(OperatorContext context, MultipartFile file) {
        long started = System.nanoTime();
        if (context.role() != Role.PURCHASER) {
            auditService.recordPermissionDeniedAction(context, "AI_IMAGE_SEARCH", "POST",
                    "/api/ai/image-search", "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden("以图找货是采购动作；当前演示身份「" + context.operator().name()
                    + "（" + context.role().getLabel() + "）」不能上传图片检索，仅采购角色可以执行。");
        }
        ModelDescriptor descriptor = provider.descriptor();
        if (!descriptor.available()) {
            throw ApiException.serviceUnavailable(
                    descriptor.unavailableCode() == null ? "AI_MODEL_UNAVAILABLE" : descriptor.unavailableCode(),
                    descriptor.unavailableMessage() == null ? "本地 AI 模型不可用。" : descriptor.unavailableMessage());
        }
        if (file == null) {
            throw ApiException.input("IMAGE_REQUIRED", "请上传一张图片（multipart/form-data 字段名 image）。");
        }
        if (file.isEmpty()) {
            throw ApiException.input("EMPTY_IMAGE", "上传的图片文件为空，请选择非空图片。");
        }
        if (file.getSize() > properties.getMaxUploadBytes()) {
            throw ApiException.input("IMAGE_TOO_LARGE", "图片超过大小上限 " + properties.getMaxUploadBytes()
                    + " 字节，请压缩后重试。", Map.of("limitType", "BYTES", "actualBytes", file.getSize(),
                    "maxBytes", properties.getMaxUploadBytes()));
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException error) {
            throw ApiException.input("INVALID_IMAGE",
                    "无法读取该图片：文件内容不是有效的图片或已损坏。未返回任何候选。");
        }
        DecodedImage decoded = imageInputDecoder.decode(bytes);

        boolean acquired = false;
        try {
            try {
                acquired = inferencePermits.tryAcquire(QUEUE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw ApiException.serviceUnavailable("AI_BUSY", "本地 AI 检索被中断，请稍后重试。");
            }
            if (!acquired) {
                throw ApiException.serviceUnavailable("AI_BUSY", "本地 AI 检索繁忙，请稍后重试；本次未返回任何候选。");
            }

            AiIndexService.IndexSnapshot snapshot = indexService.ensureIndex(provider);
            float[] rawQuery;
            try {
                rawQuery = provider.embedQuery(decoded.image(), decoded.sha256());
            } catch (Exception | LinkageError error) {
                log.error("查询图片嵌入推理失败", error);
                throw ApiException.serviceUnavailable("AI_INFERENCE_FAILED",
                        "本地 AI 推理失败，未返回任何候选；请稍后重试或检查本地模型文件。");
            }
            if (rawQuery == null || rawQuery.length != descriptor.dimension()) {
                throw ApiException.serviceUnavailable("AI_INFERENCE_FAILED",
                        "本地 AI 推理返回的向量维度异常，未返回任何候选。");
            }
            float[] queryVector = VectorMath.normalize(rawQuery);
            long queryPhashLong = PerceptualHash.compute(decoded.image());
            String queryPhash = PerceptualHash.toHex(queryPhashLong);
            double threshold = properties.getThreshold();
            int topK = properties.effectiveTopK();
            int nearDuplicateMaxDistance = properties.getPhashNearDuplicateMaxDistance();

            // 1) 每个货源与查询图的余弦相似度（向量都已 L2 归一化，点积即余弦）。
            List<ScoredOffer> scoredOffers = new ArrayList<>(snapshot.vectors().size());
            for (AiRepository.VectorRow row : snapshot.vectors()) {
                double rawScore = VectorMath.cosine(queryVector, row.vector());
                long phash;
                try {
                    phash = PerceptualHash.fromHex(row.phash());
                } catch (RuntimeException error) {
                    throw ApiException.serviceUnavailable("AI_INDEX_BUILD_FAILED",
                            "本地 AI 索引缓存中的 pHash 不合法，未返回任何候选；请重建索引。");
                }
                scoredOffers.add(new ScoredOffer(row, rawScore, phash));
            }
            scoredOffers.sort(Comparator.comparingDouble((ScoredOffer scored) -> scored.rawScore()).reversed()
                    .thenComparing(scored -> scored.row().offerId()));
            Map<String, Integer> offerRanks = new HashMap<>();
            Map<String, ScoredOffer> offersById = new HashMap<>();
            for (int i = 0; i < scoredOffers.size(); i += 1) {
                ScoredOffer scored = scoredOffers.get(i);
                offerRanks.put(scored.row().offerId(), i + 1);
                offersById.put(scored.row().offerId(), scored);
            }

            // 2) 内部 SKU 分 = 其绑定货源余弦分的最大值；没有向量的货源（缺图）不参与。
            List<AiRepository.BindingRow> bindings = aiRepository.findBindings();
            Map<String, String> offerToSku = new HashMap<>();
            Map<String, List<String>> skuOffers = new LinkedHashMap<>();
            for (AiRepository.BindingRow binding : bindings) {
                offerToSku.putIfAbsent(binding.offerId(), binding.skuCode());
                skuOffers.computeIfAbsent(binding.skuCode(), key -> new ArrayList<>()).add(binding.offerId());
            }
            List<ScoredSku> scoredSkus = new ArrayList<>();
            Map<String, String> bestOfferBySku = new HashMap<>();
            for (Map.Entry<String, List<String>> entry : skuOffers.entrySet()) {
                ScoredOffer best = null;
                for (String offerId : entry.getValue()) {
                    ScoredOffer candidate = offersById.get(offerId);
                    if (candidate == null) {
                        continue;
                    }
                    if (best == null || candidate.rawScore() > best.rawScore()
                            || (candidate.rawScore() == best.rawScore()
                            && candidate.row().offerId().compareTo(best.row().offerId()) < 0)) {
                        best = candidate;
                    }
                }
                if (best != null) {
                    scoredSkus.add(new ScoredSku(entry.getKey(), best.rawScore(), best));
                    bestOfferBySku.put(entry.getKey(), best.row().offerId());
                }
            }
            scoredSkus.sort(Comparator.comparingDouble((ScoredSku scored) -> scored.rawScore()).reversed()
                    .thenComparing(ScoredSku::skuCode));
            List<ScoredSku> topSkus = scoredSkus.subList(0, Math.min(topK, scoredSkus.size()));
            List<ScoredOffer> topOffers = scoredOffers.subList(0, Math.min(topK, scoredOffers.size()));

            // 3) 只为返回的 Top-K 候选补齐目录真实字段（标题、来源链接、价格、起订量、供应商等）。
            LinkedHashSet<String> neededOfferIds = new LinkedHashSet<>();
            topOffers.forEach(scored -> neededOfferIds.add(scored.row().offerId()));
            topSkus.forEach(scored -> {
                neededOfferIds.addAll(skuOffers.getOrDefault(scored.skuCode(), List.of()));
            });
            Map<String, OfferView> offerViews = catalogRepository.findOffersByIds(neededOfferIds);
            Map<String, CatalogRepository.SkuRow> skuRows = new LinkedHashMap<>();
            for (ScoredSku scored : topSkus) {
                CatalogRepository.SkuRow row = catalogRepository.findSkuByCode(scored.skuCode());
                if (row != null) {
                    skuRows.put(scored.skuCode(), row);
                }
            }

            List<OfferCandidate> offerCandidates = new ArrayList<>();
            for (int i = 0; i < topOffers.size(); i += 1) {
                ScoredOffer scored = topOffers.get(i);
                String offerId = scored.row().offerId();
                OfferView offer = offerViews.get(offerId);
                if (offer == null) {
                    continue;
                }
                int rank = i + 1;
                boolean reliable = scored.rawScore() >= threshold;
                int distance = PerceptualHash.hammingDistance(queryPhashLong, scored.phash());
                String matchedSkuCode = offerToSku.get(offerId);
                OfferEvidence evidence = new OfferEvidence(
                        "COSINE_SIMILARITY",
                        VectorMath.round(scored.rawScore(), 6),
                        rank,
                        threshold,
                        scored.row().phash(),
                        PerceptualHash.ALGORITHM,
                        distance,
                        distance <= nearDuplicateMaxDistance,
                        nearDuplicateMaxDistance,
                        matchedSkuCode,
                        matchedSkuCode != null && offerId.equals(bestOfferBySku.get(matchedSkuCode)),
                        offer.dataSource());
                offerCandidates.add(new OfferCandidate(
                        rank,
                        VectorMath.round(scored.rawScore(), 6),
                        reliable,
                        reliabilityLabel(reliable),
                        offer,
                        evidence));
            }

            List<SkuCandidate> skuCandidates = new ArrayList<>();
            for (int i = 0; i < topSkus.size(); i += 1) {
                ScoredSku scored = topSkus.get(i);
                CatalogRepository.SkuRow row = skuRows.get(scored.skuCode());
                if (row == null) {
                    continue;
                }
                int rank = i + 1;
                boolean reliable = scored.rawScore() >= threshold;
                List<MemberOfferEvidence> members = new ArrayList<>();
                List<String> memberIds = new ArrayList<>(skuOffers.getOrDefault(scored.skuCode(), List.of()));
                memberIds.sort(Comparator.comparingDouble(
                                (String id) -> offersById.containsKey(id) ? offersById.get(id).rawScore() : Double.NEGATIVE_INFINITY)
                        .reversed().thenComparing(id -> id));
                for (String memberId : memberIds) {
                    ScoredOffer member = offersById.get(memberId);
                    OfferView memberView = offerViews.get(memberId);
                    if (member == null || memberView == null) {
                        continue;
                    }
                    boolean memberReliable = member.rawScore() >= threshold;
                    int memberDistance = PerceptualHash.hammingDistance(queryPhashLong, member.phash());
                    members.add(new MemberOfferEvidence(
                            memberId,
                            memberView.title(),
                            VectorMath.round(member.rawScore(), 6),
                            offerRanks.getOrDefault(memberId, 0),
                            memberReliable,
                            reliabilityLabel(memberReliable),
                            memberView.imagePath(),
                            memberView.url(),
                            memberView.dataSource(),
                            member.row().phash(),
                            memberDistance,
                            memberDistance <= nearDuplicateMaxDistance,
                            nearDuplicateMaxDistance));
                }
                SkuEvidence evidence = new SkuEvidence(
                        "COSINE_SIMILARITY",
                        VectorMath.round(scored.rawScore(), 6),
                        rank,
                        threshold,
                        scored.bestOffer().row().offerId(),
                        VectorMath.round(scored.bestOffer().rawScore(), 6),
                        "内部 SKU 相似分取其绑定 1688 货源余弦相似分的最大值；成员货源分数与 pHash 一并列出供人工核对。",
                        members);
                skuCandidates.add(new SkuCandidate(
                        rank,
                        row.skuCode(),
                        row.name(),
                        row.category(),
                        row.isMainSku(),
                        row.dataSource(),
                        DataSourceKinds.label(row.dataSource()),
                        VectorMath.round(scored.rawScore(), 6),
                        reliable,
                        reliabilityLabel(reliable),
                        evidence));
            }

            boolean reliableMatch = !scoredOffers.isEmpty() && scoredOffers.get(0).rawScore() >= threshold;
            String status = reliableMatch ? "RELIABLE_MATCH" : "NO_RELIABLE_MATCH";
            String statusLabel = reliableMatch ? "已可靠匹配" : "未可靠匹配";
            String reliabilityNote;
            if (reliableMatch) {
                reliabilityNote = "最高候选余弦相似分 " + String.format(Locale.ROOT, "%.4f", scoredOffers.get(0).rawScore())
                        + " ≥ 阈值 " + String.format(Locale.ROOT, "%.2f", threshold)
                        + "；仅为 AI 候选，仍需人工核对确认，系统不会自动选定。";
            } else {
                reliabilityNote = "所有候选余弦相似分均低于阈值 " + String.format(Locale.ROOT, "%.2f", threshold)
                        + "，未可靠匹配；以下为原始候选，仅供人工核对，不能视为确定 SKU。";
            }

            long latencyMs = Math.max(0, (System.nanoTime() - started) / 1_000_000);
            String searchId = UUID.randomUUID().toString();
            QueryImageView queryView = new QueryImageView(
                    safeFileName(file.getOriginalFilename()),
                    decoded.bytes().length,
                    decoded.sha256(),
                    decoded.width(),
                    decoded.height(),
                    decoded.format(),
                    queryPhash,
                    PerceptualHash.ALGORITHM);
            IndexView indexView = indexService.toView(snapshot);
            AiDtos.ImageSearchResult result = new AiDtos.ImageSearchResult(
                    searchId,
                    status,
                    statusLabel,
                    reliableMatch,
                    reliabilityNote,
                    threshold,
                    "cosine_similarity >= threshold",
                    topK,
                    DataSourceKinds.AI_SUGGESTION,
                    DataSourceKinds.label(DataSourceKinds.AI_SUGGESTION),
                    policyNotes(),
                    queryView,
                    descriptor,
                    indexView,
                    latencyMs,
                    List.copyOf(skuCandidates),
                    List.copyOf(offerCandidates));

            Map<String, Object> auditDetails = new LinkedHashMap<>();
            auditDetails.put("provider", descriptor.provider());
            auditDetails.put("modelId", descriptor.modelId());
            auditDetails.put("modelRevision", descriptor.modelRevision());
            auditDetails.put("threshold", threshold);
            auditDetails.put("reliableMatch", reliableMatch);
            auditDetails.put("topSkuCode", skuCandidates.isEmpty() ? null : skuCandidates.get(0).skuCode());
            auditDetails.put("topSkuScore", skuCandidates.isEmpty() ? null : skuCandidates.get(0).score());
            auditDetails.put("topOfferId", offerCandidates.isEmpty() ? null : offerCandidates.get(0).offer().offerId());
            auditDetails.put("topOfferScore", offerCandidates.isEmpty() ? null : offerCandidates.get(0).score());
            auditDetails.put("candidateSkuCodes", skuCandidates.stream().map(SkuCandidate::skuCode).toList());
            auditDetails.put("candidateOfferIds",
                    offerCandidates.stream().map(candidate -> candidate.offer().offerId()).toList());
            // T13：追加候选来源的可核验明细（货源链接、标题、供应商、列表展示价与候选内部 SKU），
            // 供统一时间线展示“以图找货及候选来源”；仅追加字段，不改变既有审计语义或任何业务状态。
            List<Map<String, Object>> auditCandidateOffers = new ArrayList<>();
            for (OfferCandidate candidate : offerCandidates) {
                OfferView offer = candidate.offer();
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("rank", candidate.rank());
                item.put("offerId", offer.offerId());
                item.put("title", offer.title());
                item.put("sourceUrl", offer.url());
                item.put("listPrice", offer.listPrice());
                item.put("currency", offer.currency());
                item.put("priceBasis", offer.priceBasis());
                item.put("supplierName", offer.supplier().name());
                item.put("moqLabel", offer.moqLabel());
                item.put("score", candidate.score());
                item.put("reliable", candidate.reliable());
                auditCandidateOffers.add(item);
            }
            auditDetails.put("candidateOffers", auditCandidateOffers);
            List<Map<String, Object>> auditCandidateSkus = new ArrayList<>();
            for (SkuCandidate candidate : skuCandidates) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("rank", candidate.rank());
                item.put("skuCode", candidate.skuCode());
                item.put("name", candidate.name());
                item.put("category", candidate.category());
                item.put("isMainSku", candidate.isMainSku());
                item.put("score", candidate.score());
                item.put("reliable", candidate.reliable());
                auditCandidateSkus.add(item);
            }
            auditDetails.put("candidateSkus", auditCandidateSkus);
            auditDetails.put("fileName", queryView.fileName());
            auditDetails.put("byteSize", queryView.byteSize());
            auditDetails.put("width", queryView.width());
            auditDetails.put("height", queryView.height());
            auditDetails.put("querySha256", queryView.sha256());
            auditDetails.put("queryPhash", queryView.phash());
            auditDetails.put("indexFingerprint", indexView.fingerprint());
            auditDetails.put("indexedOffers", indexView.indexedOffers());
            auditDetails.put("ingestIndexCacheHit", indexView.cacheHit());
            auditDetails.put("latencyMs", latencyMs);
            String summary = "采购以图找货：返回 " + skuCandidates.size() + " 个内部 SKU 候选与 "
                    + offerCandidates.size() + " 个 1688 货源候选，状态「" + statusLabel + "」；"
                    + "仅 AI 建议，未创建任何业务记录。";
            auditService.recordAiImageSearch(context, queryView.sha256(), auditDetails, summary);
            return result;
        } finally {
            if (acquired) {
                inferencePermits.release();
            }
        }
    }

    private static String reliabilityLabel(boolean reliable) {
        return reliable ? "已可靠匹配" : "未可靠匹配";
    }

    private static String safeFileName(String original) {
        if (original == null || original.isBlank()) {
            return "upload";
        }
        String name = original.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\p{Cntrl}]", "").trim();
        if (name.isEmpty()) {
            return "upload";
        }
        return name.length() <= 120 ? name : name.substring(0, 120);
    }

    public static List<String> policyNotes() {
        return List.of(
                "以图找货是采购动作，仅采购角色可以上传图片检索；上传与检索只返回 AI 候选和证据，不自动创建内部 SKU、采购单，也不写入库存或财务。",
                "候选必须由人工核对；确认内部 SKU、绑定货源与建档动作由 T3 供应商比较/建档流程提供，本接口不提供自动确认。",
                "可靠性判定：余弦相似分 >= 阈值才标记为已可靠匹配；低于阈值的候选显示为未可靠匹配，仅供人工核对，不能视为确定 SKU。",
                "内部 SKU 相似分取其绑定 1688 货源相似分的最大值；每个候选都列出最佳命中货源与成员货源分数。",
                "pHash（" + PerceptualHash.ALGORITHM + "）近重复仅作辅助证据，不替代余弦阈值判定。",
                "真实模型图像嵌入在本机 Java 进程内通过 ONNX Runtime CPU 路径完成，不调用外部 AI API、不要求 GPU；模型权重不随仓库分发。",
                "真实 1688 快照字段（标题、来源链接、列表价、起订量、供应商）与 AI 建议分别带 dataSource 标识；价格与起订量为列表展示口径，未在详情页复核。");
    }
}
