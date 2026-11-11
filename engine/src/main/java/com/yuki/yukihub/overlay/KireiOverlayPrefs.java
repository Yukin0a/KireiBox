package com.yuki.yukihub.overlay;

import android.content.Context;
import android.content.SharedPreferences;

/** Remembered in-game menu settings. Button position and super resolution are per game. */
final class KireiOverlayPrefs {
    /** Super resolution looks; the index is the native tier (0 = clear, 1 = sharp). */
    static final String[] UPSCALE_TIERS = {"清晰", "锐利"};
    static final String[] UPSCALE_TIER_NOTES = {
            "清晰：按游戏原始像素直接放大到屏幕实际分辨率，沿边缘方向插值，线条平滑不发虚，轻度锐化。",
            "锐利：同样的放大，锐化更强，文字和线稿更利落；画面噪点多的游戏可能略显生硬。",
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
