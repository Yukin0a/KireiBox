package com.yuki.yukihub.overlay;

import android.content.Context;
import android.content.SharedPreferences;

/** Remembered in-game menu settings. Button position and super resolution are per game. */
final class KireiOverlayPrefs {
    /** Super resolution quality; the index is the native tier (0 = clear, 1 = high). */
    static final String[] UPSCALE_TIERS = {"清晰", "高清"};
    static final String[] UPSCALE_TIER_NOTES = {
            "清晰：按游戏原始像素直接放大到屏幕实际分辨率，沿边缘方向插值，线条平滑不发虚，耗电很低。",
            "高清：每个点参考周围 64 个原始像素做圆形加权放大，保留更多细节、斜线更圆润，不加重锐化；"
                    + "画面变化时 GPU 占用约为清晰的 4～5 倍，静止画面不额外耗电。",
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
