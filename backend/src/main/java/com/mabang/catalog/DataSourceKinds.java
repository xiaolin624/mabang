package com.mabang.catalog;

import com.mabang.catalog.CatalogDtos.DataSourceLegendItem;

import java.util.List;

/**
 * 数据来源标识。真实 1688 快照、内部目录主数据、内部模拟数据、模拟平台动作与 AI 建议在界面上稳定区分。
 */
public final class DataSourceKinds {

    public static final String REAL_1688_SNAPSHOT = "REAL_1688_SNAPSHOT";
    public static final String INTERNAL_CATALOG = "INTERNAL_CATALOG";
    public static final String INTERNAL_SIMULATION = "INTERNAL_SIMULATION";
    public static final String SIMULATED_PLATFORM_ACTION = "SIMULATED_PLATFORM_ACTION";
    public static final String AI_SUGGESTION = "AI_SUGGESTION";
    /** 采购人工确认（T3 货源确认/建档与 T5 采购单创建审计；不属于五类数据来源图例，单独作为决策来源标识）。 */
    public static final String PURCHASER_DECISION = "PURCHASER_DECISION";
    /** 服务端按业务事实派生的展示结果（如采购单阶段与独立数量链）；不接受客户端提交。 */
    public static final String SERVER_DERIVED = "SERVER_DERIVED";
    /** 演示/运维导入动作的来源标识（快照刷新审计；不是五个业务角色的流程动作）。 */
    public static final String DEMO_OPERATIONS = "DEMO_OPERATIONS";
    /** 仓库实收动作（T8）：仓库按上下文确认点收，只记录已实收未验收，不代表可卖或已验收成本。 */
    public static final String WAREHOUSE_ACTION = "WAREHOUSE_ACTION";
    /** 仓库验收动作（T9）：仓库对实收批次录入验收合格与残次品，驱动待上架/残次品库存桶与已验收成本。 */
    public static final String WAREHOUSE_ACCEPTANCE_ACTION = "WAREHOUSE_ACCEPTANCE_ACTION";
    /** 仓库上架动作（T10）：仓库把验收合格待上架数量在同一仓库转为可卖库存，驱动店铺可卖与首次恢复事件。 */
    public static final String WAREHOUSE_LISTING_ACTION = "WAREHOUSE_LISTING_ACTION";
    /** 采购差异处理动作（T11）：采购创建未发（SHORT）差异并把 SHORT/DAMAGED 处理为退款、不补发。 */
    public static final String PURCHASER_DISCREPANCY_ACTION = "PURCHASER_DISCREPANCY_ACTION";
    /** 财务退款到账动作（T12）：财务确认本单当前全部供应商待退退款到账，只记录模拟到账事实。 */
    public static final String FINANCE_REFUND_ACTION = "FINANCE_REFUND_ACTION";

    public static final String LABEL_REAL_1688_SNAPSHOT = "真实 1688 快照";
    public static final String LABEL_INTERNAL_CATALOG = "内部目录主数据";

    private DataSourceKinds() {
    }

    public static String label(String key) {
        return switch (key) {
            case REAL_1688_SNAPSHOT -> LABEL_REAL_1688_SNAPSHOT;
            case INTERNAL_CATALOG -> LABEL_INTERNAL_CATALOG;
            case INTERNAL_SIMULATION -> "内部模拟数据";
            case SIMULATED_PLATFORM_ACTION -> "模拟平台动作";
            case AI_SUGGESTION -> "AI 建议";
            case PURCHASER_DECISION -> "采购人工确认";
            case SERVER_DERIVED -> "服务端派生";
            case DEMO_OPERATIONS -> "演示/运维导入";
            case WAREHOUSE_ACTION -> "仓库实收（未验收）";
            case WAREHOUSE_ACCEPTANCE_ACTION -> "仓库验收动作";
            case WAREHOUSE_LISTING_ACTION -> "仓库上架动作";
            case PURCHASER_DISCREPANCY_ACTION -> "采购差异处理动作";
            case FINANCE_REFUND_ACTION -> "财务退款到账动作";
            default -> key;
        };
    }

    public static List<DataSourceLegendItem> legend() {
        return List.of(
                new DataSourceLegendItem(REAL_1688_SNAPSHOT, LABEL_REAL_1688_SNAPSHOT,
                        "2026-12-29 从 1688 公开 SEO 频道页采集的真实货源列表快照；价格与起订量为列表展示口径，未在详情页复核，不等于阶梯价或成交价。"),
                new DataSourceLegendItem(INTERNAL_CATALOG, LABEL_INTERNAL_CATALOG,
                        "本系统维护的内部 SKU 与分类主数据，由真实货源归并整理；不是 1688 平台字段，也不代表真实销量或库存。"),
                new DataSourceLegendItem(INTERNAL_SIMULATION, "内部模拟数据",
                        "用于演示的内部模拟数据（如模拟销量、背景库存、交期与覆盖天数）；不代表 1688 真实数据。"),
                new DataSourceLegendItem(SIMULATED_PLATFORM_ACTION, "模拟平台动作",
                        "系统内的 1688 模拟下单、模拟支付与模拟发货动作，不对应真实交易、真实付款或真实物流。"),
                new DataSourceLegendItem(AI_SUGGESTION, "AI 建议",
                        "AI 给出的候选、相似依据与推荐理由，仅作建议；不会自动创建采购单、修改库存或记账。"));
    }
}
