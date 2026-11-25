package com.yuki.yukihub.overlay;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * Colors of the walkthrough sheet. Everything is gray except what carries meaning: each heroine's
 * own color (taken from her picture, usually hair or outfit) marks the choices to make and her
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

    /**
     * The picture's strongest color: hues weighted by how saturated and how common they are,
     * ignoring near-white background, near-black lines and skin. Lightened for a dark sheet,
     * darkened for a light one. {@code fallback} when the picture is mostly gray.
     */
    static int accentFrom(Bitmap bitmap, boolean dark, int fallback) {
        if (bitmap == null || bitmap.isRecycled()) return fallback;
        Bitmap small;
        try {
            small = Bitmap.createScaledBitmap(bitmap, 24, 29, true);
        } catch (RuntimeException | OutOfMemoryError error) {
            return fallback;
        }
        float[] weight = new float[18];
        float[] sat = new float[18];
        float[] val = new float[18];
        float[] hsv = new float[3];
        for (int y = 0; y < small.getHeight(); y++) {
            for (int x = 0; x < small.getWidth(); x++) {
                int c = small.getPixel(x, y);
                if (Color.alpha(c) < 200) continue;
                Color.colorToHSV(c, hsv);
                if (hsv[1] < 0.28f || hsv[2] < 0.25f || hsv[2] > 0.98f && hsv[1] < 0.4f) continue;
                // Skin sits around 15–35° with modest saturation: not what tells heroines apart.
                if (hsv[0] >= 10f && hsv[0] <= 40f && hsv[1] < 0.5f) continue;
                int bucket = Math.min(17, (int) (hsv[0] / 20f));
                float w = hsv[1] * hsv[1];
                weight[bucket] += w;
                sat[bucket] += hsv[1] * w;
                val[bucket] += hsv[2] * w;
            }
        }
        if (small != bitmap) small.recycle();
        int best = -1;
        for (int i = 0; i < weight.length; i++) if (best < 0 || weight[i] > weight[best]) best = i;
        if (best < 0 || weight[best] < 1.2f) return fallback;
        float hue = best * 20f + 10f;
        float s = Math.max(0.45f, Math.min(0.8f, sat[best] / weight[best]));
        float v = dark ? 0.92f : 0.62f;
        return Color.HSVToColor(new float[] {hue, s, v});
    }
}
