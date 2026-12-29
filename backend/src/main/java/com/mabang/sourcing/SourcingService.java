package com.mabang.sourcing;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.audit.AuditService;
import com.mabang.catalog.CatalogDtos.OfferView;
import com.mabang.catalog.CatalogRepository;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.common.DemoClock;
import com.mabang.common.TimeSupport;
import com.mabang.identity.OperatorContext;
import com.mabang.identity.Role;
import com.mabang.sourcing.SourcingDtos.CompletenessView;
import com.mabang.sourcing.SourcingDtos.BindingResult;
import com.mabang.sourcing.SourcingDtos.BindingView;
import com.mabang.sourcing.SourcingDtos.ConfirmationResult;
import com.mabang.sourcing.SourcingDtos.ComparisonOfferView;
import com.mabang.sourcing.SourcingDtos.ComparisonView;
import com.mabang.sourcing.SourcingDtos.ConfirmedSourceView;
import com.mabang.sourcing.SourcingDtos.CustomizationEvidenceView;
import com.mabang.sourcing.SourcingDtos.FactorView;
import com.mabang.sourcing.SourcingDtos.HardConstraintView;
import com.mabang.sourcing.SourcingDtos.InternalMetricsView;
import com.mabang.sourcing.SourcingDtos.MoqAssessmentView;
import com.mabang.sourcing.SourcingDtos.MoqFieldView;
import com.mabang.sourcing.SourcingDtos.PlatformYearsFieldView;
import com.mabang.sourcing.SourcingDtos.PriceFieldView;
import com.mabang.sourcing.SourcingDtos.ReasonView;
import com.mabang.sourcing.SourcingDtos.RecommendationView;
import com.mabang.sourcing.SourcingDtos.SnapshotFieldsView;
import com.mabang.sourcing.SourcingDtos.SourceDataView;
import com.mabang.sourcing.SourcingDtos.SkuCreationResult;
import com.mabang.sourcing.SourcingDtos.WeightView;
import com.mabang.sourcing.SourcingRepository.ConfirmationRow;
import com.mabang.sourcing.SourcingRepository.InternalMetricsRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * T3 供应商比较与可解释推荐（只读建议）。真实 1688 快照字段、内部模拟指标、AI 推荐与采购人工确认分别标识。
 * 推荐排序是确定性规则：缺失字段显示“未提供”，不按 0 分补值，按可用因子重新归一化权重并降低数据完整度。
 * 比较与推荐只提供建议，不会自动确认任何货源，也不写采购单、库存、预付款、成本或退款。
 */
@Service
public class SourcingService {

    public static final int MAX_QUANTITY = 1_000_000;
    public static final int MAX_WEIGHT = 100;
    public static final int MIN_WEIGHT = 0;
    public static final String CUSTOMIZATION_KEYWORD = "定制";
    public static final String RECOMMENDATION_DATA_SOURCE = DataSourceKinds.AI_SUGGESTION;
    public static final String RECOMMENDATION_LABEL = "AI 建议";
    public static final String RECOMMENDATION_NOTE =
            "推荐排序为确定性、可解释规则的 AI 建议，仅作排序参考；系统不会自动确认货源，采购可自由选择任一已绑定货源并手动确认。"
                    + "比较与推荐不创建采购单，也不修改库存、预付款、成本或退款。";

    private final CatalogRepository catalogRepository;
    private final SourcingRepository sourcingRepository;
    private final SourcingProperties sourcingProperties;
    private final DemoClock clock;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;

