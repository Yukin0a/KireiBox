package com.yuki.yukihub.overlay;

import android.graphics.Bitmap;
import android.graphics.Rect;

/**
 * Finds the pure black bars an engine draws around a game whose aspect ratio differs from the
 * screen, so screenshots keep only the picture.
 *
 * One frame can mislead (a black scene has "bars" everywhere), so the overlay remembers the
 * smallest bars seen across frames: content can be black near the edge, but never non-black
 * inside a real bar. Bars are assumed centered, as every bundled engine draws them.
 */
final class KireiLetterbox {
    private static final int BLACK = 6;

    /** Fractions of the surface; negative while unknown. */
    private float left = -1f;
    private float top = -1f;

    /**
     * Learns from one frame of the whole surface (any scale). Returns false for frames that say
     * nothing, e.g. all black.
     */
    boolean learn(Bitmap frame) {
        return measure(frame) != null;
    }

    /** This frame's own bar fractions {left, top}, after learning from it; null if it says nothing. */
    private synchronized float[] measure(Bitmap frame) {
        int w = frame.getWidth();
        int h = frame.getHeight();
        if (w < 8 || h < 8) return null;
        int[] row = new int[Math.max(w, h)];
        int l = barColumns(frame, row, true);
        int r = barColumns(frame, row, false);
        int t = barRows(frame, row, true);
        int b = barRows(frame, row, false);
        if (l >= w / 2 || t >= h / 2) return null;
        float lf = Math.min(l, r) / (float) w;
        float tf = Math.min(t, b) / (float) h;
        left = left < 0f ? lf : Math.min(left, lf);
        top = top < 0f ? tf : Math.min(top, tf);
        return new float[] {lf, tf};
    }

    /** The picture inside {@code frame}, combining this frame with what earlier frames showed. */
    Rect content(Bitmap frame) {
        int w = frame.getWidth();
        int h = frame.getHeight();
        float[] own = measure(frame);
        float lf;
        float tf;
        synchronized (this) {
            lf = left;
            tf = top;
        }
        if (lf < 0f || tf < 0f) return new Rect(0, 0, w, h);
        // Small frames learn the bars only to a few pixels; a full frame that agrees within 1%
        // knows the exact edge.
        if (own != null && own[0] - lf < 0.01f) lf = own[0];
        if (own != null && own[1] - tf < 0.01f) tf = own[1];
        // Bars thinner than 1% are rounding, not letterboxing.
        int x = lf < 0.01f ? 0 : Math.round(lf * w);
        int y = tf < 0.01f ? 0 : Math.round(tf * h);
        Rect rect = new Rect(x, y, w - x, h - y);
        if (rect.width() < w / 3 || rect.height() < h / 3) return new Rect(0, 0, w, h);
        return rect;
    }

    private static int barColumns(Bitmap frame, int[] line, boolean fromLeft) {
        int w = frame.getWidth();
        int h = frame.getHeight();
        for (int i = 0; i < w / 2; i++) {
            int x = fromLeft ? i : w - 1 - i;
            frame.getPixels(line, 0, 1, x, 0, 1, h);
            if (!allBlack(line, h)) return i;
        }
        return w / 2;
    }

    private static int barRows(Bitmap frame, int[] line, boolean fromTop) {
        int w = frame.getWidth();
        int h = frame.getHeight();
        for (int i = 0; i < h / 2; i++) {
            int y = fromTop ? i : h - 1 - i;
            frame.getPixels(line, 0, w, 0, y, w, 1);
            if (!allBlack(line, w)) return i;
        }
        return h / 2;
    }

    private static boolean allBlack(int[] pixels, int count) {
        for (int i = 0; i < count; i++) {
            int c = pixels[i];
            if (((c >> 16) & 0xFF) > BLACK || ((c >> 8) & 0xFF) > BLACK || (c & 0xFF) > BLACK) return false;
        }
        return true;
    }
}
