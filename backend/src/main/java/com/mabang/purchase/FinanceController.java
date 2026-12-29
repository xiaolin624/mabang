package com.mabang.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.common.PageResponse;
import com.mabang.identity.OperatorContext;
import com.mabang.purchase.PurchaseOrderDtos.FinancePurchaseOrderView;
import com.mabang.purchase.PurchaseOrderDtos.RefundArrivalActionResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * T6/T9 财务只读视图：展示订单拉取后生成的预付款与平台已付数量（模拟平台动作），
 * 以及由 T9 验收事实派生的已验收成本与成本明细（只按验收合格量 × 采购行冻结单价）。
 * T11 起展示供应商待退与明细；T12 起提供「确认退款到账」写入口（仅 FINANCE），
 * 确认前须无待处理差异、重复确认幂等；全部关闭条件满足后采购单自动关闭。
 * 五个角色均可只读查看；非财务角色确认退款到账返回 403。
 */
@RestController
@RequestMapping("/api/finance/purchase-orders")
public class FinanceController {

    private final PurchaseOrderService purchaseOrderService;

    public FinanceController(PurchaseOrderService purchaseOrderService) {
        this.purchaseOrderService = purchaseOrderService;
    }

    @GetMapping
    public PageResponse<FinancePurchaseOrderView> list(@RequestParam(defaultValue = "1") int page,
                                                       @RequestParam(defaultValue = "20") int size) {
        return purchaseOrderService.financeList(page, size);
    }

    @GetMapping("/{purchaseOrderId}")
    public FinancePurchaseOrderView detail(@PathVariable String purchaseOrderId) {
        return purchaseOrderService.financeDetail(purchaseOrderId);
    }

    /**
     * 确认退款到账（仅财务可写）：结清截至当时的全部供应商待退金额；
     * 重复确认幂等且不新增到账记录；确认本身不等于无条件关闭采购单，其他关闭条件不满足时保持打开。
     * 请求体必须为空或空 JSON 对象；金额、数量与状态由服务端按已处理差异计算，客户端提交一律 422。
     */
    @PostMapping({"/{purchaseOrderId}/refund-arrival", "/{purchaseOrderId}/refund-arrivals",
            "/{purchaseOrderId}/confirm-refund-arrival"})
    public RefundArrivalActionResult confirmRefundArrival(@PathVariable String purchaseOrderId,
                                                          @RequestBody(required = false) JsonNode body,
                                                          HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return purchaseOrderService.confirmRefundArrival(context, purchaseOrderId, body,
                httpRequest.getRequestURI());
    }
}
