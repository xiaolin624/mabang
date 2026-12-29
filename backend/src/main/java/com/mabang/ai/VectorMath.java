package com.mabang.ai;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** 嵌入向量工具：L2 归一化、余弦点积、float32 小端 BLOB 编解码。 */
public final class VectorMath {

    private VectorMath() {
    }

    public static float[] normalize(float[] vector) {
        double sum = 0;
        for (float value : vector) {
            sum += (double) value * value;
        }
        double norm = Math.sqrt(sum);
        if (norm <= 1e-12) {
            throw new IllegalArgumentException("embedding vector has zero norm");
        }
        float[] out = new float[vector.length];
        for (int i = 0; i < vector.length; i += 1) {
            out[i] = (float) (vector[i] / norm);
        }
        return out;
    }

    public static double cosine(float[] a, float[] b) {
        if (a.length != b.length) {
            throw new IllegalArgumentException("embedding dimensions differ: " + a.length + " vs " + b.length);
        }
        double sum = 0;
        for (int i = 0; i < a.length; i += 1) {
            sum += (double) a[i] * b[i];
        }
        return Math.max(-1.0, Math.min(1.0, sum));
    }

    public static byte[] toBytes(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : vector) {
            buffer.putFloat(value);
        }
        return buffer.array();
    }

    public static float[] fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length % Float.BYTES != 0) {
            throw new IllegalStateException("嵌入向量 BLOB 长度不合法");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] vector = new float[bytes.length / Float.BYTES];
        for (int i = 0; i < vector.length; i += 1) {
            vector[i] = buffer.getFloat();
        }
        return vector;
    }

    public static double round(double value, int decimals) {
        double scale = Math.pow(10, decimals);
        return Math.round(value * scale) / scale;
    }
}
