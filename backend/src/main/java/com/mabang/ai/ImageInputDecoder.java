package com.mabang.ai;

import com.mabang.common.ApiException;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 上传图片防护：限制字节数、允许的图片格式、解码前检查声明尺寸，避免解压炸弹与大图占满内存。
 * 只按文件内容识别格式，不信任扩展名或客户端 Content-Type。
 */
@Component
public class ImageInputDecoder {

    public static final Set<String> ALLOWED_FORMATS = Set.of("JPEG", "PNG", "WEBP");

    private final AiProperties properties;

    public ImageInputDecoder(AiProperties properties) {
        this.properties = properties;
    }

    public DecodedImage decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw ApiException.input("EMPTY_IMAGE", "上传的图片文件为空，请选择非空图片。");
        }
        if (bytes.length > properties.getMaxUploadBytes()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("limitType", "BYTES");
            details.put("actualBytes", bytes.length);
            details.put("maxBytes", properties.getMaxUploadBytes());
            throw ApiException.input("IMAGE_TOO_LARGE",
                    "图片超过大小上限 " + properties.getMaxUploadBytes() + " 字节，请压缩后重试。", details);
        }

        String sha256 = Hashing.sha256Hex(bytes);
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw ApiException.input("INVALID_IMAGE",
                        "无法识别该图片：文件内容不是有效的图片或已损坏。未返回任何候选。");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                String format = normalizeFormat(reader.getFormatName());
                if (!ALLOWED_FORMATS.contains(format)) {
                    Map<String, Object> details = new LinkedHashMap<>();
                    details.put("format", format);
                    details.put("allowedFormats", ALLOWED_FORMATS);
                    throw ApiException.input("UNSUPPORTED_IMAGE_FORMAT",
                            "仅支持 JPEG、PNG、WebP 格式的图片，当前格式：" + format + "。", details);
                }
                int width;
                int height;
                try {
                    width = reader.getWidth(0);
                    height = reader.getHeight(0);
                } catch (Exception error) {
                    throw ApiException.input("INVALID_IMAGE",
                            "无法读取该图片：文件内容不是有效的图片或已损坏。未返回任何候选。");
                }
                if (width <= 0 || height <= 0) {
                    throw ApiException.input("INVALID_IMAGE",
                            "无法读取该图片：文件内容不是有效的图片或已损坏。未返回任何候选。");
                }
                long pixels = (long) width * height;
                if (width > properties.getMaxImageDimension() || height > properties.getMaxImageDimension()
                        || pixels > properties.getMaxImagePixels()) {
                    Map<String, Object> details = new LinkedHashMap<>();
                    details.put("limitType", "DIMENSIONS");
                    details.put("width", width);
                    details.put("height", height);
                    details.put("maxDimension", properties.getMaxImageDimension());
                    details.put("maxPixels", properties.getMaxImagePixels());
                    throw ApiException.input("IMAGE_TOO_LARGE",
                            "图片尺寸过大（" + width + "×" + height + "），单边不得超过 "
                                    + properties.getMaxImageDimension() + " 像素且总像素不得超过 "
                                    + properties.getMaxImagePixels() + "；未解码图片，也未返回任何候选。", details);
                }
                BufferedImage image;
                try {
                    image = reader.read(0);
                } catch (Exception error) {
                    throw ApiException.input("INVALID_IMAGE",
                            "无法读取该图片：文件内容不是有效的图片或已损坏。未返回任何候选。");
                }
                if (image == null) {
                    throw ApiException.input("INVALID_IMAGE",
                            "无法识别该图片：文件内容不是有效的图片或已损坏。未返回任何候选。");
                }
                return new DecodedImage(bytes, sha256, width, height, format, image);
            } finally {
                reader.dispose();
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception error) {
            throw ApiException.input("INVALID_IMAGE",
                    "无法读取该图片：文件内容不是有效的图片或已损坏。未返回任何候选。");
        }
    }

    private static String normalizeFormat(String formatName) {
        if (formatName == null) {
            return "UNKNOWN";
        }
        String format = formatName.trim().toUpperCase(Locale.ROOT);
        if ("JPG".equals(format)) {
            return "JPEG";
        }
        return format;
    }
}
