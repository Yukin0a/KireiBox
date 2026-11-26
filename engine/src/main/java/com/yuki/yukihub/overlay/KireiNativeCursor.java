package com.yuki.yukihub.overlay;

import android.app.Activity;
import android.view.Choreographer;
import android.view.View;

/**
 * 鼠标模式 for Artemis: the engine's own input calls are hooked natively ({@code kirei_cursor.cpp}),
 * which turns fingers into a trackpad and taps into clicks at the cursor. This class switches the
 * hook, keeps it told the window size, and follows the native cursor with a
 * {@link KireiMouseCursor} on every frame while mouse mode is on.
 */
public final class KireiNativeCursor {
    private static boolean loaded;
    private static boolean installed;

    private final View decor;
    private final KireiMouseCursor pointer;
    private final float slop;
    private boolean mouse;
    private boolean polling;

    private final Choreographer.FrameCallback follow = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!mouse) {
                polling = false;
                return;
            }
            long packed = nativeCursor();
            float x = Float.intBitsToFloat((int) (packed >>> 32));
            float y = Float.intBitsToFloat((int) packed);
            if (x >= 0f && y >= 0f) pointer.moveTo(x, y);
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private final View.OnLayoutChangeListener resize =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> configure();

    private KireiNativeCursor(Activity activity) {
        decor = activity.getWindow().getDecorView();
        pointer = new KireiMouseCursor(activity);
        float dp = activity.getResources().getDisplayMetrics().density;
        slop = 10f * dp;
        decor.addOnLayoutChangeListener(resize);
        configure();
    }

    /** Hooks the Artemis library's input; null when the hooks cannot be installed on this device. */
    public static KireiNativeCursor install(Activity activity) {
        if (!loaded) {
            try {
                System.loadLibrary("kirei_cursor");
                loaded = true;
            } catch (Throwable error) {
                android.util.Log.w("KireiCursor", "kirei_cursor unavailable", error);
                return null;
            }
        }
        if (!installed) installed = nativeInstall();
        return installed ? new KireiNativeCursor(activity) : null;
    }

    public boolean mouse() {
        return mouse;
    }

    public void setMouse(boolean on) {
        mouse = on;
        configure();
        nativeSetMouse(on);
        pointer.setVisible(on);
        if (on) {
            long packed = nativeCursor();
            float x = Float.intBitsToFloat((int) (packed >>> 32));
            if (x < 0f) nativeSetCursor(decor.getWidth() / 2f, decor.getHeight() / 2f);
            if (!polling) {
                polling = true;
                Choreographer.getInstance().postFrameCallback(follow);
            }
        }
    }

    public void release() {
        mouse = false;
        nativeSetMouse(false);
        decor.removeOnLayoutChangeListener(resize);
        Choreographer.getInstance().removeFrameCallback(follow);
        polling = false;
        pointer.release();
    }

    private void configure() {
        nativeConfigure(Math.max(1, decor.getWidth()), Math.max(1, decor.getHeight()), slop, 1f);
    }

    private static native boolean nativeInstall();

    private static native void nativeSetMouse(boolean mouse);

    private static native void nativeConfigure(float width, float height, float slop, float speed);

    private static native void nativeSetCursor(float x, float y);

    private static native long nativeCursor();
}
