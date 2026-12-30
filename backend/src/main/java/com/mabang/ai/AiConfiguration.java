package com.mabang.ai;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;

/**
 * 本地 AI 提供方选择：生产/演示默认 chinese-clip；业务测试与浏览器测试显式使用 deterministic。
 * 不做“模型不可用就静默回退到替身”的行为。
 */
@Configuration
public class AiConfiguration {

    @Bean
    public ImageEmbeddingProvider imageEmbeddingProvider(AiProperties properties) {
        String provider = properties.getProvider() == null ? "" : properties.getProvider().trim().toLowerCase(Locale.ROOT);
        return switch (provider) {
            case "deterministic" -> new DeterministicEmbeddingProvider();
            case "chinese-clip" -> new ChineseClipEmbeddingProvider(properties);
            default -> throw new IllegalStateException(
                    "不支持的本地 AI 模型提供方：" + properties.getProvider()
                            + "。可选值：chinese-clip（真实本地模型）或 deterministic（仅测试替身）。");
        };
    }
}
