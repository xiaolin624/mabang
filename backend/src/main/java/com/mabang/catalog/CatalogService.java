package com.mabang.catalog;

import com.mabang.catalog.CatalogDtos.CatalogSummary;
import com.mabang.catalog.CatalogDtos.CategoryFacet;
import com.mabang.catalog.CatalogDtos.Facets;
import com.mabang.catalog.CatalogDtos.OfferDetail;
import com.mabang.catalog.CatalogDtos.OfferView;
import com.mabang.catalog.CatalogDtos.SkuDetail;
import com.mabang.catalog.CatalogDtos.SkuListItem;
import com.mabang.catalog.CatalogDtos.SkuSummary;
import com.mabang.catalog.CatalogDtos.SnapshotView;
import com.mabang.catalog.CatalogDtos.SourceFacet;
import com.mabang.catalog.CatalogDtos.SourceView;
import com.mabang.catalog.CatalogDtos.SummaryCounts;
import com.mabang.common.ApiException;
import com.mabang.common.PageResponse;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 目录浏览用例：关键词、分类、来源筛选 + 分页；只读取本地快照，不访问 1688。
 */
@Service
public class CatalogService {

    public static final int MAX_PAGE_SIZE = 100;
    public static final int MAX_KEYWORD_LENGTH = 80;

    private final CatalogRepository repository;

    public CatalogService(CatalogRepository repository) {
        this.repository = repository;
    }

    public CatalogSummary summary() {
        int offers = repository.countOffers();
        int cached = repository.countCachedImages();
        SummaryCounts counts = new SummaryCounts(
                repository.countOffers(),
                repository.countSkus(),
                repository.countMainSkuOffers(),
                repository.countMissingMoqOffers(),
                repository.countMissingYearsOffers(),
                repository.countMissingPriceOffers(),
                cached,
                offers - cached,
                repository.countSuppliers());

        List<CategoryFacet> categories = repository.categoryFacets().stream()
                .map(map -> new CategoryFacet((String) map.get("value"), (Integer) map.get("count")))
                .toList();
        List<SourceFacet> sources = repository.sourceFacets().stream()
                .map(map -> new SourceFacet(
                        (String) map.get("value"),
                        (String) map.get("label"),
                        (Integer) map.get("offerCount"),
                        (Integer) map.get("skuCount")))
                .toList();

        return new CatalogSummary(
                counts,
                repository.findSnapshot(),
                repository.findSources(),
                new Facets(categories, sources),
                DataSourceKinds.legend());
    }

    public CatalogDtos.SkuPage listSkus(String keyword, String category, String source, int page, int size) {
        validatePaging(page, size);
        String kw = normalizeKeyword(keyword);
        String cat = validateCategory(category);
        String src = validateSource(source);

        long total = repository.countSkus(kw, cat, src);
        int offset = (page - 1) * size;
        List<CatalogRepository.SkuRow> rows = total == 0 || offset >= total
                ? List.of()
                : repository.findSkuPage(kw, cat, src, size, offset);
        List<String> primaryOfferIds = rows.stream()
                .map(CatalogRepository.SkuRow::primaryOfferId)
                .filter(java.util.Objects::nonNull)
                .toList();
        Map<String, OfferView> offers = repository.findOffersByIds(primaryOfferIds);
        List<SkuListItem> items = rows.stream().map(row -> new SkuListItem(
                row.skuCode(),
                row.name(),
                row.category(),
                row.categorySource(),
                row.isMainSku(),
                row.primaryOfferId(),
                row.offerCount(),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                offers.get(row.primaryOfferId()))).toList();
        PageResponse<SkuListItem> pageResponse = PageResponse.of(items, page, size, total);
        Map<String, String> applied = new LinkedHashMap<>();
        applied.put("keyword", kw);
        applied.put("category", cat);
        applied.put("source", src);
        return new CatalogDtos.SkuPage(pageResponse.items(), pageResponse.page(), pageResponse.size(),
                pageResponse.total(), pageResponse.totalPages(), "main-first-then-sku-code", applied);
    }

    public SkuDetail skuDetail(String skuCode) {
        CatalogRepository.SkuRow row = repository.findSkuByCode(skuCode);
        if (row == null) {
            throw ApiException.notFound("未找到内部 SKU：" + skuCode + "。");
        }
        List<OfferView> offers = repository.findOffersBySku(skuCode);
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("category", "分类为本系统内部整理的字段，不是 1688 平台分类。");
        notes.put("price", "1688 列表展示价，未在详情页复核；列表价不等于阶梯价或成交价。");
        notes.put("moq", "起订量来自 1688 列表卡片；缺失时显示“平台列表未展示”，不推定数字，也不用价格补齐。");
        notes.put("sku", "内部 SKU 为本系统维护的目录主数据；名称与真实货源标题的对应关系可在此查看。");
        SkuSummary summary = new SkuSummary(
                row.skuCode(), row.name(), row.category(), row.categorySource(), row.isMainSku(),
                row.primaryOfferId(), row.offerCount(), row.dataSource(), DataSourceKinds.label(row.dataSource()));
        return new SkuDetail(summary, offers, notes);
    }

    public PageResponse<OfferView> listOffers(String keyword, String category, String source, int page, int size) {
        validatePaging(page, size);
        String kw = normalizeKeyword(keyword);
        String cat = validateCategory(category);
        String src = validateSource(source);

        long total = repository.countOffers(kw, cat, src);
        int offset = (page - 1) * size;
        List<OfferView> items = total == 0 || offset >= total
                ? List.of()
                : repository.findOfferPage(kw, cat, src, size, offset);
        return PageResponse.of(items, page, size, total);
    }

    public OfferDetail offerDetail(String offerId) {
        OfferView offer = repository.findOfferById(offerId);
        if (offer == null) {
            throw ApiException.notFound("未找到 1688 货源：" + offerId + "。");
        }
        SnapshotView snapshot = repository.findSnapshot();
        return new OfferDetail(offer, snapshot);
    }

    private void validatePaging(int page, int size) {
        if (page < 1) {
            throw ApiException.invalidParameter("参数 page 必须是从 1 开始的正整数。");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.invalidParameter("参数 size 必须在 1 到 " + MAX_PAGE_SIZE + " 之间。");
        }
    }

    private String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String trimmed = keyword.trim();
        if (trimmed.length() > MAX_KEYWORD_LENGTH) {
            throw ApiException.invalidParameter("参数 keyword 不能超过 " + MAX_KEYWORD_LENGTH + " 个字符。");
        }
        return trimmed;
    }

    private String validateCategory(String category) {
        if (category == null || category.isBlank()) {
            return null;
        }
        String value = category.trim();
        List<String> allowed = repository.findCategories();
        if (!allowed.contains(value)) {
            throw ApiException.invalidParameter("未知的分类：" + value + "。",
                    Map.of("field", "category", "allowedValues", allowed));
        }
        return value;
    }

    private String validateSource(String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        String value = source.trim();
        List<String> allowed = repository.findChannelKeywords();
        if (!allowed.contains(value)) {
            throw ApiException.invalidParameter("未知的来源频道：" + value + "。",
                    Map.of("field", "source", "allowedValues", allowed));
        }
        return value;
    }
}
