package com.mabang.store;

import com.mabang.catalog.CatalogDtos.OfferView;
import com.mabang.catalog.CatalogRepository;
import com.mabang.catalog.DataSourceKinds;
import com.mabang.common.DemoClock;
import com.mabang.common.TimeSupport;
import com.mabang.store.StoreDtos.ProductView;
import com.mabang.store.StoreDtos.SalesDayView;
import com.mabang.store.StoreDtos.SalesHistoryView;
import com.mabang.store.StoreDtos.StoreEventView;
import com.mabang.store.StoreDtos.StoreInfoView;
import com.mabang.store.StoreDtos.StoreInventoryView;
import com.mabang.store.StoreDtos.StoreOverviewView;
import com.mabang.store.StoreDtos.WarehouseStockView;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模拟店铺只读用例：主推杯子的真实商品图与来源、模拟销量历史、由全仓可卖库存派生的可售状态。
 * 店铺不占用、不扣减库存，也不模拟下单、拣货或发运。
 */
@Service
public class StoreService {

    public static final String TIME_ZONE = "Asia/Shanghai";
    public static final String STATUS_OUT_OF_STOCK = "OUT_OF_STOCK";
    public static final String STATUS_ON_SALE = "ON_SALE";
    public static final int SALES_WINDOW_DAYS = 7;

    public static final String STORE_DESCRIPTION =
            "一个模拟店铺，仅展示主推杯子与由全仓可卖库存派生的可售状态；不下单、不占用库存、不拣货、不发运。";
    public static final String STATUS_NOTE =
            "可售状态由全仓可卖库存派生：全仓可卖库存为 0 时为断货，首次大于 0 时变为在售并记录店铺库存恢复事件。";
    public static final String OUT_OF_STOCK_NOTE =
            "断货天数按可卖库存为 0 时最近连续 0 销量的完整日计算；可卖库存大于 0 时为 0。";

    private final StoreRepository storeRepository;
    private final CatalogRepository catalogRepository;
    private final DemoClock clock;

    public StoreService(StoreRepository storeRepository, CatalogRepository catalogRepository, DemoClock clock) {
        this.storeRepository = storeRepository;
        this.catalogRepository = catalogRepository;
        this.clock = clock;
    }

    public StoreOverviewView overview() {
        StoreRepository.StoreRow storeRow = storeRepository.findPrimaryStore()
                .orElseThrow(() -> new IllegalStateException("缺少模拟店铺种子数据"));
        String mainSkuCode = storeRow.mainSkuCode();

        ProductView product = productView(mainSkuCode);
        SalesHistoryView sales = salesHistory(mainSkuCode, SALES_WINDOW_DAYS);
        int sellable = storeRepository.sumSellable(mainSkuCode);
        List<WarehouseStockView> warehouses = storeRepository.findWarehouses().stream()
                .map(warehouse -> new WarehouseStockView(
                        warehouse.warehouseId(),
                        warehouse.name(),
                        storeRepository.sumSellableByWarehouse(mainSkuCode, warehouse.warehouseId())))
                .toList();
        boolean onSale = sellable > 0;
        StoreInventoryView inventory = new StoreInventoryView(
                sellable,
                onSale ? STATUS_ON_SALE : STATUS_OUT_OF_STOCK,
                onSale ? "在售" : "断货",
                onSale ? 0 : trailingZeroSalesDays(sales.history()),
                warehouses,
                DataSourceKinds.INTERNAL_SIMULATION,
                DataSourceKinds.label(DataSourceKinds.INTERNAL_SIMULATION),
                STATUS_NOTE,
                OUT_OF_STOCK_NOTE);

        List<StoreEventView> events = storeRepository.findRecoveryEvents(storeRow.storeId(), mainSkuCode).stream()
                .map(event -> new StoreEventView(
                        event.eventId(),
                        event.eventType(),
                        "库存恢复",
                        TimeSupport.format(event.occurredAt()
                                .atZoneSameInstant(TimeSupport.SHANGHAI)
                                .toOffsetDateTime()),
                        event.sellableQuantity(),
                        event.source(),
                        event.dataSource(),
                        DataSourceKinds.label(event.dataSource()),
                        event.note()))
                .toList();

        StoreInfoView store = new StoreInfoView(
                storeRow.storeId(),
                storeRow.name(),
                STORE_DESCRIPTION,
                storeRow.dataSource(),
                DataSourceKinds.label(storeRow.dataSource()));

        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("store", "首版只有一个模拟店铺，只读展示主推杯子；不下单、不占用库存、不拣货、不发运。");
        notes.put("stock", "可卖库存只统计全仓 SELLABLE 库存桶；在途、仓库实收、验收合格待上架与残次品均不计入。");
        notes.put("sales", "模拟销量是内部演示数据，不是 1688 平台字段；最近 7 个完整日按 Asia/Shanghai 当日动态解析，不排除断货日。");
        notes.put("product", "商品标题、主货源图片与来源来自真实 1688 快照；内部 SKU 与分类是内部目录主数据。");

        return new StoreOverviewView(
                store,
                clock.today().toString(),
                TIME_ZONE,
                product,
                inventory,
                sales,
                events,
                DataSourceKinds.legend(),
                notes);
    }

