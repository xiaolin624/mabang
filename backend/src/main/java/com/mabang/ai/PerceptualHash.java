package com.mabang.ai;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/**
 * 64-bit 感知哈希（pHash）：灰度 32×32 → 二维 DCT → 取左上 8×8 低频系数 → 以中位数二值化。
 * 仅用作近重复辅助证据；可靠性判定仍由余弦相似度阈值决定。
 */
public final class PerceptualHash {

    public static final String ALGORITHM = "pHash-DCT64";
    private static final int SAMPLE = 32;
    private static final double[][] COS = new double[SAMPLE][SAMPLE];
    private static final double C0 = Math.sqrt(1.0 / SAMPLE);
    private static final double CN = Math.sqrt(2.0 / SAMPLE);

    static {
        for (int x = 0; x < SAMPLE; x += 1) {
            for (int u = 0; u < SAMPLE; u += 1) {
                COS[x][u] = Math.cos((2 * x + 1) * u * Math.PI / (2.0 * SAMPLE));
            }
        }
    }

    private PerceptualHash() {
    }

    public static long compute(BufferedImage image) {
        if (image == null) {
            throw new IllegalArgumentException("image must not be null");
        }
        BufferedImage scaled = new BufferedImage(SAMPLE, SAMPLE, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = scaled.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, SAMPLE, SAMPLE);
            g.drawImage(image, 0, 0, SAMPLE, SAMPLE, null);
        } finally {
            g.dispose();
        }
        double[][] pixels = new double[SAMPLE][SAMPLE];
        for (int y = 0; y < SAMPLE; y += 1) {
            for (int x = 0; x < SAMPLE; x += 1) {
                int rgb = scaled.getRGB(x, y);
                int r = (rgb >> 16) & 0xff;
                int gr = (rgb >> 8) & 0xff;
                int b = rgb & 0xff;
                pixels[y][x] = 0.299 * r + 0.587 * gr + 0.114 * b;
            }
        }

        // 可分离 DCT-II：先按行（x→u），再按列（y→v）。
        double[][] rowDct = new double[SAMPLE][SAMPLE];
        for (int y = 0; y < SAMPLE; y += 1) {
            for (int u = 0; u < SAMPLE; u += 1) {
                double sum = 0;
                for (int x = 0; x < SAMPLE; x += 1) {
                    sum += pixels[y][x] * COS[x][u];
                }
                rowDct[y][u] = sum * (u == 0 ? C0 : CN);
            }
        }
        double[][] dct = new double[SAMPLE][SAMPLE];
        for (int u = 0; u < SAMPLE; u += 1) {
            for (int v = 0; v < SAMPLE; v += 1) {
                double sum = 0;
                for (int y = 0; y < SAMPLE; y += 1) {
                    sum += rowDct[y][u] * COS[y][v];
                }
                dct[u][v] = sum * (v == 0 ? C0 : CN);
            }
        }

        double[] low = new double[64];
        int index = 0;
        for (int u = 0; u < 8; u += 1) {
            for (int v = 0; v < 8; v += 1) {
                low[index] = dct[u][v];
                index += 1;
            }
        }
        // 用除 DC 外的 63 个低频系数求中位数。
        double[] sorted = Arrays.copyOfRange(low, 1, 64);
        Arrays.sort(sorted);
        double median = sorted[sorted.length / 2];
        long hash = 0L;
        for (int i = 0; i < 64; i += 1) {
            if (low[i] > median) {
                hash |= 1L << i;
            }
        }
        return hash;
    }

    public static String toHex(long hash) {
        return String.format("%016x", hash);
    }

    public static long fromHex(String hex) {
        return Long.parseUnsignedLong(hex, 16);
    }

    public static int hammingDistance(long a, long b) {
        return Long.bitCount(a ^ b);
    }
}
