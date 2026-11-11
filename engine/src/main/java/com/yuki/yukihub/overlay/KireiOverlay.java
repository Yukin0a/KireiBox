package com.yuki.yukihub.overlay;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The shared in-game menu: a round floating button on the screen edge and the card-table panel.
 *
 * One instance per engine activity. It sits in a full-screen layer above the game but only takes
 * touches that land on the button or the open panel; everything else falls through to the game.
 * While nothing is open it draws nothing and runs no timers except the one-shot idle tuck.
 *
 * The button's position, opacity and press scale each have their own animator, so a tap, a drag
 * and the idle tuck can overlap without one cancelling another halfway.
 */
public final class KireiOverlay {
    private static final long IDLE_TUCK_MS = 2500L;
    private static final int BLUR_SCALE = 8;
    private static final float TUCKED_ALPHA = 0.6f;
    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.3f, 0f, 0.1f, 1f);

    private final Activity activity;
    private final KireiMenuHost host;
    private final KireiOverlayPrefs prefs;
    private final KireiOverlayPalette palette;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float dp;
    private final int touchSlop;
    private final Layer layer;
    private final KireiFabView fab;
    private final KireiPanelView panel;
    private final TextView toast;
    private final View flash;
    private final KireiMenuCard[] cards;
    private final KireiStats stats;
    private final KireiLetterbox letterbox = new KireiLetterbox();
    private final Rect hitRect = new Rect();

    private boolean shown;
    private boolean open;
    private boolean tucked;
    private boolean right;
    private float fraction;
    private int safeLeft;
    private int safeTop;
    private int safeRight;
    private int safeBottom;
    /** Punch holes and notches; the button only steps around them where it would overlap. */
    private final List<Rect> cutouts = new ArrayList<>();
    private ValueAnimator fabMove;
    private ValueAnimator fabFade;
    private int blurRequest;
    private HandlerThread blurThread;
    private Handler blurWorker;
    private final Runnable tuckRunnable = () -> setTucked(true);
    private final Runnable hideToast = this::hideToastNow;
    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            if (!open) return;
            panel.setSubtitle(host.subtitle());
            handler.postDelayed(this, 1000L - SystemClock.elapsedRealtime() % 1000L);
        }
    };

    private KireiOverlay(Activity activity, ViewGroup parent, KireiMenuHost host, boolean darkPanel) {
        this.activity = activity;
        this.host = host;
        this.prefs = new KireiOverlayPrefs(activity, host.gameKey());
        this.palette = KireiOverlayPalette.of(darkPanel);
        this.dp = activity.getResources().getDisplayMetrics().density;
        this.touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        this.right = prefs.fabOnRight();
        this.fraction = prefs.fabFraction();
        this.cards = host.cards();
        for (KireiMenuCard card : cards) {
            if (card.id == KireiMenuCard.Id.UPSCALE) card.on = prefs.upscaleEnabled();
        }

        layer = new Layer(activity);
        layer.setClipChildren(false);
        fab = new KireiFabView(activity);
        panel = new KireiPanelView(activity, new PanelListener());
        panel.setPalette(palette);
        panel.setCards(cards);
        panel.setVisibility(View.GONE);
        toast = new TextView(activity);
        flash = new View(activity);
        stats = new KireiStats(panel::setStats);

        int size = fabSize();
        layer.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        layer.addView(fab, new FrameLayout.LayoutParams(size, size));
        flash.setBackgroundColor(Color.WHITE);
        flash.setAlpha(0f);
        flash.setVisibility(View.GONE);
        layer.addView(flash, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        configureToast();
        fab.setVisibility(View.GONE);

        layer.setOnApplyWindowInsetsListener((view, insets) -> {
            int l = 0;
            int t = 0;
            int r = 0;
            int b = 0;
            List<Rect> holes = new ArrayList<>();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) {
                    l = cutout.getSafeInsetLeft();
                    t = cutout.getSafeInsetTop();
                    r = cutout.getSafeInsetRight();
                    b = cutout.getSafeInsetBottom();
                    holes.addAll(cutout.getBoundingRects());
                }
            }
            boolean changed = !holes.equals(cutouts)
                    || l != safeLeft || t != safeTop || r != safeRight || b != safeBottom;
            cutouts.clear();
            cutouts.addAll(holes);
            safeLeft = l;
            safeTop = t;
            safeRight = r;
            safeBottom = b;
            if (changed) view.post(this::snapFab);
            return insets;
        });
        layer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) {
                if (open) close();
                snapFab();
            }
        });
        parent.addView(layer, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        layer.requestApplyInsets();
    }

    /** Adds the menu layer on top of {@code parent}. The button stays hidden until {@link #show()}. */
    public static KireiOverlay attach(Activity activity, ViewGroup parent, KireiMenuHost host, boolean darkPanel) {
        return new KireiOverlay(activity, parent, host, darkPanel);
    }

    /** Reveals the floating button, e.g. once the launch screen has gone. */
    public void show() {
        if (shown) return;
        shown = true;
        layer.bringToFront();
        fab.setVisibility(View.VISIBLE);
        fab.setAlpha(0f);
        snapFab();
        fadeFab(1f, 200L);
        scheduleTuck();
        // Super resolution is remembered per game and comes back on with it.
        if (prefs.upscaleEnabled()) host.onUpscaleChanged(true, prefs.upscaleTier());
        // Learn the letterbox early, while the first scene (usually a bright logo) is up.
        handler.postDelayed(() -> captureSurface(null), 600L);
    }

    /** The host cannot run super resolution here: switch it off and say why. */
    public void upscaleUnavailable(String reason) {
        setUpscale(false, prefs.upscaleTier());
        showToast(reason);
    }

    public boolean isOpen() {
        return open;
    }

    /** Re-reads card labels and states the host changed. */
    public void refreshCards() {
        panel.setCards(cards);
    }

    /** Back closes a sub-page or menu level first, then the panel. Returns true when consumed. */
    public boolean handleKey(KeyEvent event) {
        if (!open || event.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !panel.goBack()) close();
        return true;
    }

    /** A short pill at the bottom of the screen. */
    public void showToast(String text) {
        handler.removeCallbacks(hideToast);
        toast.setText(text);
        toast.setVisibility(View.VISIBLE);
        toast.animate().cancel();
        toast.animate().alpha(1f).setDuration(150L).start();
        handler.postDelayed(hideToast, Math.max(1600L, text.length() * 90L));
    }

    public void detach() {
        handler.removeCallbacksAndMessages(null);
        if (fabMove != null) fabMove.cancel();
        if (fabFade != null) fabFade.cancel();
        stats.release();
        if (blurThread != null) blurThread.quitSafely();
        ViewGroup parent = (ViewGroup) layer.getParent();
        if (parent != null) parent.removeView(layer);
    }

    // ---- open / close --------------------------------------------------------------------------

    private void toggle() {
        if (open) close(); else open();
    }

    private void open() {
        if (open || !shown || layer.getWidth() == 0) return;
        open = true;
        handler.removeCallbacks(tuckRunnable);
        setTucked(false);
        fab.setOpen(true, true);
        layer.bringToFront();

        float gap = 10 * dp;
        float availH = layer.getHeight() - safeTop - safeBottom - 2 * margin();
        float availW = layer.getWidth() - safeLeft - safeRight - fabSize() - 2 * margin() - gap - margin();
        panel.reset();
        panel.fit(availW, availH);
        panel.setUpscale(prefs.upscaleEnabled(), prefs.upscaleTier());
        panel.setUpscaleGpuMs(host.upscaleGpuMs());
        panel.setButtonSettings(prefs.tuckWhenIdle(), right);
        panel.setHeader(host.title(), host.subtitle(), host.cover());
        panel.setCards(cards);
        float panelW = panel.panelWidth();
        float panelH = panel.currentHeight();
        float fabX = activeFabX();
        float x = right ? fabX - gap - panelW : fabX + fabSize() + gap;
        x = clamp(x, safeLeft + margin(), layer.getWidth() - safeRight - margin() - panelW);
        float y = clamp(fabCenterY() - panelH / 2f, safeTop + margin(), layer.getHeight() - safeBottom - margin() - panelH);
        // Exact size up front, so the first frame never draws into a stale, smaller box.
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        params.width = (int) Math.ceil(panelW);
        params.height = (int) Math.ceil(Math.max(availH, panel.mainHeight()));
        panel.setLayoutParams(params);
        panel.setTranslationX(0f);
        panel.setTranslationY(0f);
        panel.setX(x);
        panel.setY(y);
        revealPanel();
        captureSurface(++blurRequest);
        stats.start();
        handler.removeCallbacks(clockTick);
        handler.postDelayed(clockTick, 1000L - SystemClock.elapsedRealtime() % 1000L);
    }

    /**
     * Fades and scales the panel in from the button side. No slide and no temporary hardware
     * layer: some vendor renderers leave the strip a sliding layer newly covers undrawn.
     */
    private void revealPanel() {
        panel.animate().cancel();
        panel.setVisibility(View.VISIBLE);
        panel.setPivotX(right ? panel.panelWidth() : 0f);
        panel.setPivotY(panel.currentHeight() / 2f);
        panel.setAlpha(0f);
        panel.setScaleX(0.95f);
        panel.setScaleY(0.95f);
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(150L)
                .setInterpolator(EASE_OUT)
                .withEndAction(() -> {
                    panel.invalidate();
                    layer.invalidate();
                })
                .start();
    }

    private void close() {
        if (!open) return;
        open = false;
        blurRequest++;
        stats.stop();
        handler.removeCallbacks(clockTick);
        panel.cancelPress();
        fab.setOpen(false, true);
        panel.animate().cancel();
        if (panel.getVisibility() == View.VISIBLE) {
            panel.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f).setDuration(110L)
                    .setInterpolator(EASE)
                    .withEndAction(() -> {
                        if (open) return;
                        panel.setVisibility(View.GONE);
                        panel.reset();
                    }).start();
        }
        scheduleTuck();
    }

    /**
     * Copies the whole game surface at 1/8 scale. The copy teaches the letterbox detector and,
     * when {@code request} is the current open, becomes the panel's blurred background.
     */
    private void captureSurface(Integer request) {
        SurfaceView surface = host.surface();
        if (surface == null || surface.getWidth() <= 0 || surface.getHeight() <= 0
                || !surface.getHolder().getSurface().isValid()) {
            return;
        }
        int[] surfaceLoc = new int[2];
        int[] layerLoc = new int[2];
        surface.getLocationInWindow(surfaceLoc);
        layer.getLocationInWindow(layerLoc);
        float surfaceLeft = surfaceLoc[0] - layerLoc[0];
        float surfaceTop = surfaceLoc[1] - layerLoc[1];
        int surfaceW = surface.getWidth();
        int surfaceH = surface.getHeight();
        Bitmap small;
        try {
            small = Bitmap.createBitmap(Math.max(8, surfaceW / BLUR_SCALE), Math.max(8, surfaceH / BLUR_SCALE),
                    Bitmap.Config.ARGB_8888);
        } catch (Throwable error) {
            return;
        }
        Handler worker = blurWorker();
        try {
            PixelCopy.request(surface, small, result -> {
                if (result != PixelCopy.SUCCESS) return;
                worker.post(() -> {
                    letterbox.learn(small);
                    if (request == null) return;
                    KireiBlur.blurInPlace(small, 3);
                    handler.post(() -> {
                        if (request != blurRequest || !open) return;
                        panel.setBlur(small, surfaceLeft, surfaceTop, surfaceW, surfaceH);
                    });
                });
            }, handler);
        } catch (Throwable ignored) {
            // The panel keeps its solid background.
        }
    }

    private Handler blurWorker() {
        if (blurWorker == null) {
            blurThread = new HandlerThread("KireiBlur");
            blurThread.start();
            blurWorker = new Handler(blurThread.getLooper());
        }
        return blurWorker;
    }

    // ---- floating button -----------------------------------------------------------------------

    private int fabSize() {
        return Math.round(44 * dp);
    }

    private float margin() {
        return 10 * dp;
    }

    private float activeFabX() {
        float inset = edgeInset();
        return right ? layer.getWidth() - inset - margin() - fabSize() : inset + margin();
    }

    private float tuckedFabX() {
        float inset = edgeInset();
        return right ? layer.getWidth() - inset - fabSize() / 2f : inset - fabSize() / 2f;
    }

    /**
     * How far the button must stay from its edge: the cutout's depth when the button's row
     * overlaps a punch hole or notch on that side, otherwise nothing, so the idle button really
     * sits half off the physical screen edge.
     */
    private float edgeInset() {
        float top = fabCenterY() - fabSize() / 2f - 4 * dp;
        float bottom = top + fabSize() + 8 * dp;
        float width = layer.getWidth();
        float inset = 0f;
        for (Rect hole : cutouts) {
            if (hole.bottom < top || hole.top > bottom) continue;
            if (right && hole.right >= width / 2f) inset = Math.max(inset, width - hole.left);
            if (!right && hole.left <= width / 2f) inset = Math.max(inset, hole.right);
        }
        return inset;
    }

    private float usableHeight() {
        return Math.max(0f, layer.getHeight() - safeTop - safeBottom - 2 * margin() - fabSize());
    }

    private float fabCenterY() {
        return safeTop + margin() + fabSize() / 2f + usableHeight() * fraction;
    }

    private float restingX() {
        return tucked ? tuckedFabX() : activeFabX();
    }

    /** Puts the button where its state says, without animation (layout or inset changes). */
    private void snapFab() {
        if (layer.getWidth() == 0) return;
        if (fabMove != null) fabMove.cancel();
        fab.setX(restingX());
        fab.setY(fabCenterY() - fabSize() / 2f);
        if (shown && (fabFade == null || !fabFade.isRunning())) fab.setAlpha(tucked ? TUCKED_ALPHA : 1f);
        updateExclusion();
    }

    private void moveFab(float x, float y, long duration) {
        if (fabMove != null) fabMove.cancel();
        float fromX = fab.getX();
        float fromY = fab.getY();
        if (Math.abs(fromX - x) < 0.5f && Math.abs(fromY - y) < 0.5f) {
            fab.setX(x);
            fab.setY(y);
            updateExclusion();
            return;
        }
        fabMove = ValueAnimator.ofFloat(0f, 1f);
        fabMove.setDuration(duration);
        fabMove.setInterpolator(EASE);
        fabMove.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            fab.setX(fromX + (x - fromX) * t);
            fab.setY(fromY + (y - fromY) * t);
        });
        fabMove.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!cancelled) updateExclusion();
            }
        });
        fabMove.start();
    }

    private void fadeFab(float target, long duration) {
        if (fabFade != null) fabFade.cancel();
        float from = fab.getAlpha();
        if (Math.abs(from - target) < 0.01f) {
            fab.setAlpha(target);
            return;
        }
        fabFade = ValueAnimator.ofFloat(from, target);
        fabFade.setDuration(duration);
        fabFade.setInterpolator(EASE);
        fabFade.addUpdateListener(a -> fab.setAlpha((float) a.getAnimatedValue()));
        fabFade.start();
    }

    private void setTucked(boolean tuck) {
        if (tuck && (open || dragging || target == TARGET_FAB || !prefs.tuckWhenIdle())) return;
        if (tucked == tuck) return;
        tucked = tuck;
        moveFab(restingX(), fabCenterY() - fabSize() / 2f, tuck ? 280L : 200L);
        fadeFab(tuck ? TUCKED_ALPHA : 1f, tuck ? 280L : 140L);
    }

    private void scheduleTuck() {
        handler.removeCallbacks(tuckRunnable);
        if (prefs.tuckWhenIdle()) handler.postDelayed(tuckRunnable, IDLE_TUCK_MS);
    }

    /** The visible part of the button, widened to a 48dp target when it is tucked. */
    private void fabHitRect(Rect out) {
        int x = Math.round(fab.getX());
        int y = Math.round(fab.getY());
        int size = fabSize();
        out.set(x, y, x + size, y + size);
        int min = Math.round(48 * dp);
        out.left = Math.max(0, out.left);
        out.right = Math.min(layer.getWidth(), out.right);
        if (out.width() < min) {
            if (out.left == 0) out.right = out.left + min; else out.left = out.right - min;
        }
        out.inset(-Math.round(4 * dp), -Math.round(6 * dp));
        out.left = Math.max(0, out.left);
        out.right = Math.min(layer.getWidth(), out.right);
    }

    private void updateExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !shown) return;
        fabHitRect(hitRect);
        layer.setSystemGestureExclusionRects(Collections.singletonList(new Rect(hitRect)));
    }

    // ---- touches -------------------------------------------------------------------------------

    private static final int TARGET_NONE = 0;
    private static final int TARGET_PANEL = 1;
    private static final int TARGET_FAB = 2;
    private static final int TARGET_SCRIM = 3;

    private int target = TARGET_NONE;
    private float downX;
    private float downY;
    private float grabX;
    private float grabY;
    private boolean dragging;
    /** Recent finger samples (x, time) for the fling direction of a drag. */
    private final float[] trailX = new float[8];
    private final long[] trailTime = new long[8];
    private int trailCount;

    private boolean onTouch(MotionEvent event) {
        int action = event.getActionMasked();
        float x = event.getX();
        float y = event.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            target = TARGET_NONE;
            dragging = false;
            if (!shown) return false;
            if (open && panel.getVisibility() == View.VISIBLE && panel.contains(x - panel.getX(), y - panel.getY())) {
                target = TARGET_PANEL;
                panel.touch(event, x - panel.getX(), y - panel.getY());
                return true;
            }
            fabHitRect(hitRect);
            if (hitRect.contains(Math.round(x), Math.round(y))) {
                target = TARGET_FAB;
                downX = x;
                downY = y;
                grabX = x - fab.getX();
                grabY = y - fab.getY();
                trailCount = 0;
                track(event);
                handler.removeCallbacks(tuckRunnable);
                fab.press(true);
                return true;
            }
            if (open) {
                target = TARGET_SCRIM;
                return true;
            }
            return false;
        }
        switch (target) {
            case TARGET_PANEL:
                panel.touch(event, x - panel.getX(), y - panel.getY());
                break;
            case TARGET_FAB:
                onFabTouch(event, action, x, y);
                break;
            case TARGET_SCRIM:
                if (action == MotionEvent.ACTION_UP) close();
                break;
            default:
                return false;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) target = TARGET_NONE;
        return true;
    }

    private void track(MotionEvent event) {
        int slot = trailCount % trailX.length;
        trailX[slot] = event.getX();
        trailTime[slot] = event.getEventTime();
        trailCount++;
    }

    /** Horizontal speed over the last ~100 ms of the drag, in px/s; 0 when unknown. */
    private float flingVelocityX() {
        if (trailCount < 2) return 0f;
        int last = (trailCount - 1) % trailX.length;
        int first = last;
        int available = Math.min(trailCount, trailX.length);
        for (int i = 1; i < available; i++) {
            int slot = (trailCount - 1 - i) % trailX.length;
            if (trailTime[last] - trailTime[slot] > 120L) break;
            first = slot;
        }
        long dt = trailTime[last] - trailTime[first];
        return dt <= 0 ? 0f : (trailX[last] - trailX[first]) * 1000f / dt;
    }

    private void onFabTouch(MotionEvent event, int action, float x, float y) {
        // UP repeats the last position later; only moves carry the speed.
        if (action == MotionEvent.ACTION_MOVE) track(event);
        if (action == MotionEvent.ACTION_MOVE) {
            if (!dragging && (Math.abs(x - downX) > touchSlop || Math.abs(y - downY) > touchSlop)) {
                dragging = true;
                if (open) close();
                if (fabMove != null) fabMove.cancel();
                tucked = false;
                fadeFab(1f, 100L);
                fab.press(false);
            }
            if (dragging) {
                float size = fabSize();
                fab.setX(clamp(x - grabX, -size / 2f, layer.getWidth() - size / 2f));
                fab.setY(clamp(y - grabY, safeTop, layer.getHeight() - safeBottom - size));
            }
            return;
        }
        if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) return;
        fab.press(false);
        if (dragging) {
            dragging = false;
            // Side from where the button is (cancel events can carry stale coordinates), unless
            // it was flung toward an edge.
            float center = fab.getX() + fabSize() / 2f;
            boolean toRight = center >= layer.getWidth() / 2f;
            if (action == MotionEvent.ACTION_UP) {
                float vx = flingVelocityX();
                if (Math.abs(vx) > 900 * dp) toRight = vx > 0;
            }
            right = toRight;
            float usable = usableHeight();
            fraction = usable <= 0 ? 0.5f : clamp((fab.getY() - safeTop - margin()) / usable, 0f, 1f);
            prefs.saveFab(right, fraction);
            tucked = false;
            moveFab(activeFabX(), fabCenterY() - fabSize() / 2f, 260L);
            scheduleTuck();
        } else if (action == MotionEvent.ACTION_UP) {
            toggle();
        } else if (!open) {
            scheduleTuck();
        }
    }

    private static float clamp(float value, float min, float max) {
        return max < min ? min : Math.max(min, Math.min(max, value));
    }

    // ---- cards ---------------------------------------------------------------------------------

    private final class PanelListener implements KireiPanelView.Listener {
        @Override
        public void onCardTap(KireiMenuCard card) {
            switch (card.id) {
                case UPSCALE:
                    setUpscale(!prefs.upscaleEnabled(), prefs.upscaleTier());
                    if (prefs.upscaleEnabled()) {
                        String tier = KireiOverlayPrefs.UPSCALE_TIERS[prefs.upscaleTier()];
                        if (!prefs.upscaleHintShown()) {
                            prefs.markUpscaleHintShown();
                            showToast("超分辨率已开启（" + tier + "）· 长按可调整档位");
                        } else {
                            showToast("超分辨率已开启（" + tier + "）");
                        }
                    } else {
                        showToast("超分辨率已关闭");
                    }
                    break;
                case SETTINGS:
                    panel.showPage(KireiPanelView.PAGE_SETTINGS, true);
                    break;
                case SCREENSHOT:
                    close();
                    // Let the panel fade first; PixelCopy reads only the game surface anyway.
                    handler.postDelayed(KireiOverlay.this::takeScreenshot, 140L);
                    break;
                case GAME_MENU:
                    openGameMenu(card);
                    break;
                default:
                    if (card.closesPanel) close();
                    host.onCardTapped(card);
                    break;
            }
        }

        @Override
        public void onCardLongPress(KireiMenuCard card) {
            if (card.id == KireiMenuCard.Id.UPSCALE) {
                panel.setUpscaleGpuMs(host.upscaleGpuMs());
                panel.showPage(KireiPanelView.PAGE_UPSCALE, true);
            }
        }

        @Override
        public void onUpscaleSwitch(boolean enabled) {
            setUpscale(enabled, prefs.upscaleTier());
        }

        @Override
        public void onUpscaleTier(int tier) {
            setUpscale(prefs.upscaleEnabled(), tier);
        }

        @Override
        public void onTuckSwitch(boolean tuck) {
            prefs.setTuckWhenIdle(tuck);
            panel.setButtonSettings(tuck, right);
            if (!tuck) setTucked(false);
        }

        @Override
        public void onSideChoice(boolean toRight) {
            panel.setButtonSettings(prefs.tuckWhenIdle(), toRight);
            if (toRight == right) return;
            right = toRight;
            prefs.saveFab(right, fraction);
            close();
            tucked = false;
            moveFab(activeFabX(), fabCenterY() - fabSize() / 2f, 260L);
        }

        @Override
        public void onGameMenuItem(KireiGameMenuItem item) {
            if (!item.enabled) {
                showToast("这一项现在不可用");
                return;
            }
            boolean staysOpen = item.checked && !item.radio;
            if (!staysOpen) close();
            host.clickGameMenuItem(item, () -> {
                if (!staysOpen || !open) return;
                host.loadGameMenu(items -> {
                    if (open && items != null) panel.refreshGameMenu(items);
                });
            });
        }

        @Override
        public void onPanelResized(float height) {
            if (!open) return;
            float maxY = layer.getHeight() - safeBottom - margin() - height;
            float minY = safeTop + margin();
            if (panel.getY() > maxY) panel.setY(Math.max(minY, maxY));
        }
    }

    private void openGameMenu(KireiMenuCard card) {
        if (!host.hasGameMenu()) {
            close();
            host.onCardTapped(card);
            return;
        }
        host.loadGameMenu(items -> {
            if (!open) return;
            if (items == null) {
                // The engine showed its own menu form instead.
                close();
            } else if (items.isEmpty()) {
                showToast("这个游戏没有提供菜单");
            } else {
                panel.showGameMenu(items);
            }
        });
    }

    private void setUpscale(boolean enabled, int tier) {
        prefs.saveUpscale(enabled, tier);
        for (KireiMenuCard card : cards) {
            if (card.id == KireiMenuCard.Id.UPSCALE) card.on = enabled;
        }
        panel.setUpscale(enabled, tier);
        panel.setCards(cards);
        host.onUpscaleChanged(enabled, tier);
    }

    private void takeScreenshot() {
        KireiScreenshot.capture(activity, host.surface(), letterbox, new KireiScreenshot.Callback() {
            @Override
            public void onCaptured(boolean captured) {
                if (!captured) {
                    showToast("截图失败");
                    return;
                }
                flash.setVisibility(View.VISIBLE);
                flash.setAlpha(0.6f);
                flash.animate().alpha(0f).setDuration(240L)
                        .withEndAction(() -> flash.setVisibility(View.GONE)).start();
            }

            @Override
            public void onSaved(boolean saved) {
                showToast(saved ? "已保存到相册" : "保存失败：请检查存储权限");
            }
        });
    }

    private void configureToast() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(palette.toastFill);
        background.setCornerRadius(18 * dp);
        toast.setBackground(background);
        toast.setTextColor(palette.toastText);
        toast.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        int h = Math.round(16 * dp);
        int v = Math.round(9 * dp);
        toast.setPadding(h, v, h, v);
        toast.setAlpha(0f);
        toast.setVisibility(View.GONE);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        params.bottomMargin = Math.round(28 * dp);
        layer.addView(toast, params);
    }

    private void hideToastNow() {
        toast.animate().alpha(0f).setDuration(200L).withEndAction(() -> toast.setVisibility(View.GONE)).start();
    }

    /** Full-screen layer that claims only the touches meant for the menu. */
    @SuppressLint("ViewConstructor")
    private final class Layer extends FrameLayout {
        Layer(Context context) {
            super(context);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            return onTouch(event);
        }
    }
}
