package com.mabang.ops;

import java.util.List;
import java.util.Map;

/**
 * T14 快照导入与只读导入记录响应。导入是运维/演示能力，不属于五个业务角色的流程动作。
 */
public final class SnapshotImportDtos {

    private SnapshotImportDtos() {
    }

    public record ImportRecordView(
            long importId,
            String snapshotId,
            String contentSha256,
            String importedAt,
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
            List<Map<String, Object>> changes,
            String note) {
    }

    public record SnapshotImportResult(
            ImportRecordView importRecord,
            String status,
            boolean idempotentReplay,
            boolean changed,
            Long auditEventId,
            String message) {
    }

    public record SnapshotImportList(
            List<ImportRecordView> items,
            int total,
            String currentSnapshotId,
            String note) {
    }
}
