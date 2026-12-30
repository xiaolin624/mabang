package com.mabang.purchase;

import java.util.List;

/**
 * T22 补货输入「已采购未验收入库数量」的基础事实读取端口：只按 SKU 返回未关闭采购单的采购行数量分量。
 * 逐行 max(0) 与汇总规则由 {@link PurchaseOrderFulfillment} 应用；真实 adapter 用单条 SQL 读取分量。
 * 纯事实单测注入内存 adapter，不加载整张采购单，也不经过逐单 {@code facts} 结果。
 */
public interface IncomingNotAcceptedFactSource {

    List<IncomingNotAcceptedLineFacts> linesForSku(String skuCode);

    /** 一条未关闭采购行的原始数量分量；不含任何派生值。 */
    record IncomingNotAcceptedLineFacts(
            int orderedQuantity,
            int acceptedQualifiedQuantity,
            int defectiveQuantity,
            int cancelledUnshippedQuantity) {
    }
}
