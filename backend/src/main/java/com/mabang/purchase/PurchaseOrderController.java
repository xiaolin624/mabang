package com.mabang.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.common.PageResponse;
import com.mabang.identity.OperatorContext;
import com.mabang.purchase.PurchaseOrderDtos.CreationOptionsView;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderCreationResult;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderDetailView;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderListItemView;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * T5 采购单接口：创建（仅采购）、列表、详情与创建选项（所有演示身份可读）。
 * 创建只写采购单与审计；不提供平台订单、预付款、发货、收货、验收、上架、差异或退款入口。
 */
@RestController
@RequestMapping("/api/purchase-orders")
public class PurchaseOrderController {

    private final PurchaseOrderService purchaseOrderService;

    public PurchaseOrderController(PurchaseOrderService purchaseOrderService) {
        this.purchaseOrderService = purchaseOrderService;
    }

    @GetMapping
    public PageResponse<PurchaseOrderListItemView> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return purchaseOrderService.list(page, size);
    }

    @GetMapping("/creation-options")
    public CreationOptionsView creationOptions() {
        return purchaseOrderService.creationOptions();
    }

    @GetMapping("/{purchaseOrderId}")
    public PurchaseOrderDetailView detail(@PathVariable String purchaseOrderId) {
        return purchaseOrderService.detail(purchaseOrderId);
    }

    @PostMapping
    public PurchaseOrderCreationResult create(@RequestBody(required = false) JsonNode body,
                                              HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return purchaseOrderService.create(context, body, httpRequest.getRequestURI());
    }
}
