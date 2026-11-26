package com.akira.tyranoemu.remote;

import android.app.AlertDialog;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.SurfaceView;

import com.yuki.yukihub.overlay.KireiIntentMenuHost;
import com.yuki.yukihub.overlay.KireiMenuCard;
import com.yuki.yukihub.overlay.KireiMouseCursor;
import com.yuki.yukihub.overlay.KireiNativeCursor;
import com.yuki.yukihub.overlay.KireiOverlay;

/**
 * Artemis side of the shared in-game menu. The game menu card goes through the engine's own key
 * mapping in {@link com.ies_net.artemis.ArtemisActivity} (the Back key, what the hardware button
 * does). The third card switches 触屏模式 / 鼠标模式 like Kirikiroid2's: in mouse mode a finger moves a
 * pointer like a trackpad and a tap clicks under it ({@link KireiNativeCursor}). Super resolution
 * is not offered here: the card says so.
 */
final class ArtemisMenuHost extends KireiIntentMenuHost {
    private final ArtemisLauncherBaseActivity artemis;
    private final KireiMenuCard[] cards = KireiMenuCard.standardCards();
    private KireiOverlay overlay;
    /** Null when the input hooks are not available: the card then says mouse mode is not. */
    private KireiNativeCursor cursor;

    ArtemisMenuHost(ArtemisLauncherBaseActivity artemis) {
        super(artemis, "Artemis");
        this.artemis = artemis;
    }

    void bind(KireiOverlay overlay) {
        this.overlay = overlay;
        cursor = KireiNativeCursor.install(artemis);
        boolean mouse = cursor != null && KireiMouseCursor.rememberedMouse(artemis, gameKey());
        if (mouse) cursor.setMouse(true);
        setMouseCard(mouse);
    }

    void release() {
        if (cursor != null) cursor.release();
        cursor = null;
    }

    @Override
    public SurfaceView surface() {
        // NativeActivity: the engine draws into the window; the menu copies that instead.
        return null;
    }

    @Override
    public KireiMenuCard[] cards() {
        return cards;
    }

    @Override
    public void onCardTapped(KireiMenuCard card) {
        switch (card.id) {
            case GAME_MENU:
                pressKey(KeyEvent.KEYCODE_BACK);
                break;
            case INPUT_MODE: {
                if (cursor == null) {
                    if (overlay != null) overlay.showToast("这个游戏暂时无法使用鼠标模式");
                    break;
                }
                boolean mouse = !cursor.mouse();
                cursor.setMouse(mouse);
                KireiMouseCursor.rememberMouse(artemis, gameKey(), mouse);
                setMouseCard(mouse);
                if (overlay != null) {
                    overlay.showToast(mouse ? "已切换到鼠标模式：滑动移动指针，轻点点击" : "已切换到触屏模式");
                }
                break;
            }
            case EXIT:
                new AlertDialog.Builder(artemis)
                        .setTitle("退出游戏")
                        .setMessage("未存档的进度会丢失。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("退出", (dialog, which) -> artemis.finishByUser())
                        .show();
                break;
            default:
                break;
        }
    }

    @Override
    public void onUpscaleChanged(boolean enabled, int tier) {
        if (enabled && overlay != null) overlay.upscaleUnavailable("Artemis 暂不支持超分辨率");
    }

    private void setMouseCard(boolean mouse) {
        for (KireiMenuCard card : cards) {
            if (card.id != KireiMenuCard.Id.INPUT_MODE) continue;
            card.on = mouse;
            card.label = mouse ? "鼠标模式" : "触屏模式";
            card.icon = mouse ? KireiMenuCard.ICON_MOUSE : KireiMenuCard.ICON_TOUCH;
        }
        if (overlay != null) overlay.refreshCards();
    }

    /** Sends a key press through the engine's own key mapping. */
    private void pressKey(int keyCode) {
        long now = SystemClock.uptimeMillis();
        artemis.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        artemis.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
    }
}
