package com.mabang;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T4：店铺只读页的初始断货事实——主杯子的真实商品图、模拟销量历史、已断货 2 天与可卖库存 0。
 */
class StoreSimulationApiTest extends ApiTestSupport {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    void store_overview_shows_main_cup_real_image_simulated_sales_two_day_stockout_and_zero_sellable_stock() {
        ResponseEntity<String> response = get("/api/store/overview", "op-store");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);

        JsonNode store = body.path("store");
        assertThat(store.path("storeId").asText()).isEqualTo("STORE-0001");
        assertThat(store.path("name").asText()).isEqualTo("马帮模拟店铺");
        assertThat(store.path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
        assertThat(store.path("dataSourceLabel").asText()).isEqualTo("内部模拟数据");

        LocalDate today = LocalDate.now(SHANGHAI);
        assertThat(body.path("asOfDate").asText()).isEqualTo(today.toString());
        assertThat(body.path("timeZone").asText()).isEqualTo("Asia/Shanghai");

        JsonNode product = body.path("product");
        assertThat(product.path("skuCode").asText()).isEqualTo("SKU-0001");
        assertThat(product.path("skuName").asText()).contains("316 不锈钢卡通吸管保温杯");
        assertThat(product.path("isMainSku").asBoolean()).isTrue();
        assertThat(product.path("primaryOfferId").asText()).isEqualTo("962583634459");
        assertThat(product.path("imagePath").asText()).isEqualTo("/images/1688/962583634459.jpg");
        assertThat(product.path("imageCached").asBoolean()).isTrue();
        assertThat(product.path("dataSource").asText()).isEqualTo("REAL_1688_SNAPSHOT");
        assertThat(product.path("dataSourceLabel").asText()).isEqualTo("真实 1688 快照");
        assertThat(product.path("sourceUrl").asText()).startsWith("https://detail.1688.com/offer/962583634459");
        assertThat(product.path("supplierName").asText()).isEqualTo("永康市璟航工贸有限公司");
        assertThat(product.path("imageNote").asText()).contains("真实商品图").contains("未使用替代图");

        JsonNode inventory = body.path("inventory");
        assertThat(inventory.path("sellableStock").asInt()).isZero();
        assertThat(inventory.path("status").asText()).isEqualTo("OUT_OF_STOCK");
        assertThat(inventory.path("statusLabel").asText()).isEqualTo("断货");
        assertThat(inventory.path("outOfStockDays").asInt()).isEqualTo(2);
        assertThat(inventory.path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
        assertThat(inventory.path("dataSourceLabel").asText()).isEqualTo("内部模拟数据");
        assertThat(inventory.path("statusNote").asText()).contains("全仓可卖库存");
        JsonNode warehouses = inventory.path("warehouses");
        assertThat(warehouses).hasSize(2);
        assertThat(warehouses.get(0).path("warehouseId").asText()).isEqualTo("WH-SZ");
        assertThat(warehouses.get(0).path("warehouseName").asText()).isEqualTo("深圳仓");
        assertThat(warehouses.get(0).path("sellableQuantity").asInt()).isZero();
        assertThat(warehouses.get(1).path("warehouseId").asText()).isEqualTo("WH-YW");
        assertThat(warehouses.get(1).path("warehouseName").asText()).isEqualTo("义乌仓");
        assertThat(warehouses.get(1).path("sellableQuantity").asInt()).isZero();

        JsonNode sales = body.path("sales");
        assertThat(sales.path("windowDays").asInt()).isEqualTo(7);
        assertThat(sales.path("completeDaysOnly").asBoolean()).isTrue();
        assertThat(sales.path("timeZone").asText()).isEqualTo("Asia/Shanghai");
        assertThat(sales.path("fromDate").asText()).isEqualTo(today.minusDays(7).toString());
        assertThat(sales.path("toDate").asText()).isEqualTo(today.minusDays(1).toString());
        assertThat(sales.path("total").asInt()).isEqualTo(35);
        assertThat(sales.path("averageDailySales").asText()).isEqualTo("5.00");
        assertThat(sales.path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
        assertThat(sales.path("dataSourceLabel").asText()).isEqualTo("内部模拟数据");
        assertThat(sales.path("note").asText()).contains("模拟销量").contains("不排除断货日");

        JsonNode history = sales.path("history");
        assertThat(history).hasSize(7);
        int[] expected = {7, 7, 7, 7, 7, 0, 0};
        for (int i = 0; i < expected.length; i += 1) {
            JsonNode day = history.get(i);
            assertThat(day.path("date").asText())
                    .as("第 %d 天日期应为最近 7 个完整日之一", i + 1)
                    .isEqualTo(today.minusDays(7 - i).toString());
            assertThat(day.path("dayOffset").asInt()).isEqualTo(7 - i);
            assertThat(day.path("quantity").asInt()).isEqualTo(expected[i]);
            assertThat(day.path("dataSource").asText()).isEqualTo("INTERNAL_SIMULATION");
            assertThat(day.path("dataSourceLabel").asText()).isEqualTo("内部模拟数据");
        }

        assertThat(body.path("recoveryEvents")).isEmpty();
        assertThat(body.path("dataSourceLegend")).hasSize(5);
        boolean hasSimulationLegend = false;
        for (JsonNode item : body.path("dataSourceLegend")) {
            if ("INTERNAL_SIMULATION".equals(item.path("key").asText())) {
                hasSimulationLegend = true;
                assertThat(item.path("label").asText()).isEqualTo("内部模拟数据");
                assertThat(item.path("description").asText()).contains("不代表 1688 真实数据");
            }
        }
        assertThat(hasSimulationLegend).isTrue();
    }

    @Test
    void store_overview_is_read_only_and_available_to_all_five_demo_roles() {
        for (String operator : List.of("op-owner", "op-purchaser", "op-warehouse", "op-finance", "op-store")) {
            ResponseEntity<String> response = get("/api/store/overview", operator);
            assertThat(response.getStatusCode()).as("角色 %s 只读查看店铺页", operator)
                    .isEqualTo(HttpStatus.OK);
            assertThat(json(response).path("inventory").path("sellableStock").asInt()).isZero();
        }
    }
}
