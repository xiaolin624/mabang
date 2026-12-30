package com.mabang.purchase;

import com.mabang.purchase.IncomingNotAcceptedFactSource.IncomingNotAcceptedLineFacts;
import com.mabang.purchase.PurchaseOrderRepository.OrderRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository;
import com.mabang.warehouse.WarehouseAcceptanceViews;
import com.mabang.warehouse.WarehouseListingRepository;
import com.mabang.warehouse.WarehouseReceiptRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * T16 基础事实读取端口的真实 adapter：只调用现有行级仓储查询组装一张采购单的基础事实快照，
 * 不调用只读视图专用的 SQL 汇总查询。
 * T22 同时实现补货输入的按 SKU 数量分量读取：用单条 SQL 读取采购行原始分量（含采购单是否已关闭），
 * 未关闭过滤与逐行 max(0) 规则由拥有者应用；不逐单加载，也不在逐单 facts 结果中重复实现该汇总值。
 */
@Repository
public class JdbcFulfillmentFactSource implements FulfillmentFactSource, IncomingNotAcceptedFactSource {

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final WarehouseReceiptRepository receiptRepository;
    private final WarehouseAcceptanceRepository acceptanceRepository;
    private final WarehouseListingRepository listingRepository;
    private final SupplierRefundArrivalRepository refundArrivalRepository;
    private final JdbcTemplate jdbc;

    public JdbcFulfillmentFactSource(PurchaseOrderRepository purchaseOrderRepository,
                                     WarehouseReceiptRepository receiptRepository,
                                     WarehouseAcceptanceRepository acceptanceRepository,
                                     WarehouseListingRepository listingRepository,
                                     SupplierRefundArrivalRepository refundArrivalRepository,
                                     JdbcTemplate jdbc) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.receiptRepository = receiptRepository;
        this.acceptanceRepository = acceptanceRepository;
        this.listingRepository = listingRepository;
        this.refundArrivalRepository = refundArrivalRepository;
        this.jdbc = jdbc;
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

    @Override
    public List<IncomingNotAcceptedLineFacts> linesForSku(String skuCode) {
        return jdbc.query("""
                        SELECT l.ordered_quantity,
                               COALESCE((SELECT SUM(a.accepted_qualified_quantity)
                                         FROM goods_acceptances a
                                         WHERE a.line_id = l.line_id), 0) AS accepted_qualified_quantity,
                               COALESCE((SELECT SUM(a.defective_quantity)
                                         FROM goods_acceptances a
                                         WHERE a.line_id = l.line_id), 0) AS defective_quantity,
                               COALESCE((SELECT SUM(d.quantity)
                                         FROM discrepancy_items d
                                         WHERE d.line_id = l.line_id
                                           AND d.discrepancy_type = ?
                                           AND d.status = ?), 0) AS cancelled_unshipped_quantity,
                               CASE WHEN o.closed_at IS NULL THEN 0 ELSE 1 END AS closed
                        FROM purchase_order_lines l
                        JOIN purchase_orders o ON o.purchase_order_id = l.purchase_order_id
                        WHERE l.sku_code = ?
                        ORDER BY l.line_id ASC
                        """,
                (rs, rowNum) -> new IncomingNotAcceptedLineFacts(
                        rs.getInt("ordered_quantity"),
                        rs.getInt("accepted_qualified_quantity"),
                        rs.getInt("defective_quantity"),
                        rs.getInt("cancelled_unshipped_quantity"),
                        rs.getBoolean("closed")),
                WarehouseAcceptanceViews.DISCREPANCY_TYPE_SHORT,
                WarehouseAcceptanceViews.DISCREPANCY_STATUS_PROCESSED,
                skuCode);
    }
}
