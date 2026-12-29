package com.mabang.timeline;

import com.mabang.audit.AuditDtos.AuditEventView;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.timeline.TimelineDtos.TimelineEventView;
import com.mabang.timeline.TimelineDtos.TimelineOperatorView;
import com.mabang.timeline.TimelineDtos.TimelineQuantityView;
import com.mabang.timeline.TimelineDtos.TimelineSourceView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * T13 统一时间线呈现：把同一条审计事件整理成统一视图，包含操作人、角色、时间、对象、关键数量、
 * 金额依据与来源。所有值来自审计事件自身（只追加），不重新计算业务结果、不写任何业务状态。
 */
public final class TimelinePresenter {

    private TimelinePresenter() {
    }

    private record Derived(
            List<TimelineQuantityView> quantities,
            String amount,
            String amountLabel,
            String amountBasis,
            List<TimelineSourceView> sources) {
    }

    public static TimelineEventView toView(AuditEventView event, String contextPurchaseOrderId) {
        Map<String, Object> details = event.details() == null ? Map.of() : event.details();
        String action = event.action();
        String purchaseOrderId = "PURCHASE_ORDER".equals(event.objectType())
                ? event.objectId() : str(details, "purchaseOrderId");
        if (purchaseOrderId == null && contextPurchaseOrderId != null) {
            purchaseOrderId = contextPurchaseOrderId;
        }
        String skuCode = resolveSkuCode(action, event, details);
        Derived derived = derive(action, event, details);
        boolean simulated = DataSourceKinds.SIMULATED_PLATFORM_ACTION.equals(event.source())
                || "true".equalsIgnoreCase(String.valueOf(details.get("simulated")))
                || Boolean.TRUE.equals(details.get("simulated"));
        String simulationLabel = simulated ? "模拟" : null;
        TimelineOperatorView operator = new TimelineOperatorView(
                event.operator().id(), event.operator().name(), event.operator().role(), event.operator().roleLabel());
        return new TimelineEventView(
                event.id(),
                event.occurredAt(),
                operator,
                action,
                actionLabel(action),
                category(action),
                categoryLabel(category(action)),
                event.objectType(),
                event.objectId(),
                objectLabel(event.objectType()),
                purchaseOrderId,
                skuCode,
                event.summary(),
                event.source(),
                sourceLabel(event.source()),
                details,
                derived.quantities(),
                derived.amount(),
                derived.amountLabel(),
                derived.amountBasis(),
                derived.sources(),
                simulated,
                simulationLabel,
                drillPath(action, event, details, purchaseOrderId, skuCode));
    }

    private static String resolveSkuCode(String action, AuditEventView event, Map<String, Object> details) {
        String skuCode = str(details, "skuCode");
        if (skuCode == null && "AI_IMAGE_SEARCH".equals(action)) {
            skuCode = str(details, "topSkuCode");
        }
        if (skuCode == null && "PURCHASE_ORDER_CREATED".equals(action)) {
            List<Map<String, Object>> lines = listOfMaps(details, "lines");
            if (!lines.isEmpty()) {
                skuCode = str(lines.get(0), "skuCode");
            }
        }
        if (skuCode == null && "INTERNAL_SKU".equals(event.objectType())) {
            skuCode = event.objectId();
        }
        return skuCode;
    }

