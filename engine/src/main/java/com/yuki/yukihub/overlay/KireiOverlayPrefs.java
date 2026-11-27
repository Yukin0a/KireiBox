package com.yuki.yukihub.overlay;

import android.content.Context;
import android.content.SharedPreferences;

/** Remembered in-game menu settings. Button position and super resolution are per game. */
final class KireiOverlayPrefs {
    /**
     * Super resolution quality; the index is the native tier (0 = clear: EASU, 1 = high: Anime4K S,
     * 2 = anime: Anime4K M).
     */
    static final String[] UPSCALE_TIERS = {"清晰", "高清", "动漫"};
    static final String[] UPSCALE_TIER_NOTES = {
            "清晰：按游戏原始像素直接放大到屏幕实际分辨率，沿边缘方向插值，线条平滑不发虚，耗电很低。",
            "高清：用小号 Anime4K 神经网络先把原图放大 2 倍，再缩到屏幕大小，文字和线条比清晰锐利得多；"
                    + "画面变化时 GPU 占用约为清晰的 4～5 倍，静止画面不额外耗电。",
            "动漫：用中号 Anime4K 神经网络（层数是高清的 2 倍）先把原图放大 2 倍，再缩到屏幕大小，"
                    + "专为动漫线稿训练，线条最干净；画面变化时最耗 GPU，静止画面不额外耗电。",
    };
    static final int DEFAULT_TIER = 0;
    private static final String FAB_HINT_KEY = "fab_hint_shown";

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

    /** Whether the first-use hint on the floating button has played on this device. Global. */
    boolean fabHintShown() {
        return prefs.getBoolean(FAB_HINT_KEY, false);
    }

    void setFabHintShown(boolean shown) {
        prefs.edit().putBoolean(FAB_HINT_KEY, shown).apply();
    }

    /** Makes the first-use hint play again (the app's 重新显示提示). */
    static void resetFirstUseHints(Context context) {
        context.getSharedPreferences("kirei_overlay", Context.MODE_PRIVATE).edit().remove(FAB_HINT_KEY).apply();
    }

    /** Whether the menu leaves out the walkthrough row. Global; off by default. */
    boolean hideGuide() {
        return prefs.getBoolean("hide_guide", false);
    }

    void setHideGuide(boolean hide) {
        prefs.edit().putBoolean("hide_guide", hide).apply();
    }

    /** The NextMoe work the player picked for the walkthrough when the automatic match was wrong. */
    String guideWork() {
        return prefs.getString(key + "_guide_work", null);
    }

    void saveGuideWork(String workId) {
        if (workId == null) prefs.edit().remove(key + "_guide_work").apply();
        else prefs.edit().putString(key + "_guide_work", workId).apply();
    }
}
