package com.mabang.catalog;

import java.util.List;
import java.util.Map;

/**
 * 目录接口响应模型。真实 1688 快照字段与内部目录字段分别携带 dataSource 标识。
 */
public final class CatalogDtos {

    private CatalogDtos() {
    }

    public record DataSourceLegendItem(String key, String label, String description) {
    }

    public record SupplierView(String name, Integer yearsOnPlatform, String yearsOnPlatformDisplay,
                               boolean yearsOnPlatformMissing) {
    }

    public record ChannelView(String keyword, String url) {
    }

    public record ProvenanceView(String snapshotId, String capturedAt, String rawFile, String rawSha256,
                                 String extraction) {
    }

    public record OfferView(
            String offerId,
            String platform,
            String title,
            String url,
            String imagePath,
            String sourceImageUrl,
            boolean imageCached,
            String listPrice,
            String currency,
            String priceBasis,
            String priceNote,
            String moqText,
            Integer moqQuantity,
            String moqUnit,
            String moqLabel,
            boolean moqMissing,
            String moqNote,
            SupplierView supplier,
            List<String> serviceTags,
            ChannelView channel,
            ProvenanceView provenance,
            String dataSource,
            String dataSourceLabel,
            String skuCode,
            String skuName,
            String skuCategory,
            boolean skuIsMain,
            boolean bindingPrimary,
            boolean activeForNewPurchase) {
    }

    public record SkuListItem(
            String skuCode,
            String name,
            String category,
            String categorySource,
            boolean isMainSku,
            String primaryOfferId,
            int offerCount,
            String dataSource,
            String dataSourceLabel,
            OfferView primaryOffer) {
    }

    public record SkuSummary(
            String skuCode,
            String name,
            String category,
            String categorySource,
            boolean isMainSku,
            String primaryOfferId,
            int offerCount,
            String dataSource,
            String dataSourceLabel) {
    }

    public record SkuDetail(SkuSummary sku, List<OfferView> offers, Map<String, String> notes) {
    }

    public record SkuPage(List<SkuListItem> items, int page, int size, long total, int totalPages,
                          String sort, Map<String, String> appliedFilters) {
    }

    public record SnapshotView(
            String snapshotId,
            String platform,
            String sourceKind,
            String capturedAt,
            int offerCount,
            List<String> caveats,
            String dataSource,
            String dataSourceLabel) {
    }

    public record SourceView(
            String file,
            String sha256,
            String channelKeyword,
            String channelUrl,
            String capturedAt,
            int cardCount,
            int parsedCount,
            int duplicateCount,
            String note,
            String dataSource) {
    }

    public record SummaryCounts(
            int offers,
            int internalSkus,
            int mainSkuOffers,
            int missingMoqOffers,
            int missingYearsOffers,
            int missingPriceOffers,
            int cachedImages,
            int missingImages,
            int suppliers) {
    }

    public record CategoryFacet(String value, int count) {
    }

    public record SourceFacet(String value, String label, int offerCount, int skuCount) {
    }

    public record Facets(List<CategoryFacet> categories, List<SourceFacet> sources) {
    }

    public record CatalogSummary(
            SummaryCounts counts,
            SnapshotView snapshot,
            List<SourceView> sources,
            Facets facets,
            List<DataSourceLegendItem> dataSourceLegend) {
    }

    public record OfferDetail(OfferView offer, SnapshotView snapshot) {
    }
}
