package com.mabang.purchase;

import com.mabang.catalog.CatalogDtos.DataSourceLegendItem;
import com.mabang.replenishment.ReplenishmentDtos.InputsView;

import java.util.List;
import java.util.Map;

/**
 * T5 采购单接口响应模型：采购单头、冻结货源的采购行、仓库分配、独立数量口径与派生阶段。
 * 真实快照字段（货源标题、单价、来源快照）与内部模拟补货建议/覆盖分开标识；所有数量与金额均由服务端计算。
 */
public final class PurchaseOrderDtos {

    private PurchaseOrderDtos() {
    }

    public record WarehouseView(String warehouseId, String warehouseName) {
    }

    public record OperatorView(String operatorId, String operatorName, String role, String roleLabel) {
    }

    public record AllocationView(String warehouseId, String warehouseName, int quantity) {
    }

    /** 阶段是从采购/后续事实派生的显示摘要，不是覆盖数量的唯一状态。 */
    public record StageView(String code, String label, String dataSource, String dataSourceLabel, String note) {
    }

    /** 独立数量口径：每个口径由服务端按对应事实计算，未发生为 0，互不覆盖。 */
    public record QuantityChainView(
            int orderedQuantity,
            int platformPaidQuantity,
            int supplierDeclaredShippedQuantity,
            int inTransitQuantity,
            int warehouseReceivedQuantity,
            int acceptedQualifiedQuantity,
            int listedSellableQuantity,
            int defectiveQuantity,
            int cancelledUnshippedQuantity,
            int settledQuantity,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    public record MoqView(Integer quantity, String text, String unit, String label, boolean missing, String note) {
    }

    /** 创建时冻结的来源快照信息；后续快照刷新不改写历史采购单。 */
    public record SourceSnapshotView(
            String snapshotId,
            String capturedAt,
            String rawFile,
            String rawSha256,
            String channelKeyword,
            String channelUrl,
            String extraction,
            String sourceUrl,
            String sourceImageUrl,
            String imagePath,
            boolean imageCached,
            String platform,
            String dataSource,
            String dataSourceLabel,
            String priceBasis,
            String priceNote) {
    }

    public record OverrideSnapshotView(
            long overrideId,
            int quantity,
            int originalSuggestion,
            String reason,
            String createdAt,
            String operatorId,
            String operatorName,
            String role,
            String roleLabel,
            String dataSource,
            String dataSourceLabel) {
    }

    public record ReplenishmentContextView(
            String skuCode,
            int suggestedQuantity,
            int effectiveQuantity,
            String quantitySource,
            String quantitySourceLabel,
            OverrideSnapshotView override,
            InputsView inputs,
            String formulaExpanded,
            String asOfDate,
            String dataSource,
            String dataSourceLabel) {
    }

    public record PurchaseOrderLineView(
            long lineId,
            int lineNo,
            String skuCode,
            String skuName,
            String offerId,
            String offerTitle,
            String supplierId,
            String supplierName,
            String unitPrice,
            String currency,
            int orderedQuantity,
            String lineAmount,
            MoqView moq,
            boolean moqMissingAcknowledged,
            SourceSnapshotView sourceSnapshot,
            String creationQuantitySource,
            String creationQuantitySourceLabel,
            ReplenishmentContextView replenishment,
            List<AllocationView> allocations,
            QuantityChainView quantityChain,
            Map<String, String> notes) {
    }

    public record PurchaseOrderDetailView(
            String purchaseOrderId,
            String supplierId,
            String supplierName,
            StageView stage,
            String currency,
            String totalAmount,
            int totalQuantity,
            int lineCount,
            String createdAt,
            OperatorView createdBy,
            String creationDataSource,
            String creationDataSourceLabel,
            boolean closed,
            String closedAt,
            List<PurchaseOrderLineView> lines,
            QuantityChainView quantityChain,
            List<DataSourceLegendItem> dataSourceLegend,
            Map<String, String> notes) {
    }

    public record PurchaseOrderListItemView(
            String purchaseOrderId,
            String supplierId,
            String supplierName,
            StageView stage,
            String currency,
            String totalAmount,
            int totalQuantity,
            int lineCount,
            QuantityChainView quantityChain,
            List<String> skuCodes,
            String createdAt,
            OperatorView createdBy,
            String creationDataSource,
            String creationDataSourceLabel) {
    }

    public record PurchaseOrderCreationResult(
            PurchaseOrderDetailView purchaseOrder,
            long auditEventId,
            String message) {
    }

    public record ReplenishmentOptionView(
            boolean monitored,
            int suggestion,
            int effectiveQuantity,
            boolean needsReplenishment,
            String alertLabel,
            OverrideSnapshotView override,
            InputsView inputs,
            String formulaExpanded,
            String asOfDate,
            String dataSource,
            String dataSourceLabel,
            String note) {
    }

    public record ConfirmedSourceOptionView(
            String skuCode,
            String skuName,
            boolean isMainSku,
            String offerId,
            String offerTitle,
            String supplierId,
            String supplierName,
            String unitPrice,
            String currency,
            MoqView moq,
            String sourceUrl,
            String sourceImageUrl,
            String imagePath,
            boolean imageCached,
            SourceSnapshotView sourceSnapshot,
            String confirmedAt,
            String confirmedBy,
            boolean activeForNewPurchase,
            boolean boundToSku,
            boolean eligible,
            String unavailableReason,
            ReplenishmentOptionView replenishment) {
    }

    public record CreationOptionsView(
            String generatedAt,
            List<WarehouseView> warehouses,
            List<ConfirmedSourceOptionView> confirmedSources,
            List<DataSourceLegendItem> dataSourceLegend,
            Map<String, String> notes) {
    }
}