    public SourcingService(CatalogRepository catalogRepository, SourcingRepository sourcingRepository,
                           SourcingProperties sourcingProperties, DemoClock clock, AuditService auditService,
                           PlatformTransactionManager transactionManager) {
        this.catalogRepository = catalogRepository;
        this.sourcingRepository = sourcingRepository;
        this.sourcingProperties = sourcingProperties;
        this.clock = clock;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public record WeightOverride(Integer price, Integer leadTime, Integer quality, Integer platformYears) {
        public static final WeightOverride NONE = new WeightOverride(null, null, null, null);

        public boolean hasAny() {
            return price != null || leadTime != null || quality != null || platformYears != null;
        }
    }

    // ---------------------------------------------------------------- comparison

    /**
     * 同一内部 SKU 下全部已绑定真实 1688 货源的比较与推荐。只读：不自动确认、不写任何业务记录。
     */
    public ComparisonView comparison(String skuCode, Integer quantity, WeightOverride override) {
        CatalogRepository.SkuRow sku = catalogRepository.findSkuByCode(skuCode);
        if (sku == null) {
            throw ApiException.notFound("未找到内部 SKU：" + skuCode + "。");
        }
        validateQuantity(quantity);
        WeightView defaults = defaultWeights();
        WeightOverride effectiveOverride = override == null ? WeightOverride.NONE : override;
        WeightView weights = resolveWeights(effectiveOverride, defaults);
        String weightsSource = effectiveOverride.hasAny() ? "REQUEST_OVERRIDE" : "CONFIG";
        return buildComparison(sku, quantity, weights, defaults, weightsSource);
    }

    private ComparisonView buildComparison(CatalogRepository.SkuRow sku, Integer quantity,
                                           WeightView weights, WeightView defaults, String weightsSource) {
        List<OfferView> offers = catalogRepository.findOffersBySku(sku.skuCode());
        Map<String, InternalMetricsRow> metricsByOffer = new LinkedHashMap<>();
        for (OfferView offer : offers) {
            sourcingRepository.findInternalMetrics(offer.offerId())
                    .ifPresent(row -> metricsByOffer.put(offer.offerId(), row));
        }
        RecommendationStats stats = recommendationStats(offers, metricsByOffer);

        List<ComparisonOfferView> drafts = new ArrayList<>();
        for (OfferView offer : offers) {
            drafts.add(buildDraft(offer, metricsByOffer.get(offer.offerId()), stats, weights, quantity));
        }
        drafts.sort(comparisonOrder());

        List<ComparisonOfferView> ranked = new ArrayList<>();
        for (int index = 0; index < drafts.size(); index += 1) {
            ranked.add(withRank(drafts.get(index), index + 1, drafts.size(), index == 0));
        }

        RecommendationView recommendation = null;
        if (!ranked.isEmpty()) {
            ComparisonOfferView top = ranked.get(0);
            List<String> summaryReasons = top.reasons().stream().map(ReasonView::text).toList();
            recommendation = new RecommendationView(
                    top.offer().offerId(),
                    top.offer().title(),
                    top.score(),
                    "推荐排序（仅建议）",
                    RECOMMENDATION_DATA_SOURCE,
                    RECOMMENDATION_LABEL,
                    RECOMMENDATION_NOTE,
                    false,
                    summaryReasons);
        }

        return new ComparisonView(
                sku.skuCode(),
                sku.name(),
                sku.category(),
                sku.isMainSku(),
                offers.size(),
                TimeSupport.format(clock.now()),
                weights,
                defaults,
                weightsSource,
                weightsNote(),
                quantity,
                quantity == null
                        ? "未指定采购数量：起订量满足情况标记为未评估；传入 quantity 后评估。"
                        : "按请求数量 " + quantity + " 评估起订量是否满足；起订量缺失时不能视为满足，需采购显式确认。",
                ranked,
                recommendation,
                confirmedSource(sku.skuCode()),
                notes(),
                DataSourceKinds.legend());
    }

    private record RecommendationStats(BigDecimal minPrice, int minLeadTime, int maxYears) {
    }

    private RecommendationStats recommendationStats(List<OfferView> offers,
                                                     Map<String, InternalMetricsRow> metricsByOffer) {
        BigDecimal minPrice = offers.stream()
                .map(offer -> parsePrice(offer.listPrice()))
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(null);
        Integer minLead = null;
        for (OfferView offer : offers) {
            InternalMetricsRow metrics = metricsByOffer.get(offer.offerId());
            if (metrics != null && metrics.leadTimeDays() > 0) {
                minLead = minLead == null ? metrics.leadTimeDays() : Math.min(minLead, metrics.leadTimeDays());
            }
        }
        Integer maxYears = null;
        for (OfferView offer : offers) {
            Integer years = offer.supplier().yearsOnPlatform();
            if (years != null) {
                maxYears = maxYears == null ? years : Math.max(maxYears, years);
            }
        }
        return new RecommendationStats(minPrice, minLead == null ? 0 : minLead, maxYears == null ? 0 : maxYears);
    }

    private ComparisonOfferView buildDraft(OfferView offer, InternalMetricsRow metrics, RecommendationStats stats,
                                           WeightView weights, Integer requestedQuantity) {
        SnapshotFieldsView snapshotFields = snapshotFields(offer);
        CustomizationEvidenceView customization = customization(offer);
        MoqAssessmentView moqAssessment = moqAssessment(offer, requestedQuantity);
        InternalMetricsView internalMetrics = internalMetrics(offer, metrics);

        boolean priceAvailable = !snapshotFields.listPrice().missing();
        boolean moqAvailable = !snapshotFields.moq().missing();
        boolean yearsAvailable = !snapshotFields.platformYears().missing();
        boolean leadAvailable = !internalMetrics.leadTimeMissing();
        boolean qualityAvailable = !internalMetrics.qualificationRateMissing();

        List<String> missingFields = new ArrayList<>();
        if (!priceAvailable) {
            missingFields.add("listPrice");
        }
        if (!moqAvailable) {
            missingFields.add("moq");
        }
        if (!yearsAvailable) {
            missingFields.add("platformYears");
        }
        if (!leadAvailable) {
            missingFields.add("leadTimeDays");
        }
        if (!qualityAvailable) {
            missingFields.add("qualificationRate");
        }
        int totalFields = 5;
        int availableFields = totalFields - missingFields.size();
        double ratio = availableFields / (double) totalFields;
        String percent = formatPercent(ratio);
        String completenessNote = missingFields.isEmpty()
                ? "5 个核心字段均可用（真实 1688 快照字段与内部模拟指标分开标识）。"
                : "缺失字段：" + missingFieldLabels(missingFields)
                + "；缺失字段显示“未提供”，不按 0 分补值：该因子不参与评分，权重在其余可用因子间重新分配，并降低数据完整度。";
        CompletenessView completeness = new CompletenessView(
                availableFields, totalFields, ratio, percent,
                "数据完整度 " + percent, List.copyOf(missingFields), completenessNote);

        BigDecimal price = parsePrice(offer.listPrice());
        double priceScore = priceAvailable && stats.minPrice() != null
                ? round2(stats.minPrice().divide(price, 6, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100)).doubleValue())
                : 0;
        String priceFormula = priceAvailable
                ? stats.minPrice().setScale(2, RoundingMode.HALF_UP).toPlainString() + " ÷ "
                + price.setScale(2, RoundingMode.HALF_UP).toPlainString() + " × 100 = " + twoDecimals(priceScore)
                : null;

        int lead = internalMetrics.leadTimeDays() == null ? 0 : internalMetrics.leadTimeDays();
        double leadScore = leadAvailable && stats.minLeadTime() > 0
                ? round2(stats.minLeadTime() * 100.0 / lead) : 0;
        String leadFormula = leadAvailable
                ? stats.minLeadTime() + " ÷ " + lead + " × 100 = " + twoDecimals(leadScore) : null;

        double qualityScore = qualityAvailable
                ? parseRate(internalMetrics.qualificationRate()).multiply(BigDecimal.valueOf(100))
                        .setScale(2, RoundingMode.HALF_UP).doubleValue()
                : 0;
        String qualityFormula = qualityAvailable
                ? internalMetrics.qualificationRate() + " × 100 = " + twoDecimals(qualityScore) : null;

        Integer years = offer.supplier().yearsOnPlatform();
        double yearsScore = yearsAvailable && years != null
                ? (stats.maxYears() > 0 ? round2(years * 100.0 / stats.maxYears()) : 100.0)
                : 0;
        String yearsFormula = yearsAvailable && years != null
                ? years + " ÷ " + stats.maxYears() + " × 100 = " + twoDecimals(yearsScore) : null;

        int availableWeightSum = 0;
        if (priceAvailable) {
            availableWeightSum += weights.price();
        }
        if (leadAvailable) {
            availableWeightSum += weights.leadTime();
        }
        if (qualityAvailable) {
            availableWeightSum += weights.quality();
        }
        if (yearsAvailable) {
            availableWeightSum += weights.platformYears();
        }

        List<FactorView> factors = new ArrayList<>();
        factors.add(factor("PRICE", "单价（真实 1688 快照）",
                priceAvailable ? "¥" + offer.listPrice() : "未提供",
                priceAvailable, priceAvailable ? priceScore : null, weights.price(), availableWeightSum,
                priceFormula,
                priceAvailable
                        ? "单价 ¥" + offer.listPrice() + "：比较中最低价 ¥"
                        + (stats.minPrice() == null ? "—" : stats.minPrice().setScale(2, RoundingMode.HALF_UP).toPlainString())
                        + "，价格因子 = " + priceFormula + "；单价越低越好、得分越高（真实 1688 快照，未在详情页复核）。"
                        : "单价：未提供。不按 0 分补值：该因子不参与评分，权重在其余可用因子间重新分配，数据完整度降低。",
                DataSourceKinds.REAL_1688_SNAPSHOT));
        factors.add(factor("LEAD_TIME", "交期（内部模拟）",
                internalMetrics.leadTimeDisplay(),
                leadAvailable, leadAvailable ? leadScore : null, weights.leadTime(), availableWeightSum,
                leadFormula,
                leadAvailable
                        ? "内部模拟交期 " + lead + " 天：比较中最短 " + stats.minLeadTime()
                        + " 天，交期因子 = " + leadFormula
                        + "；交期越短得分越高（内部模拟数据，不是 1688 平台字段）。"
                        : "内部模拟交期：未提供。不按 0 分补值：该因子不参与评分，权重在其余可用因子间重新分配，数据完整度降低。",
                DataSourceKinds.INTERNAL_SIMULATION));
        factors.add(factor("QUALIFICATION_RATE", "历史合格率（内部模拟）",
                internalMetrics.qualificationRateDisplay(),
                qualityAvailable, qualityAvailable ? qualityScore : null, weights.quality(), availableWeightSum,
                qualityFormula,
                qualityAvailable
                        ? "内部模拟历史合格率 " + internalMetrics.qualificationRateDisplay() + "：因子得分 = "
                        + twoDecimals(qualityScore)
                        + "；合格率越高得分越高（内部模拟数据，不是 1688 平台字段）。"
                        : "内部模拟历史合格率：未提供。不按 0 分补值：该因子不参与评分，权重在其余可用因子间重新分配，数据完整度降低。",
                DataSourceKinds.INTERNAL_SIMULATION));
        factors.add(factor("PLATFORM_YEARS", "平台年限（真实 1688 快照）",
                snapshotFields.platformYears().display(),
                yearsAvailable, yearsAvailable ? yearsScore : null, weights.platformYears(), availableWeightSum,
                yearsFormula,
                yearsAvailable
                        ? "平台年限 " + years + " 年：比较中最高 " + stats.maxYears()
                        + " 年，年限因子 = " + yearsFormula + "；年限越长得分越高（真实 1688 快照）。"
                        : "平台年限：未提供（平台列表未展示）。不按 0 分补值：该因子不参与评分，权重在其余可用因子间重新分配，数据完整度降低。",
                DataSourceKinds.REAL_1688_SNAPSHOT));

        double weightedSum = 0;
        for (FactorView factor : factors) {
            if (factor.available() && factor.score() != null && factor.weight() > 0) {
                weightedSum += factor.weight() * factor.score();
            }
        }
        Double score = availableWeightSum > 0 && weightedSum > 0
                ? round2(weightedSum / availableWeightSum) : null;
        String scoreDisplay = score == null ? "无法评分" : twoDecimals(score);

        List<ReasonView> reasons = new ArrayList<>();
        for (FactorView factor : factors) {
            reasons.add(new ReasonView(factor.key(), factor.label(), factor.explanation(),
                    factor.dataSource(), factor.dataSourceLabel()));
        }
        reasons.add(new ReasonView("MOQ", "起订量（硬约束）",
                "起订量（硬约束）：" + moqAssessment.detail(),
                DataSourceKinds.REAL_1688_SNAPSHOT, DataSourceKinds.label(DataSourceKinds.REAL_1688_SNAPSHOT)));
        reasons.add(new ReasonView("CUSTOMIZATION", "定制能力（硬约束）",
                "定制能力（硬约束）：" + customization.evidenceText() + " " + customization.note(),
                DataSourceKinds.REAL_1688_SNAPSHOT, DataSourceKinds.label(DataSourceKinds.REAL_1688_SNAPSHOT)));
        reasons.add(new ReasonView("DATA_COMPLETENESS", "数据完整度",
                "数据完整度 " + percent + "（" + availableFields + "/" + totalFields + " 字段可用）。"
                        + completenessNote,
                DataSourceKinds.INTERNAL_CATALOG, DataSourceKinds.label(DataSourceKinds.INTERNAL_CATALOG)));

        List<HardConstraintView> hardConstraints = List.of(
                new HardConstraintView("MOQ", "起订量", snapshotFields.moq().display(),
                        moqAssessment.status(), moqAssessment.label(), moqAssessment.satisfied(),
                        moqAssessment.detail(), DataSourceKinds.REAL_1688_SNAPSHOT,
                        DataSourceKinds.label(DataSourceKinds.REAL_1688_SNAPSHOT)),
                new HardConstraintView("CUSTOMIZATION", "定制能力", customization.label(),
                        customization.status(),
                        customization.evidenced() ? "已证实" : "未证实",
                        customization.evidenced(),
                        customization.note(), DataSourceKinds.REAL_1688_SNAPSHOT,
                        DataSourceKinds.label(DataSourceKinds.REAL_1688_SNAPSHOT)));

        SourceDataView sourceData = new SourceDataView(
                offer.dataSource(), offer.dataSourceLabel(), offer.provenance().snapshotId(),
                offer.provenance().capturedAt(), offer.provenance().rawFile(),
                offer.provenance().rawSha256(), offer.channel().keyword(), offer.channel().url(),
                offer.provenance().extraction(), offer.url(), offer.sourceImageUrl());

        return new ComparisonOfferView(
                0, false, "AI 建议 · 推荐排序", offer, snapshotFields, customization, moqAssessment,
                internalMetrics, score, scoreDisplay, completeness, List.copyOf(factors),
                List.copyOf(reasons), hardConstraints, sourceData,
                RECOMMENDATION_DATA_SOURCE, RECOMMENDATION_LABEL);
    }

