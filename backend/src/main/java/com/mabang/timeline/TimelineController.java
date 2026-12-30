package com.mabang.timeline;

import com.mabang.timeline.TimelineDtos.TimelinePageView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * T13 统一时间线只读接口：五个演示角色均可读取（老板/店铺只读），无任何写入口。
 * 采购单详情内时间线与全局时间线读取同一张审计事件表；过滤只缩小显示范围，不修改事实。
 */
@RestController
@RequestMapping("/api")
public class TimelineController {

    private final TimelineService timelineService;

    public TimelineController(TimelineService timelineService) {
        this.timelineService = timelineService;
    }

    @GetMapping("/timeline")
    public TimelinePageView timeline(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String objectType,
            @RequestParam(required = false) String objectId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String purchaseOrderId,
            @RequestParam(defaultValue = "asc") String order) {
        return timelineService.globalPage(page, size, role, objectType, objectId, action, purchaseOrderId, order);
    }

    /**
     * 采购单详情内时间线：与 {@code /api/timeline?purchaseOrderId=...} 返回同一组审计事件，
     * 同时包含创建采购单前用于它的以图找货、货源确认、绑定与建档来源事件。
     */
    @GetMapping({"/purchase-orders/{purchaseOrderId}/timeline",
            "/timeline/purchase-orders/{purchaseOrderId}"})
    public TimelinePageView purchaseOrderTimeline(
            @PathVariable String purchaseOrderId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String objectType,
            @RequestParam(required = false) String objectId,
            @RequestParam(required = false) String action,
            @RequestParam(defaultValue = "asc") String order) {
        return timelineService.purchaseOrderPage(purchaseOrderId, page, size, role, objectType, objectId,
                action, order);
    }
}
