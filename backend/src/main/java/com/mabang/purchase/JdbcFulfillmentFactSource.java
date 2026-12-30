package com.mabang.purchase;

import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository;
import com.mabang.warehouse.WarehouseListingRepository;
import com.mabang.warehouse.WarehouseReceiptRepository;
import org.springframework.stereotype.Repository;

/**
 * T16 基础事实读取端口的真实 adapter：只调用现有行级仓储查询组装一张采购单的基础事实快照，
 * 不调用只读视图专用的 SQL 汇总查询。
 */
@Repository
public class JdbcFulfillmentFactSource implements FulfillmentFactSource {

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final WarehouseReceiptRepository receiptRepository;
    private final WarehouseAcceptanceRepository acceptanceRepository;
    private final WarehouseListingRepository listingRepository;
    private final SupplierRefundArrivalRepository refundArrivalRepository;

    public JdbcFulfillmentFactSource(PurchaseOrderRepository purchaseOrderRepository,
                                     WarehouseReceiptRepository receiptRepository,
                                     WarehouseAcceptanceRepository acceptanceRepository,
                                     WarehouseListingRepository listingRepository,
                                     SupplierRefundArrivalRepository refundArrivalRepository) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.receiptRepository = receiptRepository;
        this.acceptanceRepository = acceptanceRepository;
        this.listingRepository = listingRepository;
        this.refundArrivalRepository = refundArrivalRepository;
    }

    @Override
    public FulfillmentFactSnapshot load(OrderRow order) {
        String purchaseOrderId = order.purchaseOrderId();
        return new FulfillmentFactSnapshot(
                purchaseOrderRepository.findLines(purchaseOrderId),
                purchaseOrderRepository.findOrderAllocations(purchaseOrderId),
                purchaseOrderRepository.findPlatformOrder(purchaseOrderId).orElse(null),
                purchaseOrderRepository.findPrepayment(purchaseOrderId).orElse(null),
                purchaseOrderRepository.findShipmentBatches(purchaseOrderId),
                receiptRepository.findReceiptQuantitiesByOrder(purchaseOrderId),
                acceptanceRepository.findAcceptanceQuantitiesByOrder(purchaseOrderId),
                acceptanceRepository.findAcceptancesByOrder(purchaseOrderId),
                acceptanceRepository.findDiscrepancyItemsByOrder(purchaseOrderId),
                listingRepository.findListingQuantitiesByOrder(purchaseOrderId),
                listingRepository.findListingsByOrder(purchaseOrderId),
                refundArrivalRepository.findByOrder(purchaseOrderId));
    }
}
