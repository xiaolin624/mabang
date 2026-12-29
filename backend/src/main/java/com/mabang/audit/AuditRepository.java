package com.mabang.audit;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mabang.audit.AuditDtos.AuditEventView;
import com.mabang.audit.AuditDtos.AuditOperatorView;
import com.mabang.common.TimeSupport;
import com.mabang.identity.DemoOperator;
import com.mabang.identity.Role;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计事件只追加、不修改。每条事件记录操作人、角色、时间、对象、摘要、明细与来源。
 */
@Repository
public class AuditRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public AuditRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public void insert(DemoOperator operator, String action, String objectType, String objectId,
                       String summary, Map<String, Object> details, String source) {
        OffsetDateTime occurredAt = OffsetDateTime.now(TimeSupport.SHANGHAI).truncatedTo(ChronoUnit.MILLIS);
        String detailsJson;
        try {
            detailsJson = objectMapper.writeValueAsString(details == null ? Map.of() : details);
        } catch (Exception error) {
            throw new IllegalStateException("无法序列化审计明细", error);
        }
        jdbc.update("""
                        INSERT INTO audit_events
                          (occurred_at, operator_id, operator_name, role_code, action, object_type,
                           object_id, summary, details_json, source)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                occurredAt,
                operator.id(),
                operator.name(),
                operator.role().name(),
                action,
                objectType,
                objectId,
                summary,
                detailsJson,
                source);
    }

    public long count() {
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM audit_events", Long.class);
        return total == null ? 0 : total;
    }

    public List<AuditEventView> findPage(int limit, int offset) {
        return jdbc.query("""
                        SELECT event_id, occurred_at, operator_id, operator_name, role_code,
                               action, object_type, object_id, summary, details_json, source
                        FROM audit_events
                        ORDER BY occurred_at DESC, event_id DESC
                        LIMIT ? OFFSET ?
                        """,
                (rs, rowNum) -> map(rs), limit, offset);
    }

    private AuditEventView map(ResultSet rs) throws SQLException {
        String roleCode = rs.getString("role_code");
        String roleLabel;
        try {
            roleLabel = Role.fromCode(roleCode).getLabel();
        } catch (RuntimeException error) {
            roleLabel = roleCode;
        }
        OffsetDateTime occurredAt = rs.getObject("occurred_at", OffsetDateTime.class);
        String occurredAtIso = occurredAt == null
                ? null
                : TimeSupport.format(occurredAt.atZoneSameInstant(TimeSupport.SHANGHAI).toOffsetDateTime());
        Map<String, Object> details;
        String detailsJson = rs.getString("details_json");
        try {
            details = detailsJson == null || detailsJson.isBlank()
                    ? Map.of()
                    : objectMapper.readValue(detailsJson, new TypeReference<LinkedHashMap<String, Object>>() {
                    });
        } catch (Exception error) {
            details = new LinkedHashMap<>();
            details.put("_unparseable", detailsJson);
        }
        return new AuditEventView(
                rs.getLong("event_id"),
                occurredAtIso,
                new AuditOperatorView(
                        rs.getString("operator_id"),
                        rs.getString("operator_name"),
                        roleCode,
                        roleLabel),
                rs.getString("action"),
                rs.getString("object_type"),
                rs.getString("object_id"),
                rs.getString("summary"),
                details,
                rs.getString("source"));
    }
}
