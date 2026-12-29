package com.mabang.purchase;

import com.mabang.common.PageResponse;
import com.mabang.purchase.PurchaseOrderDtos.FinancePurchaseOrderView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * T6/T9 财务只读视图：展示订单拉取后生成的预付款与平台已付数量（模拟平台动作），
 * 以及由 T9 验收事实派生的已验收成本与成本明细（只按验收合格量 × 采购行冻结单价）。
 * 五个角色均可只读查看；不提供模拟下单、订单拉取、验收、退款确认或任何写入口；
 * 供应商待退与退款到账由后续 ticket 交付。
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
}