    private static Derived derive(String action, AuditEventView event, Map<String, Object> d) {
        List<TimelineQuantityView> quantities = new ArrayList<>();
        List<TimelineSourceView> sources = new ArrayList<>();
        String amount = null;
        String amountLabel = null;
        String amountBasis = null;
        switch (action) {
            case "AI_IMAGE_SEARCH" -> {
                List<String> skuCodes = listOfStrings(d, "candidateSkuCodes");
                List<String> offerIds = listOfStrings(d, "candidateOfferIds");
                quantities.add(q("候选内部 SKU", skuCodes.size(), "个"));
                quantities.add(q("候选 1688 货源", offerIds.size(), "个"));
                List<Map<String, Object>> candidateOffers = listOfMaps(d, "candidateOffers");
                List<Map<String, Object>> candidateSkus = listOfMaps(d, "candidateSkus");
                if (!candidateOffers.isEmpty()) {
                    Map<String, Object> top = candidateOffers.get(0);
                    amount = str(top, "listPrice");
                    amountLabel = "Top-1 货源列表价";
                    amountBasis = "真实 1688 快照列表展示价（未在详情页复核）；AI 仅给出候选，不自动采用，仍需人工确认";
                    for (int index = 0; index < candidateOffers.size(); index += 1) {
                        Map<String, Object> offer = candidateOffers.get(index);
                        sources.add(new TimelineSourceView(
                                "候选货源 #" + (index + 1) + " " + dash(str(offer, "offerId")),
                                dash(str(offer, "title")), str(offer, "sourceUrl")));
                    }
                } else {
                    for (String offerId : offerIds) {
                        sources.add(new TimelineSourceView("候选货源", offerId, null));
                    }
                }
                if (!candidateSkus.isEmpty()) {
                    for (int index = 0; index < candidateSkus.size(); index += 1) {
                        Map<String, Object> sku = candidateSkus.get(index);
                        sources.add(new TimelineSourceView(
                                "候选内部 SKU #" + (index + 1),
                                dash(str(sku, "skuCode")) + " " + dash(str(sku, "name")), null));
                    }
                } else if (!skuCodes.isEmpty()) {
                    sources.add(new TimelineSourceView("候选内部 SKU", String.join("、", skuCodes), null));
                }
            }
            case "SOURCE_CONFIRMED" -> {
                quantities.add(q("所选货源", "1", "个"));
                quantities.add(q("推荐排名", dash(str(d, "chosenRank")), "名"));
                amount = str(d, "listPrice");
                amountLabel = "货源列表展示价";
                amountBasis = "真实 1688 快照列表展示价（未在详情页复核）；采购人工确认，不自动选中";
                sources.add(new TimelineSourceView("货源", dash(str(d, "offerTitle")), str(d, "sourceUrl")));
                sources.add(new TimelineSourceView("货源标识", dash(str(d, "offerId")), null));
                sources.add(new TimelineSourceView("供应商", dash(str(d, "supplierName")), null));
                if (str(d, "recommendedOfferId") != null) {
                    sources.add(new TimelineSourceView("系统推荐对照", str(d, "recommendedOfferId"), null));
                }
            }
            case "OFFER_BOUND_TO_SKU" -> {
                quantities.add(q("绑定货源", "1", "个"));
                quantities.add(q("当前货源数", dash(str(d, "offerCount")), "个"));
                amount = str(d, "listPrice");
                amountLabel = "货源列表展示价";
                amountBasis = "真实 1688 快照列表展示价（未在详情页复核）；仅绑定目录关系，不创建采购单";
                sources.add(new TimelineSourceView("货源", dash(str(d, "offerTitle")), str(d, "sourceUrl")));
                sources.add(new TimelineSourceView("货源标识", dash(str(d, "offerId")), null));
                sources.add(new TimelineSourceView("供应商", dash(str(d, "supplierName")), null));
                if (str(d, "snapshotId") != null) {
                    sources.add(new TimelineSourceView("来源快照", str(d, "snapshotId"), null));
                }
            }
            case "INTERNAL_SKU_CREATED_FROM_OFFER" -> {
                quantities.add(q("建档货源", "1", "个"));
                amount = str(d, "listPrice");
                amountLabel = "货源列表展示价";
                amountBasis = "真实 1688 快照列表展示价（未在详情页复核）；从真实货源建档并保留原字段，不修改原货源";
                sources.add(new TimelineSourceView("货源", dash(str(d, "offerTitle")), str(d, "sourceUrl")));
                sources.add(new TimelineSourceView("货源标识", dash(str(d, "offerId")), null));
                sources.add(new TimelineSourceView("供应商", dash(str(d, "supplierName")), null));
                if (str(d, "snapshotId") != null) {
                    sources.add(new TimelineSourceView("来源快照", str(d, "snapshotId"), null));
                }
                if (str(d, "rawSha256") != null) {
                    sources.add(new TimelineSourceView("原始页 SHA-256", str(d, "rawSha256"), null));
                }
            }
            case "PURCHASE_ORDER_CREATED" -> {
                quantities.add(q("下单合计", str(d, "totalQuantity"), "个"));
                quantities.add(q("采购行", str(d, "lineCount"), "行"));
                amount = str(d, "totalAmount");
                amountLabel = "采购单总金额";
                amountBasis = "Σ(下单数量 × 采购行冻结单价)；单价来自真实 1688 列表展示价快照（未在详情页复核）";
                for (Map<String, Object> line : listOfMaps(d, "lines")) {
                    String offerId = dash(str(line, "offerId"));
                    Map<String, Object> snapshot = mapOf(line.get("sourceSnapshot"));
                    sources.add(new TimelineSourceView("货源 " + offerId,
                            dash(str(line, "offerTitle")), str(snapshot, "sourceUrl")));
                    if (str(snapshot, "snapshotId") != null) {
                        sources.add(new TimelineSourceView("来源快照 " + offerId,
                                str(snapshot, "snapshotId"), null));
                    }
                    if (str(snapshot, "rawFile") != null) {
                        sources.add(new TimelineSourceView("原始采集页", str(snapshot, "rawFile"), null));
                    }
                    if (str(snapshot, "rawSha256") != null) {
                        sources.add(new TimelineSourceView("原始页 SHA-256", str(snapshot, "rawSha256"), null));
                    }
                }
            }
            case "SIMULATED_PLATFORM_ORDER_PLACED" -> {
                quantities.add(q("平台订单数量", str(d, "quantity"), "个"));
                amount = str(d, "amount");
                amountLabel = "整单金额（模拟）";
                amountBasis = "采购单整单冻结金额；模拟下单不视为已支付、不产生预付款，不代表真实交易";
                sources.add(new TimelineSourceView("平台订单", dash(str(d, "platformOrderNo")), null));
                sources.add(new TimelineSourceView("模拟标识", "模拟；不代表真实下单或真实付款", null));
            }
            case "SIMULATED_PLATFORM_ORDER_PULLED" -> {
                quantities.add(q("平台已付数量", str(d, "paidQuantity"), "个"));
                amount = str(d, "prepaymentAmount") == null ? str(d, "amount") : str(d, "prepaymentAmount");
                amountLabel = "预付款金额（模拟）";
                amountBasis = "预付款 = 模拟平台订单整单金额；仅模拟记录，不代表真实付款或真实交易";
                sources.add(new TimelineSourceView("预付款", dash(str(d, "prepaymentId")), null));
                sources.add(new TimelineSourceView("平台订单", dash(str(d, "platformOrderNo")), null));
            }
            case "SIMULATED_SUPPLIER_SHIPMENT_DECLARED" -> {
                quantities.add(q("供应商声明发货量", str(d, "supplierDeclaredQuantity"), "个"));
                quantities.add(q("累计声明发货量", str(d, "cumulativeDeclaredQuantity"), "个"));
                quantities.add(q("仓配余量", str(d, "warehouseRemainingQuantity"), "个"));
                quantities.add(q("未发余量", str(d, "unshippedRemainingQuantity"), "个"));
                sources.add(new TimelineSourceView("模拟物流",
                        dash(str(d, "simulatedCarrier")) + " / " + dash(str(d, "simulatedTrackingNo")), null));
                sources.add(new TimelineSourceView("批次", dash(str(d, "shipmentBatchId")), null));
            }
            case "WAREHOUSE_RECEIPT_CONFIRMED" -> {
                quantities.add(q("本次实收", str(d, "receivedQuantity"), "个"));
                quantities.add(q("批次累计实收", str(d, "cumulativeBatchReceivedQuantity"), "个"));
                quantities.add(q("采购行累计实收", str(d, "lineReceivedQuantity"), "个"));
                quantities.add(q("可收余量", str(d, "lineReceivableRemainingQuantity"), "个"));
                sources.add(new TimelineSourceView("实收单", dash(str(d, "receiptId")), null));
                sources.add(new TimelineSourceView("批次", dash(str(d, "shipmentBatchId")), null));
            }
            case "WAREHOUSE_ACCEPTANCE_RECORDED" -> {
                quantities.add(q("验收合格", str(d, "acceptedQualifiedQuantity"), "个"));
                quantities.add(q("残次", str(d, "defectiveQuantity"), "个"));
                quantities.add(q("批次累计验收", str(d, "batchAcceptedAfterQuantity"), "个"));
                quantities.add(q("待验收", str(d, "batchPendingAcceptanceAfterQuantity"), "个"));
                amount = str(d, "acceptedCostDelta");
                amountLabel = "已验收成本增量";
                amountBasis = str(d, "acceptedCostBasis");
                sources.add(new TimelineSourceView("验收单", dash(str(d, "acceptanceId")), null));
                if (str(d, "damagedDiscrepancyId") != null) {
                    sources.add(new TimelineSourceView("到货破损差异", str(d, "damagedDiscrepancyId"), null));
                }
                if (str(d, "unitPrice") != null) {
                    sources.add(new TimelineSourceView("冻结单价", "¥" + str(d, "unitPrice"), null));
                }
            }
            case "DAMAGED_DISCREPANCY_CREATED" -> {
                quantities.add(q("差异数量", str(d, "quantity"), "个"));
                amount = str(d, "amount");
                amountLabel = "差异金额（待处理）";
                amountBasis = str(d, "quantity") + " 个 × ¥" + str(d, "unitPrice")
                        + "（采购行冻结单价；待处理尚未形成供应商待退）";
                if (str(d, "sourceAcceptanceId") != null) {
                    sources.add(new TimelineSourceView("来源验收", str(d, "sourceAcceptanceId"), null));
                }
                if (str(d, "shipmentBatchId") != null) {
                    sources.add(new TimelineSourceView("批次", str(d, "shipmentBatchId"), null));
                }
            }
            case "SHORT_DISCREPANCY_CREATED" -> {
                quantities.add(q("未发差异数量", str(d, "quantity"), "个"));
                quantities.add(q("未发余量", str(d, "unshippedRemainingAfterQuantity"), "个"));
                quantities.add(q("待处理预占", str(d, "pendingShortReservedAfterQuantity"), "个"));
                amount = str(d, "amount");
                amountLabel = "差异金额（待处理）";
                amountBasis = str(d, "quantity") + " 个 × ¥" + str(d, "unitPrice")
                        + "（采购行冻结单价；待处理尚未形成供应商待退、未取消）";
                sources.add(new TimelineSourceView("处理约束", dash(str(d, "processingConstraintLabel")), null));
            }
            case "DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED" -> {
                quantities.add(q("差异数量", str(d, "quantity"), "个"));
                quantities.add(q("供应商待退数量", str(d, "supplierPendingRefundQuantityAfter"), "个"));
                amount = str(d, "amount");
                amountLabel = "供应商待退增加";
                amountBasis = "差异数量 × 采购行冻结单价（¥" + str(d, "unitPrice") + "）；处理为「退款、不补发」；"
                        + "供应商待退合计 ¥" + str(d, "supplierPendingRefundAfterAmount");
                sources.add(new TimelineSourceView("处理方式", dash(str(d, "processingTypeLabel")), null));
                sources.add(new TimelineSourceView("差异标识", dash(str(d, "discrepancyNo")), null));
            }
            case "WAREHOUSE_LISTING_RECORDED" -> {
                quantities.add(q("本次上架", str(d, "listedQuantity"), "个"));
                quantities.add(q("批次已上架", str(d, "batchListedAfterQuantity"), "个"));
                quantities.add(q("批次待上架", str(d, "batchPendingListingAfterQuantity"), "个"));
                quantities.add(q("全仓可卖", str(d, "sellableAfterQuantity"), "个"));
                sources.add(new TimelineSourceView("上架单", dash(str(d, "listingId")), null));
                if (str(d, "storeRecoveryEventId") != null) {
                    sources.add(new TimelineSourceView("店铺恢复事件",
                            "INVENTORY_RECOVERED #" + str(d, "storeRecoveryEventId"), null));
                }
            }
            case "STORE_INVENTORY_RECOVERED" -> {
                quantities.add(q("恢复前可卖", str(d, "sellableBeforeQuantity"), "个"));
                quantities.add(q("恢复后可卖", str(d, "sellableAfterQuantity"), "个"));
                quantities.add(q("本次上架", str(d, "listedQuantity"), "个"));
                sources.add(new TimelineSourceView("店铺", dash(str(d, "storeName")), null));
                sources.add(new TimelineSourceView("上架单", dash(str(d, "listingId")), null));
                sources.add(new TimelineSourceView("店铺恢复事件",
                        "INVENTORY_RECOVERED #" + dash(str(d, "storeRecoveryEventId")), null));
                sources.add(new TimelineSourceView("状态变化", "断货 → 在售", null));
            }
            case "SUPPLIER_REFUND_ARRIVAL_CONFIRMED" -> {
                quantities.add(q("退款数量", str(d, "refundQuantity"), "个"));
                quantities.add(q("已处理差异", str(d, "processedDiscrepancyCount"), "条"));
                amount = str(d, "amount");
                amountLabel = "退款到账金额（模拟）";
                amountBasis = "结清本单全部供应商待退；金额 = 已处理差异数量 × 采购行冻结单价；"
                        + "模拟财务记录，不代表真实银行流水";
                sources.add(new TimelineSourceView("退款到账记录", dash(str(d, "refundArrivalId")), null));
                sources.add(new TimelineSourceView("模拟标识", "模拟退款到账，不代表真实银行流水", null));
            }
            case "PURCHASE_ORDER_CLOSED" -> {
                quantities.add(q("下单合计", str(d, "totalQuantity"), "个"));
                String satisfied = str(d, "conditionsSatisfied");
                String total = str(d, "conditionsTotal");
                if (satisfied != null && total != null) {
                    quantities.add(q("关闭条件", satisfied + "/" + total, "项"));
                }
                amount = str(d, "totalAmount");
                amountLabel = "采购单冻结总金额";
                amountBasis = "采购单冻结总额；关闭为终态，全部关闭条件满足后由最后一个动作自动触发";
                sources.add(new TimelineSourceView("触发动作", dash(str(d, "triggerAction")), null));
                if (str(d, "closedAt") != null) {
                    sources.add(new TimelineSourceView("关闭时间", str(d, "closedAt"), null));
                }
            }
            case "REPLENISHMENT_OVERRIDE" -> {
                quantities.add(q("原建议", str(d, "originalSuggestion"), "个"));
                quantities.add(q("新数量", str(d, "newQuantity"), "个"));
                sources.add(new TimelineSourceView("覆盖原因", dash(str(d, "reason")), null));
                sources.add(new TimelineSourceView("计算公式", dash(str(d, "formulaExpanded")), null));
            }
            default -> {
                // 权限拒绝与运维导入事件没有业务数量口径；仍保留操作人、角色、时间、对象、摘要与来源。
            }
        }
        return new Derived(List.copyOf(quantities), amount, amountLabel, amountBasis, List.copyOf(sources));
    }

