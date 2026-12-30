package com.mabang.ai;

/**
 * 当前图像嵌入模型/替身的可核验元数据。真实模型必须带来源、版本、权重哈希、许可证与预处理版本。
 */
public record ModelDescriptor(
        String provider,
        String providerLabel,
        boolean available,
        String unavailableCode,
        String unavailableMessage,
        String modelId,
        String modelRevision,
        String modelSha256,
        String license,
        String licenseNote,
        int dimension,
        String preprocessVersion,
        String runtime,
        String runtimeVersion,
        String modelDirectory,
        boolean weightsInRepo) {
}
