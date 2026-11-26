package com.yuri.onscripter;

import android.app.AlertDialog;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.View;

import com.yuki.yukihub.overlay.KireiIntentMenuHost;
import com.yuki.yukihub.overlay.KireiMenuCard;
import com.yuki.yukihub.overlay.KireiMouseCursor;
import com.yuki.yukihub.overlay.KireiOverlay;
import com.yuki.yukihub.overlay.KireiScreenUpscale;
import com.yuki.yukihub.overlay.KireiTrackpad;

import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLSurface;

/**
 * ONScripter side of the shared in-game menu. The game menu card opens a grid with the keys the
 * old on-screen columns had (ESC, skip, auto, OK, next, menu); the third card switches
 * 触屏模式 / 鼠标模式 like Kirikiroid2's (auto-advance stays on the key grid), exit asks first.
 * Super resolution rebuilds the picture right before SDL presents it.
 *
 * <p>Mouse mode: fingers on the game surface drive a {@link KireiTrackpad} instead of reaching SDL
 * as touches; the cursor is sent to SDL as real mouse motion (so buttons light up under it) and a
 * tap as a left click, a two-finger tap as a right click.
 */
final class OnsMenuHost extends KireiIntentMenuHost {
    private static final int SIZE_ATTEMPTS = 40;
    private static final long CLICK_HOLD_MS = 60L;

    private final ONScripter ons;
    private final KireiMenuCard[] cards = KireiMenuCard.standardCards();
    private KireiOverlay overlay;
    private boolean autoMode;
    /** Skip held down (Ctrl), like keeping a finger on the old SKIP button. */
    private boolean skipHeld;
    private boolean upscaleInstalled;
    private boolean upscaleFailed;
    private boolean mouseMode;
    private KireiMouseCursor pointer;
    private KireiTrackpad trackpad;
    private View inputSurface;

    OnsMenuHost(ONScripter ons) {
        super(ons, "ONS");
        this.ons = ons;
        for (KireiMenuCard card : cards) {
            if (card.id == KireiMenuCard.Id.GAME_MENU) card.label = "按键";
        }
    }

    void bind(KireiOverlay overlay) {
        this.overlay = overlay;
        // The present hook is installed in ONScripter.onCreate. With super resolution off the
        // picture is left exactly as ONScripter draws it.
        upscaleInstalled = ons.upscaleHookInstalled();
        installTouchRouting();
        setMouseMode(KireiMouseCursor.rememberedMouse(ons, gameKey()), false);
    }

    void release() {
        if (pointer != null) pointer.release();
        pointer = null;
    }

    /**
     * Puts a router in front of SDL's own touch handling ({@link SDLSurface#touchRouter}): touch
     * mode hands every event to SDL as before, mouse mode to the trackpad.
     */
    private void installTouchRouting() {
        SurfaceView surface = ons.gameSurface();
        if (!(surface instanceof SDLSurface) || surface == inputSurface) return;
        SDLSurface sdl = (SDLSurface) surface;
        inputSurface = sdl;
        float dp = ons.getResources().getDisplayMetrics().density;
        trackpad = new KireiTrackpad(10f * dp, new KireiTrackpad.Target() {
            @Override
            public void onCursorMoved(float x, float y) {
                // ACTION_MOVE with no button: this SDL build ignores the hover action code.
                SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, x, y, false);
                movePointer(x, y);
            }

            @Override
            public void onClick(float x, float y, boolean right) {
                int button = right ? MotionEvent.BUTTON_SECONDARY : MotionEvent.BUTTON_PRIMARY;
                SDLActivity.onNativeMouse(button, MotionEvent.ACTION_DOWN, x, y, false);
                // Released a few frames later: ONScripter reads the press and the release in
                // separate passes of its event loop, and drops a click that comes in one.
                sdl.postDelayed(() -> SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, x, y, false), CLICK_HOLD_MS);
            }
        });
        trackpad.setBounds(sdl.getWidth(), sdl.getHeight());
        sdl.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            trackpad.setBounds(r - l, b - t);
            if (!mouseMode) return;
            trackpad.ensureCursor();
            if (trackpad.x() >= 0f) movePointer(trackpad.x(), trackpad.y());
        });
        sdl.touchRouter = (v, event) -> {
            // A real mouse (or touchpad) keeps working as a mouse in both modes.
            boolean fromMouse = event.getSource() == 8194 || event.getSource() == 12290;
            if (!mouseMode || fromMouse) return false;
            trackpad.setBounds(sdl.getWidth(), sdl.getHeight());
            trackpad.onTouch(event);
            return true;
        };
    }

    private final int[] surfaceInWindow = new int[2];

    /** The pointer is drawn in window coordinates; the trackpad works in the surface's. */
    private void movePointer(float x, float y) {
        if (pointer == null || inputSurface == null) return;
        inputSurface.getLocationInWindow(surfaceInWindow);
        pointer.moveTo(x + surfaceInWindow[0], y + surfaceInWindow[1]);
    }

    private void setMouseMode(boolean mouse, boolean announce) {
        if (mouse && trackpad == null) {
            if (announce && overlay != null) overlay.showToast("暂时无法切换到鼠标模式");
            mouse = false;
        }
        mouseMode = mouse;
        if (mouse) {
            if (pointer == null) pointer = new KireiMouseCursor(ons);
            pointer.setVisible(true);
            if (inputSurface != null) trackpad.setBounds(inputSurface.getWidth(), inputSurface.getHeight());
            trackpad.ensureCursor();
            if (trackpad.x() >= 0f) movePointer(trackpad.x(), trackpad.y());
        } else if (pointer != null) {
            pointer.setVisible(false);
        }
        for (KireiMenuCard card : cards) {
            if (card.id != KireiMenuCard.Id.INPUT_MODE) continue;
            card.on = mouse;
            card.label = mouse ? "鼠标模式" : "触屏模式";
            card.icon = mouse ? KireiMenuCard.ICON_MOUSE : KireiMenuCard.ICON_TOUCH;
        }
        if (overlay != null) {
            overlay.refreshCards();
            if (announce) overlay.showToast(mouse ? "已切换到鼠标模式：滑动移动指针，轻点点击，双指轻点右键" : "已切换到触屏模式");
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
                installTouchRouting();
                setMouseMode(!mouseMode, true);
                KireiMouseCursor.rememberMouse(ons, gameKey(), mouseMode);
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
        if (enabled) {
            // ONScripter's own sharpening (its 锐化 setting) filters the picture past recovery; it is
            // left out at the next launch while super resolution is on (ONScripter.onCreate).
            watchScreenModel(() -> {
                if (overlay != null) {
                    overlay.showToast("这局游戏开着 ONS「锐化」，取不回原始像素，超分暂不生效；重进游戏后自动接管");
                }
            });
        }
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
