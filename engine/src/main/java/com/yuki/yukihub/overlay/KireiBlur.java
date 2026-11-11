package com.yuki.yukihub.overlay;

import android.graphics.Bitmap;

/**
 * Cheap blur for the tiny (about 1/6 scale) snapshot behind the panel: three box-blur passes,
 * which approximate a Gaussian. The bitmap is a few thousand pixels, so this costs well under a
 * millisecond and needs neither RenderScript nor Android 12.
 */
final class KireiBlur {
    private KireiBlur() { }

    static void blurInPlace(Bitmap bitmap, int radius) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w < 2 || h < 2 || radius < 1) return;
        int[] pixels = new int[w * h];
        int[] scratch = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 3; pass++) {
            boxHorizontal(pixels, scratch, w, h, radius);
            boxVertical(scratch, pixels, w, h, radius);
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
    }

    private static void boxHorizontal(int[] in, int[] out, int w, int h, int r) {
        int span = r * 2 + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int sa = 0;
            int sr = 0;
            int sg = 0;
            int sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[row + clamp(i, w)];
                sa += c >>> 24; sr += (c >> 16) & 0xFF; sg += (c >> 8) & 0xFF; sb += c & 0xFF;
            }
            for (int x = 0; x < w; x++) {
                out[row + x] = ((sa / span) << 24) | ((sr / span) << 16) | ((sg / span) << 8) | (sb / span);
                int add = in[row + clamp(x + r + 1, w)];
                int sub = in[row + clamp(x - r, w)];
                sa += (add >>> 24) - (sub >>> 24);
                sr += ((add >> 16) & 0xFF) - ((sub >> 16) & 0xFF);
                sg += ((add >> 8) & 0xFF) - ((sub >> 8) & 0xFF);
                sb += (add & 0xFF) - (sub & 0xFF);
            }
        }
    }

    private static void boxVertical(int[] in, int[] out, int w, int h, int r) {
        int span = r * 2 + 1;
        for (int x = 0; x < w; x++) {
            int sa = 0;
            int sr = 0;
            int sg = 0;
            int sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[clamp(i, h) * w + x];
                sa += c >>> 24; sr += (c >> 16) & 0xFF; sg += (c >> 8) & 0xFF; sb += c & 0xFF;
            }
            for (int y = 0; y < h; y++) {
                out[y * w + x] = ((sa / span) << 24) | ((sr / span) << 16) | ((sg / span) << 8) | (sb / span);
                int add = in[clamp(y + r + 1, h) * w + x];
                int sub = in[clamp(y - r, h) * w + x];
                sa += (add >>> 24) - (sub >>> 24);
                sr += ((add >> 16) & 0xFF) - ((sub >> 16) & 0xFF);
                sg += ((add >> 8) & 0xFF) - ((sub >> 8) & 0xFF);
                sb += (add & 0xFF) - (sub & 0xFF);
            }
        }
    }

    private static int clamp(int value, int size) {
        return value < 0 ? 0 : (value >= size ? size - 1 : value);
    }
}
