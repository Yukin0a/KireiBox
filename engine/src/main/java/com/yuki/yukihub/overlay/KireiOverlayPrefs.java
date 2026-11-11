package com.yuki.yukihub.overlay;

import android.content.Context;
import android.content.SharedPreferences;

/** Remembered in-game menu settings. Button position and super resolution are per game. */
final class KireiOverlayPrefs {
    static final String[] UPSCALE_TIERS = {"锐化", "标准", "动画", "高画质"};
    static final String[] UPSCALE_TIER_NOTES = {
            "锐化：只做自适应锐化，几乎不增加耗电。",
            "标准：双三次放大加轻度锐化，耗电低。",
            "动画：边缘自适应放大，立绘和线条更干净。",
            "高画质：边缘自适应放大加强锐化，画面最清晰，耗电稍高。",
    };
    static final int DEFAULT_TIER = 1;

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
        int tier = prefs.getInt(key + "_sr_tier", DEFAULT_TIER);
        return tier < 0 || tier >= UPSCALE_TIERS.length ? DEFAULT_TIER : tier;
    }

    void saveUpscale(boolean enabled, int tier) {
        prefs.edit().putBoolean(key + "_sr", enabled).putInt(key + "_sr_tier", tier).apply();
    }

    boolean upscaleHintShown() {
        return prefs.getBoolean("sr_hint", false);
    }

    void markUpscaleHintShown() {
        prefs.edit().putBoolean("sr_hint", true).apply();
    }
}
