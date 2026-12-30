package com.mabang.audit;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mabang.audit.AuditDtos.AuditEventView;
import com.mabang.audit.AuditDtos.AuditOperatorView;
import com.mabang.common.TimeSupport;
import com.mabang.identity.DemoOperator;
import com.mabang.identity.Role;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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

    public long insert(DemoOperator operator, String action, String objectType, String objectId,
                       String summary, Map<String, Object> details, String source) {
        return insert(operator.id(), operator.name(), operator.role().name(), action, objectType, objectId,
                summary, details, source);
    }

    /**
     * 以非业务角色身份记录审计事件（如演示/运维导入）。roleCode 不做业务角色推断，原样记录，
     * 不向 demo_operators 新增第六个业务角色。
     */
    public long insert(String operatorId, String operatorName, String roleCode, String action,
                       String objectType, String objectId, String summary, Map<String, Object> details,
                       String source) {
        OffsetDateTime occurredAt = OffsetDateTime.now(TimeSupport.SHANGHAI).truncatedTo(ChronoUnit.MILLIS);
        String detailsJson;
        try {
            detailsJson = objectMapper.writeValueAsString(details == null ? Map.of() : details);
        } catch (Exception error) {
            throw new IllegalStateException("无法序列化审计明细", error);
        }
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO audit_events
                      (occurred_at, operator_id, operator_name, role_code, action, object_type,
                       object_id, summary, details_json, source)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setObject(1, occurredAt);
            statement.setString(2, operatorId);
            statement.setString(3, operatorName);
            statement.setString(4, roleCode);
            statement.setString(5, action);
            statement.setString(6, objectType);
            statement.setString(7, objectId);
            statement.setString(8, summary);
            statement.setString(9, detailsJson);
            statement.setString(10, source);
            return statement;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("无法读取审计事件主键");
        }
        return key.longValue();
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

    /**
     * T13 统一时间线分页查询：同一张只追加审计事件表，可按角色、对象、动作与采购单过滤。
     * 采购单范围同时包含以 object_id=采购单号 记录的事件、明细中带 purchaseOrderId 的仓库/差异/店铺恢复事件，
     * 以及由调用方按真实确认/绑定/建档/以图找货记录解析出的主线来源事件 ID（lineageEventIds）。
     */
    public List<AuditEventView> findTimelinePage(boolean ascending, int limit, int offset,
                                                 String role, String objectType, String objectId, String action,
                                                 String purchaseOrderId, List<Long> lineageEventIds) {
        List<Object> params = new ArrayList<>();
        String where = timelineWhere(params, role, objectType, objectId, action, purchaseOrderId, lineageEventIds);
        String direction = ascending ? "ASC" : "DESC";
        String sql = """
                SELECT event_id, occurred_at, operator_id, operator_name, role_code,
                       action, object_type, object_id, summary, details_json, source
                FROM audit_events""" + where
                + " ORDER BY occurred_at " + direction + ", event_id " + direction
                + " LIMIT ? OFFSET ?";
        params.add(limit);
        params.add(offset);
        return jdbc.query(sql, (rs, rowNum) -> map(rs), params.toArray());
    }

    public long countTimeline(String role, String objectType, String objectId, String action,
                              String purchaseOrderId, List<Long> lineageEventIds) {
        List<Object> params = new ArrayList<>();
        String where = timelineWhere(params, role, objectType, objectId, action, purchaseOrderId, lineageEventIds);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM audit_events" + where, Long.class,
                params.toArray());
        return total == null ? 0 : total;
    }

    private String timelineWhere(List<Object> params, String role, String objectType, String objectId,
                                 String action, String purchaseOrderId, List<Long> lineageEventIds) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (role != null) {
            where.append(" AND role_code = ?");
            params.add(role);
        }
        if (objectType != null) {
            where.append(" AND object_type = ?");
            params.add(objectType);
        }
        if (objectId != null) {
            where.append(" AND object_id = ?");
            params.add(objectId);
        }
        if (action != null) {
            where.append(" AND action = ?");
            params.add(action);
        }
        if (purchaseOrderId != null) {
            where.append(" AND ((object_type = 'PURCHASE_ORDER' AND object_id = ?) OR details_json LIKE ?");
            params.add(purchaseOrderId);
            params.add("%\"purchaseOrderId\":\"" + purchaseOrderId + "\"%");
            if (lineageEventIds != null && !lineageEventIds.isEmpty()) {
                where.append(" OR event_id IN (");
                for (int index = 0; index < lineageEventIds.size(); index += 1) {
                    where.append(index == 0 ? "?" : ", ?");
                    params.add(lineageEventIds.get(index));
                }
                where.append(")");
            }
            where.append(")");
        }
        return where.toString();
    }

    /**
     * 解析某采购单创建前用于它的主线来源事件：最近一次人工确认的货源、最近一次以图找货、
     * 货源绑定与从货源建档（存在时）。只读取审计事件，不修改任何记录。
     */
    public Long findLatestAuditEventId(String action, String objectType, String objectId,
                                       String detailsLike, OffsetDateTime atOrBefore) {
        StringBuilder sql = new StringBuilder(
                "SELECT event_id FROM audit_events WHERE action = ?");
        List<Object> params = new ArrayList<>();
        params.add(action);
        if (objectType != null) {
            sql.append(" AND object_type = ?");
            params.add(objectType);
        }
        if (objectId != null) {
            sql.append(" AND object_id = ?");
            params.add(objectId);
        }
        if (detailsLike != null) {
            sql.append(" AND details_json LIKE ?");
            params.add(detailsLike);
        }
        if (atOrBefore != null) {
            sql.append(" AND occurred_at <= ?");
            params.add(atOrBefore);
        }
        sql.append(" ORDER BY occurred_at DESC, event_id DESC LIMIT 1");
        List<Long> ids = jdbc.query(sql.toString(), (rs, rowNum) -> rs.getLong(1), params.toArray());
        return ids.isEmpty() ? null : ids.get(0);
    }

    private AuditEventView map(ResultSet rs) throws SQLException {
        String roleCode = rs.getString("role_code");
        String roleLabel;
        if ("DEMO_OPS".equals(roleCode)) {
            roleLabel = "演示运维（非业务角色）";
        } else {
            try {
                roleLabel = Role.fromCode(roleCode).getLabel();
            } catch (RuntimeException error) {
                roleLabel = roleCode;
            }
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
        String action = rs.getString("action");
        String category = AuditActionMetadata.category(action);
        return new AuditEventView(
                rs.getLong("event_id"),
                occurredAtIso,
                new AuditOperatorView(
                        rs.getString("operator_id"),
                        rs.getString("operator_name"),
                        roleCode,
                        roleLabel),
                action,
                AuditActionMetadata.actionLabel(action),
                category,
                AuditActionMetadata.categoryLabel(category),
                rs.getString("object_type"),
                rs.getString("object_id"),
                rs.getString("summary"),
                details,
                rs.getString("source"));
    }
}