    private FactorView factor(String key, String label, String valueDisplay, boolean available, Double score,
                              int weight, int availableWeightSum, String formula, String explanation,
                              String dataSource) {
        Double normalizedWeight = null;
        Double contribution = null;
        if (available && availableWeightSum > 0) {
            normalizedWeight = round2(weight * 100.0 / availableWeightSum);
            contribution = score != null && weight > 0
                    ? round2(weight * score / availableWeightSum) : 0.0;
        }
        return new FactorView(key, label, valueDisplay, available, !available, score, weight,
                normalizedWeight, contribution, formula, explanation,
                dataSource, DataSourceKinds.label(dataSource));
    }

    private Comparator<ComparisonOfferView> comparisonOrder() {
        return (left, right) -> {
            Double leftScore = left.score();
            Double rightScore = right.score();
            if (leftScore == null && rightScore != null) {
                return 1;
            }
            if (leftScore != null && rightScore == null) {
                return -1;
            }
            if (leftScore != null) {
                int byScore = Double.compare(rightScore, leftScore);
                if (byScore != 0) {
                    return byScore;
                }
            }
            int byCompleteness = Double.compare(
                    right.dataCompleteness().ratio(), left.dataCompleteness().ratio());
            if (byCompleteness != 0) {
                return byCompleteness;
            }
            return left.offer().offerId().compareTo(right.offer().offerId());
        };
    }

