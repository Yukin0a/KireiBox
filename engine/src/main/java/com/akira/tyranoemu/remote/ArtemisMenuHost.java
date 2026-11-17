package com.akira.tyranoemu.remote;

import android.app.AlertDialog;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.SurfaceView;

import com.yuki.yukihub.overlay.KireiIntentMenuHost;
import com.yuki.yukihub.overlay.KireiMenuCard;
import com.yuki.yukihub.overlay.KireiOverlay;
import com.yuki.yukihub.overlay.KireiScreenUpscale;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Artemis side of the shared in-game menu. The cards go through the engine's own key mapping in
 * {@link com.ies_net.artemis.ArtemisActivity}: the game menu is the Back key (what the hardware
 * button does), auto-advance is the A key. Super resolution rebuilds the picture right before the
 * engine swaps buffers, using the game size from its system.ini.
 */
final class ArtemisMenuHost extends KireiIntentMenuHost {
    private static final String TAG = "ArtemisMenuHost";
    private static final Pattern WIDTH = Pattern.compile("(?im)^\\s*WIDTH\\s*=\\s*(\\d+)");
    private static final Pattern HEIGHT = Pattern.compile("(?im)^\\s*HEIGHT\\s*=\\s*(\\d+)");

    private final ArtemisLauncherBaseActivity artemis;
    private final KireiMenuCard[] cards = KireiMenuCard.standardCards();
    private KireiOverlay overlay;
    private boolean autoMode;
    private boolean upscaleInstalled;
    private boolean upscaleFailed;
    private int[] gameSize;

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
        if (upscaleFailed) return;
        if (enabled && !upscaleInstalled) {
            int[] size = gameSize();
            upscaleInstalled = size != null && KireiScreenUpscale.install(KireiScreenUpscale.ENGINE_ARTEMIS);
            if (!upscaleInstalled) {
                upscaleFailed = true;
                if (overlay != null) {
                    overlay.upscaleUnavailable(size == null
                            ? "读不到这个游戏的分辨率（system.ini），暂时无法超分"
                            : "超分辨率暂时无法接入这个游戏的画面");
                }
                return;
            }
        }
        if (!upscaleInstalled) return;
        int[] size = gameSize();
        KireiScreenUpscale.set(enabled, tier, size[0], size[1]);
        if (enabled) {
            watchScreenModel(() -> {
                if (overlay != null) {
                    overlay.upscaleUnavailable("这个游戏的画面经过引擎自己的滤镜处理，取不回原始像素，超分已关闭");
                }
            });
        }
    }

    /** Sends a key press through the engine's own key mapping. */
    private void pressKey(int keyCode) {
        long now = SystemClock.uptimeMillis();
        artemis.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        artemis.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
    }

    /** WIDTH / HEIGHT from the game's system.ini, or null. */
    private int[] gameSize() {
        if (gameSize != null) return gameSize;
        String path = gamePath();
        if (path == null) return null;
        if (path.startsWith("file://")) path = path.substring("file://".length());
        File root = new File(path);
        File ini = null;
        File[] files = root.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile() && file.getName().equalsIgnoreCase("system.ini")) ini = file;
            }
        }
        if (ini == null) return null;
        StringBuilder text = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(ini), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null && text.length() < 65536) text.append(line).append('\n');
        } catch (Throwable error) {
            Log.w(TAG, "system.ini unreadable", error);
            return null;
        }
        Matcher w = WIDTH.matcher(text);
        Matcher h = HEIGHT.matcher(text);
        if (!w.find() || !h.find()) return null;
        try {
            int width = Integer.parseInt(w.group(1));
            int height = Integer.parseInt(h.group(1));
            if (width < 16 || height < 16 || width > 8192 || height > 8192) return null;
            gameSize = new int[] {width, height};
            Log.i(TAG, "game size " + width + "x" + height);
        } catch (NumberFormatException error) {
            return null;
        }
        return gameSize;
    }
}
