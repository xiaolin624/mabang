package com.mabang.warehouse;

import com.mabang.purchase.PurchaseOrderDtos.OperatorView;
import com.mabang.purchase.PurchaseOrderDtos.PurchaseOrderDetailView;

import java.util.List;
import java.util.Map;

/**
 * T8 仓库实收接口响应模型：当前仓库上下文、发往该仓的待收批次、本仓实收记录与未验收状态。
 * 所有数量由服务端根据发货批次与实收事实计算；客户端不能提交累计实收、库存、成本、预付款或退款结果。
 */
public final class WarehouseReceiptDtos {

    private WarehouseReceiptDtos() {
    }

    public record WarehouseContextView(String warehouseId, String warehouseName) {
    }

    public record WarehouseContextListView(String generatedAt, List<WarehouseContextView> items,
                                           Map<String, String> notes) {
    }

    /** 仓库实收记录：只表示某批次在本仓被点收的数量，状态恒为「已实收未验收」。 */
    public record GoodsReceiptView(
            String receiptId,
            String receiptNo,
            String purchaseOrderId,
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String shipmentBatchId,
            String shipmentBatchNo,
            String warehouseId,
            String warehouseName,
            int receivedQuantity,
            String status,
            String statusLabel,
            String receivedAt,
            OperatorView receivedBy,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    /** 当前仓库上下文中的发货批次：供应商声明发货量、本批已实收、批次剩余与采购行可收余量分别展示。 */
    public record WarehouseReceiptBatchView(
            String shipmentBatchId,
            String shipmentBatchNo,
            String purchaseOrderId,
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String warehouseId,
            String warehouseName,
            int supplierDeclaredQuantity,
            int warehouseReceivedQuantity,
            int remainingReceivableQuantity,
            int orderedQuantity,
            int lineReceivedQuantity,
            int lineReceivableRemainingQuantity,
            int receivedNotAcceptedQuantity,
            String receiptStatus,
            String receiptStatusLabel,
            boolean purchaseOrderClosed,
            boolean simulated,
            String simulationLabel,
            String simulatedCarrier,
            String simulatedTrackingNo,
            String logisticsNote,
            String declaredAt,
            OperatorView declaredBy,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    /** 仓库上下文工作台：只包含当前仓库的发货批次与本仓实收记录；未验收不等于可卖或已验收成本。 */
    public record WarehouseReceiptWorklistView(
            String warehouseId,
            String warehouseName,
            String generatedAt,
            int pendingBatchCount,
            int pendingReceivableQuantity,
            int receivedNotAcceptedQuantity,
            int acceptedQualifiedQuantity,
            int listedSellableQuantity,
            int defectiveQuantity,
            String acceptedCost,
            int receiptCount,
            List<WarehouseReceiptBatchView> batches,
            List<GoodsReceiptView> receipts,
            Map<String, String> notes) {
    }

    /** 实收结果：返回本次实收记录、当前批次/工作台与最新采购单数量链。 */
    public record WarehouseReceiptActionResult(
            PurchaseOrderDetailView purchaseOrder,
            WarehouseReceiptBatchView shipmentBatch,
            GoodsReceiptView receipt,
            WarehouseReceiptWorklistView worklist,
            long auditEventId,
            String message) {
    }
}
