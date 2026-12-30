package com.mabang.ai;

import java.awt.image.BufferedImage;

/**
 * 本地图片嵌入提供方：查询图与索引货源图各做一次嵌入；真实模型与确定性测试替身实现同一契约。
 */
public interface ImageEmbeddingProvider extends AutoCloseable {

    ModelDescriptor descriptor();

    /** 嵌入用户上传的查询图（每次查询一次）。 */
    float[] embedQuery(BufferedImage image, String imageSha256) throws Exception;

    /** 嵌入本地缓存的 1688 货源图（只在建索引时调用）。 */
    float[] embedOffer(String offerId, BufferedImage image, String imageSha256) throws Exception;

    @Override
    default void close() {
    }
}
