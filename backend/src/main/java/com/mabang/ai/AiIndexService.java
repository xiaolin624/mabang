package com.mabang.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mabang.ai.AiDtos.IndexView;
import com.mabang.ai.AiDtos.SkippedOfferView;
import com.mabang.catalog.CatalogRepository;
import com.mabang.catalog.ImageCache;
import com.mabang.common.ApiException;
import com.mabang.common.TimeSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 本地图片嵌入索引：首次检索时对 119 张已缓存真实货源图顺序推理并写入 H2 缓存；
 * 模型指纹/图片哈希变化时在内存中算完新索引后原子替换旧索引。缺失图片明确跳过，不使用替代图。
 */
@Service
public class AiIndexService {

    private static final Logger log = LoggerFactory.getLogger(AiIndexService.class);
    public static final String INDEX_SCHEMA_VERSION = "ai-index-schema-v1";

    private final AiProperties properties;
    private final AiRepository aiRepository;
    private final CatalogRepository catalogRepository;
    private final ImageCache imageCache;
    private final ImageInputDecoder imageInputDecoder;
    private final ObjectMapper objectMapper;

    public AiIndexService(AiProperties properties, AiRepository aiRepository, CatalogRepository catalogRepository,
                          ImageCache imageCache, ImageInputDecoder imageInputDecoder, ObjectMapper objectMapper) {
        this.properties = properties;
        this.aiRepository = aiRepository;
        this.catalogRepository = catalogRepository;
        this.imageCache = imageCache;
        this.imageInputDecoder = imageInputDecoder;
        this.objectMapper = objectMapper;
    }

    public record IndexSnapshot(AiRepository.StateRow state, List<AiRepository.VectorRow> vectors,
                                List<SkippedOfferView> skippedOffers, boolean cacheHit) {
    }

    private record ImageAsset(String offerId, byte[] bytes, String sha256) {
    }

    public String fingerprint(ModelDescriptor descriptor) {
        return Hashing.sha256Hex(String.join("|",
                INDEX_SCHEMA_VERSION,
                descriptor.provider(),
                descriptor.modelId(),
                descriptor.modelRevision(),
                descriptor.modelSha256() == null ? "" : descriptor.modelSha256(),
                descriptor.preprocessVersion(),
                String.valueOf(descriptor.dimension())));
    }

    /**
     * 返回当前索引；必要时重建。synchronized 保证同一 JVM 内只有一个构建者，其他检索等待其完成。
     */
    public synchronized IndexSnapshot ensureIndex(ImageEmbeddingProvider provider) {
        ModelDescriptor descriptor = provider.descriptor();
        if (!descriptor.available()) {
            throw ApiException.serviceUnavailable(
                    descriptor.unavailableCode() == null ? "AI_MODEL_UNAVAILABLE" : descriptor.unavailableCode(),
                    descriptor.unavailableMessage() == null ? "本地 AI 模型不可用。" : descriptor.unavailableMessage());
        }
        List<String> offerIds = catalogRepository.findOfferIds();
        Set<String> usableImageIds = new HashSet<>(catalogRepository.findOfferIdsWithUsableImage());
        List<ImageAsset> assets = new ArrayList<>();
        List<SkippedOfferView> skipped = new ArrayList<>();
        for (String offerId : offerIds) {
            if (!usableImageIds.contains(offerId)) {
                skipped.add(new SkippedOfferView(offerId, "IMAGE_CACHE_STALE",
                        "快照刷新后源图 URL 已变化，本地缓存仍为旧图；未下载新图、未使用替代图，明确不参与索引。"));
                continue;
            }
            if (!imageCache.isCached(offerId)) {
                skipped.add(new SkippedOfferView(offerId, "IMAGE_NOT_CACHED",
                        "本地图片缓存缺失（真实源图 CDN 404 已记录），未使用替代图，明确不参与索引。"));
                continue;
            }
            byte[] bytes;
            try {
                ClassPathResource resource = new ClassPathResource("static/images/1688/" + offerId + ".jpg");
                bytes = resource.getInputStream().readAllBytes();
            } catch (Exception error) {
                log.error("读取本地货源图片失败：offerId={}", offerId, error);
                throw indexBuildFailed("读取本地图片失败（" + offerId + "）");
            }
            assets.add(new ImageAsset(offerId, bytes, Hashing.sha256Hex(bytes)));
        }

        String fingerprint = fingerprint(descriptor);
        AiRepository.StateRow existing = aiRepository.findState(fingerprint);
        if (existing != null) {
            List<AiRepository.VectorRow> rows = aiRepository.findVectors(fingerprint);
            if (isFresh(existing, rows, assets, offerIds.size(), descriptor)) {
                return new IndexSnapshot(existing, rows, skipped, true);
            }
        }

        long buildStart = System.nanoTime();
        List<AiRepository.VectorRow> rows = new ArrayList<>();
        for (ImageAsset asset : assets) {
            DecodedImage decoded;
            try {
                decoded = imageInputDecoder.decode(asset.bytes());
            } catch (RuntimeException error) {
                log.error("解码本地货源图片失败：offerId={}", asset.offerId(), error);
                throw indexBuildFailed("解码本地图片失败（" + asset.offerId() + "）");
            }
            float[] raw;
            try {
                raw = provider.embedOffer(asset.offerId(), decoded.image(), asset.sha256());
            } catch (Exception | LinkageError error) {
                log.error("货源图片嵌入推理失败：offerId={}", asset.offerId(), error);
                throw indexBuildFailed("图片嵌入推理失败（" + asset.offerId() + "）");
            }
            if (raw == null || raw.length != descriptor.dimension()) {
                throw indexBuildFailed("嵌入向量维度与模型不一致（" + asset.offerId() + "）");
            }
            float[] unit = VectorMath.normalize(raw);
            long phash = PerceptualHash.compute(decoded.image());
            rows.add(new AiRepository.VectorRow(asset.offerId(), unit, asset.sha256(), PerceptualHash.toHex(phash)));
        }
        long buildMs = Math.max(0, (System.nanoTime() - buildStart) / 1_000_000);
        AiRepository.StateRow state = new AiRepository.StateRow(
                fingerprint,
                descriptor.provider(),
                descriptor.modelId(),
                descriptor.modelRevision(),
                descriptor.preprocessVersion(),
                descriptor.dimension(),
                rows.size(),
                offerIds.size(),
                toJson(skipped),
                buildMs,
                TimeSupport.now());
        try {
            aiRepository.replaceIndex(state, rows);
        } catch (Exception error) {
            log.error("写入 AI 索引缓存失败", error);
            throw indexBuildFailed("写入索引缓存失败");
        }
        return new IndexSnapshot(state, rows, skipped, false);
    }

