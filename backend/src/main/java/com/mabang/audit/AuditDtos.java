package com.mabang.audit;

import java.util.Map;

/**
 * 审计事件响应模型。
 */
public final class AuditDtos {

    private AuditDtos() {
    }

    public record AuditOperatorView(String id, String name, String role, String roleLabel) {
    }

    public record AuditEventView(
            long id,
            String occurredAt,
            AuditOperatorView operator,
            String action,
            String actionLabel,
            String category,
            String categoryLabel,
            String objectType,
            String objectId,
            String summary,
            Map<String, Object> details,
            String source) {
    }
}
