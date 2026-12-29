package com.mabang.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 准备/启动流程的 AI 索引预热：应用启动完成（Flyway 迁移与演示种子就绪）后，在第一个用户以图找货之前
 * 构建并缓存 119 张已缓存真实货源图的嵌入索引。索引已是最新时幂等复用（只校验哈希，不重复推理）。
 *
 * 真实模型默认开启（mabang.ai.warm-index-on-startup=true），离线同样可用（只读本地 jar 内图片与本地模型）。
 * 确定性测试与浏览器测试 profile 显式关闭，测试仍可通过首次检索按需构建索引。
 * 模型缺失/校验失败时不回退假模型、也不阻断应用启动：状态与检索接口继续返回明确的模型不可用错误。
 */
@Component
public class AiIndexWarmup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AiIndexWarmup.class);

    private final AiProperties properties;
    private final ImageEmbeddingProvider provider;
    private final AiIndexService indexService;

    public AiIndexWarmup(AiProperties properties, ImageEmbeddingProvider provider, AiIndexService indexService) {
        this.properties = properties;
        this.provider = provider;
        this.indexService = indexService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.isWarmIndexOnStartup()) {
            log.info("AI 索引启动预热已关闭（mabang.ai.warm-index-on-startup=false）；保留首次检索按需构建行为。");
            return;
        }
        ModelDescriptor descriptor = provider.descriptor();
        if (!descriptor.available()) {
            log.warn("跳过 AI 索引启动预热：本地 AI 模型不可用（{} — {}）。首次检索将明确返回模型不可用错误。",
                    descriptor.unavailableCode(), descriptor.unavailableMessage());
            return;
        }
        long started = System.nanoTime();
        try {
            AiIndexService.IndexSnapshot snapshot = indexService.ensureIndex(provider);
            long elapsedMs = Math.max(0, (System.nanoTime() - started) / 1_000_000);
            log.info("AI 索引启动预热完成：indexedOffers={}，totalOffers={}，构建耗时 {} ms，cacheHit={}，总耗时 {} ms。",
                    snapshot.state().indexedOffers(), snapshot.state().totalOffers(),
                    snapshot.state().buildMs(), snapshot.cacheHit(), elapsedMs);
        } catch (RuntimeException error) {
            log.error("AI 索引启动预热失败；首次检索将重试并可能明确返回 AI_INDEX_BUILD_FAILED。", error);
        }
    }
}
