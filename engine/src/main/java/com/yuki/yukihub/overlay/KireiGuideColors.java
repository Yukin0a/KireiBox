package com.yuki.yukihub.overlay;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * Colors of the walkthrough sheet. Everything is gray except what carries meaning: each heroine's
 * own color (her hair color, read from her picture) marks the choices to make and her
 * ending, gold a true end, red a bad end, orange a condition.
 */
final class KireiGuideColors {
    static final int BAD = 0xFFE5484D;
    static final int CONDITION = 0xFFFF9F0A;
    static final int TRUE_END = 0xFFF5C451;
    /** Until a heroine's picture is in: a soft gold, like the original flowcharts' arrows. */
    static final int FALLBACK = 0xFFE8B64A;

    private KireiGuideColors() { }

    /** The ending's own color: gold for a true end, red for bad, gray for normal, else the heroine's. */
    static int ending(String type, int accent, KireiOverlayPalette palette) {
        if ("bad".equals(type)) return BAD;
        if ("normal".equals(type)) return palette.subText;
        if ("true".equals(type)) return TRUE_END;
        return accent;
    }

    /** Black or white text, whichever reads on {@code fill}. */
    static int onColor(int fill) {
        double r = Color.red(fill) / 255.0;
        double g = Color.green(fill) / 255.0;
        double b = Color.blue(fill) / 255.0;
        double luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        return luminance > 0.55 ? 0xFF141418 : 0xFFFFFFFF;
    }

    /** {@code color} at {@code alpha} (0..1), for tinted backgrounds. */
    static int tint(int color, float alpha) {
        return (Math.round(alpha * 255) << 24) | (color & 0x00FFFFFF);
    }

    /** Sample grid: about a thousand pixels, well under a millisecond per picture. */
    private static final int GRID_W = 28;
    private static final int GRID_H = 36;

    /**
     * The heroine's hair color, which is what players tell heroines apart by. On the small sample
     * grid: the background is the color that fills the border; skin (pale warm pixels) marks the
     * face; hair is what is left above and beside the face (or the top of the figure without a
     * face). Its hue is the weighted circular mean of the strongest hue band there. Black, white
     * or gray hair keeps a hue only when it has a clear tint; otherwise the picture's strongest
     * color stands in, as before. Lightened for a dark sheet, darkened for a light one.
     */
    static int accentFrom(Bitmap bitmap, boolean dark, int fallback) {
        if (bitmap == null || bitmap.isRecycled()) return fallback;
        int[] px = new int[GRID_W * GRID_H];
        try {
            Bitmap small = Bitmap.createScaledBitmap(bitmap, GRID_W, GRID_H, true);
            small.getPixels(px, 0, GRID_W, 0, 0, GRID_W, GRID_H);
            if (small != bitmap) small.recycle();
        } catch (RuntimeException | OutOfMemoryError error) {
            return fallback;
        }
        float[] hue = new float[px.length];
        float[] sat = new float[px.length];
        float[] val = new float[px.length];
        boolean[] figure = new boolean[px.length];
        boolean[] skin = new boolean[px.length];
        int background = borderColor(px);
        float[] hsv = new float[3];
        int top = GRID_H;
        int bottom = -1;
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            if (Color.alpha(c) < 200 || background != 0 && near(c, background)) continue;
            Color.colorToHSV(c, hsv);
            hue[i] = hsv[0];
            sat[i] = hsv[1];
            val[i] = hsv[2];
            figure[i] = true;
            skin[i] = hsv[0] >= 8f && hsv[0] <= 38f && hsv[1] >= 0.08f && hsv[1] <= 0.42f && hsv[2] >= 0.72f;
            int y = i / GRID_W;
            top = Math.min(top, y);
            bottom = Math.max(bottom, y);
        }
        if (bottom < 0) return accentOfWhole(hue, sat, val, figure, dark, fallback);

        // The face: skin in the upper part of the figure. Its rows and centre bound the hair.
        int figureH = bottom - top + 1;
        int searchEnd = top + Math.max(3, Math.round(figureH * 0.6f));
        int faceTop = -1;
        float faceSumX = 0f;
        int faceCount = 0;
        for (int y = top; y <= Math.min(bottom, searchEnd); y++) {
            int row = 0;
            for (int x = 0; x < GRID_W; x++) if (skin[y * GRID_W + x]) row++;
            if (row >= 2 && faceTop < 0) faceTop = y;
            if (faceTop >= 0 && y <= faceTop + Math.max(2, figureH / 5)) {
                for (int x = 0; x < GRID_W; x++) {
                    if (skin[y * GRID_W + x]) {
                        faceSumX += x;
                        faceCount++;
                    }
                }
            }
        }
        boolean face = faceTop >= 0 && faceCount >= 3;
        float faceX = face ? faceSumX / faceCount : GRID_W / 2f;
        int hairBottom = face ? Math.min(bottom, faceTop + Math.max(3, figureH / 4))
                : top + Math.max(2, Math.round(figureH * 0.35f));

