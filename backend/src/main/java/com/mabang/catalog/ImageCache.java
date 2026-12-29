package com.mabang.catalog;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地商品图缓存探测：只认已下载并打包进静态资源的真实图片文件。
 * 缺失时返回 false，由接口与界面明确标注“图片未缓存”，不使用替代图。
 */
@Component
public class ImageCache {

    private final Map<String, Boolean> availability = new ConcurrentHashMap<>();

    public boolean isCached(String offerId) {
        return availability.computeIfAbsent(offerId,
                id -> new ClassPathResource("static/images/1688/" + id + ".jpg").exists());
    }

    public String imagePath(String offerId) {
        return "/images/1688/" + offerId + ".jpg";
    }
}
