package com.yuki.yukihub.overlay;

import android.content.Context;
import android.content.SharedPreferences;

/** Remembered in-game menu settings. Button position and super resolution are per game. */
final class KireiOverlayPrefs {
    /** Output sizes of the neural upscale; the index is the native mode (0 = 2x, 1 = 4x). */
    static final String[] UPSCALE_TIERS = {"2K", "4K"};
    static final String[] UPSCALE_TIER_NOTES = {
            "2K：神经网络把画面重建为 2 倍分辨率（720p 游戏为 2560×1440），线条和文字更锐利。",
            "4K：再重建一次到 4 倍分辨率，耗电约为 2K 的 5 倍；手机屏幕上与 2K 差别很小。",
    };
    static final int DEFAULT_TIER = 0;

    private final SharedPreferences prefs;
    private final String key;

    KireiOverlayPrefs(Context context, String gameKey) {
        prefs = context.getSharedPreferences("kirei_overlay", Context.MODE_PRIVATE);
        key = "g" + Integer.toHexString(gameKey == null ? 0 : gameKey.hashCode());
    }

    boolean fabOnRight() {
        return prefs.getBoolean(key + "_right", true);
    }

    /** Vertical center of the button as a fraction of the usable height. */
    float fabFraction() {
        return prefs.getFloat(key + "_y", 0.42f);
    }

    void saveFab(boolean right, float fraction) {
        prefs.edit().putBoolean(key + "_right", right).putFloat(key + "_y", fraction).apply();
    }

    /** Whether the idle button slides half off the screen. Global. */
    boolean tuckWhenIdle() {
        return prefs.getBoolean("tuck_idle", true);
    }

    void setTuckWhenIdle(boolean tuck) {
        prefs.edit().putBoolean("tuck_idle", tuck).apply();
    }

    boolean upscaleEnabled() {
        return prefs.getBoolean(key + "_sr", false);
    }

    int upscaleTier() {
        int tier = prefs.getInt(key + "_sr_size", DEFAULT_TIER);
        return tier < 0 || tier >= UPSCALE_TIERS.length ? DEFAULT_TIER : tier;
    }

    void saveUpscale(boolean enabled, int tier) {
        prefs.edit().putBoolean(key + "_sr", enabled).putInt(key + "_sr_size", tier).apply();
    }

    boolean upscaleHintShown() {
        return prefs.getBoolean("sr_hint", false);
    }

    void markUpscaleHintShown() {
        prefs.edit().putBoolean("sr_hint", true).apply();
    }
}
