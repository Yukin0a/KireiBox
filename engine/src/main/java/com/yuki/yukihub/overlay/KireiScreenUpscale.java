package com.yuki.yukihub.overlay;

import android.content.Context;
import android.util.Log;

/**
 * Super resolution for engines that only show their picture on screen (ONScripter, Artemis): a
 * hook right before each present rebuilds the game's own pixels from the screen and draws the
 * same upscale KRKR uses over the picture. Lives in libkirei_screen_sr.
 */
public final class KireiScreenUpscale {
    public static final int ENGINE_ONS = 0;
    public static final int ENGINE_ARTEMIS = 1;

    // kirei_screen_fit::Model
    public static final int MODEL_UNKNOWN = 0;
    public static final int MODEL_NEAREST = 1;
    public static final int MODEL_LINEAR = 2;
    /** Filtered beyond a plain upscale: the game's own pixels cannot be recovered. */
    public static final int MODEL_OTHER = 3;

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
     * How the engine scales its picture onto the screen, learnt from the screen once super
     * resolution is on: {@link #MODEL_UNKNOWN} until enough of the picture was seen.
     */
    public static int screenModel() {
        try {
            return loaded ? nativeScreenModel() : MODEL_UNKNOWN;
        } catch (Throwable error) {
            return MODEL_UNKNOWN;
        }
    }

    /** Whether super resolution is remembered as on for this game (the in-game menu's setting). */
    public static boolean rememberedOn(Context context, String gameKey) {
        return new KireiOverlayPrefs(context, gameKey).upscaleEnabled();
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

    private static native int nativeScreenModel();

    private static native boolean nativeUnsupported();
}
