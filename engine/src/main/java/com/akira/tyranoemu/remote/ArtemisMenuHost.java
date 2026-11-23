package com.akira.tyranoemu.remote;

import android.app.AlertDialog;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.SurfaceView;

import com.yuki.yukihub.overlay.KireiIntentMenuHost;
import com.yuki.yukihub.overlay.KireiMenuCard;
import com.yuki.yukihub.overlay.KireiOverlay;

/**
 * Artemis side of the shared in-game menu. The cards go through the engine's own key mapping in
 * {@link com.ies_net.artemis.ArtemisActivity}: the game menu is the Back key (what the hardware
 * button does), auto-advance is the A key. Super resolution is not offered here: the card says so.
 */
final class ArtemisMenuHost extends KireiIntentMenuHost {
    private final ArtemisLauncherBaseActivity artemis;
    private final KireiMenuCard[] cards = KireiMenuCard.standardCards();
    private KireiOverlay overlay;
    private boolean autoMode;

    ArtemisMenuHost(ArtemisLauncherBaseActivity artemis) {
        super(artemis, "Artemis");
        this.artemis = artemis;
        for (KireiMenuCard card : cards) {
            if (card.id == KireiMenuCard.Id.INPUT_MODE) {
                card.label = "自动播放";
                card.icon = KireiMenuCard.ICON_PLAY;
            }
        }
    }

    void bind(KireiOverlay overlay) {
        this.overlay = overlay;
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
            case INPUT_MODE:
                pressKey(KeyEvent.KEYCODE_A);
                autoMode = !autoMode;
                card.on = autoMode;
                if (overlay != null) {
                    overlay.refreshCards();
                    overlay.showToast(autoMode ? "自动播放已开启" : "自动播放已关闭");
                }
                break;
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

    /** Sends a key press through the engine's own key mapping. */
    private void pressKey(int keyCode) {
        long now = SystemClock.uptimeMillis();
        artemis.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        artemis.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
    }
}
