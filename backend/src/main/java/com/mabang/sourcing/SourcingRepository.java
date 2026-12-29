package com.mabang.sourcing;

import com.mabang.identity.DemoOperator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * T3 持久化：内部模拟指标、货源确认历史、货源绑定与从货源创建内部 SKU。
 * 只写目录/货源关系与确认记录；不触碰采购单、库存、预付款、成本或退款表。
 */
@Repository
public class SourcingRepository {

    private final JdbcTemplate jdbc;

    public SourcingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record InternalMetricsRow(String offerId, int leadTimeDays,
                                     BigDecimal historicalQualificationRate, int sampleSize,
                                     String dataSource, String note) {
    }

    public record ConfirmationRow(long confirmationId, String skuCode, String offerId,
                                  String operatorId, String operatorName, String roleCode,
                                  OffsetDateTime confirmedAt, String dataSource, String note) {
    }

    public Optional<InternalMetricsRow> findInternalMetrics(String offerId) {
        return jdbc.query("""
                        SELECT offer_id, lead_time_days, historical_qualification_rate, sample_size,
                               data_source, note
                        FROM offer_internal_metrics
                        WHERE offer_id = ?
                        """,
                (rs, rowNum) -> new InternalMetricsRow(
                        rs.getString("offer_id"),
                        rs.getInt("lead_time_days"),
                        rs.getBigDecimal("historical_qualification_rate"),
                        rs.getInt("sample_size"),
                        rs.getString("data_source"),
                        rs.getString("note")),
                offerId).stream().findFirst();
    }

    public Optional<ConfirmationRow> findLatestConfirmation(String skuCode) {
        return jdbc.query("""
                        SELECT confirmation_id, sku_code, offer_id, operator_id, operator_name, role_code,
                               confirmed_at, data_source, note
                        FROM sku_source_confirmations
                        WHERE sku_code = ?
                        ORDER BY confirmed_at DESC, confirmation_id DESC
                        LIMIT 1
                        """,
                (rs, rowNum) -> new ConfirmationRow(
                        rs.getLong("confirmation_id"),
                        rs.getString("sku_code"),
                        rs.getString("offer_id"),
                        rs.getString("operator_id"),
                        rs.getString("operator_name"),
                        rs.getString("role_code"),
                        rs.getObject("confirmed_at", OffsetDateTime.class),
                        rs.getString("data_source"),
                        rs.getString("note")),
                skuCode).stream().findFirst();
    }

    /** 每个内部 SKU 的最新一条人工确认（最新确认生效），供 T5 采购单创建选项与校验使用。 */
    public List<ConfirmationRow> findLatestConfirmations() {
        return jdbc.query("""
                        SELECT c.confirmation_id, c.sku_code, c.offer_id, c.operator_id, c.operator_name,
                               c.role_code, c.confirmed_at, c.data_source, c.note
                        FROM sku_source_confirmations c
                        WHERE NOT EXISTS (
                            SELECT 1 FROM sku_source_confirmations newer
                            WHERE newer.sku_code = c.sku_code
                              AND (newer.confirmed_at > c.confirmed_at
                                   OR (newer.confirmed_at = c.confirmed_at
                                       AND newer.confirmation_id > c.confirmation_id)))
                        ORDER BY c.confirmed_at DESC, c.confirmation_id DESC
                        """,
                (rs, rowNum) -> new ConfirmationRow(
                        rs.getLong("confirmation_id"),
                        rs.getString("sku_code"),
                        rs.getString("offer_id"),
                        rs.getString("operator_id"),
                        rs.getString("operator_name"),
                        rs.getString("role_code"),
                        rs.getObject("confirmed_at", OffsetDateTime.class),
                        rs.getString("data_source"),
                        rs.getString("note")));
    }

    /** 返回货源是否可用于新采购；货源不存在返回 null。 */
    public Boolean findOfferActiveForNewPurchase(String offerId) {
        List<Boolean> rows = jdbc.query(
                "SELECT active_for_new_purchase FROM offers WHERE offer_id = ?",
                (rs, rowNum) -> rs.getBoolean("active_for_new_purchase"), offerId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public boolean bindingExists(String skuCode, String offerId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT COUNT(*) > 0 FROM sku_offer_bindings WHERE sku_code = ? AND offer_id = ?",
                Boolean.class, skuCode, offerId);
        return Boolean.TRUE.equals(exists);
    }

    public int countBindings(String skuCode) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sku_offer_bindings WHERE sku_code = ?", Integer.class, skuCode);
        return count == null ? 0 : count;
    }

    public void insertBinding(String skuCode, String offerId, boolean primary) {
        jdbc.update(
                "INSERT INTO sku_offer_bindings (sku_code, offer_id, is_primary) VALUES (?, ?, ?)",
                skuCode, offerId, primary);
    }

    public long insertConfirmation(String skuCode, String offerId, DemoOperator operator,
                                   OffsetDateTime confirmedAt, String dataSource, String note) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO sku_source_confirmations
                      (sku_code, offer_id, operator_id, operator_name, role_code, confirmed_at,
                       data_source, note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, skuCode);
            statement.setString(2, offerId);
            statement.setString(3, operator.id());
            statement.setString(4, operator.name());
            statement.setString(5, operator.role().name());
            statement.setObject(6, confirmedAt);
            statement.setString(7, dataSource);
            statement.setString(8, note);
            return statement;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("无法读取货源确认主键");
        }
        return key.longValue();
    }

    public Optional<String> findSkuCreatedFromOffer(String offerId) {
        return jdbc.query("SELECT sku_code FROM internal_skus WHERE created_from_offer_id = ?",
                (rs, rowNum) -> rs.getString("sku_code"), offerId).stream().findFirst();
    }

    public String nextSkuCode() {
        List<String> codes = jdbc.queryForList(
                "SELECT sku_code FROM internal_skus WHERE sku_code LIKE 'SKU-%'", String.class);
        int max = 0;
        for (String code : codes) {
            try {
                int value = Integer.parseInt(code.substring(4));
                if (value > max) {
                    max = value;
                }
            } catch (RuntimeException ignored) {
                // 非标准编码不参与最大编号计算。
            }
        }
        return String.format("SKU-%04d", max + 1);
    }

    public int nextDisplayOrder() {
        Integer next = jdbc.queryForObject(
                "SELECT COALESCE(MAX(display_order), 0) + 1 FROM internal_skus", Integer.class);
        return next == null ? 1 : next;
    }

    public void insertInternalSku(String skuCode, String name, String category, String categorySource,
                                  boolean isMainSku, String dataSource, int displayOrder,
                                  String createdFromOfferId) {
        jdbc.update("""
                        INSERT INTO internal_skus
                          (sku_code, name, category, category_source, is_main_sku, data_source,
                           display_order, created_from_offer_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                skuCode, name, category, categorySource, isMainSku, dataSource, displayOrder,
                createdFromOfferId);
    }
}
