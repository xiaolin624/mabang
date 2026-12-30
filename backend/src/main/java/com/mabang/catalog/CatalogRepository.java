package com.mabang.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mabang.catalog.CatalogDtos.ChannelView;
import com.mabang.catalog.CatalogDtos.OfferView;
import com.mabang.catalog.CatalogDtos.ProvenanceView;
import com.mabang.catalog.CatalogDtos.SnapshotView;
import com.mabang.catalog.CatalogDtos.SourceView;
import com.mabang.catalog.CatalogDtos.SupplierView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 目录只读查询。分页与筛选在 SQL 层完成，不在内存里全量拉取。
 */
@Repository
public class CatalogRepository {

    public static final String PRICE_NOTE = "1688 列表展示价，未在详情页复核；列表价不等于阶梯价、成交价或当前有效报价。";
    public static final String MOQ_MISSING_LABEL = "平台列表未展示";
    public static final String YEARS_MISSING_DISPLAY = "平台列表未展示";

    private static final String SKU_SELECT = """
            SELECT s.sku_code, s.name, s.category, s.category_source, s.is_main_sku,
                   s.data_source, s.display_order,
                   (SELECT COUNT(*) FROM sku_offer_bindings b WHERE b.sku_code = s.sku_code) AS offer_count,
                   (SELECT b.offer_id FROM sku_offer_bindings b
                     WHERE b.sku_code = s.sku_code AND b.is_primary = TRUE) AS primary_offer_id
            FROM internal_skus s
            """;

    private static final String OFFER_SELECT = """
            SELECT o.offer_id, o.snapshot_id, o.platform, o.title, o.source_url, o.image_url, o.list_price,
                   o.currency, o.moq_text, o.moq_quantity, o.moq_unit, o.supplier_years_on_platform,
                   o.service_tags_json, o.channel_keyword, o.channel_url, o.captured_at, o.raw_file,
                   o.raw_sha256, o.extraction, o.data_source, o.active_for_new_purchase, o.image_cache_stale,
                   sup.name AS supplier_name,
                   b.sku_code, s.name AS sku_name, s.category AS sku_category,
                   s.is_main_sku AS sku_is_main, b.is_primary AS binding_primary
            """;

