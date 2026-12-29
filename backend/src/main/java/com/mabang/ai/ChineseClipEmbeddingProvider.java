package com.mabang.ai;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/**
 * Chinese-CLIP ViT-B/16 量化 ONNX 的本地 CPU 推理实现（ONNX Runtime Java 1.20.0）。
 * 权重在启动时逐文件校验大小与 SHA-256；校验失败或不支持加载时明确标记不可用，不加载模型、不回退到假向量。
 */
public class ChineseClipEmbeddingProvider implements ImageEmbeddingProvider {

    private static final Logger log = LoggerFactory.getLogger(ChineseClipEmbeddingProvider.class);
    public static final String PROVIDER = "CHINESE_CLIP";
    public static final String MANIFEST_RESOURCE = "ai/chinese-clip-vit-base-patch16.manifest.json";
    public static final int SIZE = 224;
    public static final int DIMENSION = 512;
    private static final long[] DUMMY_IDS = {0L, 2L};
    private static final float[] MEAN = {0.48145466f, 0.4578275f, 0.40821073f};
    private static final float[] STD = {0.26862954f, 0.26130258f, 0.27577711f};

    private final OrtEnvironment environment;
    private final OrtSession session;
    private final ModelDescriptor descriptor;

    public ChineseClipEmbeddingProvider(AiProperties properties) {
        ObjectMapper objectMapper = new ObjectMapper();
        Path modelDir = Path.of(properties.getModelDir()).toAbsolutePath().normalize();
        String providerLabel = "Chinese-CLIP ViT-B/16 量化 ONNX（本地 CPU）";
        String modelId = "Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx)";
        String revision = "f26904860903e70e050b8f48255e5f48401816e9";
        String modelSha256 = null;
        String license = "上游代码 MIT；HF 模型卡与 Xenova 转换卡未显式声明权重许可证";
        String licenseNote = "权重不随仓库分发；对外分发前需与上游确认许可证。";
        String preprocessVersion = "chinese-clip-v1-direct224-rgb-white-bicubic-clip-mean-std";
        String runtime = "ONNX Runtime Java (CPU)";
        String runtimeVersion = "1.20.0";
        int dimension = DIMENSION;
        String failureCode = null;
        String failureMessage = null;
        OrtEnvironment env = null;
        OrtSession ortSession = null;

        try (InputStream manifestStream = new ClassPathResource(MANIFEST_RESOURCE).getInputStream()) {
            JsonNode manifest = objectMapper.readTree(manifestStream);
            providerLabel = manifest.path("providerLabel").asText(providerLabel);
            modelId = manifest.path("modelId").asText(modelId);
            revision = manifest.path("sourceRevision").asText(revision);
            license = manifest.path("license").asText(license);
            licenseNote = manifest.path("licenseNote").asText(licenseNote);
            preprocessVersion = manifest.path("preprocessVersion").asText(preprocessVersion);
            runtime = manifest.path("runtime").asText(runtime);
            runtimeVersion = manifest.path("runtimeVersion").asText(runtimeVersion);
            dimension = manifest.path("dimension").asInt(dimension);
            JsonNode files = manifest.path("files");
            if (!files.isArray() || files.isEmpty()) {
                throw new IllegalStateException("模型清单缺少文件列表");
            }
            for (JsonNode file : files) {
                String relative = file.path("path").asText("");
                long expectedBytes = file.path("bytes").asLong(-1);
                String expectedSha = file.path("sha256").asText("");
                Path resolved = modelDir.resolve(relative).normalize();
                if (relative.isBlank() || !resolved.startsWith(modelDir)) {
                    throw new IllegalStateException("模型清单包含非法文件路径");
                }
                if (!Files.isRegularFile(resolved)) {
                    failureCode = "AI_MODEL_UNAVAILABLE";
                    failureMessage = "本地 AI 模型不可用：模型目录或文件缺失（" + relative
                            + "）。请运行 npm run prepare:ai-model 下载并校验固定版本模型，或设置 MABANG_AI_MODEL_DIR。"
                            + "未加载模型，也未返回任何候选。";
                    break;
                }
                long actualBytes = Files.size(resolved);
                if (expectedBytes != actualBytes) {
                    failureCode = "AI_MODEL_INTEGRITY_FAILED";
                    failureMessage = "本地 AI 模型校验失败：文件 " + relative + " 大小与固定清单不一致（期望 "
                            + expectedBytes + " 字节，实际 " + actualBytes + " 字节）。未加载模型，也未返回任何候选；"
                            + "请重新运行 npm run prepare:ai-model 校验/重建缓存。";
                    break;
                }
                String actualSha = sha256(resolved);
                if (!actualSha.equalsIgnoreCase(expectedSha)) {
                    failureCode = "AI_MODEL_INTEGRITY_FAILED";
                    failureMessage = "本地 AI 模型校验失败：文件 " + relative + " 的 SHA-256 与固定清单不一致。"
                            + "未加载模型，也未返回任何候选；请重新运行 npm run prepare:ai-model 校验/重建缓存。";
                    break;
                }
                if ("model_quantized.onnx".equals(relative)) {
                    modelSha256 = actualSha;
                }
            }
            if (failureCode == null) {
                env = OrtEnvironment.getEnvironment();
                try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
                    options.setIntraOpNumThreads(properties.effectiveThreads());
                    options.setInterOpNumThreads(1);
                    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
                    // 显式只启用 CPU 执行提供方；不注册 CUDA/DirectML 等 GPU 提供方。
                    options.addCPU(true);
                    ortSession = env.createSession(modelDir.resolve("model_quantized.onnx").toString(), options);
                }
            }
        } catch (Exception | LinkageError error) {
            log.error("本地 AI 模型校验/加载失败：modelDir={}", modelDir, error);
            failureCode = "AI_MODEL_UNAVAILABLE";
            failureMessage = "本地 AI 模型不可用：模型校验或 ONNX Runtime CPU 加载失败。"
                    + "未加载模型，也未返回任何候选；请确认使用固定版本 ONNX Runtime 1.20.0 与有效的本地模型缓存"
                    + "（npm run prepare:ai-model），并通过 GET /api/ai/status 查看模型状态。";
        }

