package com.mabang.purchase;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * T12 退款到账持久化：每次财务确认生成一条供应商退款到账事实（模拟记录）。
 * 只追加，不修改、不删除；重复确认由服务端在采购单行锁下判定幂等，不新增记录。
 */
@Repository
public class SupplierRefundArrivalRepository {

    private final JdbcTemplate jdbc;

    public SupplierRefundArrivalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record RefundArrivalRow(
            long refundArrivalPk,
            String refundArrivalId,
            String purchaseOrderId,
            String supplierId,
            BigDecimal amount,
            int refundQuantity,
            String currency,
            String status,
            boolean simulated,
            String dataSource,
            OffsetDateTime recordedAt,
            String recordedByOperatorId,
            String recordedByOperatorName,
            String recordedByRoleCode,
            long auditEventId) {
    }

    public long nextRefundArrivalSequence() {
        Long value = jdbc.queryForObject("SELECT NEXT VALUE FOR supplier_refund_arrival_no_seq", Long.class);
        if (value == null) {
            throw new IllegalStateException("无法读取退款到账编号序列");
        }
        return value;
    }

    public List<RefundArrivalRow> findByOrder(String purchaseOrderId) {
        return jdbc.query("""
                        SELECT refund_arrival_pk, refund_arrival_id, purchase_order_id, supplier_id, amount,
                               refund_quantity, currency, status, simulated, data_source, recorded_at,
                               recorded_by_operator_id, recorded_by_operator_name, recorded_by_role_code,
                               audit_event_id
                        FROM supplier_refund_arrivals
                        WHERE purchase_order_id = ?
                        ORDER BY refund_arrival_pk ASC
                        """,
                (rs, rowNum) -> map(rs), purchaseOrderId);
    }

    public void insert(RefundArrivalRow row) {
        jdbc.update("""
                        INSERT INTO supplier_refund_arrivals
                          (refund_arrival_id, purchase_order_id, supplier_id, amount, refund_quantity, currency,
                           status, simulated, data_source, recorded_at, recorded_by_operator_id,
                           recorded_by_operator_name, recorded_by_role_code, audit_event_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                row.refundArrivalId(),
                row.purchaseOrderId(),
                row.supplierId(),
                row.amount(),
                row.refundQuantity(),
                row.currency(),
                row.status(),
                row.simulated(),
                row.dataSource(),
                row.recordedAt(),
                row.recordedByOperatorId(),
                row.recordedByOperatorName(),
                row.recordedByRoleCode(),
                row.auditEventId());
    }

    private static RefundArrivalRow map(ResultSet rs) throws SQLException {
        return new RefundArrivalRow(
                rs.getLong("refund_arrival_pk"),
                rs.getString("refund_arrival_id"),
                rs.getString("purchase_order_id"),
                rs.getString("supplier_id"),
                rs.getBigDecimal("amount"),
                rs.getInt("refund_quantity"),
                rs.getString("currency"),
                rs.getString("status"),
                rs.getBoolean("simulated"),
                rs.getString("data_source"),
                rs.getObject("recorded_at", OffsetDateTime.class),
                rs.getString("recorded_by_operator_id"),
                rs.getString("recorded_by_operator_name"),
                rs.getString("recorded_by_role_code"),
                rs.getLong("audit_event_id"));
    }
}
