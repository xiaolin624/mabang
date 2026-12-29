package com.mabang.ops;

import com.mabang.ops.SnapshotImportDtos.SnapshotImportList;
import com.mabang.ops.SnapshotImportDtos.SnapshotImportResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * T14 快照导入/导入记录接口。
 * <ul>
 *   <li>写入口 {@code POST /ops/snapshots/import} 位于 /api 之外，是独立的演示/运维能力，只接受受控的
 *       {@code X-Ops-Token} 请求头，不需要也不接受业务角色操作人；不会出现在任何业务角色的流程动作或权限中。</li>
 *   <li>读入口 {@code GET /api/catalog/snapshot-imports} 对所有演示角色只读开放；不提供任何导入/修改动作。</li>
 * </ul>
 */
@RestController
public class SnapshotImportController {

    private final SnapshotImportService snapshotImportService;

    public SnapshotImportController(SnapshotImportService snapshotImportService) {
        this.snapshotImportService = snapshotImportService;
    }

    @PostMapping("/ops/snapshots/import")
    public SnapshotImportResult importSnapshot(
            @RequestHeader(value = "X-Ops-Token", required = false) String opsToken,
            @RequestHeader(value = "X-Ops-Source", required = false) String sourceName,
            @RequestBody(required = false) String body) {
        return snapshotImportService.importSnapshot(opsToken, sourceName, body);
    }

    @GetMapping("/api/catalog/snapshot-imports")
    public SnapshotImportList listImports() {
        return snapshotImportService.listImports();
    }
}