    private ComparisonOfferView withRank(ComparisonOfferView card, int rank, int total, boolean recommended) {
        List<ReasonView> reasons = new ArrayList<>();
        reasons.add(new ReasonView("RANK", "AI 推荐排序",
                "综合推荐得分 " + card.scoreDisplay() + " 分（数据完整度 "
                        + card.dataCompleteness().percent() + "），在 " + total + " 个货源中排名第 " + rank
                        + "；此排序为确定性规则的 AI 建议，仅作参考，不会自动确认货源。",
                RECOMMENDATION_DATA_SOURCE, RECOMMENDATION_LABEL));
        reasons.addAll(card.reasons());
        return new ComparisonOfferView(
                rank, recommended, recommended ? "推荐排序 #1（AI 建议）" : "AI 建议 · 推荐排序",
                card.offer(), card.snapshotFields(), card.customization(), card.moqAssessment(),
                card.internalMetrics(), card.score(), card.scoreDisplay(), card.dataCompleteness(),
                card.factors(), List.copyOf(reasons), card.hardConstraints(), card.sourceData(),
                card.rankingDataSource(), card.rankingDataSourceLabel());
    }

    // ---------------------------------------------------------------- field views

    private SnapshotFieldsView snapshotFields(OfferView offer) {
        boolean priceMissing = offer.listPrice() == null || offer.listPrice().isBlank();
        PriceFieldView price = new PriceFieldView(
                offer.listPrice(),
                priceMissing ? "未提供" : "¥" + offer.listPrice(),
                offer.currency(),
                priceMissing,
                offer.priceBasis(),
                offer.priceNote(),
                offer.dataSource(),
                offer.dataSourceLabel());

        boolean moqMissing = offer.moqMissing() || offer.moqQuantity() == null;
        MoqFieldView moq = new MoqFieldView(
                offer.moqQuantity(),
                moqMissing ? "未提供" : offer.moqLabel(),
                moqMissing,
                moqMissing ? "平台列表未展示" : offer.moqLabel(),
                offer.moqText(),
                offer.moqUnit(),
                offer.moqNote(),
                offer.dataSource(),
                offer.dataSourceLabel());

        boolean yearsMissing = offer.supplier().yearsOnPlatformMissing()
                || offer.supplier().yearsOnPlatform() == null;
        PlatformYearsFieldView years = new PlatformYearsFieldView(
                offer.supplier().yearsOnPlatform(),
                yearsMissing ? "未提供" : offer.supplier().yearsOnPlatform() + " 年",
                yearsMissing,
                offer.supplier().yearsOnPlatformDisplay(),
                yearsMissing ? "快照未展示平台年限，显示“未提供”，不推断、不按 0 年计分。"
                        : "平台年限来自 1688 列表卡片；仅作参考，不推断。",
                offer.dataSource(),
                offer.dataSourceLabel());
        return new SnapshotFieldsView(price, moq, years);
    }

    private CustomizationEvidenceView customization(OfferView offer) {
        String title = offer.title() == null ? "" : offer.title();
        boolean evidenced = title.contains(CUSTOMIZATION_KEYWORD);
        return new CustomizationEvidenceView(
                evidenced,
                evidenced ? "EVIDENCED" : "UNVERIFIED",
                evidenced ? "标题明确含“定制”" : "未证实",
                CUSTOMIZATION_KEYWORD,
                evidenced
                        ? "真实 1688 标题包含“定制”：" + title
                        : "真实 1688 标题未出现“定制”字样：" + title,
                evidenced
                        ? "标题明确含“定制”字样，作为自定义能力的可见证据；仅基于标题，不代表其他定制能力。"
                        : "标题未出现“定制”字样，按“未证实”展示，不推断为支持定制，也不视为满足定制要求。",
                "仅依据真实 1688 货源标题是否包含“定制”字样，不推断其他定制能力。",
                DataSourceKinds.REAL_1688_SNAPSHOT,
                DataSourceKinds.label(DataSourceKinds.REAL_1688_SNAPSHOT));
    }