        this.environment = env;
        this.session = ortSession;
        this.descriptor = new ModelDescriptor(
                PROVIDER,
                providerLabel,
                failureCode == null,
                failureCode,
                failureMessage,
                modelId,
                revision,
                modelSha256,
                license,
                licenseNote,
                dimension,
                preprocessVersion,
                runtime,
                runtimeVersion,
                modelDir.toString(),
                false);
    }

    @Override
    public ModelDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public float[] embedQuery(BufferedImage image, String imageSha256) throws Exception {
        return embed(image);
    }

    @Override
    public float[] embedOffer(String offerId, BufferedImage image, String imageSha256) throws Exception {
        return embed(image);
    }

    /**
     * 严格按 Chinese-CLIP preprocessor_config：直接 bicubic 缩放到 224×224（不 center-crop）、
     * 透明图铺白底、RGB、rescale 1/255、CLIP mean/std、NCHW float32。
     */
    static float[] preprocess(BufferedImage source) {
        if (source == null) {
            throw new IllegalArgumentException("image must not be null");
        }
        BufferedImage resized = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = resized.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, SIZE, SIZE);
            graphics.drawImage(source, 0, 0, SIZE, SIZE, null);
        } finally {
            graphics.dispose();
        }
        int[] pixels = resized.getRGB(0, 0, SIZE, SIZE, null, 0, SIZE);
        float[] out = new float[3 * SIZE * SIZE];
        int plane = SIZE * SIZE;
        for (int i = 0; i < pixels.length; i += 1) {
            int rgb = pixels[i];
            out[i] = (((rgb >> 16) & 0xff) / 255.0f - MEAN[0]) / STD[0];
            out[plane + i] = (((rgb >> 8) & 0xff) / 255.0f - MEAN[1]) / STD[1];
            out[2 * plane + i] = (((rgb) & 0xff) / 255.0f - MEAN[2]) / STD[2];
        }
        return out;
    }

    private synchronized float[] embed(BufferedImage image) throws Exception {
        if (!descriptor.available() || session == null || environment == null) {
            throw new IllegalStateException(descriptor.unavailableMessage());
        }
        float[] input = preprocess(image);
        long[] attentionMask = new long[DUMMY_IDS.length];
        java.util.Arrays.fill(attentionMask, 1L);
        try (OnnxTensor inputIds = OnnxTensor.createTensor(environment, new long[][]{DUMMY_IDS});
             OnnxTensor mask = OnnxTensor.createTensor(environment, new long[][]{attentionMask});
             OnnxTensor pixelValues = OnnxTensor.createTensor(environment, FloatBuffer.wrap(input),
                     new long[]{1, 3, SIZE, SIZE});
             OrtSession.Result result = session.run(
                     Map.of("input_ids", inputIds, "attention_mask", mask, "pixel_values", pixelValues),
                     Set.of("image_embeds"))) {
            OnnxTensor output = (OnnxTensor) result.get("image_embeds")
                    .orElseThrow(() -> new IllegalStateException("模型未返回 image_embeds"));
            long[] shape = output.getInfo().getShape();
            if (shape.length != 2 || shape[1] != DIMENSION) {
                throw new IllegalStateException("模型返回的 image_embeds 形状异常：" + java.util.Arrays.toString(shape));
            }
            FloatBuffer buffer = output.getFloatBuffer();
            float[] vector = new float[DIMENSION];
            buffer.get(vector);
            return vector;
        }
    }

    private static String sha256(Path file) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > 0) {
                    digest.update(buffer, 0, read);
                }
            }
        }
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    @Override
    public void close() {
        if (session != null) {
            try {
                session.close();
            } catch (Exception error) {
                log.warn("关闭 ONNX Runtime session 失败", error);
            }
        }
    }
}