    private static TimelineQuantityView q(String label, Object value, String unit) {
        // 审计明细中的数字/字符串转换为稳定展示值；缺失显示“—”，不推定数字。
        return new TimelineQuantityView(label, value == null ? "—" : String.valueOf(value), unit);
    }

    private static String dash(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    private static String str(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value == null ? null : String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOfMaps(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map<?, ?> entry) {
                items.add((Map<String, Object>) entry);
            }
        }
        return items;
    }

    private static List<String> listOfStrings(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (Object item : raw) {
            if (item != null) {
                items.add(String.valueOf(item));
            }
        }
        return items;
    }

    private static String actionLabel(String action) {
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

    private static String category(String action) {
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

    private static String categoryLabel(String category) {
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

    private static String objectLabel(String objectType) {
        return switch (objectType) {
            case "PURCHASE_ORDER" -> "采购单";
            case "SHIPMENT_BATCH" -> "发货批次";
            case "DISCREPANCY_ITEM" -> "差异事项";
            case "INTERNAL_SKU" -> "内部 SKU";
            case "STORE" -> "模拟店铺";
            case "IMAGE_UPLOAD" -> "以图找货上传";
            case "API_REQUEST" -> "API 请求";
            case "SNAPSHOT" -> "货源快照";
            case "OPS_IMPORT_REQUEST" -> "快照导入请求";
            case "REPLENISHMENT_SUGGESTION" -> "补货建议";
            default -> objectType;
        };
    }

    private static String sourceLabel(String source) {
        if (source == null) {
            return "—";
        }
        if ("SERVER_POLICY".equals(source)) {
            return "服务端策略";
        }
        return DataSourceKinds.label(source);
    }

    private static String drillPath(String action, AuditEventView event, Map<String, Object> details,
                                    String purchaseOrderId, String skuCode) {
        return switch (action) {
            case "AI_IMAGE_SEARCH" -> {
                String topSku = str(details, "topSkuCode");
                yield topSku != null ? "/catalog/skus/" + topSku : "/ai-search";
            }
            case "SOURCE_CONFIRMED", "OFFER_BOUND_TO_SKU" -> "/sourcing?sku="
                    + (skuCode != null ? skuCode : event.objectId());
            case "INTERNAL_SKU_CREATED_FROM_OFFER" -> "/catalog/skus/" + event.objectId();
            case "REPLENISHMENT_OVERRIDE" -> "/replenishment";
            default -> switch (event.objectType()) {
                case "PURCHASE_ORDER" -> "/purchase-orders/" + event.objectId();
                case "SHIPMENT_BATCH" -> purchaseOrderId != null
                        ? "/purchase-orders/" + purchaseOrderId + "#batch-" + event.objectId() : null;
                case "DISCREPANCY_ITEM" -> purchaseOrderId != null
                        ? "/purchase-orders/" + purchaseOrderId + "#discrepancy-" + event.objectId() : null;
                case "STORE" -> "/store";
                case "SNAPSHOT" -> "/sources";
                case "INTERNAL_SKU" -> "/catalog/skus/" + event.objectId();
                default -> null;
            };
        };
    }
}
