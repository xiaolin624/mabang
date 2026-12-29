package com.mabang.audit;

/**
 * 审计动作的服务端单一中文标签/分类来源：审计 API（AuditDtos.AuditEventView）与统一时间线
 * （TimelinePresenter / TimelineDtos.TimelineEventView）共用，避免前端或两处后端各自维护标签而漂移。
 */
public final class AuditActionMetadata {

    private AuditActionMetadata() {
    }

    public static String actionLabel(String action) {
        if (action == null) {
            return null;
        }
        return switch (action) {
            case "AI_IMAGE_SEARCH" -> "以图找货（AI 候选与来源）";
            case "SOURCE_CONFIRMED" -> "采购人工确认货源";
            case "OFFER_BOUND_TO_SKU" -> "为内部 SKU 绑定真实 1688 货源";
            case "INTERNAL_SKU_CREATED_FROM_OFFER" -> "从真实货源创建内部 SKU";
            case "PURCHASE_ORDER_CREATED" -> "创建采购单";
            case "SIMULATED_PLATFORM_ORDER_PLACED" -> "模拟下单（生成待拉取平台订单）";
            case "SIMULATED_PLATFORM_ORDER_PULLED" -> "订单拉取（模拟视为已支付并记录预付款）";
            case "SIMULATED_SUPPLIER_SHIPMENT_DECLARED" -> "模拟供应商发货（声明发货批次）";
            case "WAREHOUSE_RECEIPT_CONFIRMED" -> "仓库确认实收（未验收）";
            case "WAREHOUSE_ACCEPTANCE_RECORDED" -> "仓库录入验收（合格 / 残次）";
            case "DAMAGED_DISCREPANCY_CREATED" -> "验收残次自动生成到货破损差异";
            case "WAREHOUSE_LISTING_RECORDED" -> "仓库上架（待上架转可卖）";
            case "STORE_INVENTORY_RECOVERED" -> "店铺库存恢复（断货变在售）";
            case "SHORT_DISCREPANCY_CREATED" -> "采购创建未发差异";
            case "DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED" -> "差异处理为退款、不补发";
            case "SUPPLIER_REFUND_ARRIVAL_CONFIRMED" -> "财务确认退款到账（模拟）";
            case "PURCHASE_ORDER_CLOSED" -> "采购单自动关闭（终态）";
            case "REPLENISHMENT_OVERRIDE" -> "采购覆盖补货数量";
            case "PERMISSION_DENIED_WRITE" -> "只读角色写操作被拒绝";
            case "PERMISSION_DENIED_ACTION" -> "角色越权操作被拒绝";
            case "SNAPSHOT_IMPORTED" -> "真实快照导入";
            case "SNAPSHOT_IMPORT_REPLAYED" -> "真实快照导入幂等重放";
            case "OPS_IMPORT_DENIED" -> "运维导入尝试被拒绝";
            default -> action;
        };
    }

    public static String category(String action) {
        if (action == null) {
            return "OTHER";
        }
        return switch (action) {
            case "AI_IMAGE_SEARCH" -> "AI_SOURCING";
            case "SOURCE_CONFIRMED", "OFFER_BOUND_TO_SKU", "INTERNAL_SKU_CREATED_FROM_OFFER" -> "SOURCING";
            case "PURCHASE_ORDER_CREATED", "PURCHASE_ORDER_CLOSED" -> "ORDER";
            case "SIMULATED_PLATFORM_ORDER_PLACED", "SIMULATED_PLATFORM_ORDER_PULLED" -> "SIMULATED_PLATFORM";
            case "SIMULATED_SUPPLIER_SHIPMENT_DECLARED" -> "SHIPMENT";
            case "WAREHOUSE_RECEIPT_CONFIRMED" -> "RECEIPT";
            case "WAREHOUSE_ACCEPTANCE_RECORDED" -> "ACCEPTANCE";
            case "WAREHOUSE_LISTING_RECORDED" -> "LISTING";
            case "STORE_INVENTORY_RECOVERED" -> "STORE";
            case "DAMAGED_DISCREPANCY_CREATED", "SHORT_DISCREPANCY_CREATED",
                    "DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED" -> "DISCREPANCY";
            case "SUPPLIER_REFUND_ARRIVAL_CONFIRMED" -> "FINANCE";
            case "REPLENISHMENT_OVERRIDE" -> "REPLENISHMENT";
            case "PERMISSION_DENIED_WRITE", "PERMISSION_DENIED_ACTION" -> "ACCESS";
            case "SNAPSHOT_IMPORTED", "SNAPSHOT_IMPORT_REPLAYED", "OPS_IMPORT_DENIED" -> "OPERATIONS";
            default -> "OTHER";
        };
    }

    public static String categoryLabel(String category) {
        if (category == null) {
            return "其他";
        }
        return switch (category) {
            case "AI_SOURCING" -> "AI 以图找货";
            case "SOURCING" -> "货源与目录";
            case "ORDER" -> "采购单";
            case "SIMULATED_PLATFORM" -> "模拟平台动作";
            case "SHIPMENT" -> "模拟发货";
            case "RECEIPT" -> "仓库实收";
            case "ACCEPTANCE" -> "仓库验收";
            case "LISTING" -> "仓库上架";
            case "STORE" -> "店铺恢复";
            case "DISCREPANCY" -> "差异处理";
            case "FINANCE" -> "退款到账";
            case "REPLENISHMENT" -> "补货建议";
            case "ACCESS" -> "权限拒绝";
            case "OPERATIONS" -> "来源与导入";
            default -> "其他";
        };
    }
}
