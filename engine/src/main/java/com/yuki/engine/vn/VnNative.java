package com.yuki.engine.vn;

import android.content.Context;
import android.util.Log;
import android.view.Surface;

import java.lang.ref.WeakReference;

/**
 * JNI side of libkirei_vn_bridge: loads one host-driven Rust engine per process (libsiglus.so for
 * SiglusEngine, librfvp.so for FVP; libsiglus.so's game_fb_* API for RealLive, AVG32 and UK2) and
 * forwards its C ABI.
 */
public final class VnNative {
    public static final int KIND_SIGLUS = 0;
    public static final int KIND_FVP = 1;
    /** RealLive, AVG32 and UK2: software-rendered frames from siglus_rs's game_launcher. */
    public static final int KIND_FRAMEBUFFER = 2;

    /** Windows virtual-key codes both engines understand. */
    public static final int VK_RETURN = 0x0D;
    public static final int VK_CONTROL = 0x11;
    public static final int VK_ESCAPE = 0x1B;
    public static final int VK_SPACE = 0x20;

    private static final String TAG = "KireiVn";
    private static boolean loaded;
    private static WeakReference<VnGameActivity> messageboxTarget = new WeakReference<>(null);

    private VnNative() { }

    /** Loads the engine library and the bridge. False when either is missing or broken. */
    static synchronized boolean load(Context context, int kind) {
        if (loaded) return true;
        try {
            String library = kind == KIND_FVP ? "rfvp" : "siglus";
            System.loadLibrary(library);
            System.loadLibrary("kirei_vn_bridge");
            loaded = nativeLoad(kind, "lib" + library + ".so");
            if (loaded) nativeInitContext(context.getApplicationContext());
        } catch (Throwable error) {
            Log.e(TAG, "engine library unavailable", error);
            loaded = false;
        }
        return loaded;
    }

    static void setMessageboxTarget(VnGameActivity activity) {
        messageboxTarget = new WeakReference<>(activity);
    }

    /** From the engine thread: the game wants a Windows-style message box answered. */
    @SuppressWarnings("unused") // called from native code
    static void onMessagebox(long handle, long requestId, int kind, String title, String message) {
        VnGameActivity activity = messageboxTarget.get();
        if (activity == null) {
            nativeSubmitMessagebox(handle, requestId, VnGameActivity.cancelValue(kind));
            return;
        }
        activity.runOnUiThread(() -> activity.showMessagebox(handle, requestId, kind, title, message));
    }

    static native boolean nativeLoad(int kind, String library);

    static native void nativeInitContext(Context appContext);

    static native long nativeCreate(Surface surface, int width, int height, double scale, String gameDir, String nls);

    static native int nativeStep(long handle, int dtMs);

    static native void nativeResize(long handle, int width, int height);

    static native boolean nativeSetSurface(long handle, Surface surface, int width, int height);

    static native void nativeTouch(long handle, int phase, double x, double y);

    static native void nativeKey(long handle, int vk, boolean down);

    static native void nativeSubmitMessagebox(long handle, long requestId, long value);

    static native void nativeConfigureText(long handle, boolean hidpi, boolean systemFont, String fontPath);

    static native void nativeDestroy(long handle);

    /** Framebuffer engines: the picture size as (width << 32 | height), 0 before the first frame. */
    static native long nativeFrameSize(long handle);

    /** Framebuffer engines: a font file for game text; call before the engine is created. */
    static native boolean nativeAddFontFile(String path);
}
