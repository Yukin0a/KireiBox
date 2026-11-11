package com.yuki.yukihub.overlay;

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
import android.os.Looper;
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
 */
public final class KireiOverlay {
    private static final long IDLE_TUCK_MS = 2000L;
    private static final long BLUR_TIMEOUT_MS = 160L;
    private static final int BLUR_SCALE = 6;
    private static final float TUCKED_ALPHA = 0.55f;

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
    private int blurRequest;
    private final Runnable tuckRunnable = () -> setTucked(true, true);
    private final Runnable hideToast = this::hideToastNow;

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
            if (!holes.equals(cutouts)) {
                cutouts.clear();
                cutouts.addAll(holes);
                view.post(() -> placeFab(false));
            }
            if (l != safeLeft || t != safeTop || r != safeRight || b != safeBottom) {
                safeLeft = l;
                safeTop = t;
                safeRight = r;
                safeBottom = b;
                view.post(() -> placeFab(false));
            }
            return insets;
        });
        layer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) {
                if (open) close();
                placeFab(false);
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
        placeFab(false);
        fab.animate().alpha(1f).setDuration(220L).start();
        scheduleTuck();
    }

    public boolean isOpen() {
        return open;
    }

    /** Re-reads card labels and states the host changed. */
    public void refreshCards() {
        panel.setCards(cards);
    }

    /** Back closes a sub-page first, then the panel. Returns true when it was consumed. */
    public boolean handleKey(KeyEvent event) {
        if (!open || event.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        if (event.getAction() == KeyEvent.ACTION_UP) {
            if (panel.page() != KireiPanelView.PAGE_MAIN) panel.showPage(KireiPanelView.PAGE_MAIN, true);
            else close();
        }
        return true;
    }

    /** A short pill at the bottom of the screen. */
    public void showToast(String text) {
        handler.removeCallbacks(hideToast);
        toast.setText(text);
        toast.setVisibility(View.VISIBLE);
        toast.animate().cancel();
        toast.animate().alpha(1f).setDuration(150L).start();
        handler.postDelayed(hideToast, 1600L);
    }

    public void detach() {
        handler.removeCallbacksAndMessages(null);
        if (fabMove != null) fabMove.cancel();
        ViewGroup parent = (ViewGroup) layer.getParent();
        if (parent != null) parent.removeView(layer);
    }

    // ---- open / close --------------------------------------------------------------------------

    private void toggle() {
        if (open) close(); else open();
    }

    private void open() {
        if (open || !shown) return;
        open = true;
        handler.removeCallbacks(tuckRunnable);
        setTucked(false, true);
        fab.setOpen(true, true);
        layer.bringToFront();

        float width = layer.getWidth();
        float room = width - safeLeft - safeRight - fabSize() - margin() - 8 * dp - 16 * dp;
        panel.setColumns(room >= 264 * dp ? 3 : 2);
        panel.showPage(KireiPanelView.PAGE_MAIN, false);
        panel.setUpscale(prefs.upscaleEnabled(), prefs.upscaleTier());
        panel.setButtonSettings(prefs.tuckWhenIdle(), right);
        panel.setHeader(host.title(), host.subtitle(), host.cover());
        panel.setCards(cards);
        panel.setBlur(null);
        float panelW = panel.panelWidth();
        float panelH = panel.mainHeight();
        float fabX = activeFabX();
        float x = right ? fabX - 8 * dp - panelW : fabX + fabSize() + 8 * dp;
        float y = clamp(fabCenterY() - panelH / 2f, safeTop + margin(), layer.getHeight() - safeBottom - margin() - panelH);
        panel.setX(x);
        panel.setY(y);
        int request = ++blurRequest;
        captureBlur(Math.round(x), Math.round(y), Math.round(panelW), Math.round(panelH), request);
        handler.postDelayed(() -> {
            if (request == blurRequest && open && panel.getVisibility() != View.VISIBLE) revealPanel();
        }, BLUR_TIMEOUT_MS);
    }

    private void revealPanel() {
        panel.setVisibility(View.VISIBLE);
        panel.setPivotX(right ? panel.panelWidth() : 0f);
        panel.setPivotY(panel.mainHeight() / 2f);
        panel.setAlpha(0f);
        panel.setScaleX(0.94f);
        panel.setScaleY(0.94f);
        panel.setTranslationX(panel.getX() - panel.getLeft() + (right ? 12 * dp : -12 * dp));
        float targetX = panel.getX() + (right ? -12 * dp : 12 * dp);
        panel.animate().cancel();
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).x(targetX)
                .setDuration(260L)
                .setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.3f, 1.08f))
                .withLayer()
                .start();
    }

    private void close() {
        if (!open) return;
        open = false;
        blurRequest++;
        panel.cancelPress();
        fab.setOpen(false, true);
        panel.animate().cancel();
        if (panel.getVisibility() == View.VISIBLE) {
            panel.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(150L).withLayer()
                    .withEndAction(() -> {
                        if (open) return;
                        panel.setVisibility(View.GONE);
                        panel.setBlur(null);
                        panel.showPage(KireiPanelView.PAGE_MAIN, false);
                    }).start();
        }
        scheduleTuck();
    }

    /** Copies the game pixels behind where the panel will be, shrunk and blurred. */
    private void captureBlur(int x, int y, int width, int height, int request) {
        SurfaceView surface = host.surface();
        if (surface == null || width <= 0 || height <= 0 || !surface.getHolder().getSurface().isValid()) return;
        int[] surfaceLoc = new int[2];
        int[] layerLoc = new int[2];
        surface.getLocationInWindow(surfaceLoc);
        layer.getLocationInWindow(layerLoc);
        int left = x + layerLoc[0] - surfaceLoc[0];
        int top = y + layerLoc[1] - surfaceLoc[1];
        Rect src = new Rect(Math.max(0, left), Math.max(0, top),
                Math.min(surface.getWidth(), left + width), Math.min(surface.getHeight(), top + height));
        if (src.width() <= 0 || src.height() <= 0) return;
        Bitmap small = Bitmap.createBitmap(Math.max(2, src.width() / BLUR_SCALE), Math.max(2, src.height() / BLUR_SCALE),
                Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(surface, src, small, result -> {
                if (request != blurRequest || !open) return;
                if (result == PixelCopy.SUCCESS) {
                    KireiBlur.blurInPlace(small, 4);
                    panel.setBlur(small);
                }
                if (panel.getVisibility() != View.VISIBLE) revealPanel();
            }, handler);
        } catch (Throwable ignored) {
            // The timeout reveals the panel with a solid background.
        }
    }

    // ---- floating button -----------------------------------------------------------------------

    private int fabSize() {
        return Math.round(52 * dp);
    }

    private float margin() {
        return 12 * dp;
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

    private float fabCenterY() {
        float usable = layer.getHeight() - safeTop - safeBottom - 2 * margin() - fabSize();
        return safeTop + margin() + fabSize() / 2f + Math.max(0f, usable) * fraction;
    }

    private void placeFab(boolean animate) {
        if (layer.getWidth() == 0) return;
        float x = tucked ? tuckedFabX() : activeFabX();
        float y = fabCenterY() - fabSize() / 2f;
        moveFab(x, y, animate);
        fab.setAlpha(shown ? (tucked ? TUCKED_ALPHA : 1f) : fab.getAlpha());
    }

    private void moveFab(float x, float y, boolean animate) {
        if (fabMove != null) fabMove.cancel();
        if (!animate) {
            fab.setX(x);
            fab.setY(y);
            updateExclusion();
            return;
        }
        float fromX = fab.getX();
        float fromY = fab.getY();
        fabMove = ValueAnimator.ofFloat(0f, 1f);
        fabMove.setDuration(360L);
        fabMove.setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.3f, 1.12f));
        fabMove.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            fab.setX(fromX + (x - fromX) * t);
            fab.setY(fromY + (y - fromY) * t);
        });
        fabMove.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                updateExclusion();
            }
        });
        fabMove.start();
    }

    private void setTucked(boolean tuck, boolean animate) {
        if (tuck && (open || !prefs.tuckWhenIdle())) return;
        if (tucked == tuck) return;
        tucked = tuck;
        placeFab(animate);
        fab.animate().alpha(tuck ? TUCKED_ALPHA : 1f).setDuration(240L).start();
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
            if (right) out.left = out.right - min; else out.right = out.left + min;
        }
        out.inset(0, -Math.round(6 * dp));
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
    private boolean dragging;

    private boolean onTouch(MotionEvent event) {
        int action = event.getActionMasked();
        float x = event.getX();
        float y = event.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            target = TARGET_NONE;
            dragging = false;
            if (!shown) return false;
            if (open && panel.getVisibility() == View.VISIBLE && inPanel(x, y)) {
                target = TARGET_PANEL;
                panel.touchDown(x - panel.getX(), y - panel.getY());
                return true;
            }
            fabHitRect(hitRect);
            if (hitRect.contains(Math.round(x), Math.round(y))) {
                target = TARGET_FAB;
                downX = x;
                downY = y;
                handler.removeCallbacks(tuckRunnable);
                fab.press(true, true);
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
                if (action == MotionEvent.ACTION_MOVE) panel.touchMove(x - panel.getX(), y - panel.getY());
                else if (action == MotionEvent.ACTION_UP) panel.touchUp(x - panel.getX(), y - panel.getY());
                else if (action == MotionEvent.ACTION_CANCEL) panel.cancelPress();
                break;
            case TARGET_FAB:
                onFabTouch(action, x, y);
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

    private void onFabTouch(int action, float x, float y) {
        if (action == MotionEvent.ACTION_MOVE) {
            if (!dragging && (Math.abs(x - downX) > touchSlop || Math.abs(y - downY) > touchSlop)) {
                dragging = true;
                if (open) close();
                if (fabMove != null) fabMove.cancel();
                tucked = false;
                fab.animate().alpha(1f).setDuration(120L).start();
                fab.press(false, true);
            }
            if (dragging) {
                float size = fabSize();
                fab.setX(clamp(x - size / 2f, 0, layer.getWidth() - size));
                fab.setY(clamp(y - size / 2f, safeTop, layer.getHeight() - safeBottom - size));
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            fab.press(false, true);
            if (dragging) {
                right = x >= layer.getWidth() / 2f;
                float usable = layer.getHeight() - safeTop - safeBottom - 2 * margin() - fabSize();
                fraction = usable <= 0 ? 0.5f : clamp((fab.getY() - safeTop - margin()) / usable, 0f, 1f);
                prefs.saveFab(right, fraction);
                placeFab(true);
                scheduleTuck();
            } else if (action == MotionEvent.ACTION_UP) {
                toggle();
                if (!open) scheduleTuck();
            }
            dragging = false;
        }
    }

    private boolean inPanel(float x, float y) {
        return x >= panel.getX() && x <= panel.getX() + panel.getWidth()
                && y >= panel.getY() && y <= panel.getY() + panel.getHeight();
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
                    if (prefs.upscaleEnabled() && !prefs.upscaleHintShown()) {
                        prefs.markUpscaleHintShown();
                        showToast("长按超分辨率可以调整档位");
                    }
                    break;
                case SETTINGS:
                    panel.showPage(KireiPanelView.PAGE_SETTINGS, true);
                    break;
                case SCREENSHOT:
                    close();
                    // Let the panel fade first; PixelCopy reads only the game surface anyway.
                    handler.postDelayed(KireiOverlay.this::takeScreenshot, 180L);
                    break;
                default:
                    if (card.closesPanel) close();
                    host.onCardTapped(card);
                    break;
            }
        }

        @Override
        public void onCardLongPress(KireiMenuCard card) {
            if (card.id == KireiMenuCard.Id.UPSCALE) panel.showPage(KireiPanelView.PAGE_UPSCALE, true);
        }

        @Override
        public void onBack() {
            panel.showPage(KireiPanelView.PAGE_MAIN, true);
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
            if (!tuck) setTucked(false, true);
        }

        @Override
        public void onSideChoice(boolean toRight) {
            panel.setButtonSettings(prefs.tuckWhenIdle(), toRight);
            if (toRight == right) return;
            right = toRight;
            prefs.saveFab(right, fraction);
            close();
            placeFab(true);
        }

        @Override
        public void onPanelResized() {
            float maxY = layer.getHeight() - safeBottom - margin() - panel.getHeight();
            if (panel.getY() > maxY) panel.setY(Math.max(safeTop + margin(), maxY));
        }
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
        KireiScreenshot.capture(activity, host.surface(), new KireiScreenshot.Callback() {
            @Override
            public void onCaptured(boolean captured) {
                if (!captured) {
                    showToast("截图失败");
                    return;
                }
                flash.setVisibility(View.VISIBLE);
                flash.setAlpha(0.7f);
                flash.animate().alpha(0f).setDuration(260L)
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
        toast.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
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
