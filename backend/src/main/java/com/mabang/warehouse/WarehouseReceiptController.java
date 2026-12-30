package com.mabang.warehouse;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.identity.OperatorContext;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseContextListView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseAcceptanceActionResult;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseListingActionResult;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseReceiptActionResult;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseReceiptWorklistView;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * T8 仓库实收接口：
 * <ul>
 *   <li>GET /api/warehouse/warehouses：仓库上下文列表（五个角色均可读）。</li>
 *   <li>GET /api/warehouse/receipt-batches?warehouseId=...：只返回当前仓库上下文的发货批次与本仓实收记录。</li>
 *   <li>POST /api/warehouse/receipt-batches/{shipmentBatchId}/receipts：仅仓库角色确认实收；
 *       请求体 warehouseId 必须与批次目的仓一致，quantity 为本次实收数量。</li>
 *   <li>POST /api/warehouse/receipt-batches/{shipmentBatchId}/acceptances：仅仓库角色在当前仓库上下文录入验收；
 *       请求体 warehouseId 必须与批次目的仓一致，qualifiedQuantity 与 defectiveQuantity 之和不得超过未验收量。</li>
 *   <li>POST /api/warehouse/receipt-batches/{shipmentBatchId}/listings：仅仓库角色在当前仓库上下文上架；
 *       请求体 warehouseId 必须与批次目的仓一致，quantity 不得超过该批次验收合格且未上架的数量。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/warehouse")
public class WarehouseReceiptController {

    private final WarehouseReceiptService warehouseReceiptService;
    private final WarehouseAcceptanceService warehouseAcceptanceService;
    private final WarehouseListingService warehouseListingService;

    public WarehouseReceiptController(WarehouseReceiptService warehouseReceiptService,
                                      WarehouseAcceptanceService warehouseAcceptanceService,
                                      WarehouseListingService warehouseListingService) {
        this.warehouseReceiptService = warehouseReceiptService;
        this.warehouseAcceptanceService = warehouseAcceptanceService;
        this.warehouseListingService = warehouseListingService;
    }

    @GetMapping("/warehouses")
    public WarehouseContextListView warehouses() {
        return warehouseReceiptService.contexts();
    }

    @GetMapping("/receipt-batches")
    public WarehouseReceiptWorklistView worklist(@RequestParam(required = false) String warehouseId) {
        return warehouseReceiptService.worklist(warehouseId);
    }

    @PostMapping("/receipt-batches/{shipmentBatchId}/receipts")
    public WarehouseReceiptActionResult confirmReceipt(@PathVariable String shipmentBatchId,
                                                       @RequestBody(required = false) JsonNode body,
                                                       HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return warehouseReceiptService.confirmReceipt(context, shipmentBatchId, body,
                httpRequest.getRequestURI());
    }

    @PostMapping("/receipt-batches/{shipmentBatchId}/acceptances")
    public WarehouseAcceptanceActionResult recordAcceptance(@PathVariable String shipmentBatchId,
                                                            @RequestBody(required = false) JsonNode body,
                                                            HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return warehouseAcceptanceService.recordAcceptance(context, shipmentBatchId, body,
                httpRequest.getRequestURI());
    }

    @PostMapping("/receipt-batches/{shipmentBatchId}/listings")
    public WarehouseListingActionResult recordListing(@PathVariable String shipmentBatchId,
                                                      @RequestBody(required = false) JsonNode body,
                                                      HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return warehouseListingService.recordListing(context, shipmentBatchId, body,
                httpRequest.getRequestURI());
    }
}