        float[] weight = new float[18];
        float[] sumSin = new float[18];
        float[] sumCos = new float[18];
        float[] sumSat = new float[18];
        float gray = 0f;
        float tintSin = 0f;
        float tintCos = 0f;
        float tintWeight = 0f;
        for (int y = top; y <= hairBottom; y++) {
            for (int x = 0; x < GRID_W; x++) {
                int i = y * GRID_W + x;
                if (!figure[i] || skin[i]) continue;
                // Above the face counts most, beside it a little less, far to the side least.
                float w = !face || y < faceTop ? 1f : Math.abs(x - faceX) <= GRID_W * 0.3f ? 0.8f : 0.35f;
                // Line art and deep shadow say little about the color.
                if (val[i] < 0.14f) w *= 0.3f;
                if (sat[i] < 0.16f || val[i] < 0.2f) {
                    gray += w;
                    if (sat[i] >= 0.06f && val[i] >= 0.2f) {
                        double r = Math.toRadians(hue[i]);
                        tintSin += (float) Math.sin(r) * w;
                        tintCos += (float) Math.cos(r) * w;
                        tintWeight += w;
                    }
                    continue;
                }
                int b = Math.min(17, (int) (hue[i] / 20f));
                double r = Math.toRadians(hue[i]);
                weight[b] += w;
                sumSin[b] += (float) Math.sin(r) * w;
                sumCos[b] += (float) Math.cos(r) * w;
                sumSat[b] += sat[i] * w;
            }
        }
        int best = 0;
        for (int b = 1; b < 18; b++) {
            if (band(weight, b) > band(weight, best)) best = b;
        }
        float bestWeight = band(weight, best);
        float total = gray;
        for (float w : weight) total += w;
        if (total < 4f) return accentOfWhole(hue, sat, val, figure, dark, fallback);

        if (bestWeight >= gray * 0.6f && bestWeight >= 2.5f) {
            float s = 0f;
            float ws = 0f;
            float sn = 0f;
            float cs = 0f;
            for (int d = -1; d <= 1; d++) {
                int b = (best + d + 18) % 18;
                sn += sumSin[b];
                cs += sumCos[b];
                s += sumSat[b];
                ws += weight[b];
            }
            float h = (float) ((Math.toDegrees(Math.atan2(sn, cs)) + 360.0) % 360.0);
            return shade(h, s / ws, dark);
        }
        // Black / white / silver hair: keep its tint when it clearly has one.
        if (tintWeight >= gray * 0.35f && tintWeight > 0f) {
            float length = (float) Math.hypot(tintSin, tintCos) / tintWeight;
            if (length > 0.6f) {
                float h = (float) ((Math.toDegrees(Math.atan2(tintSin, tintCos)) + 360.0) % 360.0);
                return shade(h, 0.3f, dark);
            }
        }
        return accentOfWhole(hue, sat, val, figure, dark, fallback);
    }

    /** A hue band with its neighbours, so a hue on a band edge is not split in two. */
    private static float band(float[] weight, int b) {
        return weight[b] + 0.5f * (weight[(b + 17) % 18] + weight[(b + 1) % 18]);
    }

    /** The hair's hue at a readable brightness; brown stays brown rather than turning orange. */
    private static int shade(float h, float s, boolean dark) {
        float sat = Math.max(0.3f, Math.min(0.82f, s));
        if (h >= 15f && h <= 40f) sat = Math.min(sat, 0.5f);
        float v = dark ? 0.9f : h >= 40f && h <= 70f ? 0.68f : 0.6f;
        return Color.HSVToColor(new float[] {h, sat, v});
    }

    /** The color that fills most of the border, or 0 when the border is not one color. */
    private static int borderColor(int[] px) {
        int[] counts = new int[512];
        int total = 0;
        for (int x = 0; x < GRID_W; x++) {
            total += count(counts, px[x]) + count(counts, px[(GRID_H - 1) * GRID_W + x]);
        }
        for (int y = 1; y < GRID_H - 1; y++) {
            total += count(counts, px[y * GRID_W]) + count(counts, px[y * GRID_W + GRID_W - 1]);
        }
        int best = 0;
        for (int i = 1; i < counts.length; i++) if (counts[i] > counts[best]) best = i;
        if (total == 0 || counts[best] < total * 0.4f) return 0;
        int r = ((best >> 6) & 7) * 32 + 16;
        int g = ((best >> 3) & 7) * 32 + 16;
        int b = (best & 7) * 32 + 16;
        return Color.rgb(r, g, b);
    }

    private static int count(int[] counts, int c) {
        if (Color.alpha(c) < 200) return 0;
        counts[(Color.red(c) >> 5) << 6 | (Color.green(c) >> 5) << 3 | (Color.blue(c) >> 5)]++;
        return 1;
    }

    private static boolean near(int c, int reference) {
        return Math.abs(Color.red(c) - Color.red(reference)) + Math.abs(Color.green(c) - Color.green(reference))
                + Math.abs(Color.blue(c) - Color.blue(reference)) < 60;
    }

    /**
     * The picture's strongest color: hues weighted by how saturated and how common they are,
     * ignoring near-white background, near-black lines and skin. {@code fallback} when the
     * picture is mostly gray.
     */
    private static int accentOfWhole(float[] hue, float[] sat, float[] val, boolean[] figure, boolean dark, int fallback) {
        float[] weight = new float[18];
        float[] sats = new float[18];
        for (int i = 0; i < hue.length; i++) {
            if (!figure[i]) continue;
            if (sat[i] < 0.28f || val[i] < 0.25f || val[i] > 0.98f && sat[i] < 0.4f) continue;
            if (hue[i] >= 10f && hue[i] <= 40f && sat[i] < 0.5f) continue;
            int b = Math.min(17, (int) (hue[i] / 20f));
            float w = sat[i] * sat[i];
            weight[b] += w;
            sats[b] += sat[i] * w;
        }
        int best = 0;
        for (int i = 1; i < weight.length; i++) if (weight[i] > weight[best]) best = i;
        // The old 24×29 grid needed 1.2; scaled to this grid's pixel count.
        if (weight[best] < 1.7f) return fallback;
        float s = Math.max(0.45f, Math.min(0.8f, sats[best] / weight[best]));
        return Color.HSVToColor(new float[] {best * 20f + 10f, s, dark ? 0.92f : 0.62f});
    }
}
