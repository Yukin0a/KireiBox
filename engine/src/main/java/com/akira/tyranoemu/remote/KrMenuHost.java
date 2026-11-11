package com.akira.tyranoemu.remote;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceView;

import com.yuki.yukihub.overlay.KireiGameMenuItem;
import com.yuki.yukihub.overlay.KireiMenuCard;
import com.yuki.yukihub.overlay.KireiMenuHost;
import com.yuki.yukihub.overlay.KireiOverlay;

import java.io.File;
import java.util.List;
import java.util.Locale;

import bridge.NativeBridge;
import org.cocos2dx.lib.Cocos2dxRenderer;
import org.tvp.kirikiri2.KR2Activity;

/**
 * KRKR side of the shared in-game menu. Replaces the Kirikiroid2 menu bar: the game menu and exit
 * fire the hidden native buttons, touch / mouse mode calls the engine directly. There is no
 * keyboard card: the engine opens the keyboard itself when a game asks for text.
 */
final class KrMenuHost implements KireiMenuHost {
    private static final String TAG = "KrMenuHost";
    private static final int ATTACH_ATTEMPTS = 20;
    private static final long ATTACH_RETRY_MS = 500L;

    private final KirikiroidLauncherBaseActivity activity;
    private final long startedAt = SystemClock.elapsedRealtime();
    private final KireiMenuCard[] cards = KireiMenuCard.standardCards();
    private KireiOverlay overlay;
    private Bitmap cover;
    private boolean coverLoaded;
    private int attachAttempts;
    private volatile boolean upscaleUnsupported;
    /** Super resolution pass after every engine frame (GL thread). */
    private final Cocos2dxRenderer.FrameHook upscaleHook = new Cocos2dxRenderer.FrameHook() {
        @Override
        public void onContextCreated() {
            NativeBridge.krUpscaleContextCreated();
        }

        @Override
        public void afterFrame() {
            if (upscaleUnsupported) return;
            if (NativeBridge.krUpscaleFrame() == 0) {
                upscaleUnsupported = true;
                Cocos2dxRenderer.setFrameHook(null);
                activity.runOnUiThread(() -> {
                    if (overlay != null) overlay.upscaleUnavailable("这台设备的图形驱动不支持超分辨率（需要 OpenGL ES 3 和半精度浮点渲染）");
                });
            }
        }
    };

    KrMenuHost(KirikiroidLauncherBaseActivity activity) {
        this.activity = activity;
    }

    void bind(KireiOverlay overlay) {
        this.overlay = overlay;
    }

