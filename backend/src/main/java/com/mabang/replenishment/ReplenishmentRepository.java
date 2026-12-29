package com.mabang.replenishment;

import com.mabang.identity.DemoOperator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 补货建议只读查询与采购覆盖持久化：策略、销量窗口、可卖库存、最新覆盖与内部 SKU 存在性。
 */
@Repository
public class ReplenishmentRepository {

    private final JdbcTemplate jdbc;

    public ReplenishmentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record PolicyRow(String skuCode, int leadTimeDays, int coverageDays, int salesWindowDays,
                            boolean alertEnabled, String dataSource, String note) {
    }

    public record OverrideRow(long overrideId, String skuCode, int suggestedQuantity, int overriddenQuantity,
                              String reason, String operatorId, String operatorName, String roleCode,
                              OffsetDateTime createdAt, String dataSource) {
    }

    public boolean skuExists(String skuCode) {
        Boolean exists = jdbc.queryForObject(
                "SELECT COUNT(*) > 0 FROM internal_skus WHERE sku_code = ?", Boolean.class, skuCode);
        return Boolean.TRUE.equals(exists);
    }

    public Optional<PolicyRow> findPolicy(String skuCode) {
        return jdbc.query("""
                        SELECT sku_code, lead_time_days, coverage_days, sales_window_days, alert_enabled,
                               data_source, note
                        FROM replenishment_policies
                        WHERE sku_code = ?
                        """,
                (rs, rowNum) -> mapPolicy(rs), skuCode).stream().findFirst();
    }

    public List<PolicyRow> findMonitoredPolicies() {
        return jdbc.query("""
                        SELECT p.sku_code, p.lead_time_days, p.coverage_days, p.sales_window_days, p.alert_enabled,
                               p.data_source, p.note
                        FROM replenishment_policies p
                        JOIN internal_skus s ON s.sku_code = p.sku_code
                        WHERE p.alert_enabled = TRUE
                        ORDER BY s.display_order ASC
                        """,
                (rs, rowNum) -> mapPolicy(rs));
    }

    public Optional<OverrideRow> findLatestOverride(String skuCode) {
        return jdbc.query("""
                        SELECT override_id, sku_code, suggested_quantity, overridden_quantity, reason,
                               operator_id, operator_name, role_code, created_at, data_source
                        FROM replenishment_overrides
                        WHERE sku_code = ?
                        ORDER BY created_at DESC, override_id DESC
                        LIMIT 1
                        """,
                (rs, rowNum) -> mapOverride(rs), skuCode).stream().findFirst();
    }

    public long insertOverride(String skuCode, int suggestedQuantity, int overriddenQuantity, String reason,
                               DemoOperator operator, OffsetDateTime createdAt, String dataSource) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO replenishment_overrides
                      (sku_code, suggested_quantity, overridden_quantity, reason, operator_id, operator_name,
                       role_code, created_at, data_source)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, skuCode);
            statement.setInt(2, suggestedQuantity);
            statement.setInt(3, overriddenQuantity);
            statement.setString(4, reason);
            statement.setString(5, operator.id());
            statement.setString(6, operator.name());
            statement.setString(7, operator.role().name());
            statement.setObject(8, createdAt);
            statement.setString(9, dataSource);
            return statement;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("无法读取补货覆盖主键");
        }
        return key.longValue();
    }

    private static PolicyRow mapPolicy(ResultSet rs) throws SQLException {
        return new PolicyRow(
                rs.getString("sku_code"),
                rs.getInt("lead_time_days"),
                rs.getInt("coverage_days"),
                rs.getInt("sales_window_days"),
                rs.getBoolean("alert_enabled"),
                rs.getString("data_source"),
                rs.getString("note"));
    }

    private static OverrideRow mapOverride(ResultSet rs) throws SQLException {
        return new OverrideRow(
                rs.getLong("override_id"),
                rs.getString("sku_code"),
                rs.getInt("suggested_quantity"),
                rs.getInt("overridden_quantity"),
                rs.getString("reason"),
                rs.getString("operator_id"),
                rs.getString("operator_name"),
                rs.getString("role_code"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getString("data_source"));
    }
}