    /** 主推商品视图：真实商品图与来源证据来自主货源的本地 1688 快照缓存。 */
    public ProductView productView(String skuCode) {
        CatalogRepository.SkuRow sku = catalogRepository.findSkuByCode(skuCode);
        if (sku == null) {
            throw new IllegalStateException("缺少内部 SKU 种子数据：" + skuCode);
        }
        List<OfferView> offers = catalogRepository.findOffersBySku(skuCode);
        OfferView primary = offers.stream()
                .filter(offer -> offer.offerId().equals(sku.primaryOfferId()))
                .findFirst()
                .orElseGet(() -> offers.stream()
                        .filter(OfferView::bindingPrimary)
                        .findFirst()
                        .orElse(offers.isEmpty() ? null : offers.get(0)));
        if (primary == null) {
            throw new IllegalStateException("内部 SKU 缺少主货源种子数据：" + skuCode);
        }
        String imageNote = primary.imageCached()
                ? "主货源真实商品图来自本地缓存的 1688 货源快照；未使用替代图。"
                : "主货源真实图片未缓存，未使用替代图冒充真实图片。";
        return new ProductView(
                sku.skuCode(),
                sku.name(),
                sku.isMainSku(),
                primary.offerId(),
                primary.title(),
                primary.imagePath(),
                primary.imageCached(),
                primary.sourceImageUrl(),
                primary.url(),
                primary.supplier().name(),
                primary.dataSource(),
                primary.dataSourceLabel(),
                imageNote);
    }

    /** 全仓可卖库存：只统计 SELLABLE 库存桶；供店铺状态与补货公式共用。 */
    public int sellableStock(String skuCode) {
        return storeRepository.sumSellable(skuCode);
    }

    /**
     * 模拟销量历史：day_offset 在读取时按 DemoClock 解析为最近 N 个完整日（不含当日）。
     * 日均销量 = 窗口内总销量 ÷ 窗口天数，不排除断货日。
     */
    public SalesHistoryView salesHistory(String skuCode, int windowDays) {
        List<StoreRepository.SalesRow> rows = storeRepository.findSalesPattern(skuCode, windowDays);
        if (rows.size() != windowDays) {
            throw new IllegalStateException("内部 SKU " + skuCode + " 的模拟销量完整日不足 " + windowDays + " 天");
        }
        LocalDate today = clock.today();
        List<SalesDayView> history = rows.stream()
                .map(row -> new SalesDayView(
                        today.minusDays(row.dayOffset()).toString(),
                        row.dayOffset(),
                        row.quantity(),
                        DataSourceKinds.INTERNAL_SIMULATION,
                        DataSourceKinds.label(DataSourceKinds.INTERNAL_SIMULATION)))
                .toList();
        int total = history.stream().mapToInt(SalesDayView::quantity).sum();
        String average = BigDecimal.valueOf(total)
                .divide(BigDecimal.valueOf(windowDays), 2, RoundingMode.HALF_UP)
                .toPlainString();
        String note = "内部模拟销量：最近 " + windowDays + " 个完整日（不含当日）按 Asia/Shanghai 动态解析，"
                + "不排除断货日；" + windowDays + " 天总销量 " + total + "，日均销量 " + average + "。";
        return new SalesHistoryView(
                windowDays,
                today.minusDays(windowDays).toString(),
                today.minusDays(1).toString(),
                true,
                TIME_ZONE,
                total,
                average,
                history,
                DataSourceKinds.INTERNAL_SIMULATION,
                DataSourceKinds.label(DataSourceKinds.INTERNAL_SIMULATION),
                note);
    }

    private static int trailingZeroSalesDays(List<SalesDayView> historyOldestFirst) {
        int count = 0;
        for (int index = historyOldestFirst.size() - 1; index >= 0; index -= 1) {
            if (historyOldestFirst.get(index).quantity() == 0) {
                count += 1;
            } else {
                break;
            }
        }
        return count;
    }
}
