package com.yuki.engine.vn;

import android.app.AlertDialog;
import android.view.SurfaceView;

import com.yuki.yukihub.overlay.KireiIntentMenuHost;
import com.yuki.yukihub.overlay.KireiMenuCard;
import com.yuki.yukihub.overlay.KireiOverlay;

/**
 * SiglusEngine / FVP side of the shared in-game menu. The first card opens the keys both engines
 * take (Escape = the game's own menu / cancel, Enter, Space); the third card holds Ctrl down for
 * skipping until tapped again. These engines draw with Vulkan, which the super resolution pass
 * (GLES) cannot reach, so that card says so instead.
 */
final class VnMenuHost extends KireiIntentMenuHost {
    private final VnGameActivity game;
    private final KireiMenuCard[] cards = KireiMenuCard.standardCards();
    private final KireiMenuCard[] keys = {
            KireiMenuCard.key("ESC 菜单 / 返回", KireiMenuCard.ICON_ESCAPE, VnNative.VK_ESCAPE, true),
            KireiMenuCard.key("OK 确定", KireiMenuCard.ICON_CHECK, VnNative.VK_RETURN, true),
            KireiMenuCard.key("NEXT 下一句", KireiMenuCard.ICON_NEXT, VnNative.VK_SPACE, true),
    };
    private KireiOverlay overlay;
    private boolean skipHeld;

    VnMenuHost(VnGameActivity game, String engineLabel) {
        super(game, engineLabel);
        this.game = game;
        for (KireiMenuCard card : cards) {
            if (card.id == KireiMenuCard.Id.GAME_MENU) card.label = "按键";
            if (card.id == KireiMenuCard.Id.INPUT_MODE) {
                card.label = "快进";
                card.icon = KireiMenuCard.ICON_FAST;
            }
        }
    }

    void bind(KireiOverlay overlay) {
        this.overlay = overlay;
    }

    @Override
    public SurfaceView surface() {
        return game.gameSurface();
    }

    @Override
    public KireiMenuCard[] cards() {
        return cards;
    }

    @Override
    public KireiMenuCard[] keyCards() {
        return keys;
    }

    @Override
    public void onKeyTapped(KireiMenuCard key) {
        // After the panel's close animation, so the game sees the key with the panel gone.
        game.getWindow().getDecorView().postDelayed(() -> game.tapKey(key.code), 120L);
    }

    @Override
    public void onCardTapped(KireiMenuCard card) {
        switch (card.id) {
            case GAME_MENU:
                game.tapKey(VnNative.VK_ESCAPE);
                break;
            case INPUT_MODE:
                skipHeld = !skipHeld;
                card.on = skipHeld;
                game.sendKey(VnNative.VK_CONTROL, skipHeld);
                if (overlay != null) {
                    overlay.refreshCards();
                    overlay.showToast(skipHeld ? "快进中，再点一次停止" : "已停止快进");
                }
                break;
            case EXIT:
                new AlertDialog.Builder(game)
                        .setTitle("退出游戏")
                        .setMessage("未存档的进度会丢失。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("退出", (dialog, which) -> game.finish())
                        .show();
                break;
            default:
                break;
        }
    }

    @Override
    public void onUpscaleChanged(boolean enabled, int tier) {
        if (enabled && overlay != null) overlay.upscaleUnavailable("这个引擎用 Vulkan 绘制，暂不支持超分辨率");
    }

    /** Lets go of a held skip, e.g. when the game goes to the background. */
    void releaseHeldKeys() {
        if (!skipHeld) return;
        skipHeld = false;
        game.sendKey(VnNative.VK_CONTROL, false);
        for (KireiMenuCard card : cards) {
            if (card.id == KireiMenuCard.Id.INPUT_MODE) card.on = false;
        }
        if (overlay != null) overlay.refreshCards();
    }
}