    private MoqAssessmentView moqAssessment(OfferView offer, Integer requestedQuantity) {
        String source = DataSourceKinds.REAL_1688_SNAPSHOT;
        String sourceLabel = DataSourceKinds.label(source);
        if (requestedQuantity == null) {
            return new MoqAssessmentView(null, "NOT_EVALUATED", "未指定采购数量", null,
                    "未指定采购数量，起订量满足情况未评估；传入 quantity 后评估。", source, sourceLabel);
        }
        if (offer.moqMissing() || offer.moqQuantity() == null) {
            return new MoqAssessmentView(requestedQuantity, "MOQ_MISSING", "起订量未提供，无法判断", null,
                    "平台列表未展示起订量，不能视为满足；需采购在下单时显式确认（不推定数字、不用价格补齐）。",
                    source, sourceLabel);
        }
        int moq = offer.moqQuantity();
        boolean satisfied = requestedQuantity >= moq;
        return new MoqAssessmentView(
                requestedQuantity,
                satisfied ? "SATISFIED" : "NOT_SATISFIED",
                satisfied ? "满足起订量" : "不满足起订量",
                satisfied,
                "采购数量 " + requestedQuantity + (satisfied ? " ≥ " : " < ") + "起订量 " + moq,
                source, sourceLabel);
    }

    private InternalMetricsView internalMetrics(OfferView offer, InternalMetricsRow metrics) {
        String source = DataSourceKinds.INTERNAL_SIMULATION;
        String sourceLabel = DataSourceKinds.label(source);
        String note = "内部模拟交期与历史合格率：内部演示配置，仅用于排序参考，不是 1688 平台字段，不代表真实履约表现。";
        if (metrics == null) {
            return new InternalMetricsView(null, "未提供", true, null, "未提供", true, null,
                    source, sourceLabel, note);
        }
        BigDecimal rate = metrics.historicalQualificationRate();
        String rateRaw = rate == null ? null : rate.setScale(4, RoundingMode.HALF_UP).toPlainString();
        String rateDisplay = rate == null ? "未提供"
                : rate.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
        return new InternalMetricsView(
                metrics.leadTimeDays(),
                metrics.leadTimeDays() + " 天",
                false,
                rateRaw,
                rateDisplay,
                rate == null,
                metrics.sampleSize(),
                source, sourceLabel, note);
    }

    // ---------------------------------------------------------------- confirmation view (read)

    private ConfirmedSourceView confirmedSource(String skuCode) {
        ConfirmationRow row = sourcingRepository.findLatestConfirmation(skuCode).orElse(null);
        if (row == null) {
            return null;
        }
        return toConfirmedSourceView(row);
    }

    private ConfirmedSourceView toConfirmedSourceView(ConfirmationRow row) {
        OfferView offer = catalogRepository.findOfferById(row.offerId());
        Role role = Role.fromCode(row.roleCode());
        String offerTitle = offer == null ? null : offer.title();
        String supplierName = offer == null ? null : offer.supplier().name();
        String listPrice = offer == null ? null : offer.listPrice();
        String moqDisplay = offer == null ? null : offer.moqLabel();
        String imagePath = offer == null ? null : offer.imagePath();
        String url = offer == null ? null : offer.url();
        return new ConfirmedSourceView(
                row.confirmationId(), row.skuCode(), row.offerId(), offerTitle, supplierName, listPrice,
                moqDisplay, imagePath, url, row.operatorId(), row.operatorName(), role.name(), role.getLabel(),
                TimeSupport.format(row.confirmedAt().atZoneSameInstant(TimeSupport.SHANGHAI).toOffsetDateTime()),
                row.dataSource(), DataSourceKinds.label(row.dataSource()),
                row.note());
    }

    // ---------------------------------------------------------------- confirmation (write)

    /**
     * 采购人工确认某个已绑定到内部 SKU 的货源。仅记录选择与审计，不创建采购单、不修改库存或财务。
     * 重复确认同一货源返回 409；可改选其他已绑定货源，最新确认生效，历史审计保留。
     */
    public ConfirmationResult confirm(OperatorContext context, String skuCode, JsonNode body, String path) {
        requirePurchaser(context, "SOURCE_CONFIRM", path);
        String offerId = requireOfferId(body);
        CatalogRepository.SkuRow sku = catalogRepository.findSkuByCode(skuCode);
        if (sku == null) {
            throw ApiException.notFound("未找到内部 SKU：" + skuCode + "。");
        }
        Boolean active = sourcingRepository.findOfferActiveForNewPurchase(offerId);
        if (active == null) {
            throw ApiException.notFound("未找到 1688 货源：" + offerId + "。");
        }
        if (!sourcingRepository.bindingExists(skuCode, offerId)) {
            throw ApiException.businessState("OFFER_NOT_BOUND_TO_SKU",
                    "1688 货源 " + offerId + " 未绑定到内部 SKU " + skuCode
                            + "，不能确认为该 SKU 的货源；请先绑定货源或选择已关联货源。");
        }
        if (!active) {
            throw ApiException.businessState("OFFER_INACTIVE_FOR_NEW_PURCHASE",
                    "1688 货源 " + offerId + " 已不可用于新采购，不能确认为当前采购货源。");
        }
        ConfirmationResult result = transactionTemplate.execute(status -> {
            ConfirmationRow latest = sourcingRepository.findLatestConfirmation(skuCode).orElse(null);
            if (latest != null && latest.offerId().equals(offerId)) {
                throw ApiException.businessState("SOURCE_ALREADY_CONFIRMED",
                        "内部 SKU " + skuCode + " 已确认货源 " + offerId + "，无需重复确认；如需改选请确认其他已绑定货源。");
            }
            OfferView offer = catalogRepository.findOfferById(offerId);
            if (offer == null) {
                throw ApiException.notFound("未找到 1688 货源：" + offerId + "。");
            }
            ComparisonView before = comparison(skuCode, null, WeightOverride.NONE);
            ComparisonOfferView chosen = before.offers().stream()
                    .filter(card -> offerId.equals(card.offer().offerId()))
                    .findFirst()
                    .orElseThrow(() -> ApiException.businessState("OFFER_NOT_BOUND_TO_SKU",
                            "1688 货源 " + offerId + " 未绑定到内部 SKU " + skuCode + "，不能确认为该 SKU 的货源。"));
            String recommendedOfferId = before.recommendation() == null
                    ? null : before.recommendation().offerId();
            long confirmationId = sourcingRepository.insertConfirmation(
                    skuCode, offerId, context.operator(), clock.now(), DataSourceKinds.PURCHASER_DECISION,
                    "采购人工确认货源选择；不创建采购单、不修改库存或财务。");

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("skuCode", skuCode);
            details.put("skuName", sku.name());
            details.put("offerId", offerId);
            details.put("offerTitle", offer.title());
            details.put("supplierName", offer.supplier().name());
            details.put("listPrice", offer.listPrice());
            details.put("currency", offer.currency());
            details.put("moqLabel", offer.moqLabel());
            details.put("sourceUrl", offer.url());
            details.put("imagePath", offer.imagePath());
            details.put("offerDataSource", offer.dataSource());
            details.put("recommendedOfferId", recommendedOfferId);
            details.put("chosenIsRecommended", offerId.equals(recommendedOfferId));
            details.put("chosenRank", chosen.rank());
            details.put("chosenScore", chosen.score());
            details.put("autoSelected", false);
            details.put("confirmationId", confirmationId);
            details.put("previousOfferId", latest == null ? null : latest.offerId());
            details.put("dataSource", DataSourceKinds.PURCHASER_DECISION);
            details.put("doesNotWrite", List.of("PURCHASE_ORDER", "INVENTORY", "PREPAYMENT", "COST", "REFUND"));
            String summary = "采购人工确认货源：" + offerId + "（" + offer.title() + "）作为内部 SKU " + skuCode
                    + " 的货源；推荐排序第 " + chosen.rank() + "，系统未自动选中；"
                    + "仅记录货源选择，不创建采购单、不修改库存或财务。";
            long auditEventId = auditService.record(context, "SOURCE_CONFIRMED", "INTERNAL_SKU", skuCode,
                    summary, details, DataSourceKinds.PURCHASER_DECISION);

            ComparisonView updated = comparison(skuCode, null, WeightOverride.NONE);
            String message = "已人工确认内部 SKU " + skuCode + " 的货源 " + offerId + "（" + offer.title()
                    + "）；确认只记录货源选择并进入审计，不创建采购单，不修改库存、预付款、成本或退款。";
            return new ConfirmationResult(updated, updated.confirmedSource(), auditEventId, message);
        });
        if (result == null) {
            throw new IllegalStateException("货源确认事务未返回结果");
        }
        return result;
    }

