package com.mabang.ops;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * T14 持久化：快照导入记录、快照来源元数据与货源快照字段刷新。
 * 只写 snapshots / snapshot_sources / snapshot_imports / offers / suppliers（新供应商），
 * 绝不更新或删除采购单、采购行、采购单分配、库存或财务表。基线快照与原始来源证据保留。
 */
@Repository
public class SnapshotImportRepository {

    private final JdbcTemplate jdbc;

    public SnapshotImportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record ImportRow(
            long importId,
            String snapshotId,
            String contentSha256,
            String semanticSha256,
            OffsetDateTime importedAt,
            String importedById,
            String importedByName,
            String sourceName,
            String snapshotCapturedAt,
            int offersInSnapshot,
            int totalOffersAfter,
            int addedCount,
            int updatedCount,
            int deactivatedCount,
            int unchangedCount,
            String changeSummaryJson,
            String note) {
    }

    public record OfferStateRow(
            String offerId,
            String snapshotId,
            String title,
            String sourceUrl,
            String imageUrl,
            BigDecimal listPrice,
            String currency,
            String moqText,
            Integer moqQuantity,
            String moqUnit,
            String supplierId,
            String supplierName,
            Integer supplierYears,
            String serviceTagsJson,
            String channelKeyword,
            String channelUrl,
            String capturedAt,
            String rawFile,
            String rawSha256,
            String extraction,
            String dataSource,
            boolean activeForNewPurchase,
            int displayOrder,
            boolean imageCacheStale) {
    }

    public record SupplierRow(String supplierId, String name) {
    }

    private static final String IMPORT_SELECT = """
            SELECT import_id, snapshot_id, content_sha256, semantic_sha256, imported_at, imported_by_id, imported_by_name,
                   source_name, snapshot_captured_at, offers_in_snapshot, total_offers_after, added_count,
                   updated_count, deactivated_count, unchanged_count, change_summary_json, note
            FROM snapshot_imports
            """;

    public List<ImportRow> findAllImports() {
        return jdbc.query(IMPORT_SELECT + " ORDER BY import_id DESC", (rs, rowNum) -> mapImport(rs));
    }

    public Optional<ImportRow> findLatestImport() {
        return jdbc.query(IMPORT_SELECT + " ORDER BY import_id DESC LIMIT 1",
                (rs, rowNum) -> mapImport(rs)).stream().findFirst();
    }

    public Optional<ImportRow> findImportBySnapshotId(String snapshotId) {
        return jdbc.query(IMPORT_SELECT + " WHERE snapshot_id = ?", (rs, rowNum) -> mapImport(rs), snapshotId)
                .stream().findFirst();
    }

    public boolean snapshotExists(String snapshotId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT COUNT(*) > 0 FROM snapshots WHERE snapshot_id = ?", Boolean.class, snapshotId);
        return Boolean.TRUE.equals(exists);
    }

    public void insertSnapshot(String snapshotId, String platform, String sourceKind, String capturedAt,
                               int offerCount, String caveatsJson, String dataSource) {
        jdbc.update("""
                        INSERT INTO snapshots
                          (snapshot_id, platform, source_kind, captured_at, offer_count, caveats_json, data_source)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                snapshotId, platform, sourceKind, capturedAt, offerCount, caveatsJson, dataSource);
    }

    public void insertSnapshotSource(String snapshotId, String sourceFile, String sha256, String channelKeyword,
                                     String channelUrl, String capturedAt, int cardCount, int parsedCount,
                                     int duplicateCount, String note) {
        jdbc.update("""
                        INSERT INTO snapshot_sources
                          (snapshot_id, source_file, sha256, channel_keyword, channel_url, captured_at,
                           card_count, parsed_count, duplicate_count, note)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                snapshotId, sourceFile, sha256, channelKeyword, channelUrl, capturedAt, cardCount,
                parsedCount, duplicateCount, note);
    }