    /** Hides the native menu bar once the game scene has it, then shows the floating button. */
    void attachToGame() {
        activity.runOnGLThread(() -> {
            int attached = safeCommand(NativeBridge.KR_MENU_ATTACH);
            int mouse = safeCommand(NativeBridge.KR_MENU_QUERY_MOUSE);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || overlay == null) return;
                if (mouse >= 0) setMouseMode(mouse == 1);
                overlay.show();
                if (attached != 1 && ++attachAttempts < ATTACH_ATTEMPTS) {
                    activity.getWindow().getDecorView().postDelayed(this::attachToGame, ATTACH_RETRY_MS);
                } else if (attached != 1) {
                    Log.w(TAG, "native menu bar not found; both menus stay available");
                }
            });
        });
    }

    @Override
    public String title() {
        Intent intent = activity.getIntent();
        String title = intent == null ? null : intent.getStringExtra("launchTitle");
        if (title != null && !title.trim().isEmpty()) return title.trim();
        String dir = intent == null ? null : intent.getStringExtra("gamedir");
        return dir == null || dir.isEmpty() ? "KRKR" : new File(dir).getName();
    }

    @Override
    public String subtitle() {
        long seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000L;
        long hours = seconds / 3600L;
        String time = hours > 0
                ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, (seconds / 60L) % 60L, seconds % 60L)
                : String.format(Locale.ROOT, "%02d:%02d", seconds / 60L, seconds % 60L);
        return "KRKR · 本次 " + time;
    }

    @Override
    public Bitmap cover() {
        if (coverLoaded) return cover;
        coverLoaded = true;
        Intent intent = activity.getIntent();
        String path = intent == null ? null : intent.getStringExtra("launchCoverPath");
        if (path == null || path.isEmpty()) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int target = Math.round(34 * activity.getResources().getDisplayMetrics().density * 2);
            int sample = 1;
            while (bounds.outHeight / (sample * 2) >= target) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            cover = BitmapFactory.decodeFile(path, options);
        } catch (Throwable ignored) {
            cover = null;
        }
        return cover;
    }

    @Override
    public SurfaceView surface() {
        return activity.getGLSurfaceView();
    }

    @Override
    public String gameKey() {
        Intent intent = activity.getIntent();
        String path = intent == null ? null : intent.getStringExtra("path");
        return path == null ? "krkr" : path;
    }

    @Override
    public KireiMenuCard[] cards() {
        return cards;
    }

    @Override
    public void onCardTapped(KireiMenuCard card) {
        switch (card.id) {
            case GAME_MENU:
                runCommand(NativeBridge.KR_MENU_GAME_MENU, result -> {
                    if (result < 0) toast("暂时无法打开游戏菜单");
                });
                break;
            case INPUT_MODE:
                runCommand(NativeBridge.KR_MENU_TOGGLE_MOUSE, result -> {
                    if (result < 0) {
                        toast("暂时无法切换输入模式");
                        return;
                    }
                    setMouseMode(result == 1);
                    toast(result == 1 ? "已切换到鼠标模式" : "已切换到触屏模式");
                });
                break;
            case EXIT:
                runCommand(NativeBridge.KR_MENU_EXIT, result -> {
                    if (result < 0) confirmHardExit();
                });
                break;
            default:
                break;
        }
    }

    @Override
    public void onUpscaleChanged(boolean enabled, int tier) {
        if (upscaleUnsupported) return;
        boolean applied;
        try {
            applied = NativeBridge.krUpscaleSet(enabled, tier);
        } catch (Throwable error) {
            Log.w(TAG, "krUpscaleSet failed", error);
            applied = false;
        }
        if (!applied) {
            if (enabled && overlay != null) {
                upscaleUnsupported = true;
                overlay.upscaleUnavailable("超分辨率暂时无法接入游戏画面");
            }
            return;
        }
        // Stays installed after switching off, so the GL thread can free the textures.
        if (enabled) Cocos2dxRenderer.setFrameHook(upscaleHook);
    }

    @Override
    public float upscaleGpuMs() {
        try {
            return NativeBridge.krUpscaleGpuMs();
        } catch (Throwable error) {
            return -1f;
        }
    }

    /** Leaving the game: no pass may outlive this activity. */
    void release() {
        Cocos2dxRenderer.setFrameHook(null);
    }

    @Override
    public boolean hasGameMenu() {
        return true;
    }

    @Override
    public void loadGameMenu(GameMenuCallback callback) {
        activity.runOnGLThread(() -> {
            String json;
            try {
                json = NativeBridge.krMenuTree();
            } catch (Throwable error) {
                Log.w(TAG, "krMenuTree failed", error);
                json = null;
            }
            List<KireiGameMenuItem> items = KireiGameMenuItem.parse(json);
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing()) callback.onGameMenu(items);
            });
        });
    }

    @Override
    public void clickGameMenuItem(KireiGameMenuItem item, Runnable done) {
        int[] path = item.path.clone();
        activity.runOnGLThread(() -> {
            int result;
            try {
                result = NativeBridge.krMenuClick(path);
            } catch (Throwable error) {
                Log.w(TAG, "krMenuClick failed", error);
                result = -1;
            }
            int finalResult = result;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing()) return;
                if (finalResult < 0) toast("菜单项暂时无法执行");
                done.run();
            });
        });
    }

    private void setMouseMode(boolean mouse) {
        for (KireiMenuCard card : cards) {
            if (card.id != KireiMenuCard.Id.INPUT_MODE) continue;
            card.on = mouse;
            card.label = mouse ? "鼠标模式" : "触屏模式";
            card.icon = mouse ? KireiMenuCard.ICON_MOUSE : KireiMenuCard.ICON_TOUCH;
        }
        if (overlay != null) overlay.refreshCards();
    }

    /** The game did not take the close request (no native menu): ask, then end the process. */
    private void confirmHardExit() {
        new AlertDialog.Builder(activity)
                .setTitle("退出游戏")
                .setMessage("未存档的进度会丢失。")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出", (dialog, which) -> KR2Activity.exit())
                .show();
    }

    private void toast(String text) {
        if (overlay != null) overlay.showToast(text);
    }

    private interface Result {
        void accept(int result);
    }

    private void runCommand(int command, Result onResult) {
        activity.runOnGLThread(() -> {
            int result = safeCommand(command);
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing()) onResult.accept(result);
            });
        });
    }

    private static int safeCommand(int command) {
        try {
            return NativeBridge.krMenuCommand(command);
        } catch (Throwable error) {
            Log.w(TAG, "krMenuCommand " + command + " failed", error);
            return -1;
        }
    }
}
