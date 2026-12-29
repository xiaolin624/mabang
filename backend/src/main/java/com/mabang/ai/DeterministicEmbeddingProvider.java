package com.mabang.ai;

import org.springframework.core.io.ClassPathResource;

import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 业务 API 与浏览器测试专用的确定性 AI 替身：不加载任何真实模型，只提供固定图片向量。
 * 真实模型质量验证单独使用 Chinese-CLIP 运行，不能把本替身当作质量结论。
 */
public class DeterministicEmbeddingProvider implements ImageEmbeddingProvider {

    public static final String PROVIDER = "DETERMINISTIC_STANDIN";
    public static final int DIMENSION = 16;
    private static final String PREPROCESS_VERSION = "deterministic-standin-v1";

    /**
     * 真实主杯图在 data/ai-eval/queries/ 下的四个派生查询图（中心裁剪、压缩、轻微旋转、亮度变化）
     * 的 SHA-256。它们与主图原图一起构成主 SKU 的正向查询集合；仅测试/浏览器使用的确定性替身
     * 需要让 T15 浏览器主线能够上传真实杯子的派生照片并得到稳定的主 SKU/主货源候选。
     * 真实模型质量仍由 scripts/ai-quality-eval.mjs 单独评测，不使用本替身。
     */
    private static final Set<String> MAIN_SKU_QUERY_SHA256 = Set.of(
            "75395f4ce277fb019a94b2db3d9885272b05d68c07d87a4137ed41a6ec762397", // pos-crop
            "607db17ae9b03f782728b06781bb47670feb135c857a9251f8955dec02cc5370", // pos-compress
            "2775d1bd915f5eed9b075dd04162472b3e4905b2b5b1189aa4a7590c69908f26", // pos-rotate
            "11d114a6e2b5e942ece2f303091643c72529abb2969563788887e71ad3226f6d"  // pos-bright
    );

    private static final Map<String, Double> MAIN_OFFER_SCORES = new LinkedHashMap<>();

    static {
        MAIN_OFFER_SCORES.put("962583634459", 1.00);
        MAIN_OFFER_SCORES.put("1055156460227", 0.96);
        MAIN_OFFER_SCORES.put("1080236710938", 0.93);
        MAIN_OFFER_SCORES.put("1091495901844", 0.91);
    }

    private final String mainImageSha256;

    public DeterministicEmbeddingProvider() {
        String sha = null;
        try {
            ClassPathResource resource = new ClassPathResource("static/images/1688/962583634459.jpg");
            if (resource.exists()) {
                sha = Hashing.sha256Hex(resource.getInputStream().readAllBytes());
            }
        } catch (Exception ignored) {
            sha = null;
        }
        this.mainImageSha256 = sha;
    }

    @Override
    public ModelDescriptor descriptor() {
        return new ModelDescriptor(
                PROVIDER,
                "确定性测试替身（固定图片向量，仅测试/浏览器验证）",
                true,
                null,
                null,
                "mabang-deterministic-standin",
                "v1",
                "not-a-real-model-standin",
                "测试替身，仅用于验证接口契约，不包含真实模型权重",
                "通过固定向量与真实商品图 pHash 验证接口契约；不代表真实模型识别质量。",
                DIMENSION,
                PREPROCESS_VERSION,
                "JVM in-process deterministic stand-in",
                System.getProperty("java.version"),
                null,
                false);
    }

    @Override
    public float[] embedQuery(BufferedImage image, String imageSha256) {
        float[] vector = new float[DIMENSION];
        if ((mainImageSha256 != null && mainImageSha256.equals(imageSha256))
                || MAIN_SKU_QUERY_SHA256.contains(imageSha256)) {
            // 主杯子主图及其已记录的派生查询图：固定指向 e0，
            // 使主 SKU 的主货源为 1.0、其他同 SKU 货源 0.91–0.96。
            vector[0] = 1.0f;
        } else {
            // 其他任何有效图片：固定低相似向量，所有候选都低于 0.90 阈值，用于验证“未可靠匹配”。
            double length = norm(0.10, 0.99);
            vector[0] = (float) (0.10 / length);
            vector[1] = (float) (0.99 / length);
        }
        return vector;
    }

    @Override
    public float[] embedOffer(String offerId, BufferedImage image, String imageSha256) {
        float[] vector = new float[DIMENSION];
        Double mainScore = MAIN_OFFER_SCORES.get(offerId);
        if (mainScore != null) {
            vector[0] = mainScore.floatValue();
            vector[1] = (float) Math.sqrt(Math.max(0.0, 1.0 - mainScore * mainScore));
        } else {
            // 其他货源：首分量 0.10–0.50，与低相似查询向量的内积远低于阈值。
            float a = (float) (0.10 + (Math.floorMod(offerId.hashCode(), 41)) / 100.0);
            vector[0] = a;
            vector[2] = (float) Math.sqrt(Math.max(0.0, 1.0 - a * a));
        }
        return vector;
    }

    private static double norm(double a, double b) {
        return Math.sqrt(a * a + b * b);
    }
}