    public long insertImport(String snapshotId, String contentSha256, String semanticSha256,
                             OffsetDateTime importedAt,
                             String importedById, String importedByName, String sourceName,
                             String snapshotCapturedAt, int offersInSnapshot, int totalOffersAfter,
                             int addedCount, int updatedCount, int deactivatedCount, int unchangedCount,
                             String changeSummaryJson, String note) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO snapshot_imports
                      (snapshot_id, content_sha256, semantic_sha256, imported_at, imported_by_id,
                       imported_by_name, source_name, snapshot_captured_at, offers_in_snapshot,
                       total_offers_after, added_count, updated_count, deactivated_count, unchanged_count,
                       change_summary_json, note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, snapshotId);
            statement.setString(2, contentSha256);
            statement.setString(3, semanticSha256);
            statement.setObject(4, importedAt);
            statement.setString(5, importedById);
            statement.setString(6, importedByName);
            statement.setString(7, sourceName);
            statement.setString(8, snapshotCapturedAt);
            statement.setInt(9, offersInSnapshot);
            statement.setInt(10, totalOffersAfter);
            statement.setInt(11, addedCount);
            statement.setInt(12, updatedCount);
            statement.setInt(13, deactivatedCount);
            statement.setInt(14, unchangedCount);
            statement.setString(15, changeSummaryJson);
            statement.setString(16, note);
            return statement;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("无法读取快照导入记录主键");
        }
        return key.longValue();
    }

    public List<OfferStateRow> findOfferStates() {
        return jdbc.query("""
                        SELECT o.offer_id, o.snapshot_id, o.title, o.source_url, o.image_url, o.list_price,
                               o.currency, o.moq_text, o.moq_quantity, o.moq_unit, o.supplier_id,
                               sup.name AS supplier_name, o.supplier_years_on_platform, o.service_tags_json,
                               o.channel_keyword, o.channel_url, o.captured_at, o.raw_file, o.raw_sha256,
                               o.extraction, o.data_source, o.active_for_new_purchase, o.display_order,
                               o.image_cache_stale
                        FROM offers o
                        JOIN suppliers sup ON sup.supplier_id = o.supplier_id
                        ORDER BY o.display_order ASC
                        """,
                (rs, rowNum) -> new OfferStateRow(
                        rs.getString("offer_id"),
                        rs.getString("snapshot_id"),
                        rs.getString("title"),
                        rs.getString("source_url"),
                        rs.getString("image_url"),
                        rs.getBigDecimal("list_price"),
                        rs.getString("currency"),
                        rs.getString("moq_text"),
                        rs.getObject("moq_quantity") == null ? null : rs.getInt("moq_quantity"),
                        rs.getString("moq_unit"),
                        rs.getString("supplier_id"),
                        rs.getString("supplier_name"),
                        rs.getObject("supplier_years_on_platform") == null
                                ? null : rs.getInt("supplier_years_on_platform"),
                        rs.getString("service_tags_json"),
                        rs.getString("channel_keyword"),
                        rs.getString("channel_url"),
                        rs.getString("captured_at"),
                        rs.getString("raw_file"),
                        rs.getString("raw_sha256"),
                        rs.getString("extraction"),
                        rs.getString("data_source"),
                        rs.getBoolean("active_for_new_purchase"),
                        rs.getInt("display_order"),
                        rs.getBoolean("image_cache_stale")));
    }

    public List<SupplierRow> findSuppliers() {
        return jdbc.query("SELECT supplier_id, name FROM suppliers ORDER BY supplier_id",
                (rs, rowNum) -> new SupplierRow(rs.getString("supplier_id"), rs.getString("name")));
    }

    public void insertSupplier(String supplierId, String name) {
        jdbc.update("INSERT INTO suppliers (supplier_id, name, data_source) VALUES (?, ?, ?)",
                supplierId, name, "REAL_1688_SNAPSHOT");
    }

    public int maxDisplayOrder() {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(display_order), 0) FROM offers", Integer.class);
        return max == null ? 0 : max;
    }

    public int countOffers() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM offers", Integer.class);
        return count == null ? 0 : count;
    }

    public void updateOffer(String offerId, String snapshotId, String title, String sourceUrl, String imageUrl,
                            BigDecimal listPrice, String currency, String moqText, Integer moqQuantity,
                            String moqUnit, String supplierId, Integer supplierYears, String serviceTagsJson,
                            String channelKeyword, String channelUrl, String capturedAt, String rawFile,
                            String rawSha256, String extraction, String dataSource, boolean active,
                            boolean imageCacheStale) {
        jdbc.update("""
                        UPDATE offers SET
                          snapshot_id = ?, title = ?, source_url = ?, image_url = ?, list_price = ?, currency = ?,
                          moq_text = ?, moq_quantity = ?, moq_unit = ?, supplier_id = ?,
                          supplier_years_on_platform = ?, service_tags_json = ?, channel_keyword = ?,
                          channel_url = ?, captured_at = ?, raw_file = ?, raw_sha256 = ?, extraction = ?,
                          data_source = ?, active_for_new_purchase = ?, image_cache_stale = ?
                        WHERE offer_id = ?
                        """,
                snapshotId, title, sourceUrl, imageUrl, listPrice, currency, moqText, moqQuantity, moqUnit,
                supplierId, supplierYears, serviceTagsJson, channelKeyword, channelUrl, capturedAt, rawFile,
                rawSha256, extraction, dataSource, active, imageCacheStale, offerId);
    }

    public void insertOffer(String offerId, String snapshotId, String platform, String title, String sourceUrl,
                            String imageUrl, BigDecimal listPrice, String currency, String moqText,
                            Integer moqQuantity, String moqUnit, String supplierId, Integer supplierYears,
                            String serviceTagsJson, String channelKeyword, String channelUrl, String capturedAt,
                            String rawFile, String rawSha256, String extraction, String dataSource,
                            boolean active, int displayOrder, boolean imageCacheStale) {
        jdbc.update("""
                        INSERT INTO offers
                          (offer_id, snapshot_id, platform, title, source_url, image_url, list_price, currency,
                           moq_text, moq_quantity, moq_unit, supplier_id, supplier_years_on_platform,
                           service_tags_json, channel_keyword, channel_url, captured_at, raw_file, raw_sha256,
                           extraction, data_source, active_for_new_purchase, display_order, image_cache_stale)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                offerId, snapshotId, platform, title, sourceUrl, imageUrl, listPrice, currency, moqText,
                moqQuantity, moqUnit, supplierId, supplierYears, serviceTagsJson, channelKeyword, channelUrl,
                capturedAt, rawFile, rawSha256, extraction, dataSource, active, displayOrder, imageCacheStale);
    }

    /** 新快照中不存在的货源只标记为不可用于新采购，不删除货源、绑定、确认记录或历史证据。 */
    public void deactivateOffer(String offerId) {
        jdbc.update("UPDATE offers SET active_for_new_purchase = FALSE WHERE offer_id = ?", offerId);
    }

    private static ImportRow mapImport(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ImportRow(
                rs.getLong("import_id"),
                rs.getString("snapshot_id"),
                rs.getString("content_sha256"),
                rs.getString("semantic_sha256"),
                rs.getObject("imported_at", OffsetDateTime.class),
                rs.getString("imported_by_id"),
                rs.getString("imported_by_name"),
                rs.getString("source_name"),
                rs.getString("snapshot_captured_at"),
                rs.getInt("offers_in_snapshot"),
                rs.getInt("total_offers_after"),
                rs.getInt("added_count"),
                rs.getInt("updated_count"),
                rs.getInt("deactivated_count"),
                rs.getInt("unchanged_count"),
                rs.getString("change_summary_json"),
                rs.getString("note"));
    }
}