    private void requirePurchaser(OperatorContext context, String action, String path) {
        if (context.role() != Role.PURCHASER) {
            auditService.recordPermissionDeniedAction(context, action, "POST", path, "ROLE_NOT_ALLOWED");
            throw ApiException.forbidden("货源确认、绑定与建档是采购动作，仅采购角色可以执行；当前角色「"
                    + context.role().getLabel() + "」无权操作。");
        }
    }

    private String requireOfferId(JsonNode body) {
        if (body == null || !body.isObject() || !body.has("offerId")) {
            throw ApiException.input("INVALID_OFFER_ID",
                    "请求体必须包含 offerId（非空字符串，最长 30 个字符）。",
                    Map.of("field", "offerId"));
        }
        JsonNode node = body.get("offerId");
        if (node == null || !node.isTextual()) {
            throw ApiException.input("INVALID_OFFER_ID",
                    "offerId 必须是字符串。", Map.of("field", "offerId"));
        }
        String offerId = node.asText().trim();
        if (offerId.isEmpty() || offerId.length() > 30) {
            throw ApiException.input("INVALID_OFFER_ID",
                    "offerId 不能为空且不能超过 30 个字符。", Map.of("field", "offerId"));
        }
        return offerId;
    }

    // ---------------------------------------------------------------- binding (write)

    /**
     * 采购为内部 SKU 绑定一个真实 1688 货源（同一 SKU 可绑定多个真实货源）。
     * 只改变目录/货源关系并写审计；重复绑定 409，不创建采购单或修改库存、财务。
     */
    public BindingResult bind(OperatorContext context, String skuCode, String offerId, String path) {
        requirePurchaser(context, "OFFER_BIND", path);
        CatalogRepository.SkuRow sku = catalogRepository.findSkuByCode(skuCode);
        if (sku == null) {
            throw ApiException.notFound("未找到内部 SKU：" + skuCode + "。");
        }
        Boolean active = sourcingRepository.findOfferActiveForNewPurchase(offerId);
        if (active == null) {
            throw ApiException.notFound("未找到 1688 货源：" + offerId + "。");
        }
        OfferView offer = catalogRepository.findOfferById(offerId);
        if (offer == null) {
            throw ApiException.notFound("未找到 1688 货源：" + offerId + "。");
        }
        if (!active) {
            throw ApiException.businessState("OFFER_INACTIVE_FOR_NEW_PURCHASE",
                    "1688 货源 " + offerId + " 已不可用于新采购，不能绑定为当前采购货源。");
        }
        BindingResult result = transactionTemplate.execute(status -> {
            if (sourcingRepository.bindingExists(skuCode, offerId)) {
                throw ApiException.businessState("DUPLICATE_BINDING",
                        "1688 货源 " + offerId + " 已绑定到内部 SKU " + skuCode
                                + "，不能重复绑定；同一内部 SKU 可绑定其他真实货源。");
            }
            sourcingRepository.insertBinding(skuCode, offerId, false);
            int offerCount = sourcingRepository.countBindings(skuCode);

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("skuCode", skuCode);
            details.put("skuName", sku.name());
            details.put("offerId", offerId);
            details.put("offerTitle", offer.title());
            details.put("supplierName", offer.supplier().name());
            details.put("listPrice", offer.listPrice());
            details.put("currency", offer.currency());
            details.put("moqLabel", offer.moqLabel());
            details.put("sourceUrl", offer.url());
            details.put("imagePath", offer.imagePath());
            details.put("dataSource", offer.dataSource());
            details.put("snapshotId", offer.provenance().snapshotId());
            details.put("primary", false);
            details.put("offerCount", offerCount);
            details.put("doesNotWrite", List.of("PURCHASE_ORDER", "INVENTORY", "PREPAYMENT", "COST", "REFUND"));
            String summary = "采购为内部 SKU " + skuCode + " 绑定真实 1688 货源 " + offerId + "（"
                    + offer.title() + "）；绑定只改变目录/货源关系，不创建采购单、不修改库存或财务。";
            long auditEventId = auditService.record(context, "OFFER_BOUND_TO_SKU", "INTERNAL_SKU",
                    skuCode, summary, details, DataSourceKinds.PURCHASER_DECISION);

            ComparisonView comparison = comparison(skuCode, null, WeightOverride.NONE);
            BindingView binding = new BindingView(
                    skuCode, offerId, false, offerCount, offer.title(), offer.supplier().name());
            String message = "已绑定真实 1688 货源 " + offerId + "（" + offer.title() + "）到内部 SKU "
                    + skuCode + "；绑定只改变目录/货源关系并进入审计，不创建采购单，不修改库存、预付款、成本或退款。";
            return new BindingResult(comparison, binding, auditEventId, message);
        });
        if (result == null) {
            throw new IllegalStateException("货源绑定事务未返回结果");
        }
        return result;
    }

