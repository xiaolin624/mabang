package com.mabang.warehouse;

import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.TimeSupport;
import com.mabang.identity.Role;
import com.mabang.purchase.PurchaseOrderDtos.OperatorView;
import com.mabang.warehouse.WarehouseAcceptanceRepository.AcceptanceRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.DiscrepancyRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.InventoryBucketRow;
import com.mabang.warehouse.WarehouseAcceptanceRepository.InventoryMovementRow;
import com.mabang.warehouse.WarehouseListingRepository.ListingRow;
import com.mabang.warehouse.WarehouseReceiptDtos.DiscrepancyItemView;
import com.mabang.warehouse.WarehouseReceiptDtos.InventoryBucketView;
import com.mabang.warehouse.WarehouseReceiptDtos.InventoryMovementView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseAcceptanceView;
import com.mabang.warehouse.WarehouseReceiptDtos.WarehouseListingView;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;

/**
 * T9 验收/差异/库存桶/库存流水视图映射：所有标签与金额由服务端计算。
 */
public final class WarehouseAcceptanceViews {

    public static final String ACCEPTANCE_STATUS_ACCEPTED = "ACCEPTED";
    public static final String ACCEPTANCE_STATUS_LABEL = "已验收";
    public static final String DISCREPANCY_TYPE_SHORT = "SHORT";
    public static final String DISCREPANCY_TYPE_DAMAGED = "DAMAGED";
    public static final String DISCREPANCY_STATUS_PENDING = "PENDING";
    public static final String DISCREPANCY_STATUS_PROCESSED = "PROCESSED";
    public static final String PROCESSING_TYPE_REFUND_NO_REPLACEMENT = "REFUND_NO_REPLACEMENT";
    public static final String PROCESSING_TYPE_REFUND_NO_REPLACEMENT_LABEL = "退款、不补发";
    public static final String REASON_ACCEPTED_QUALIFIED = "GOODS_ACCEPTED_QUALIFIED";
    public static final String REASON_ACCEPTED_DEFECTIVE = "GOODS_ACCEPTED_DEFECTIVE";
    public static final String REASON_LISTED_OUT_OF_PENDING = "GOODS_LISTED_OUT_OF_PENDING";
    public static final String REASON_LISTED_SELLABLE = "GOODS_LISTED_SELLABLE";
    public static final String MOVEMENT_SOURCE = "WAREHOUSE_ACCEPTANCE";
    public static final String RELATED_OBJECT_TYPE = "GOODS_ACCEPTANCE";
    public static final String LISTING_STATUS_LISTED = "LISTED";
    public static final String LISTING_STATUS_LABEL = "已上架可卖";
    public static final String LISTING_MOVEMENT_SOURCE = "WAREHOUSE_LISTING";
    public static final String LISTING_RELATED_OBJECT_TYPE = "GOODS_LISTING";

    private WarehouseAcceptanceViews() {
    }

    public static WarehouseAcceptanceView toAcceptanceView(AcceptanceRow row) {
        int acceptedTotal = row.acceptedQualifiedQuantity() + row.defectiveQuantity();
        return new WarehouseAcceptanceView(
                row.acceptanceId(),
                row.acceptanceNo(),
                row.purchaseOrderId(),
                row.lineId(),
                row.lineNo(),
                row.skuCode(),
                row.skuName(),
                row.shipmentBatchId(),
                row.shipmentBatchNo(),
                row.warehouseId(),
                row.warehouseName(),
                row.acceptedQualifiedQuantity(),
                row.defectiveQuantity(),
                acceptedTotal,
                row.status(),
                ACCEPTANCE_STATUS_LABEL,
                formatTime(row.acceptedAt()),
                operatorView(row.acceptedByOperatorId(), row.acceptedByOperatorName(), row.acceptedByRoleCode()),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                "仓库验收记录：本次验收合格 " + row.acceptedQualifiedQuantity() + " 个、残次 "
                        + row.defectiveQuantity() + " 个（合计 " + acceptedTotal + " 个）；" + row.warehouseName()
                        + "待上架桶增加合格量，残次品桶增加残次量并自动生成到货破损差异；不写可卖库存、"
                        + "不改变预付款，上架由仓库在本仓把待上架转为可卖库存。");
    }

    public static DiscrepancyItemView toDiscrepancyView(DiscrepancyRow row) {
        String amount = formatMoney(row.unitPrice().multiply(BigDecimal.valueOf(row.quantity())));
        boolean processed = DISCREPANCY_STATUS_PROCESSED.equals(row.status());
        String refundAmount = processed
                ? formatMoney(row.refundAmount() == null
                        ? row.unitPrice().multiply(BigDecimal.valueOf(row.quantity())) : row.refundAmount())
                : null;
        String note;
        if (processed) {
            note = "已处理为「退款、不补发」："
                    + (DISCREPANCY_TYPE_SHORT.equals(row.discrepancyType())
                            ? "对应数量已记为已取消未发" : "残次品仍保留在残次品库存桶")
                    + "，供应商待退 ¥" + refundAmount + "；确认后不能撤回或重复处理；"
                    + "不补发、不退货、不换货，未人工调整金额。";
        } else {
            note = switch (row.discrepancyType()) {
                case DISCREPANCY_TYPE_DAMAGED -> "到货破损差异由验收残次自动生成，数量等于残次品数量；"
                        + "残次品保留在残次品库存桶，当前待处理。只能处理为「退款、不补发」；"
                        + "确认后形成供应商待退并保留残次库存，不能撤回或重复处理；不补发、不退货、不换货。";
                case DISCREPANCY_TYPE_SHORT -> "未发差异由采购对未发余量创建，当前待处理；只能处理为「退款、不补发」。"
                        + "确认后对应数量记为已取消未发并形成供应商待退，不能撤回或重复处理；不补发、不退货、不换货。";
                default -> "差异事项：" + row.discrepancyType();
            };
        }
        return new DiscrepancyItemView(
                row.discrepancyId(),
                row.discrepancyNo(),
                row.purchaseOrderId(),
                row.lineId(),
                row.lineNo(),
                row.skuCode(),
                row.skuName(),
                row.shipmentBatchId(),
                row.shipmentBatchNo(),
                row.warehouseId(),
                row.warehouseName(),
                row.discrepancyType(),
                discrepancyTypeLabel(row.discrepancyType()),
                row.quantity(),
                formatMoney(row.unitPrice()),
                amount,
                row.currency(),
                row.status(),
                discrepancyStatusLabel(row.status()),
                row.sourceAcceptanceId(),
                formatTime(row.createdAt()),
                operatorView(row.createdByOperatorId(), row.createdByOperatorName(), row.createdByRoleCode()),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                note,
                row.processingType(),
                row.processingType() == null ? null : processingTypeLabel(row.processingType()),
                refundAmount,
                formatTime(row.processedAt()),
                row.processedByOperatorId() == null ? null : operatorView(
                        row.processedByOperatorId(), row.processedByOperatorName(), row.processedByRoleCode()),
                row.processAuditEventId());
    }

