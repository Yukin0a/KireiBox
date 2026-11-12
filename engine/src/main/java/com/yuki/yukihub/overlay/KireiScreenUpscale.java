package com.yuki.yukihub.overlay;

import android.util.Log;

/**
 * Super resolution for engines that only show their picture on screen (ONScripter, Artemis): a
 * hook right before each present rebuilds the game's own pixels from the screen and draws the
 * same upscale KRKR uses over the picture. Lives in libkirei_screen_sr.
 */
public final class KireiScreenUpscale {
    public static final int ENGINE_ONS = 0;
    public static final int ENGINE_ARTEMIS = 1;

    private static final String TAG = "KireiScreenSR";
    private static boolean loaded;
    private static boolean loadFailed;

    private KireiScreenUpscale() { }

    private static synchronized boolean load() {
        if (loaded) return true;
        if (loadFailed) return false;
        try {
            System.loadLibrary("kirei_screen_sr");
            loaded = true;
        } catch (Throwable error) {
            loadFailed = true;
            Log.w(TAG, "libkirei_screen_sr unavailable", error);
        }
        return loaded;
    }

    /** Installs the present hook for {@code engine}. False: super resolution cannot run here. */
    public static boolean install(int engine) {
        try {
            return load() && nativeInstall(engine);
        } catch (Throwable error) {
            Log.w(TAG, "install failed", error);
            return false;
        }
    }

    /** Any thread; applies from the next frame. The game size is the engine's own resolution. */
    public static void set(boolean enabled, int tier, int gameWidth, int gameHeight) {
        if (!load()) return;
        try {
            nativeSet(enabled, tier, gameWidth, gameHeight);
        } catch (Throwable error) {
            Log.w(TAG, "set failed", error);
        }
    }

    /**
     * With super resolution off, keep redrawing the game's own pixels with a crisp scaler instead
     * of leaving the engine's own (possibly filtered) upscale on screen. The size is the game's.
     */
    public static void setPlain(boolean on, int gameWidth, int gameHeight) {
        if (!load()) return;
        try {
            nativeSetPlain(on, gameWidth, gameHeight);
        } catch (Throwable error) {
            Log.w(TAG, "setPlain failed", error);
        }
    }

    /** True once the device's graphics driver turned out unable to run it. */
    public static boolean unsupported() {
        try {
            return loaded && nativeUnsupported();
        } catch (Throwable error) {
            return false;
        }
    }

    private static native boolean nativeInstall(int engine);

    private static native void nativeSet(boolean enabled, int tier, int gameWidth, int gameHeight);

    private static native void nativeSetPlain(boolean on, int gameWidth, int gameHeight);

    private static native boolean nativeUnsupported();
}