    private static final String OFFER_FROM = """
            FROM offers o
            JOIN suppliers sup ON sup.supplier_id = o.supplier_id
            LEFT JOIN sku_offer_bindings b ON b.offer_id = o.offer_id
            LEFT JOIN internal_skus s ON s.sku_code = b.sku_code
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final ImageCache imageCache;

    public CatalogRepository(JdbcTemplate jdbc, ObjectMapper objectMapper, ImageCache imageCache) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.imageCache = imageCache;
    }

    public record SkuRow(String skuCode, String name, String category, String categorySource, boolean isMainSku,
                         String primaryOfferId, int offerCount, String dataSource) {
    }

    // ---------------------------------------------------------------- snapshot & sources

    public SnapshotView findSnapshot() {
        String snapshotId = findCurrentSnapshotId();
        return jdbc.queryForObject(
                "SELECT snapshot_id, platform, source_kind, captured_at, offer_count, caveats_json, data_source "
                        + "FROM snapshots WHERE snapshot_id = ?",
                (rs, rowNum) -> new SnapshotView(
                        rs.getString("snapshot_id"),
                        rs.getString("platform"),
                        rs.getString("source_kind"),
                        rs.getString("captured_at"),
                        rs.getInt("offer_count"),
                        parseStringList(rs.getString("caveats_json")),
                        rs.getString("data_source"),
                        DataSourceKinds.label(rs.getString("data_source"))),
                snapshotId);
    }

    /**
     * 当前快照：最近一次成功导入的快照版本（基线种子在 V341 中记为第一条导入记录）。
     * 这样即使导入文件的采集时间早于基线，也不会被 captured_at 排序遮住。
     */
    private String findCurrentSnapshotId() {
        List<String> imported = jdbc.queryForList(
                "SELECT snapshot_id FROM snapshot_imports ORDER BY import_id DESC LIMIT 1", String.class);
        if (!imported.isEmpty()) {
            return imported.get(0);
        }
        List<String> baseline = jdbc.queryForList(
                "SELECT snapshot_id FROM snapshots ORDER BY captured_at DESC LIMIT 1", String.class);
        return baseline.isEmpty() ? "1688-public-seo-2026-12-29" : baseline.get(0);
    }

    public List<SourceView> findSources() {
        return jdbc.query(
                "SELECT source_file, sha256, channel_keyword, channel_url, captured_at, card_count, parsed_count, "
                        + "duplicate_count, note FROM snapshot_sources WHERE snapshot_id = ? ORDER BY source_file",
                (rs, rowNum) -> new SourceView(
                        rs.getString("source_file"),
                        rs.getString("sha256"),
                        rs.getString("channel_keyword"),
                        rs.getString("channel_url"),
                        rs.getString("captured_at"),
                        rs.getInt("card_count"),
                        rs.getInt("parsed_count"),
                        rs.getInt("duplicate_count"),
                        rs.getString("note"),
                        DataSourceKinds.REAL_1688_SNAPSHOT),
                findCurrentSnapshotId());
    }

    // ---------------------------------------------------------------- summary counts / facets

    public int countOffers() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM offers", Integer.class);
    }

    public int countSkus() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM internal_skus", Integer.class);
    }

    public int countSuppliers() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM suppliers", Integer.class);
    }

    public int countMainSkuOffers() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM sku_offer_bindings b JOIN internal_skus s ON s.sku_code = b.sku_code "
                        + "WHERE s.is_main_sku = TRUE", Integer.class);
    }

    public int countMissingMoqOffers() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE moq_quantity IS NULL", Integer.class);
    }

    public int countMissingYearsOffers() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM offers WHERE supplier_years_on_platform IS NULL", Integer.class);
    }

    public int countMissingPriceOffers() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE list_price IS NULL", Integer.class);
    }

    public List<String> findOfferIds() {
        return jdbc.queryForList("SELECT offer_id FROM offers ORDER BY display_order", String.class);
    }

    /**
     * 可用于 AI 图片索引的货源：排除刷新后图片 URL 变化、本地缓存仍为旧图的货源（image_cache_stale）。
     * 是否真的已有本地图片文件仍由 ImageCache 判断；新增但未缓存图片的货源不会被伪造或替代。
     */
    public List<String> findOfferIdsWithUsableImage() {
        return jdbc.queryForList(
                "SELECT offer_id FROM offers WHERE image_cache_stale = FALSE ORDER BY display_order", String.class);
    }

    public int countCachedImages() {
        return (int) findOfferIdsWithUsableImage().stream().filter(imageCache::isCached).count();
    }

    public List<Map<String, Object>> categoryFacets() {
        return jdbc.query(
                "SELECT category AS facet_value, COUNT(*) AS facet_count FROM internal_skus "
                        + "GROUP BY category ORDER BY COUNT(*) DESC, category ASC",
                (rs, rowNum) -> {
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("value", rs.getString("facet_value"));
                    map.put("count", rs.getInt("facet_count"));
                    return map;
                });
    }

    public List<Map<String, Object>> sourceFacets() {
        return jdbc.query(
                "SELECT o.channel_keyword AS facet_value, COUNT(*) AS offer_count, COUNT(DISTINCT b.sku_code) AS sku_count "
                        + "FROM offers o LEFT JOIN sku_offer_bindings b ON b.offer_id = o.offer_id "
                        + "GROUP BY o.channel_keyword ORDER BY MIN(o.display_order)",
                (rs, rowNum) -> {
                    Map<String, Object> map = new LinkedHashMap<>();
                    String keyword = rs.getString("facet_value");
                    map.put("value", keyword);
                    map.put("label", "1688 SEO 频道「" + keyword + "」");
                    map.put("offerCount", rs.getInt("offer_count"));
                    map.put("skuCount", rs.getInt("sku_count"));
                    return map;
                });
    }

    public List<String> findCategories() {
        return jdbc.queryForList("SELECT DISTINCT category FROM internal_skus ORDER BY category", String.class);
    }

    public List<String> findChannelKeywords() {
        return jdbc.queryForList(
                "SELECT channel_keyword FROM offers GROUP BY channel_keyword ORDER BY MIN(display_order)",
                String.class);
    }

    // ---------------------------------------------------------------- sku queries

    public long countSkus(String keyword, String category, String source) {
        List<Object> args = new ArrayList<>();
        String where = skuWhere(keyword, category, source, args);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM internal_skus s" + where, Long.class, args.toArray());
        return total == null ? 0 : total;
    }

    public List<SkuRow> findSkuPage(String keyword, String category, String source, int limit, int offset) {
        List<Object> args = new ArrayList<>();
        String where = skuWhere(keyword, category, source, args);
        args.add(limit);
        args.add(offset);
        return jdbc.query(SKU_SELECT + where + " ORDER BY s.display_order ASC LIMIT ? OFFSET ?",
                (rs, rowNum) -> mapSkuRow(rs), args.toArray());
    }

    public SkuRow findSkuByCode(String skuCode) {
        List<SkuRow> rows = jdbc.query(SKU_SELECT + " WHERE s.sku_code = ?", (rs, rowNum) -> mapSkuRow(rs), skuCode);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static SkuRow mapSkuRow(ResultSet rs) throws SQLException {
        String primaryOfferId = rs.getString("primary_offer_id");
        return new SkuRow(
                rs.getString("sku_code"),
                rs.getString("name"),
                rs.getString("category"),
                rs.getString("category_source"),
                rs.getBoolean("is_main_sku"),
                primaryOfferId,
                rs.getInt("offer_count"),
                rs.getString("data_source"));
    }

    private String skuWhere(String keyword, String category, String source, List<Object> args) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (keyword != null) {
            String like = likePattern(keyword);
            where.append(" AND (LOWER(s.name) LIKE ? ESCAPE '!' OR LOWER(s.sku_code) LIKE ? ESCAPE '!'")
                    .append(" OR EXISTS (SELECT 1 FROM sku_offer_bindings kb")
                    .append(" JOIN offers ko ON ko.offer_id = kb.offer_id")
                    .append(" JOIN suppliers ks ON ks.supplier_id = ko.supplier_id")
                    .append(" WHERE kb.sku_code = s.sku_code AND (LOWER(ko.title) LIKE ? ESCAPE '!'")
                    .append(" OR LOWER(ko.offer_id) LIKE ? ESCAPE '!' OR LOWER(ks.name) LIKE ? ESCAPE '!')))");
            for (int i = 0; i < 5; i += 1) {
                args.add(like);
            }
        }
        if (category != null) {
            where.append(" AND s.category = ?");
            args.add(category);
        }
        if (source != null) {
            where.append(" AND EXISTS (SELECT 1 FROM sku_offer_bindings sb")
                    .append(" JOIN offers so ON so.offer_id = sb.offer_id")
                    .append(" WHERE sb.sku_code = s.sku_code AND so.channel_keyword = ?)");
            args.add(source);
        }
        return where.toString();
    }

    // ---------------------------------------------------------------- offer queries

    public long countOffers(String keyword, String category, String source) {
        List<Object> args = new ArrayList<>();
        String where = offerWhere(keyword, category, source, args);
        Long total = jdbc.queryForObject("SELECT COUNT(*) " + OFFER_FROM + where, Long.class, args.toArray());
        return total == null ? 0 : total;
    }

    public List<OfferView> findOfferPage(String keyword, String category, String source, int limit, int offset) {
        List<Object> args = new ArrayList<>();
        String where = offerWhere(keyword, category, source, args);
        args.add(limit);
        args.add(offset);
        return jdbc.query(OFFER_SELECT + OFFER_FROM + where + " ORDER BY o.display_order ASC LIMIT ? OFFSET ?",
                offerRowMapper(), args.toArray());
    }

    public List<OfferView> findOffersBySku(String skuCode) {
        return jdbc.query(OFFER_SELECT + OFFER_FROM + " WHERE b.sku_code = ? ORDER BY o.display_order ASC",
                offerRowMapper(), skuCode);
    }

    public Map<String, OfferView> findOffersByIds(Collection<String> offerIds) {
        if (offerIds == null || offerIds.isEmpty()) {
            return Collections.emptyMap();
        }
        String placeholders = offerIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        List<OfferView> offers = jdbc.query(
                OFFER_SELECT + OFFER_FROM + " WHERE o.offer_id IN (" + placeholders + ")",
                offerRowMapper(), offerIds.toArray());
        Map<String, OfferView> map = new LinkedHashMap<>();
        offers.forEach(offer -> map.putIfAbsent(offer.offerId(), offer));
        return map;
    }

    public OfferView findOfferById(String offerId) {
        List<OfferView> rows = jdbc.query(
                OFFER_SELECT + OFFER_FROM + " WHERE o.offer_id = ? "
                        + "ORDER BY b.is_primary DESC, s.sku_code ASC LIMIT 1",
                offerRowMapper(), offerId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String offerWhere(String keyword, String category, String source, List<Object> args) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (keyword != null) {
            String like = likePattern(keyword);
            where.append(" AND (LOWER(o.title) LIKE ? ESCAPE '!' OR LOWER(o.offer_id) LIKE ? ESCAPE '!'")
                    .append(" OR LOWER(sup.name) LIKE ? ESCAPE '!' OR LOWER(s.name) LIKE ? ESCAPE '!'")
                    .append(" OR LOWER(s.sku_code) LIKE ? ESCAPE '!')");
            for (int i = 0; i < 5; i += 1) {
                args.add(like);
            }
        }
        if (category != null) {
            where.append(" AND s.category = ?");
            args.add(category);
        }
        if (source != null) {
            where.append(" AND o.channel_keyword = ?");
            args.add(source);
        }
        return where.toString();
    }

    private RowMapper<OfferView> offerRowMapper() {
        return (rs, rowNum) -> {
            String offerId = rs.getString("offer_id");
            BigDecimal price = rs.getBigDecimal("list_price");
            String listPrice = price == null ? null : price.setScale(2, RoundingMode.HALF_UP).toPlainString();
            boolean imageCacheStale = rs.getBoolean("image_cache_stale");
            boolean imageCached = imageCache.isCached(offerId) && !imageCacheStale;

            Integer moqQuantity = rs.getObject("moq_quantity") == null ? null : rs.getInt("moq_quantity");
            String moqText = rs.getString("moq_text");
            String moqUnit = rs.getString("moq_unit");
            boolean moqMissing = moqQuantity == null;
            String moqLabel;
            String moqNote;
            if (moqMissing) {
                moqLabel = MOQ_MISSING_LABEL;
                moqNote = moqText != null
                        ? "1688 列表卡片仅展示「" + moqText + "」，未展示可解析的起订量；系统未将缺失起订量推定为数字，也不用价格补齐。"
                        : "1688 列表卡片未展示可解析的起订量；系统未推定数字，也不用价格补齐。";
            } else {
                moqLabel = moqText != null ? moqText
                        : moqQuantity + (moqUnit == null ? "" : moqUnit) + "起订";
                moqNote = null;
            }

            Integer years = rs.getObject("supplier_years_on_platform") == null
                    ? null : rs.getInt("supplier_years_on_platform");
            SupplierView supplier = new SupplierView(
                    rs.getString("supplier_name"),
                    years,
                    years == null ? YEARS_MISSING_DISPLAY : years + " 年",
                    years == null);

            String skuCode = rs.getString("sku_code");
            return new OfferView(
                    offerId,
                    rs.getString("platform"),
                    rs.getString("title"),
                    rs.getString("source_url"),
                    imageCache.imagePath(offerId),
                    rs.getString("image_url"),
                    imageCached,
                    listPrice,
                    rs.getString("currency"),
                    "LIST_PRICE",
                    PRICE_NOTE,
                    moqText,
                    moqQuantity,
                    moqUnit,
                    moqLabel,
                    moqMissing,
                    moqNote,
                    supplier,
                    parseStringList(rs.getString("service_tags_json")),
                    new ChannelView(rs.getString("channel_keyword"), rs.getString("channel_url")),
                    new ProvenanceView(
                            rs.getString("snapshot_id"),
                            rs.getString("captured_at"),
                            rs.getString("raw_file"),
                            rs.getString("raw_sha256"),
                            rs.getString("extraction")),
                    rs.getString("data_source"),
                    DataSourceKinds.label(rs.getString("data_source")),
                    skuCode,
                    rs.getString("sku_name"),
                    rs.getString("sku_category"),
                    rs.getBoolean("sku_is_main"),
                    rs.getBoolean("binding_primary"),
                    rs.getBoolean("active_for_new_purchase"));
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
            throw new IllegalStateException("无法解析 JSON 数组字段：" + json, error);
        }
    }

    private static String likePattern(String keyword) {
        String escaped = keyword.toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }
}
