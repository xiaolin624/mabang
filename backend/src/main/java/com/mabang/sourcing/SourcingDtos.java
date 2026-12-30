package com.mabang.sourcing;

import com.mabang.catalog.CatalogDtos.DataSourceLegendItem;
import com.mabang.catalog.CatalogDtos.OfferView;

import java.util.List;
import java.util.Map;

/**
 * T3 供应商比较、推荐、货源确认、绑定与内部 SKU 建档的接口响应模型。
 * 真实 1688 快照字段、内部模拟指标、AI 推荐与采购人工确认分别携带 dataSource 标识。
 */
public final class SourcingDtos {

    private SourcingDtos() {
    }

    public record WeightView(int price, int leadTime, int quality, int platformYears) {
    }

    public record PriceFieldView(String value, String display, String currency, boolean missing,
                                 String priceBasis, String priceNote, String dataSource,
                                 String dataSourceLabel) {
    }

    public record MoqFieldView(Integer quantity, String display, boolean missing, String rawDisplay,
                               String text, String unit, String note, String dataSource,
                               String dataSourceLabel) {
    }

    public record PlatformYearsFieldView(Integer value, String display, boolean missing,
                                         String rawDisplay, String note, String dataSource,
                                         String dataSourceLabel) {
    }

    public record SnapshotFieldsView(PriceFieldView listPrice, MoqFieldView moq,
                                     PlatformYearsFieldView platformYears) {
    }

    public record CustomizationEvidenceView(boolean evidenced, String status, String label, String keyword,
                                            String evidenceText, String note, String basis,
                                            String dataSource, String dataSourceLabel) {
    }

    public record MoqAssessmentView(Integer requestedQuantity, String status, String label,
                                    Boolean satisfied, String detail, String dataSource,
                                    String dataSourceLabel) {
    }

    public record InternalMetricsView(Integer leadTimeDays, String leadTimeDisplay,
                                      boolean leadTimeMissing, String qualificationRate,
                                      String qualificationRateDisplay,
                                      boolean qualificationRateMissing, Integer sampleSize,
                                      String dataSource, String dataSourceLabel, String note) {
    }

    public record FactorView(String key, String label, String valueDisplay, boolean available,
                             boolean missing, Double score, Integer weight,
                             Double normalizedWeight, Double contribution, String formula,
                             String explanation, String dataSource, String dataSourceLabel) {
    }

    public record CompletenessView(int availableFields, int totalFields, double ratio,
                                   String percent, String label, List<String> missingFields,
                                   String note) {
    }

    public record HardConstraintView(String key, String label, String valueDisplay, String status,
                                     String statusLabel, Boolean satisfied, String detail,
                                     String dataSource, String dataSourceLabel) {
    }

    public record ReasonView(String key, String label, String text, String dataSource,
                             String dataSourceLabel) {
    }

    public record SourceDataView(String dataSource, String dataSourceLabel, String snapshotId,
                                 String capturedAt, String rawFile, String rawSha256,
                                 String channelKeyword, String channelUrl, String extraction,
                                 String sourceUrl, String sourceImageUrl) {
    }

    public record ComparisonOfferView(
            int rank,
            boolean recommended,
            String recommendationLabel,
            OfferView offer,
            SnapshotFieldsView snapshotFields,
            CustomizationEvidenceView customization,
            MoqAssessmentView moqAssessment,
            InternalMetricsView internalMetrics,
            Double score,
            String scoreDisplay,
            CompletenessView dataCompleteness,
            List<FactorView> factors,
            List<ReasonView> reasons,
            List<HardConstraintView> hardConstraints,
            SourceDataView sourceData,
            String rankingDataSource,
            String rankingDataSourceLabel) {
    }

    public record RecommendationView(
            String offerId,
            String offerTitle,
            Double score,
            String label,
            String dataSource,
            String dataSourceLabel,
            String note,
            boolean autoSelected,
            List<String> summaryReasons) {
    }

    public record ConfirmedSourceView(
            long confirmationId,
            String skuCode,
            String offerId,
            String offerTitle,
            String supplierName,
            String listPrice,
            String moqDisplay,
            String imagePath,
            String url,
            String operatorId,
            String operatorName,
            String role,
            String roleLabel,
            String confirmedAt,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    public record ComparisonView(
            String skuCode,
            String skuName,
            String category,
            boolean isMainSku,
            int offerCount,
            String generatedAt,
            WeightView weights,
            WeightView defaultWeights,
            String weightsSource,
            String weightsNote,
            Integer requestedQuantity,
            String requestedQuantityNote,
            List<ComparisonOfferView> offers,
            RecommendationView recommendation,
            ConfirmedSourceView confirmedSource,
            Map<String, String> notes,
            List<DataSourceLegendItem> dataSourceLegend) {
    }

    public record ConfirmationResult(ComparisonView comparison, ConfirmedSourceView confirmedSource,
                                     long auditEventId, String message) {
    }

    public record BindingView(String skuCode, String offerId, boolean primary, int offerCount,
                              String offerTitle, String supplierName) {
    }

    public record BindingResult(ComparisonView comparison, BindingView binding, long auditEventId,
                                String message) {
    }

    public record SkuCreationResult(String skuCode, String skuName, String category,
                                    String primaryOfferId, OfferView offer,
                                    ComparisonView comparison, long auditEventId, String message) {
    }
}