    // ---------------------------------------------------------------- create SKU from offer (write)

    /**
     * 采购在没有可靠内部 SKU 匹配时，从一条真实 1688 货源创建新的内部 SKU 并绑定为主货源。
     * 保留原货源的标题、来源链接、图片、价格、起订量与供应商；不修改原货源；
     * 同一货源经本流程只能建档一次（重复建档 409）。只改目录/货源关系并写审计。
     */
    public SkuCreationResult createSkuFromOffer(OperatorContext context, JsonNode body, String path) {
        requirePurchaser(context, "CREATE_SKU_FROM_OFFER", path);
        String offerId = requireOfferId(body);
        String requestedName = optionalText(body, "name", "INVALID_SKU_NAME", "内部 SKU 名称", 400);
        String requestedCategory = optionalText(body, "category", "INVALID_SKU_CATEGORY", "内部 SKU 分类", 60);

        Boolean active = sourcingRepository.findOfferActiveForNewPurchase(offerId);
        if (active == null) {
            throw ApiException.notFound("未找到 1688 货源：" + offerId + "。");
        }
        if (!active) {
            throw ApiException.businessState("OFFER_INACTIVE_FOR_NEW_PURCHASE",
                    "1688 货源 " + offerId + " 已不可用于新采购，不能用于创建新的内部 SKU。");
        }
        OfferView offer = catalogRepository.findOfferById(offerId);
        if (offer == null) {
            throw ApiException.notFound("未找到 1688 货源：" + offerId + "。");
        }
        Optional<String> existingSku = sourcingRepository.findSkuCreatedFromOffer(offerId);
        if (existingSku.isPresent()) {
            throw duplicateSourcedOffer(offerId, existingSku.get());
        }
        String skuName = requestedName != null ? requestedName
                : (offer.title().length() > 400 ? offer.title().substring(0, 400) : offer.title());
        String category = requestedCategory != null ? requestedCategory : "待分类";

        SkuCreationResult result = transactionTemplate.execute(status -> {
            Optional<String> existingInTx = sourcingRepository.findSkuCreatedFromOffer(offerId);
            if (existingInTx.isPresent()) {
                throw duplicateSourcedOffer(offerId, existingInTx.get());
            }
            String skuCode = sourcingRepository.nextSkuCode();
            int displayOrder = sourcingRepository.nextDisplayOrder();
            sourcingRepository.insertInternalSku(skuCode, skuName, category, DataSourceKinds.INTERNAL_CATALOG,
                    false, DataSourceKinds.INTERNAL_CATALOG, displayOrder, offerId);
            sourcingRepository.insertBinding(skuCode, offerId, true);

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("skuCode", skuCode);
            details.put("skuName", skuName);
            details.put("category", category);
            details.put("categorySource", DataSourceKinds.INTERNAL_CATALOG);
            details.put("offerId", offerId);
            details.put("offerTitle", offer.title());
            details.put("sourceUrl", offer.url());
            details.put("imagePath", offer.imagePath());
            details.put("imageCached", offer.imageCached());
            details.put("listPrice", offer.listPrice());
            details.put("currency", offer.currency());
            details.put("moqQuantity", offer.moqQuantity());
            details.put("moqLabel", offer.moqLabel());
            details.put("moqMissing", offer.moqMissing());
            details.put("moqText", offer.moqText());
            details.put("supplierName", offer.supplier().name());
            details.put("supplierYearsOnPlatform", offer.supplier().yearsOnPlatform());
            details.put("supplierYearsMissing", offer.supplier().yearsOnPlatformMissing());
            details.put("dataSource", offer.dataSource());
            details.put("snapshotId", offer.provenance().snapshotId());
            details.put("capturedAt", offer.provenance().capturedAt());
            details.put("rawFile", offer.provenance().rawFile());
            details.put("rawSha256", offer.provenance().rawSha256());
            details.put("bindingPrimary", true);
            details.put("didNotModifyOffer", true);
            details.put("doesNotWrite", List.of("PURCHASE_ORDER", "INVENTORY", "PREPAYMENT", "COST", "REFUND"));
            String summary = "采购从真实 1688 货源 " + offerId + "（" + offer.title() + "）创建内部 SKU "
                    + skuCode + " 并绑定为主货源；保留原货源标题、链接、图片、价格、起订量与供应商；"
                    + "不创建采购单、不修改库存或财务。";
            long auditEventId = auditService.record(context, "INTERNAL_SKU_CREATED_FROM_OFFER", "INTERNAL_SKU",
                    skuCode, summary, details, DataSourceKinds.PURCHASER_DECISION);

            ComparisonView comparison = comparison(skuCode, null, WeightOverride.NONE);
            String message = "已创建内部 SKU " + skuCode + "（" + skuName + "），来源真实 1688 货源 " + offerId
                    + " 并绑定为主货源；原货源标题、链接、图片、价格、起订量与供应商已保留；"
                    + "只改目录/货源关系并进入审计，不创建采购单，不修改库存、预付款、成本或退款。";
            return new SkuCreationResult(skuCode, skuName, category, offerId, offer, comparison,
                    auditEventId, message);
        });
        if (result == null) {
            throw new IllegalStateException("从货源创建内部 SKU 事务未返回结果");
        }
        return result;
    }