    public static InventoryBucketView toBucketView(InventoryBucketRow row) {
        return new InventoryBucketView(
                row.skuCode(),
                row.skuName(),
                row.warehouseId(),
                row.warehouseName(),
                row.pendingListingQuantity(),
                row.sellableQuantity(),
                row.defectiveQuantity(),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                "库存桶按内部 SKU × 仓库记录：验收合格进入验收合格待上架（" + row.pendingListingQuantity()
                        + " 个），残次进入残次品（" + row.defectiveQuantity() + " 个），可卖库存（"
                        + row.sellableQuantity() + " 个）只统计已完成上架的 SELLABLE 桶；上架在同一仓库内把"
                        + "验收合格待上架转为可卖库存，不改变残次品或已验收成本。");
    }

    public static WarehouseListingView toListingView(ListingRow row) {
        return new WarehouseListingView(
                row.listingId(),
                row.listingNo(),
                row.purchaseOrderId(),
                row.lineId(),
                row.lineNo(),
                row.skuCode(),
                row.skuName(),
                row.shipmentBatchId(),
                row.shipmentBatchNo(),
                row.warehouseId(),
                row.warehouseName(),
                row.listedQuantity(),
                row.status(),
                LISTING_STATUS_LABEL,
                formatTime(row.listedAt()),
                operatorView(row.listedByOperatorId(), row.listedByOperatorName(), row.listedByRoleCode()),
                row.storeRecoveryEventId(),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()),
                "仓库上架记录：在" + row.warehouseName() + "把验收合格待上架 " + row.listedQuantity()
                        + " 个转为同仓可卖库存（PENDING_LISTING → SELLABLE）；上架不改变残次品、已验收成本或预付款，"
                        + "店铺只读展示全仓可卖库存，不占用、不扣减库存。");
    }

    public static InventoryMovementView toMovementView(InventoryMovementRow row) {
        return new InventoryMovementView(
                row.movementId(),
                formatTime(row.occurredAt()),
                row.skuCode(),
                row.warehouseId(),
                row.bucketCode(),
                bucketLabel(row.bucketCode()),
                row.quantityDelta(),
                row.reasonCode(),
                reasonLabel(row.reasonCode()),
                row.relatedObjectType(),
                row.relatedObjectId(),
                row.note(),
                row.operatorId(),
                row.operatorName(),
                row.source(),
                row.dataSource(),
                DataSourceKinds.label(row.dataSource()));
    }

    public static String bucketLabel(String bucketCode) {
        return switch (bucketCode) {
            case "PENDING_LISTING" -> "验收合格待上架";
            case "SELLABLE" -> "可卖库存";
            case "DEFECTIVE" -> "残次品";
            default -> bucketCode;
        };
    }

    public static String reasonLabel(String reasonCode) {
        return switch (reasonCode) {
            case REASON_ACCEPTED_QUALIFIED -> "验收合格入待上架";
            case REASON_ACCEPTED_DEFECTIVE -> "验收残次入残次品";
            case REASON_LISTED_OUT_OF_PENDING -> "上架转出待上架";
            case REASON_LISTED_SELLABLE -> "上架转入可卖库存";
            default -> reasonCode;
        };
    }

    public static String discrepancyTypeLabel(String type) {
        return switch (type) {
            case DISCREPANCY_TYPE_SHORT -> "未发";
            case DISCREPANCY_TYPE_DAMAGED -> "到货破损";
            default -> type;
        };
    }

    public static String discrepancyStatusLabel(String status) {
        return switch (status) {
            case DISCREPANCY_STATUS_PENDING -> "待处理";
            case DISCREPANCY_STATUS_PROCESSED -> "已处理（退款、不补发）";
            default -> status;
        };
    }

    public static String processingTypeLabel(String processingType) {
        return switch (processingType) {
            case PROCESSING_TYPE_REFUND_NO_REPLACEMENT -> PROCESSING_TYPE_REFUND_NO_REPLACEMENT_LABEL;
            default -> processingType;
        };
    }

    public static OperatorView operatorView(String operatorId, String operatorName, String roleCode) {
        Role role = Role.fromCode(roleCode);
        return new OperatorView(operatorId, operatorName, role.name(), role.getLabel());
    }

    public static String formatTime(OffsetDateTime value) {
        if (value == null) {
            return null;
        }
        return TimeSupport.format(value.atZoneSameInstant(TimeSupport.SHANGHAI).toOffsetDateTime());
    }

    public static String formatMoney(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
