package com.mabang.audit;

import com.mabang.audit.AuditDtos.AuditEventView;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.ApiException;
import com.mabang.common.PageResponse;
import com.mabang.identity.OperatorContext;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 审计事件基础能力：记录被拒绝的写操作，分页查询审计事件。
 */
@Service
public class AuditService {

    public static final int MAX_PAGE_SIZE = 100;

    private final AuditRepository auditRepository;

    public AuditService(AuditRepository auditRepository) {
        this.auditRepository = auditRepository;
    }

    public void recordPermissionDeniedWrite(OperatorContext context, String method, String path) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("method", method);
        details.put("path", path);
        details.put("reason", "READ_ONLY_ROLE");
        details.put("role", context.role().name());
        auditRepository.insert(
                context.operator(),
                "PERMISSION_DENIED_WRITE",
                "API_REQUEST",
                method + " " + path,
                "只读角色尝试写操作被拒绝：" + method + " " + path,
                details,
                "SERVER_POLICY");
    }

    public void recordPermissionDeniedAction(OperatorContext context, String action, String method, String path,
                                             String reason) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("method", method);
        details.put("path", path);
        details.put("action", action);
        details.put("reason", reason);
        details.put("role", context.role().name());
        auditRepository.insert(
                context.operator(),
                "PERMISSION_DENIED_ACTION",
                "API_REQUEST",
                method + " " + path,
                context.operator().name() + "（" + context.role().getLabel() + "）越权尝试被拒绝：" + action,
                details,
                "SERVER_POLICY");
    }

    /** 以图找货是采购动作：记录一次成功检索（仅候选与证据，不改变任何业务状态）。 */
    public void recordAiImageSearch(OperatorContext context, String querySha256, Map<String, Object> details,
                                    String summary) {
        auditRepository.insert(
                context.operator(),
                "AI_IMAGE_SEARCH",
                "IMAGE_UPLOAD",
                querySha256,
                summary,
                details,
                DataSourceKinds.AI_SUGGESTION);
    }

    /** 记录一条业务审计事件，返回事件 ID；调用方事务与业务写入同提交/回滚。 */
    public long record(OperatorContext context, String action, String objectType, String objectId,
                       String summary, Map<String, Object> details, String source) {
        return auditRepository.insert(context.operator(), action, objectType, objectId, summary, details, source);
    }

    /**
     * 记录演示/运维导入动作的审计事件。使用独立的非业务身份，不新增第六个业务角色，
     * 也不复用任何采购/仓库/财务/店铺操作人。
     */
    public long recordOperations(String action, String objectType, String objectId, String summary,
                                 Map<String, Object> details, String source) {
        return auditRepository.insert(SnapshotOperationsIdentity.OPERATOR_ID, SnapshotOperationsIdentity.OPERATOR_NAME,
                SnapshotOperationsIdentity.ROLE_CODE, action, objectType, objectId, summary, details, source);
    }

    /** 记录被拒绝的运维导入尝试（权限问题单独审计，便于追溯）。 */
    public long recordOperationsDenied(String action, String objectId, String summary,
                                       Map<String, Object> details, String source) {
        return auditRepository.insert(SnapshotOperationsIdentity.REJECTED_OPERATOR_ID,
                SnapshotOperationsIdentity.REJECTED_OPERATOR_NAME, SnapshotOperationsIdentity.ROLE_CODE,
                action, "OPS_IMPORT_REQUEST", objectId, summary, details, source);
    }

    /** 运维导入的审计身份常量（不属于 Role 枚举，也不写入 demo_operators）。 */
    public static final class SnapshotOperationsIdentity {
        public static final String OPERATOR_ID = "ops-import";
        public static final String OPERATOR_NAME = "演示运维导入";
        public static final String REJECTED_OPERATOR_ID = "ops-anonymous";
        public static final String REJECTED_OPERATOR_NAME = "未知运维调用方";
        public static final String ROLE_CODE = "DEMO_OPS";

        private SnapshotOperationsIdentity() {
        }
    }

    public PageResponse<AuditEventView> page(int page, int size) {
        if (page < 1) {
            throw ApiException.invalidParameter("参数 page 必须是从 1 开始的正整数。");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.invalidParameter("参数 size 必须在 1 到 " + MAX_PAGE_SIZE + " 之间。");
        }
        long total = auditRepository.count();
        int offset = (page - 1) * size;
        java.util.List<AuditEventView> items = total == 0 || offset >= total
                ? java.util.List.of()
                : auditRepository.findPage(size, offset);
        return PageResponse.of(items, page, size, total);
    }
}
