package com.mabang.ai;

import com.mabang.catalog.CatalogDtos.OfferView;

import java.util.List;

/**
 * 以图找货接口响应模型。所有候选均为 AI 建议，携带分数、pHash 辅助证据与数据来源。
 */
public final class AiDtos {

    private AiDtos() {
    }

    public record QueryImageView(
            String fileName,
            long byteSize,
            String sha256,
            int width,
            int height,
            String format,
            String phash,
            String phashAlgorithm) {
    }

    public record SkippedOfferView(String offerId, String reason, String detail) {
    }

    public record IndexView(
            String fingerprint,
            String state,
            boolean cacheHit,
            int totalOffers,
            int indexedOffers,
            List<SkippedOfferView> skippedOffers,
            long buildMs,
            String builtAt) {
    }

    public record MemberOfferEvidence(
            String offerId,
            String title,
            double score,
            int offerRank,
            boolean reliable,
            String reliabilityLabel,
            String imagePath,
            String url,
            String dataSource,
            String phash,
            int phashDistance,
            boolean nearDuplicate,
            int nearDuplicateThreshold) {
    }

    public record SkuEvidence(
            String metric,
            double cosineSimilarity,
            int rank,
            double threshold,
            String bestOfferId,
            double bestOfferScore,
            String note,
            List<MemberOfferEvidence> memberOffers) {
    }

    public record SkuCandidate(
            int rank,
            String skuCode,
            String name,
            String category,
            boolean isMainSku,
            String dataSource,
            String dataSourceLabel,
            double score,
            boolean reliable,
            String reliabilityLabel,
            SkuEvidence evidence) {
    }

    public record OfferEvidence(
            String metric,
            double cosineSimilarity,
            int rank,
            double threshold,
            String phash,
            String phashAlgorithm,
            int phashDistance,
            boolean nearDuplicate,
            int nearDuplicateThreshold,
            String matchedSkuCode,
            boolean bestOfferForSku,
            String dataSource) {
    }

    public record OfferCandidate(
            int rank,
            double score,
            boolean reliable,
            String reliabilityLabel,
            OfferView offer,
            OfferEvidence evidence) {
    }

    public record ImageSearchResult(
            String searchId,
            String status,
            String statusLabel,
            boolean reliableMatch,
            String reliabilityNote,
            double threshold,
            String thresholdPolicy,
            int topK,
            String dataSource,
            String dataSourceLabel,
            List<String> policyNotes,
            QueryImageView query,
            ModelDescriptor model,
            IndexView index,
            long latencyMs,
            List<SkuCandidate> skus,
            List<OfferCandidate> offers) {
    }

    public record AiStatusView(
            boolean available,
            String unavailableCode,
            String unavailableMessage,
            String provider,
            ModelDescriptor model,
            double threshold,
            int topK,
            String dataSource,
            String dataSourceLabel,
            List<String> policyNotes,
            IndexView index,
            MemoryView memory) {
    }

    public record MemoryView(
            long usedHeapBytes,
            long totalHeapBytes,
            long maxHeapBytes,
            int availableProcessors,
            String javaVersion,
            String javaVendor) {
    }
}
