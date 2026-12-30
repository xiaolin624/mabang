package com.mabang.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.common.PageResponse;
import com.mabang.identity.OperatorContext;
import com.mabang.purchase.PurchaseOrderDtos.CreationOptionsView;
import com.mabang.purchase.PurchaseOrderDtos.DiscrepancyActionResult;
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
 * T11 增加未发差异创建与差异退款处理；T12 的退款到账确认入口位于 FinanceController（仅财务）。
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
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String stage) {
        return purchaseOrderService.list(page, size, stage);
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

    /**
     * 创建未发（SHORT）差异：仅采购；只对未发余量创建，且必须在订单拉取（模拟视为已支付）
     * 且该采购行已有供应商声明发货之后；发货前、未支付、非正数或超过未发余量被拒绝且无副作用。
     * 请求体：lineId 或 lineNo、quantity，可选 discrepancyType=SHORT。
     */
    @PostMapping("/{purchaseOrderId}/discrepancies")
    public DiscrepancyActionResult createShortDiscrepancy(@PathVariable String purchaseOrderId,
                                                          @RequestBody(required = false) JsonNode body,
                                                          HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return purchaseOrderService.createShortDiscrepancy(context, purchaseOrderId, body,
                httpRequest.getRequestURI());
    }

    /**
     * 处理差异为「退款、不补发」：仅采购；SHORT 确认后取消对应未发数量，DAMAGED 确认后保留残次品库存；
     * 两类差异都形成供应商待退，确认后不能撤回或重复处理；不补发、不退货、不换货、不人工改金额。
     * 请求体可为空或 {"processingType":"REFUND_NO_REPLACEMENT"}；任何金额/数量结果字段一律拒绝。
     */
    @PostMapping("/{purchaseOrderId}/discrepancies/{discrepancyId}/process")
    public DiscrepancyActionResult processDiscrepancy(@PathVariable String purchaseOrderId,
                                                      @PathVariable String discrepancyId,
                                                      @RequestBody(required = false) JsonNode body,
                                                      HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return purchaseOrderService.processDiscrepancy(context, purchaseOrderId, discrepancyId, body,
                httpRequest.getRequestURI());
    }

    /** 首版不支持撤回差异（待处理与已处理都不能撤回）；返回明确的 409 且无副作用。 */
    @PostMapping("/{purchaseOrderId}/discrepancies/{discrepancyId}/withdraw")
    public DiscrepancyActionResult withdrawDiscrepancy(@PathVariable String purchaseOrderId,
                                                       @PathVariable String discrepancyId,
                                                       HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return purchaseOrderService.withdrawDiscrepancy(context, purchaseOrderId, discrepancyId,
                httpRequest.getRequestURI());
    }
}