    private boolean isFresh(AiRepository.StateRow existing, List<AiRepository.VectorRow> rows,
                            List<ImageAsset> assets, int totalOffers, ModelDescriptor descriptor) {
        if (existing.indexedOffers() != assets.size() || existing.indexedOffers() != rows.size()
                || existing.totalOffers() != totalOffers || existing.dimension() != descriptor.dimension()
                || rows.size() != assets.size()) {
            return false;
        }
        Map<String, String> storedShas = new LinkedHashMap<>();
        for (AiRepository.VectorRow row : rows) {
            if (row.vector().length != descriptor.dimension()) {
                return false;
            }
            storedShas.put(row.offerId(), row.imageSha256());
        }
        for (ImageAsset asset : assets) {
            if (!asset.sha256().equals(storedShas.get(asset.offerId()))) {
                return false;
            }
        }
        return true;
    }

    /** 状态查询不触发推理；只报告当前配置指纹对应的索引是否存在/过期。 */
    public IndexView status(ImageEmbeddingProvider provider) {
        ModelDescriptor descriptor = provider.descriptor();
        String fingerprint = fingerprint(descriptor);
        AiRepository.StateRow current = aiRepository.findState(fingerprint);
        List<String> offerIds = catalogRepository.findOfferIds();
        if (current != null) {
            return toView(new IndexSnapshot(current, List.of(), parseSkipped(current.skippedOffersJson()), true));
        }
        AiRepository.StateRow latest = aiRepository.findLatestState();
        Set<String> usableImageIds = new HashSet<>(catalogRepository.findOfferIdsWithUsableImage());
        List<SkippedOfferView> skipped = new ArrayList<>();
        for (String offerId : offerIds) {
            if (!usableImageIds.contains(offerId)) {
                skipped.add(new SkippedOfferView(offerId, "IMAGE_CACHE_STALE",
                        "快照刷新后源图 URL 已变化，本地缓存仍为旧图；未下载新图、未使用替代图，明确不参与索引。"));
                continue;
            }
            if (!imageCache.isCached(offerId)) {
                skipped.add(new SkippedOfferView(offerId, "IMAGE_NOT_CACHED",
                        "本地图片缓存缺失（真实源图 CDN 404 已记录），未使用替代图，明确不参与索引。"));
            }
        }
        String state = latest == null ? "NOT_BUILT" : "STALE";
        return new IndexView(
                fingerprint,
                state,
                false,
                offerIds.size(),
                latest == null ? 0 : latest.indexedOffers(),
                skipped,
                latest == null ? 0 : latest.buildMs(),
                latest == null ? null : formatBuiltAt(latest));
    }

    public IndexView toView(IndexSnapshot snapshot) {
        return new IndexView(
                snapshot.state().fingerprint(),
                "READY",
                snapshot.cacheHit(),
                snapshot.state().totalOffers(),
                snapshot.state().indexedOffers(),
                snapshot.skippedOffers(),
                snapshot.state().buildMs(),
                formatBuiltAt(snapshot.state()));
    }

    private static String formatBuiltAt(AiRepository.StateRow state) {
        return state.builtAt() == null ? null
                : TimeSupport.format(state.builtAt().atZoneSameInstant(TimeSupport.SHANGHAI).toOffsetDateTime());
    }

    private String toJson(List<SkippedOfferView> skipped) {
        try {
            return objectMapper.writeValueAsString(skipped);
        } catch (Exception error) {
            throw new IllegalStateException("无法序列化索引跳过清单", error);
        }
    }

    private List<SkippedOfferView> parseSkipped(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<SkippedOfferView>>() {
            });
        } catch (Exception error) {
            throw new IllegalStateException("无法解析索引跳过清单", error);
        }
    }

    private ApiException indexBuildFailed(String reason) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        return ApiException.serviceUnavailable("AI_INDEX_BUILD_FAILED",
                "本地 AI 索引构建失败：" + reason + "。未返回任何候选，请检查本地模型与商品图片后重试。", details);
    }
}
