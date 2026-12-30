package com.mabang.purchase;

import com.mabang.purchase.PurchaseOrderRepository.AllocationRow;
import com.mabang.purchase.PurchaseOrderRepository.LineRow;
import com.mabang.purchase.PurchaseOrderRepository.PlatformOrderRow;
import com.mabang.purchase.PurchaseOrderRepository.PrepaymentRow;
import com.mabang.purchase.PurchaseOrderRepository.ShipmentBatchRow;
import com.mabang.purchase.SupplierRefundArrivalRepository.RefundArrivalRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.AcceptanceQuantityRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.AcceptanceRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseListingRepository.ListingQuantityRow;
import com.mabang.warehouse.WarehouseListingRepository.ListingRow;
import com.mabang.warehouse.WarehouseReceiptRepository.ReceiptQuantityRow;

import java.util.List;

/**
 * T16 一张采购单的基础事实快照：只复用现有行记录类型，不包含任何派生值或展示 DTO。
 * 真实 adapter 通过现有行级仓储查询组装；纯事实单测用内存 adapter 构造同一形状。
 */
public record FulfillmentFactSnapshot(
        List<LineRow> lines,
        List<AllocationRow> allocations,
        PlatformOrderRow platformOrder,
        PrepaymentRow prepayment,
        List<ShipmentBatchRow> shipmentBatches,
        List<ReceiptQuantityRow> receiptQuantities,
        List<AcceptanceQuantityRow> acceptanceQuantities,
        List<AcceptanceRow> acceptances,
        List<DiscrepancyRow> discrepancies,
        List<ListingQuantityRow> listingQuantities,
        List<ListingRow> listings,
        List<RefundArrivalRow> refundArrivals) {

    public FulfillmentFactSnapshot {
        lines = lines == null ? List.of() : List.copyOf(lines);
        allocations = allocations == null ? List.of() : List.copyOf(allocations);
        shipmentBatches = shipmentBatches == null ? List.of() : List.copyOf(shipmentBatches);
        receiptQuantities = receiptQuantities == null ? List.of() : List.copyOf(receiptQuantities);
        acceptanceQuantities = acceptanceQuantities == null ? List.of() : List.copyOf(acceptanceQuantities);
        acceptances = acceptances == null ? List.of() : List.copyOf(acceptances);
        discrepancies = discrepancies == null ? List.of() : List.copyOf(discrepancies);
        listingQuantities = listingQuantities == null ? List.of() : List.copyOf(listingQuantities);
        listings = listings == null ? List.of() : List.copyOf(listings);
        refundArrivals = refundArrivals == null ? List.of() : List.copyOf(refundArrivals);
    }
}
