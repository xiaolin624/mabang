package com.mabang.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.common.PageResponse;
import com.mabang.identity.OperatorContext;
import com.mabang.purchase.PurchaseOrderDtos.CreationOptionsView;
import com.mabang.purchase.PurchaseOrderDtos.PlatformOrderActionResult;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderCreationResult;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderDetailView;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderListItemView;
import com.mabang.purchase.PurchaseOrderDtos.ShipmentActionResult;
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
 * T6 增加模拟下单与订单拉取（仅采购）：模拟下单生成待拉取的模拟 1688 平台订单，不生成预付款；
 * 订单拉取把模拟平台订单视为已支付并只生成一笔预付款（均为模拟平台动作，不代表真实交易或真实付款）。
 * T7 增加模拟供应商分批发货（仅采购，且仅已完成订单拉取视为已支付的采购单）：每批属于一个采购行并指定一个目的仓，
 * 记录供应商声明发货量与模拟物流信息；只产生声明发货与在途，不增加库存、已验收成本或预付款，不自动生成未发差异。
 * 不提供收货、验收、上架、差异或退款入口（由后续 ticket 交付）。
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

    /** 模拟下单：仅采购；生成一条待拉取的模拟 1688 平台订单，不生成预付款；重复模拟下单返回 409。 */
    @PostMapping("/{purchaseOrderId}/simulate-order")
    public PlatformOrderActionResult simulateOrder(@PathVariable String purchaseOrderId,
                                                   @RequestBody(required = false) JsonNode body,
                                                   HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return purchaseOrderService.simulateOrder(context, purchaseOrderId, body, httpRequest.getRequestURI());
    }

    /** 订单拉取：仅采购；同一事务标记模拟平台订单为已支付并只生成一笔预付款；重复拉取幂等。 */
    @PostMapping("/{purchaseOrderId}/pull-order")
    public PlatformOrderActionResult pullOrder(@PathVariable String purchaseOrderId,
                                               @RequestBody(required = false) JsonNode body,
                                               HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return purchaseOrderService.pullOrder(context, purchaseOrderId, body, httpRequest.getRequestURI());
    }

    /**
     * 模拟供应商分批发货：仅采购；采购单必须已完成订单拉取（模拟平台订单视为已支付）且未关闭。
     * 请求体：lineId 或 lineNo、warehouseId、quantity（以及可选 logisticsNote）；
     * 累计声明发货量不得超过该仓分配量与采购行未发余量，越界返回 409 且无副作用。
     */
    @PostMapping({"/{purchaseOrderId}/shipments", "/{purchaseOrderId}/shipment-batches"})
    public ShipmentActionResult createShipmentBatch(@PathVariable String purchaseOrderId,
                                                    @RequestBody(required = false) JsonNode body,
                                                    HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return purchaseOrderService.createShipmentBatch(context, purchaseOrderId, body,
                httpRequest.getRequestURI());
    }
}
