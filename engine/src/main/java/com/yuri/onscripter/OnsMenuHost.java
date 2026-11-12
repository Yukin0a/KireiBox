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
 * ONScripter side of the shared in-game menu. The game menu card opens a grid with the keys the
 * old on-screen columns had (ESC, skip, auto, OK, next, menu); the third card toggles auto-advance
 * (the A key), exit asks first. Super resolution rebuilds the picture right before SDL presents it.
 */
final class OnsMenuHost extends KireiIntentMenuHost {
    private static final int SIZE_ATTEMPTS = 40;

    private final ONScripter ons;
    private final KireiMenuCard[] cards = KireiMenuCard.standardCards();
    private KireiOverlay overlay;
    private boolean autoMode;
    /** Skip held down (Ctrl), like keeping a finger on the old SKIP button. */
    private boolean skipHeld;
    private boolean upscaleInstalled;
    private boolean upscaleFailed;

    OnsMenuHost(ONScripter ons) {
        super(ons, "ONS");
        this.ons = ons;
        for (KireiMenuCard card : cards) {
            if (card.id == KireiMenuCard.Id.GAME_MENU) card.label = "按键";
            if (card.id == KireiMenuCard.Id.INPUT_MODE) {
                card.label = "自动播放";
                card.icon = KireiMenuCard.ICON_PLAY;
            }
        }
    }

    void bind(KireiOverlay overlay) {
        this.overlay = overlay;
        // The present hook is installed in ONScripter.onCreate; with it in place the picture is
        // redrawn crisply even with super resolution off (not for a stretched picture).
        upscaleInstalled = ons.upscaleHookInstalled();
        if (upscaleInstalled && !ons.stretchedPicture()) pollPlainSize(0);
    }

    /** The script sets the game size only once it runs; the crisp redraw starts once it is known. */
    private void pollPlainSize(int attempt) {
        int[] size = ons.gameSize();
        if (size[0] > 0 && size[1] > 0) {
            KireiScreenUpscale.setPlain(true, size[0], size[1]);
        } else if (attempt < SIZE_ATTEMPTS && !ons.isFinishing()) {
            ons.getWindow().getDecorView().postDelayed(() -> pollPlainSize(attempt + 1), 500L);
        }
    }

    @Override
    public SurfaceView surface() {
        return ons.gameSurface();
    }

    @Override
    public KireiMenuCard[] cards() {
        return cards;
    }

    /**
     * The keys of the old on-screen columns, as a card grid behind the game menu card: three
     * columns by two rows, which still fits the short side of a tall (20:9 and wider) phone.
     */
    private final KireiMenuCard[] keys = {
            KireiMenuCard.key("ESC 返回", KireiMenuCard.ICON_ESCAPE, KeyEvent.KEYCODE_ESCAPE, true),
            KireiMenuCard.key("SKIP 快进", KireiMenuCard.ICON_FAST, KeyEvent.KEYCODE_CTRL_LEFT, false),
            KireiMenuCard.key("AUTO 自动", KireiMenuCard.ICON_PLAY, KeyEvent.KEYCODE_A, false),
            KireiMenuCard.key("OK 确定", KireiMenuCard.ICON_CHECK, KeyEvent.KEYCODE_ENTER, true),
            KireiMenuCard.key("NEXT 下一句", KireiMenuCard.ICON_NEXT, KeyEvent.KEYCODE_SPACE, true),
            KireiMenuCard.key("MENU 菜单", KireiMenuCard.ICON_LIST, KeyEvent.KEYCODE_MENU, true),
    };

    @Override
    public KireiMenuCard[] keyCards() {
        for (KireiMenuCard key : keys) {
            if (key.code == KeyEvent.KEYCODE_CTRL_LEFT) key.on = skipHeld;
            if (key.code == KeyEvent.KEYCODE_A) key.on = autoMode;
        }
        return keys;
    }

    @Override
    public void onKeyTapped(KireiMenuCard key) {
        if (key.code == KeyEvent.KEYCODE_CTRL_LEFT) {
            // Held like a finger on the old SKIP button, until tapped again.
            skipHeld = !skipHeld;
            key.on = skipHeld;
            if (skipHeld) {
                SDLActivity.onNativeKeyDown(KeyEvent.KEYCODE_CTRL_LEFT);
            } else {
                SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_CTRL_LEFT);
            }
            if (overlay != null) overlay.showToast(skipHeld ? "快进中，再点一次停止" : "已停止快进");
        } else if (key.code == KeyEvent.KEYCODE_A) {
            toggleAuto();
        } else {
            // After the panel's close animation, so the game sees the key with the panel gone.
            ons.getWindow().getDecorView().postDelayed(() -> pressKey(key.code), 120L);
        }
    }

    /** Lets go of a held skip, e.g. when the game goes to the background. */
    void releaseHeldKeys() {
        if (!skipHeld) return;
        skipHeld = false;
        keyCards();
        SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_CTRL_LEFT);
    }

    private void toggleAuto() {
        pressKey(KeyEvent.KEYCODE_A);
        autoMode = !autoMode;
        for (KireiMenuCard card : cards) {
            if (card.id == KireiMenuCard.Id.INPUT_MODE) card.on = autoMode;
        }
        for (KireiMenuCard key : keys) {
            if (key.code == KeyEvent.KEYCODE_A) key.on = autoMode;
        }
        if (overlay != null) {
            overlay.refreshCards();
            overlay.showToast(autoMode ? "自动播放已开启" : "自动播放已关闭");
        }
    }

    @Override
    public void onCardTapped(KireiMenuCard card) {
        switch (card.id) {
            case GAME_MENU:
                pressKey(KeyEvent.KEYCODE_ESCAPE);
                break;
            case INPUT_MODE:
                toggleAuto();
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
        // ONScripter redraws only when its picture changes: the switch shows with the next change.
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