    private ApiException duplicateSourcedOffer(String offerId, String existingSkuCode) {
        return ApiException.businessState("OFFER_ALREADY_HAS_INTERNAL_SKU",
                "真实 1688 货源 " + offerId + " 已由本流程创建内部 SKU " + existingSkuCode
                        + "，不能重复建档；如需为其他内部 SKU 使用该货源，请改用绑定接口。");
    }

    private String optionalText(JsonNode body, String field, String code, String label, int maxLength) {
        if (body == null || !body.has(field) || body.get(field).isNull()) {
            return null;
        }
        JsonNode node = body.get(field);
        if (!node.isTextual()) {
            throw ApiException.input(code, label + " 必须是字符串。", Map.of("field", field));
        }
        String value = node.asText().trim();
        if (value.isEmpty() || value.length() > maxLength) {
            throw ApiException.input(code, label + " 不能为空且不能超过 " + maxLength + " 个字符。",
                    Map.of("field", field));
        }
        return value;
    }

    // ---------------------------------------------------------------- weights & validation

    private WeightView defaultWeights() {
        SourcingProperties.Weights configured = sourcingProperties.getWeights();
        WeightView view = new WeightView(
                configured.getPrice(), configured.getLeadTime(), configured.getQuality(),
                configured.getPlatformYears());
        if (view.price() < MIN_WEIGHT || view.price() > MAX_WEIGHT
                || view.leadTime() < MIN_WEIGHT || view.leadTime() > MAX_WEIGHT
                || view.quality() < MIN_WEIGHT || view.quality() > MAX_WEIGHT
                || view.platformYears() < MIN_WEIGHT || view.platformYears() > MAX_WEIGHT
                || view.price() + view.leadTime() + view.quality() + view.platformYears() <= 0) {
            throw new IllegalStateException(
                    "mabang.sourcing.weights 配置非法：每项权重必须是 0 到 100 之间的整数，且总和必须大于 0。");
        }
        return view;
    }

    private WeightView resolveWeights(WeightOverride override, WeightView defaults) {
        WeightView effective = new WeightView(
                override.price() != null ? override.price() : defaults.price(),
                override.leadTime() != null ? override.leadTime() : defaults.leadTime(),
                override.quality() != null ? override.quality() : defaults.quality(),
                override.platformYears() != null ? override.platformYears() : defaults.platformYears());
        validateWeights(effective);
        return effective;
    }

    private void validateWeights(WeightView weights) {
        boolean inRange = weights.price() >= MIN_WEIGHT && weights.price() <= MAX_WEIGHT
                && weights.leadTime() >= MIN_WEIGHT && weights.leadTime() <= MAX_WEIGHT
                && weights.quality() >= MIN_WEIGHT && weights.quality() <= MAX_WEIGHT
                && weights.platformYears() >= MIN_WEIGHT && weights.platformYears() <= MAX_WEIGHT;
        int sum = weights.price() + weights.leadTime() + weights.quality() + weights.platformYears();
        if (!inRange || sum <= 0) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("min", MIN_WEIGHT);
            details.put("max", MAX_WEIGHT);
            details.put("weights", weights);
            throw ApiException.input("INVALID_RECOMMENDATION_WEIGHTS",
                    "推荐权重必须是 0 到 100 之间的整数（price、leadTime、quality、platformYears），且权重总和必须大于 0。",
                    details);
        }
    }

    private void validateQuantity(Integer quantity) {
        if (quantity != null && (quantity < 1 || quantity > MAX_QUANTITY)) {
            throw ApiException.invalidParameter(
                    "参数 quantity 必须是 1 到 " + MAX_QUANTITY + " 之间的正整数。");
        }
    }

    private String weightsNote() {
        return "默认权重来自服务端配置 mabang.sourcing.weights（可用环境变量或请求参数覆盖）；权重仅影响建议排序，"
                + "不改变真实 1688 快照字段，也不会自动确认货源。";
    }

    private Map<String, String> notes() {
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("price", "单价为 1688 列表展示价，未在详情页复核；列表价不等于阶梯价、成交价或当前有效报价。");
        notes.put("moq", "起订量来自 1688 列表卡片；缺失时显示“未提供”，不推定数字、不用价格补齐，也不视为满足起订量。");
        notes.put("platformYears", "平台年限来自 1688 列表卡片；缺失时显示“未提供”，不推断、不按 0 年计分。");
        notes.put("internalMetrics", "交期与历史合格率为内部模拟数据，仅用于演示排序；不是 1688 平台字段，也不代表真实供应商表现。");
        notes.put("customization", "定制能力仅依据真实 1688 标题是否明确包含“定制”字样；未出现时显示“未证实”，不推断为支持定制。");
        notes.put("recommendation",
                "推荐排序是确定性、可解释规则给出的 AI 建议：单价、内部模拟交期、内部模拟历史合格率、平台年限按配置权重归一化评分；"
                        + "起订量与定制证据作为硬约束展示。权重仅影响建议排序，不改变真实快照字段。");
        notes.put("missing", "缺失字段显示“未提供”，不按 0 分补值：该因子不参与评分，权重在其余可用因子间重新分配，同时降低数据完整度。");
        notes.put("autoSelection", "系统不会自动确认货源；比较、推荐、绑定和建档均不创建采购单，不修改库存、预付款、成本或退款。");
        notes.put("confirmed", "货源确认只记录采购的人工选择，供后续采购流程引用；不创建采购单、不修改库存或财务。");
        return notes;
    }

    // ---------------------------------------------------------------- helpers

    private static BigDecimal parsePrice(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static BigDecimal parseRate(String value) {
        if (value == null || value.isBlank()) {
            return BigDecimal.ZERO;
        }
        return new BigDecimal(value.trim());
    }

    private static double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static String twoDecimals(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String formatPercent(double ratio) {
        return String.format(Locale.ROOT, "%.2f%%", ratio * 100);
    }

    private static String missingFieldLabels(List<String> missingFields) {
        List<String> labels = new ArrayList<>();
        for (String field : missingFields) {
            labels.add(switch (field) {
                case "listPrice" -> "单价";
                case "moq" -> "起订量";
                case "platformYears" -> "平台年限";
                case "leadTimeDays" -> "交期（内部模拟）";
                case "qualificationRate" -> "历史合格率（内部模拟）";
                default -> field;
            });
        }
        return String.join("、", labels);
    }
}
