package com.akira.tyranoemu.remote;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * Picks the square of a cover that goes into the round launch-screen disc, and the hue the
 * launch screen is tinted with.
 *
 * <p>The square is as large as the cover's short side (so as much of the cover as possible is
 * shown) and slides along the long side to wherever the cover is most "interesting": skin tones
 * (character faces) weigh most, then edge detail, then saturation. Landscape covers get a mild
 * pull to the centre, portrait covers a pull to the top, where faces usually are.
 */
final class KrCoverFocus {
    private static final int SAMPLE_EDGE = 96;

    /** Left/top of the chosen square, in source pixels. */
    final int left;
    final int top;
    /** Side of the chosen square, in source pixels. */
    final int side;
    /** Dominant non-skin hue in degrees, or -1 when the cover is mostly grey. */
    final float hue;

    private KrCoverFocus(int left, int top, int side, float hue) {
        this.left = left;
        this.top = top;
        this.side = side;
        this.hue = hue;
    }

    static KrCoverFocus analyse(Bitmap cover) {
        int srcW = cover.getWidth();
        int srcH = cover.getHeight();
        float k = SAMPLE_EDGE / (float) Math.max(srcW, srcH);
        int w = Math.max(8, Math.round(srcW * k));
        int h = Math.max(8, Math.round(srcH * k));
        Bitmap small = Bitmap.createScaledBitmap(cover, w, h, true);
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        if (small != cover) small.recycle();

        float[] lum = new float[w * h];
        float[] sat = new float[w * h];
        boolean[] skin = new boolean[w * h];
        float[] hist = new float[36];
        float[] hsv = new float[3];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int r = Color.red(c);
            int g = Color.green(c);
            int b = Color.blue(c);
            Color.RGBToHSV(r, g, b, hsv);
            float hue = hsv[0];
            float s = hsv[1];
            float v = hsv[2];
            lum[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f;
            sat[i] = s;
            boolean isSkin = (hue <= 45f || hue >= 345f) && s >= 0.07f && s <= 0.55f && v >= 0.6f && r > b;
            skin[i] = isSkin;
            if (!isSkin && s > 0.25f && v > 0.25f) hist[((int) (hue / 10f)) % 36] += s * v;
        }

        float[] grad = new float[w * h];
        float[] sorted = new float[Math.max(1, (w - 2) * (h - 2))];
        int n = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float gx = -lum[i - w - 1] - 2 * lum[i - 1] - lum[i + w - 1]
                        + lum[i - w + 1] + 2 * lum[i + 1] + lum[i + w + 1];
                float gy = -lum[i - w - 1] - 2 * lum[i - w] - lum[i - w + 1]
                        + lum[i + w - 1] + 2 * lum[i + w] + lum[i + w + 1];
                grad[i] = (float) Math.hypot(gx, gy);
                sorted[n++] = grad[i];
            }
        }
        java.util.Arrays.sort(sorted, 0, n);
        float g95 = n > 0 ? Math.max(1e-4f, sorted[(int) (n * 0.95f)]) : 1f;

        boolean landscape = w >= h;
        int side = Math.min(w, h);
        int span = (landscape ? w : h) - side;
        float[] line = new float[landscape ? w : h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float score = (skin[i] ? 0.5f : 0f) + 0.4f * Math.min(1f, grad[i] / g95) + 0.1f * sat[i];
                line[landscape ? x : y] += score;
            }
        }
        int best = 0;
        float bestValue = -1f;
        for (int o = 0; o <= span; o++) {
            float value = 0f;
            for (int t = o; t < o + side; t++) value += line[t];
            float rel = span == 0 ? 0.5f : o / (float) span;
            float centred = (rel - 0.5f) * 2f;
            value *= landscape ? 1f - 0.22f * centred * centred : 1f - 0.3f * rel;
            if (value > bestValue) {
                bestValue = value;
                best = o;
            }
        }

        int bucket = -1;
        float bucketValue = 0f;
        for (int i = 0; i < 36; i++) {
            float v = hist[(i + 35) % 36] * 0.5f + hist[i] + hist[(i + 1) % 36] * 0.5f;
            if (v > bucketValue) {
                bucketValue = v;
                bucket = i;
            }
        }

        int srcSide = Math.min(srcW, srcH);
        int srcSpan = (landscape ? srcW : srcH) - srcSide;
        int offset = span == 0 ? srcSpan / 2 : Math.round(best / (float) span * srcSpan);
        return new KrCoverFocus(
                landscape ? offset : 0,
                landscape ? 0 : offset,
                srcSide,
                bucket < 0 ? -1f : bucket * 10f + 5f);
    }
}
