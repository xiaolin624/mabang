package com.mabang.audit;

import com.mabang.audit.AuditDtos.AuditEventView;
import com.mabang.common.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 审计事件只读查询（T1 基础；统一时间线由后续 ticket 扩展）。
 */
@RestController
@RequestMapping("/api")
public class AuditController {

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping("/audit-events")
    public PageResponse<AuditEventView> auditEvents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return auditService.page(page, size);
    }
}
