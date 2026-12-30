package com.mabang.purchase;

import com.mabang.purchase.PurchaseOrderRepository.OrderRow;

/**
 * T16 采购单履约基础事实读取端口：只按调用方已持有的采购单头读取一张采购单的基础事实快照。
 * 真实实现为 {@link JdbcFulfillmentFactSource}；纯事实单测注入内存 adapter。
 */
public interface FulfillmentFactSource {

    FulfillmentFactSnapshot load(OrderRow order);
}
