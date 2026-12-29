package com.mabang.sourcing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * T3 供应商推荐权重配置。默认偏向价格、交期与历史质量；可通过
 * mabang.sourcing.weights.*（或环境变量）覆盖，请求级参数只影响当次建议排序。
 */
@Component
@ConfigurationProperties(prefix = "mabang.sourcing")
public class SourcingProperties {

    private Weights weights = new Weights();

    public Weights getWeights() {
        return weights;
    }

    public void setWeights(Weights weights) {
        this.weights = weights;
    }

    public static class Weights {
        private int price = 40;
        private int leadTime = 25;
        private int quality = 25;
        private int platformYears = 10;

        public int getPrice() {
            return price;
        }

        public void setPrice(int price) {
            this.price = price;
        }

        public int getLeadTime() {
            return leadTime;
        }

        public void setLeadTime(int leadTime) {
            this.leadTime = leadTime;
        }

        public int getQuality() {
            return quality;
        }

        public void setQuality(int quality) {
            this.quality = quality;
        }

        public int getPlatformYears() {
            return platformYears;
        }

        public void setPlatformYears(int platformYears) {
            this.platformYears = platformYears;
        }
    }
}
