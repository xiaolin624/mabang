package com.mabang.ai;

import java.awt.image.BufferedImage;

/** 已通过格式、大小与尺寸防护校验并解码的图片。 */
public record DecodedImage(byte[] bytes, String sha256, int width, int height, String format,
                           BufferedImage image) {
}
