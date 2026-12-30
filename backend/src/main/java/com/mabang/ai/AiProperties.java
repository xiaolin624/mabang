package com.mabang.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 本地 AI 以图找货配置。模型权重不进仓库；路径、阈值与线程数均可通过环境变量覆盖。
 */
@Component
@ConfigurationProperties(prefix = "mabang.ai")
public class AiProperties {

    private String provider = "chinese-clip";
    private String modelDir = "./models/chinese-clip-vit-base-patch16";
    private double threshold = 0.90;
    private int topK = 5;
    private int threads = 4;
    private long maxUploadBytes = 10L * 1024 * 1024;
    private int maxImageDimension = 8192;
    private long maxImagePixels = 24_000_000L;
    private int phashNearDuplicateMaxDistance = 10;
    private boolean warmIndexOnStartup = true;

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getModelDir() {
        return modelDir;
    }

    public void setModelDir(String modelDir) {
        this.modelDir = modelDir;
    }

    public double getThreshold() {
        return threshold;
    }

    public void setThreshold(double threshold) {
        this.threshold = threshold;
    }

    public int getTopK() {
        return topK;
    }

    public void setTopK(int topK) {
        this.topK = topK;
    }

    /** 规格要求最多返回 Top-5；配置越界时夹到 1..5，避免一次返回过多候选。 */
    public int effectiveTopK() {
        return Math.max(1, Math.min(5, topK));
    }

    public int getThreads() {
        return threads;
    }

    public void setThreads(int threads) {
        this.threads = threads;
    }

    public long getMaxUploadBytes() {
        return maxUploadBytes;
    }

    public void setMaxUploadBytes(long maxUploadBytes) {
        this.maxUploadBytes = maxUploadBytes;
    }

    public int getMaxImageDimension() {
        return maxImageDimension;
    }

    public void setMaxImageDimension(int maxImageDimension) {
        this.maxImageDimension = maxImageDimension;
    }

    public long getMaxImagePixels() {
        return maxImagePixels;
    }

    public void setMaxImagePixels(long maxImagePixels) {
        this.maxImagePixels = maxImagePixels;
    }

    public int getPhashNearDuplicateMaxDistance() {
        return phashNearDuplicateMaxDistance;
    }

    public void setPhashNearDuplicateMaxDistance(int phashNearDuplicateMaxDistance) {
        this.phashNearDuplicateMaxDistance = phashNearDuplicateMaxDistance;
    }

    /**
     * 是否在应用启动（准备/起始流程完成时）预热并缓存 119 张真实源图的嵌入索引。
     * 演示/真实模型默认开启，使第一个用户以图找货之前索引已经就绪；确定性测试与浏览器测试显式关闭，
     * 避免在每个测试上下文重复构建索引。关闭后仍保留首次检索按需构建的兼容行为。
     */
    public boolean isWarmIndexOnStartup() {
        return warmIndexOnStartup;
    }

    public void setWarmIndexOnStartup(boolean warmIndexOnStartup) {
        this.warmIndexOnStartup = warmIndexOnStartup;
    }

    public int effectiveThreads() {
        return Math.max(1, Math.min(16, threads));
    }
}
