package com.yuri.onscripter;

import android.app.AlertDialog;
import android.view.KeyEvent;
import android.view.SurfaceView;

import com.yuki.yukihub.overlay.KireiIntentMenuHost;
import com.yuki.yukihub.overlay.KireiMenuCard;
import com.yuki.yukihub.overlay.KireiOverlay;
import com.yuki.yukihub.overlay.KireiScreenUpscale;

import org.libsdl.app.SDLActivity;

/**
 * ONScripter side of the shared in-game menu, in place of the old on-screen key columns: the game
 * menu card sends ESC (ONScripter's right-click menu), the third card toggles auto-advance (the A
 * key), exit asks first. Super resolution rebuilds the picture right before SDL presents it.
 */
final class OnsMenuHost extends KireiIntentMenuHost {
    private static final int SIZE_ATTEMPTS = 40;

    private final ONScripter ons;
    private final KireiMenuCard[] cards = KireiMenuCard.standardCards();
    private KireiOverlay overlay;
    private boolean autoMode;
    private boolean upscaleInstalled;
    private boolean upscaleFailed;

    OnsMenuHost(ONScripter ons) {
        super(ons, "ONS");
        this.ons = ons;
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
        return ons.gameSurface();
    }

    @Override
    public KireiMenuCard[] cards() {
        return cards;
    }

    @Override
    public void onCardTapped(KireiMenuCard card) {
        switch (card.id) {
            case GAME_MENU:
                pressKey(KeyEvent.KEYCODE_ESCAPE);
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
                new AlertDialog.Builder(ons)
                        .setTitle("退出游戏")
                        .setMessage("未存档的进度会丢失。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("退出", (dialog, which) -> ons.finish())
                        .show();
                break;
            default:
                break;
        }
    }

    @Override
    public void onUpscaleChanged(boolean enabled, int tier) {
        if (upscaleFailed) return;
        if (enabled && !upscaleInstalled) {
            upscaleInstalled = KireiScreenUpscale.install(KireiScreenUpscale.ENGINE_ONS);
            if (!upscaleInstalled) {
                upscaleFailed = true;
                if (overlay != null) overlay.upscaleUnavailable("超分辨率暂时无法接入这个游戏的画面");
                return;
            }
        }
        if (!upscaleInstalled) return;
        applyUpscale(enabled, tier, 0);
    }

    /** The script sets the game size only once it runs; wait for it. */
    private void applyUpscale(boolean enabled, int tier, int attempt) {
        int[] size = ons.gameSize();
        android.util.Log.i("OnsMenuHost", "super resolution " + enabled + " game " + size[0] + "x" + size[1]);
        KireiScreenUpscale.set(enabled, tier, size[0], size[1]);
        if (enabled && (size[0] <= 0 || size[1] <= 0) && attempt < SIZE_ATTEMPTS && !ons.isFinishing()) {
            ons.getWindow().getDecorView().postDelayed(() -> applyUpscale(enabled, tier, attempt + 1), 500L);
        }
    }

    private static void pressKey(int keyCode) {
        SDLActivity.onNativeKeyDown(keyCode);
        SDLActivity.onNativeKeyUp(keyCode);
    }
}
