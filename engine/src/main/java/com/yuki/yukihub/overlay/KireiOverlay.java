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
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The shared in-game menu: a round floating button on the screen edge and the card-table panel.
 *
 * One instance per engine activity. Nothing lives in the game's own view tree: the button is a
 * small window of its own and the panel a full-screen window under it, both sub-windows of the
 * activity, so whatever the engine adds to its layout (or a SurfaceView ordered on top) can never
 * cover or clip them. The panel window only takes touches while the panel is open; touches
 * anywhere else always reach the game. While nothing is open it draws nothing and runs no timers
 * except the one-shot idle tuck.
 *
 * The button's position, opacity and press scale each have their own animator, so a tap, a drag
 * and the idle tuck can overlap without one cancelling another halfway.
 */
public final class KireiOverlay {
    private static final long IDLE_TUCK_MS = 2500L;
    /** The first-use hint starts before the idle tuck would, and keeps its note up long enough to read. */
    private static final long FAB_HINT_DELAY_MS = 1200L;
    private static final long FAB_HINT_TOAST_MS = 3800L;
    private static final int BLUR_SCALE = 8;
    private static final float TUCKED_ALPHA = 0.4f;
    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.3f, 0f, 0.1f, 1f);
    /** Launch extras naming the game for the walkthrough sheet (see the app's LaunchScreenExtras). */
    public static final String EXTRA_GUIDE_NEXTMOE = "guideNextmoeId";
    public static final String EXTRA_GUIDE_REFS = "guideRefs";
    private static final float GUIDE_MAX_W = 440f;
    private static final float GUIDE_MAX_H = 720f;

    private final Activity activity;
    private final KireiMenuHost host;
    private final KireiOverlayPrefs prefs;
    private final KireiOverlayPalette palette;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float dp;
    private final int touchSlop;
    private final Layer layer;
    private final FabWindow fabHost;
    private final KireiFabView fab;
    private final WindowManager windows;
    private final WindowManager.LayoutParams layerParams;
    private final WindowManager.LayoutParams fabParams;
    private boolean windowsAdded;
    /** Button position in layer (= screen) coordinates; the window follows it. */
    private float fabX;
    private float fabY;
    private final int[] layerOnScreen = new int[2];
    private final KireiPanelView panel;
    private final TextView toast;
    private final View flash;
    private final KireiMenuCard[] cards;
    private final KireiStats stats;
    private final KireiLetterbox letterbox = new KireiLetterbox();
    private final Rect exclusion = new Rect();
    private final String guideNextmoeId;
    private final String guideRefs;
    /** The walkthrough sheet; made on first use. */
    private KireiGuideSheet guide;
    /** The menu was closed (outside tap, the button) while the walkthrough showed: reopen on it. */
    private boolean resumeGuide;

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

    private KireiOverlay(Activity activity, KireiMenuHost host, boolean darkPanel) {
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

        windows = (WindowManager) activity.getSystemService(Context.WINDOW_SERVICE);
        layer = new Layer(activity);
        layer.setClipChildren(false);
        fab = new KireiFabView(activity);
        fabHost = new FabWindow(activity);
        panel = new KireiPanelView(activity, new PanelListener());
        panel.setPalette(palette);
        panel.setCards(cards);
        panel.setVisibility(View.GONE);
        android.content.Intent intent = activity.getIntent();
        guideNextmoeId = intent == null ? null : blankToNull(intent.getStringExtra(EXTRA_GUIDE_NEXTMOE));
        guideRefs = intent == null ? null : blankToNull(intent.getStringExtra(EXTRA_GUIDE_REFS));
        panel.setGuide(guideNextmoeId != null || guideRefs != null, prefs.hideGuide());
        toast = new TextView(activity);
        flash = new View(activity);
        stats = new KireiStats(panel::setStats);

        int size = fabSize();
        layer.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int pad = fabPad();
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(size, size);
        fabLp.leftMargin = pad;
        fabLp.topMargin = pad;
        fabHost.addView(fab, fabLp);
        flash.setBackgroundColor(Color.WHITE);
        flash.setAlpha(0f);
        flash.setVisibility(View.GONE);
        layer.addView(flash, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        configureToast();
        fab.setVisibility(View.GONE);

        decor = activity.getWindow().getDecorView();
        // Geometry comes from the game window itself; the panel window only exists while needed.
        decor.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            boolean resized = r - l != or - ol || b - t != ob - ot;
            boolean insetsChanged = refreshInsets();
            if (!resized && !insetsChanged) return;
            if (layerAdded) syncLayerBounds();
            if (open) {
                // A relayout (system bars, rotation) must not close the menu: keep it on screen.
                keepPanelOnScreen();
                if (guideShowing()) layoutGuide();
                return;
            }
            snapFab();
        });
        layerParams = windowParams(WindowManager.LayoutParams.TYPE_APPLICATION_PANEL, 1, 1);
        layerParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        // Sub-windows stack by type: the button always stays above the panel window.
        fabParams = windowParams(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG,
                size + 2 * pad, size + 2 * pad);
        fabParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        addFabWindow();
    }

    private final View decor;
    private boolean layerAdded;

    private WindowManager.LayoutParams windowParams(int type, int width, int height) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                android.graphics.PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.windowAnimations = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.setFitInsetsTypes(0);
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        params.setTitle("KireiOverlay");
        return params;
    }

    /** Game window size; all menu geometry is in its coordinates. */
    private int width() {
        return decor.getWidth();
    }

    private int height() {
        return decor.getHeight();
    }

    /** Re-reads punch holes and notches. True when they changed. */
    private boolean refreshInsets() {
        int l = 0;
        int t = 0;
        int r = 0;
        int b = 0;
        List<Rect> holes = new ArrayList<>();
        android.view.WindowInsets insets = decor.getRootWindowInsets();
        if (insets != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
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
        return changed;
    }

    /** The button window hangs off the activity window, so it needs its token: retried until there. */
    private void addFabWindow() {
        if (windowsAdded || detached) return;
        android.os.IBinder token = decor.getWindowToken();
        if (token == null || activity.isFinishing()) {
            decor.post(this::addFabWindow);
            return;
        }
        layerParams.token = token;
        fabParams.token = token;
        try {
            windows.addView(fabHost, fabParams);
            windowsAdded = true;
        } catch (RuntimeException error) {
            android.util.Log.w("KireiOverlay", "menu button window unavailable", error);
            return;
        }
        fabHost.setVisibility(shown ? View.VISIBLE : View.GONE);
        refreshInsets();
        if (shown) snapFab();
    }

    /** Puts the panel window exactly over the game window, so both share coordinates. */
    private void syncLayerBounds() {
        decor.getLocationOnScreen(layerOnScreen);
        layerParams.x = layerOnScreen[0];
        layerParams.y = layerOnScreen[1];
        layerParams.width = Math.max(1, width());
        layerParams.height = Math.max(1, height());
        if (layerAdded) {
            try { windows.updateViewLayout(layer, layerParams); } catch (RuntimeException ignored) { }
        }
    }

    /** Adds the panel window (panel, toast, flash) for as long as one of them is up. */
    private boolean ensureLayer() {
        if (layerAdded) return true;
        if (!windowsAdded || detached) return false;
        syncLayerBounds();
        try {
            windows.addView(layer, layerParams);
            layerAdded = true;
        } catch (RuntimeException error) {
            android.util.Log.w("KireiOverlay", "menu panel window unavailable", error);
        }
        return layerAdded;
    }

    /** Takes the panel window away once nothing in it is showing: no extra layer over the game. */
    private void releaseLayerIfIdle() {
        if (!layerAdded || open || panel.getVisibility() == View.VISIBLE || guideShowing()
                || toast.getVisibility() == View.VISIBLE || flash.getVisibility() == View.VISIBLE) {
            return;
        }
        layerAdded = false;
        try { windows.removeViewImmediate(layer); } catch (RuntimeException ignored) { }
    }

    /**
     * Only the walkthrough search types: while it does, the panel window takes focus so the
     * keyboard can attach to it. Otherwise the window never takes focus from the game.
     */
    private void setLayerFocusable(boolean focusable) {
        int flags = focusable
                ? layerParams.flags & ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                : layerParams.flags | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (flags == layerParams.flags) return;
        layerParams.flags = flags;
        layerParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        if (layerAdded) {
            try { windows.updateViewLayout(layer, layerParams); } catch (RuntimeException ignored) { }
        }
    }

    private void setLayerTouchable(boolean touchable) {
        int flags = touchable
                ? layerParams.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                : layerParams.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (flags == layerParams.flags) return;
        layerParams.flags = flags;
        if (layerAdded) {
            try { windows.updateViewLayout(layer, layerParams); } catch (RuntimeException ignored) { }
        }
    }

    /** Creates the menu windows over {@code activity}. The button stays hidden until {@link #show()}. */
    public static KireiOverlay attach(Activity activity, ViewGroup parent, KireiMenuHost host, boolean darkPanel) {
        return new KireiOverlay(activity, host, darkPanel);
    }

    /** Reveals the floating button, e.g. once the launch screen has gone. */
    public void show() {
        if (shown) return;
        shown = true;
        fab.setVisibility(View.VISIBLE);
        fabHost.setVisibility(View.VISIBLE);
        fab.setAlpha(0f);
        snapFab();
        fadeFab(1f, 200L);
        scheduleTuck();
        if (!prefs.fabHintShown()) handler.postDelayed(this::playFabHint, FAB_HINT_DELAY_MS);
        // Super resolution is remembered per game and comes back on with it.
        if (prefs.upscaleEnabled()) host.onUpscaleChanged(true, prefs.upscaleTier());
        // Learn the letterbox early, while the first scene (usually a bright logo) is up.
        handler.postDelayed(() -> captureSurface(null), 600L);
    }

    /**
     * First time the button shows on this device: it pings and a note says what it is, so nobody has
     * to find out by accident. Skipped, to come back next time, when the menu is already in use.
     */
    private void playFabHint() {
        if (detached || open || dragging || prefs.fabHintShown()) return;
        prefs.setFabHintShown(true);
        handler.removeCallbacks(tuckRunnable);
        fab.playHint(this::scheduleTuck);
        showToast("点按圆形按钮打开菜单，按住拖动可以换位置", FAB_HINT_TOAST_MS);
    }

    /** Makes the first-use hint of the floating button play again the next time a game starts. */
    public static void resetFirstUseHints(Context context) {
        KireiOverlayPrefs.resetFirstUseHints(context);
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
        panel.refreshKeys();
    }

    /** Back closes a sub-page or menu level first, then the panel. Returns true when consumed. */
    public boolean handleKey(KeyEvent event) {
        if (!open || event.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        if (event.getAction() != KeyEvent.ACTION_UP) return true;
        if (guideShowing()) {
            if (!guide.goBack()) closeGuideToPanel();
        } else if (!panel.goBack()) {
            close();
        }
        return true;
    }

    /** A short pill at the bottom of the screen. */
    public void showToast(String text) {
        showToast(text, Math.max(1600L, text.length() * 90L));
    }

    private void showToast(String text, long holdMs) {
        if (!ensureLayer()) return;
        handler.removeCallbacks(hideToast);
        toast.setText(text);
        toast.setVisibility(View.VISIBLE);
        toast.animate().cancel();
        toast.animate().alpha(1f).setDuration(150L).start();
        handler.postDelayed(hideToast, holdMs);
    }

    public void detach() {
        detached = true;
        handler.removeCallbacksAndMessages(null);
        if (fabMove != null) fabMove.cancel();
        if (fabFade != null) fabFade.cancel();
        stats.release();
        if (guide != null) guide.release();
        if (blurThread != null) blurThread.quitSafely();
        if (windowsAdded) {
            windowsAdded = false;
            try { windows.removeViewImmediate(fabHost); } catch (RuntimeException ignored) { }
        }
        if (layerAdded) {
            layerAdded = false;
            try { windows.removeViewImmediate(layer); } catch (RuntimeException ignored) { }
        }
    }

    private boolean detached;

    // ---- open / close --------------------------------------------------------------------------

    private void toggle() {
        if (open) close(); else open();
    }

    private void open() {
        if (open || !shown || width() == 0 || !ensureLayer()) return;
        open = true;
        handler.removeCallbacks(tuckRunnable);
        setTucked(false);
        fab.setOpen(true, true);
        setLayerTouchable(true);

        float gap = 10 * dp;
        float availH = height() - safeTop - safeBottom - 2 * margin();
        float availW = width() - safeLeft - safeRight - fabSize() - 2 * margin() - gap - margin();
        panel.reset();
        panel.setUpscale(prefs.upscaleEnabled(), prefs.upscaleTier());
        panel.setUpscaleGpuMs(host.upscaleGpuMs());
        panel.setButtonSettings(prefs.tuckWhenIdle(), right);
        panel.setHeader(host.title(), host.subtitle(), host.cover());
        panel.setCards(cards);
        panel.fit(availW, availH);
        float panelW = panel.panelWidth();
        float panelH = panel.currentHeight();
        float fabX = activeFabX();
        float x = right ? fabX - gap - panelW : fabX + fabSize() + gap;
        x = clamp(x, safeLeft + margin(), width() - safeRight - margin() - panelW);
        float y = clamp(fabCenterY() - panelH / 2f, safeTop + margin(), height() - safeBottom - margin() - panelH);
        // Exact size up front, so the first frame never draws into a stale, smaller box.
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        params.width = (int) Math.ceil(panelW);
        params.height = (int) Math.ceil(Math.max(availH, panel.mainHeight()));
        panel.setLayoutParams(params);
        panel.setTranslationX(0f);
        panel.setTranslationY(0f);
        panel.setX(x);
        panel.setY(y);
        if (resumeGuide && guide != null && guideEnabled()) {
            // Back on the page the walkthrough was left on; Back still returns to the panel.
            resumeGuide = false;
            panel.animate().cancel();
            panel.setVisibility(View.GONE);
            showGuideSheet();
        } else {
            resumeGuide = false;
            revealPanel();
        }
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
        // Touches go straight back to the game, even while the panel fades.
        setLayerTouchable(false);
        panel.animate().cancel();
        if (panel.getVisibility() == View.VISIBLE) {
            panel.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f).setDuration(110L)
                    .setInterpolator(EASE)
                    .withEndAction(() -> {
                        if (open) return;
                        panel.setVisibility(View.GONE);
                        panel.reset();
                        releaseLayerIfIdle();
                    }).start();
        }
        resumeGuide = guideShowing();
        if (guideShowing()) {
            guide.dropKeyboard();
            guide.animate().cancel();
            guide.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f).setDuration(110L)
                    .setInterpolator(EASE)
                    .withEndAction(() -> {
                        if (open) return;
                        guide.setVisibility(View.GONE);
                        releaseLayerIfIdle();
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
        // NativeActivity engines (Artemis) draw into the window itself: copy that instead.
        boolean useSurface = surface != null && surface.getWidth() > 0 && surface.getHeight() > 0
                && surface.getHolder().getSurface().isValid();
        if (!useSurface && (surface != null || decor.getWidth() <= 0 || decor.getHeight() <= 0)) return;
        View source = useSurface ? surface : decor;
        int[] surfaceLoc = new int[2];
        int[] layerLoc = new int[2];
        source.getLocationOnScreen(surfaceLoc);
        decor.getLocationOnScreen(layerLoc);
        float surfaceLeft = surfaceLoc[0] - layerLoc[0];
        float surfaceTop = surfaceLoc[1] - layerLoc[1];
        int surfaceW = source.getWidth();
        int surfaceH = source.getHeight();
        Bitmap small;
        try {
            small = Bitmap.createBitmap(Math.max(8, surfaceW / BLUR_SCALE), Math.max(8, surfaceH / BLUR_SCALE),
                    Bitmap.Config.ARGB_8888);
        } catch (Throwable error) {
            return;
        }
        Handler worker = blurWorker();
        try {
            PixelCopy.OnPixelCopyFinishedListener listener = result -> {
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
            };
            if (useSurface) PixelCopy.request(surface, small, listener, handler);
            else PixelCopy.request(activity.getWindow(), small, listener, handler);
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

    /** Extra touch room around the button inside its window. */
    private int fabPad() {
        return Math.round(6 * dp);
    }

    private float margin() {
        return 10 * dp;
    }

    private float activeFabX() {
        float inset = edgeInset();
        return right ? width() - inset - margin() - fabSize() : inset + margin();
    }

    private float tuckedFabX() {
        float inset = edgeInset();
        return right ? width() - inset - fabSize() / 2f : inset - fabSize() / 2f;
    }

    /**
     * How far the button must stay from its edge: the cutout's depth when the button's row
     * overlaps a punch hole or notch on that side, otherwise nothing, so the idle button really
     * sits half off the physical screen edge.
     */
    private float edgeInset() {
        float top = fabCenterY() - fabSize() / 2f - 4 * dp;
        float bottom = top + fabSize() + 8 * dp;
        float width = width();
        float inset = 0f;
        for (Rect hole : cutouts) {
            if (hole.bottom < top || hole.top > bottom) continue;
            if (right && hole.right >= width / 2f) inset = Math.max(inset, width - hole.left);
            if (!right && hole.left <= width / 2f) inset = Math.max(inset, hole.right);
        }
        return inset;
    }

    private float usableHeight() {
        return Math.max(0f, height() - safeTop - safeBottom - 2 * margin() - fabSize());
    }

    private float fabCenterY() {
        return safeTop + margin() + fabSize() / 2f + usableHeight() * fraction;
    }

    private float restingX() {
        return tucked ? tuckedFabX() : activeFabX();
    }

    /** Puts the button where its state says, without animation (layout or inset changes). */
    private void snapFab() {
        if (width() == 0) return;
        decor.getLocationOnScreen(layerOnScreen);
        if (fabMove != null) fabMove.cancel();
        placeFab(restingX(), fabCenterY() - fabSize() / 2f);
        if (shown && (fabFade == null || !fabFade.isRunning())) {
            fab.setAlpha(tucked ? TUCKED_ALPHA : 1f);
            fab.setQuiet(tucked ? 1f : 0f);
        }
        updateExclusion();
    }

    private void moveFab(float x, float y, long duration) {
        if (fabMove != null) fabMove.cancel();
        float fromX = fabX;
        float fromY = fabY;
        if (Math.abs(fromX - x) < 0.5f && Math.abs(fromY - y) < 0.5f) {
            placeFab(x, y);
            updateExclusion();
            return;
        }
        fabMove = ValueAnimator.ofFloat(0f, 1f);
        fabMove.setDuration(duration);
        fabMove.setInterpolator(EASE);
        fabMove.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            placeFab(fromX + (x - fromX) * t, fromY + (y - fromY) * t);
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
        // The tucked look (no accent ring, faint gray) fades together with the opacity.
        float quietFrom = fab.quiet();
        float quietTo = tucked ? 1f : 0f;
        if (Math.abs(from - target) < 0.01f) {
            fab.setAlpha(target);
            fab.setQuiet(quietTo);
            return;
        }
        fabFade = ValueAnimator.ofFloat(0f, 1f);
        fabFade.setDuration(duration);
        fabFade.setInterpolator(EASE);
        fabFade.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            fab.setAlpha(from + (target - from) * t);
            fab.setQuiet(quietFrom + (quietTo - quietFrom) * t);
        });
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

    /** Moves the button (top-left of the circle, layer coordinates) and its window with it. */
    private void placeFab(float x, float y) {
        fabX = x;
        fabY = y;
        if (!windowsAdded) return;
        int wx = Math.round(x) - fabPad() + layerOnScreen[0];
        int wy = Math.round(y) - fabPad() + layerOnScreen[1];
        if (fabParams.x == wx && fabParams.y == wy) return;
        fabParams.x = wx;
        fabParams.y = wy;
        try {
            windows.updateViewLayout(fabHost, fabParams);
        } catch (RuntimeException ignored) {
            // The activity is going away.
        }
    }

    private void updateExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !shown) return;
        exclusion.set(0, 0, fabHost.getWidth(), fabHost.getHeight());
        fabHost.setSystemGestureExclusionRects(Collections.singletonList(new Rect(exclusion)));
    }

    // ---- touches -------------------------------------------------------------------------------

    private static final int TARGET_NONE = 0;
    private static final int TARGET_PANEL = 1;
    private static final int TARGET_FAB = 2;
    private static final int TARGET_SCRIM = 3;
    private static final int TARGET_GUIDE = 4;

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

    /** Touches of the panel window (only touchable while the panel is open). */
    private boolean onTouch(MotionEvent event) {
        int action = event.getActionMasked();
        float x = event.getX();
        float y = event.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            if (target == TARGET_FAB) return false;  // the button window has this gesture
            target = TARGET_NONE;
            if (!shown) return false;
            if (open && guideShowing() && x >= guide.getX() && x <= guide.getX() + guide.getWidth()
                    && y >= guide.getY() && y <= guide.getY() + guide.getHeight()) {
                target = TARGET_GUIDE;
                return layer.dispatchToChildren(event);
            }
            if (open && panel.getVisibility() == View.VISIBLE && panel.contains(x - panel.getX(), y - panel.getY())) {
                target = TARGET_PANEL;
                panel.touch(event, x - panel.getX(), y - panel.getY());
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
            case TARGET_SCRIM:
                if (action == MotionEvent.ACTION_UP) close();
                break;
            case TARGET_GUIDE:
                layer.dispatchToChildren(event);
                break;
            default:
                return false;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) target = TARGET_NONE;
        return true;
    }

    /**
     * Touches of the button window, in screen coordinates so a fast drag never outruns the
     * window that follows the finger.
     */
    private boolean onFabWindowTouch(MotionEvent event) {
        int action = event.getActionMasked();
        float x = event.getRawX() - layerOnScreen[0];
        float y = event.getRawY() - layerOnScreen[1];
        if (action == MotionEvent.ACTION_DOWN) {
            if (!shown) return false;
            if (target == TARGET_PANEL) panel.cancelPress();
            target = TARGET_FAB;
            dragging = false;
            downX = x;
            downY = y;
            grabX = x - fabX;
            grabY = y - fabY;
            trailCount = 0;
            track(x, event.getEventTime());
            handler.removeCallbacks(tuckRunnable);
            fab.press(true);
            return true;
        }
        if (target != TARGET_FAB) return false;
        onFabTouch(event, action, x, y);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) target = TARGET_NONE;
        return true;
    }

    private void track(float x, long time) {
        int slot = trailCount % trailX.length;
        trailX[slot] = x;
        trailTime[slot] = time;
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
        if (action == MotionEvent.ACTION_MOVE) track(x, event.getEventTime());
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
                placeFab(clamp(x - grabX, -size / 2f, width() - size / 2f),
                        clamp(y - grabY, safeTop, height() - safeBottom - size));
            }
            return;
        }
        if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) return;
        fab.press(false);
        if (dragging) {
            dragging = false;
            // Side from where the button is (cancel events can carry stale coordinates), unless
            // it was flung toward an edge.
            float center = fabX + fabSize() / 2f;
            boolean toRight = center >= width() / 2f;
            if (action == MotionEvent.ACTION_UP) {
                float vx = flingVelocityX();
                if (Math.abs(vx) > 900 * dp) toRight = vx > 0;
            }
            right = toRight;
            float usable = usableHeight();
            fraction = usable <= 0 ? 0.5f : clamp((fabY - safeTop - margin()) / usable, 0f, 1f);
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
                    panel.setUpscaleGpuMs(host.upscaleGpuMs());
                    panel.showPage(KireiPanelView.PAGE_UPSCALE, true);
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
        public void onHideGuideSwitch(boolean hide) {
            prefs.setHideGuide(hide);
            panel.setGuide(guideNextmoeId != null || guideRefs != null, hide);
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
        public void onKeyCard(KireiMenuCard card) {
            if (card.closesPanel) close();
            host.onKeyTapped(card);
            panel.refreshKeys();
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
            if (open) keepPanelOnScreen();
        }

        @Override
        public void onGuideTap() {
            openGuide();
        }
    }

    // ---- walkthrough sheet ---------------------------------------------------------------------

    private boolean guideShowing() {
        return guide != null && guide.getVisibility() == View.VISIBLE;
    }

    /** Swaps the panel for the walkthrough sheet; the menu stays open underneath. */
    private void openGuide() {
        if (!open) return;
        if (guide == null) {
            guide = new KireiGuideSheet(activity, palette, prefs, new KireiGuideSheet.Listener() {
                @Override
                public void onGuideBack() {
                    closeGuideToPanel();
                }

                @Override
                public void onGuideKeyboard(boolean wanted) {
                    setLayerFocusable(wanted);
                }
            });
            guide.setVisibility(View.GONE);
            layer.addView(guide, layer.indexOfChild(panel) + 1,
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        panel.cancelPress();
        panel.animate().cancel();
        panel.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f).setDuration(110L).setInterpolator(EASE)
                .withEndAction(() -> {
                    if (guideShowing()) panel.setVisibility(View.GONE);
                }).start();
        showGuideSheet();
        guide.open(guideNextmoeId, guideRefs, host.title());
    }

    /** Fades the walkthrough sheet in at its place; its page is whatever it last showed. */
    private void showGuideSheet() {
        layoutGuide();
        guide.animate().cancel();
        guide.setVisibility(View.VISIBLE);
        guide.setAlpha(0f);
        guide.setScaleX(0.97f);
        guide.setScaleY(0.97f);
        guide.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160L).setInterpolator(EASE_OUT).start();
    }

    /** The game has a walkthrough and the user has not hidden it. */
    private boolean guideEnabled() {
        return (guideNextmoeId != null || guideRefs != null) && !prefs.hideGuide();
    }

    /** Back from the route list: the panel comes back where it was. */
    private void closeGuideToPanel() {
        resumeGuide = false;
        if (!guideShowing()) return;
        guide.dropKeyboard();
        guide.animate().cancel();
        guide.animate().alpha(0f).setDuration(100L).setInterpolator(EASE)
                .withEndAction(() -> guide.setVisibility(View.GONE)).start();
        if (open) revealPanel();
    }

    /** As wide as a phone held upright at most, as tall as the screen allows, centered. */
    private void layoutGuide() {
        float availW = width() - safeLeft - safeRight - 2 * margin();
        float availH = height() - safeTop - safeBottom - 2 * margin();
        int w = Math.round(Math.max(1f, Math.min(availW, GUIDE_MAX_W * dp)));
        int h = Math.round(Math.max(1f, Math.min(availH, GUIDE_MAX_H * dp)));
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) guide.getLayoutParams();
        if (params.width != w || params.height != h) {
            params.width = w;
            params.height = h;
            guide.setLayoutParams(params);
        }
        guide.setPivotX(w / 2f);
        guide.setPivotY(h / 2f);
        guide.setX(safeLeft + margin() + (availW - w) / 2f);
        guide.setY(safeTop + margin() + (availH - h) / 2f);
    }

    private static String blankToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    /** Pulls the open panel back inside the safe area, e.g. after a page change or relayout. */
    private void keepPanelOnScreen() {
        float panelW = panel.panelWidth();
        float panelH = panel.currentHeight();
        panel.setX(clamp(panel.getX(), safeLeft + margin(), width() - safeRight - margin() - panelW));
        panel.setY(clamp(panel.getY(), safeTop + margin(), height() - safeBottom - margin() - panelH));
    }

    private void openGameMenu(KireiMenuCard card) {
        KireiMenuCard[] keyCards = host.keyCards();
        if (keyCards != null && keyCards.length > 0) {
            panel.showKeys(keyCards);
            return;
        }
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
        KireiScreenshot.capture(activity, host.surface(), activity.getWindow(), letterbox, new KireiScreenshot.Callback() {
            @Override
            public void onCaptured(boolean captured) {
                if (!captured) {
                    showToast("截图失败");
                    return;
                }
                if (!ensureLayer()) return;
                flash.setVisibility(View.VISIBLE);
                flash.setAlpha(0.6f);
                flash.animate().alpha(0f).setDuration(240L)
                        .withEndAction(() -> {
                            flash.setVisibility(View.GONE);
                            releaseLayerIfIdle();
                        }).start();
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
        toast.animate().alpha(0f).setDuration(200L).withEndAction(() -> {
            toast.setVisibility(View.GONE);
            releaseLayerIfIdle();
        }).start();
    }

    /** Root of the button window: every touch on it belongs to the button. */
    @SuppressLint("ViewConstructor")
    private final class FabWindow extends FrameLayout {
        FabWindow(Context context) {
            super(context);
            setClipChildren(false);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            return onFabWindowTouch(event);
        }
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

        /** Keys reach this window only while the walkthrough search has focus; Back still steps back. */
        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) return handleKey(event);
            return super.dispatchKeyEvent(event);
        }

        /** Normal view dispatch, for the one child (the walkthrough sheet) made of real views. */
        boolean dispatchToChildren(MotionEvent event) {
            return super.dispatchTouchEvent(event);
        }
    }
}
