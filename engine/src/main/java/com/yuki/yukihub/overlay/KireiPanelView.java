package com.yuki.yukihub.overlay;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.List;

/**
 * The card-table panel: a header with the game, live CPU / memory and play time, a 3×2 grid of
 * cards, and pages that open inside the same panel (super resolution, menu settings and the
 * game's own menu).
 *
 * Everything is drawn on one canvas, sized in design units that {@link #fit} scales to the
 * screen, so a phone with a large display or font size gets the same layout, never a clipped one.
 * The view keeps one height while it is open; page changes animate only the drawn height, so no
 * layout pass runs during the animation.
 */
final class KireiPanelView extends View {
    static final int PAGE_MAIN = 0;
    static final int PAGE_UPSCALE = 1;
    static final int PAGE_SETTINGS = 2;
    static final int PAGE_GAME_MENU = 3;
    static final int PAGE_KEYS = 4;

    interface Listener {
        void onCardTap(KireiMenuCard card);

        void onUpscaleSwitch(boolean enabled);

        void onUpscaleTier(int tier);

        void onTuckSwitch(boolean tuck);

        /** The "hide walkthrough" switch on the settings page was flipped. */
        void onHideGuideSwitch(boolean hide);

        void onSideChoice(boolean right);

        /** A card on the key page was tapped. */
        void onKeyCard(KireiMenuCard card);

        /** The walkthrough row under the cards was tapped. */
        void onGuideTap();

        /** A game-menu entry without children was tapped. */
        void onGameMenuItem(KireiGameMenuItem item);

        /** The drawn height changed (page switch); keep the panel on screen. */
        void onPanelResized(float height);
    }

    // Design units (dp at scale 1).
    private static final float PAD = 14f;
    private static final float HEADER = 54f;
    private static final float GAP = 12f;
    private static final float CARD_W = 106f;
    private static final float CARD_H = 86f;
    private static final float CARD_GAP = 10f;
    private static final float PAGE_HEADER = 46f;
    private static final float SEG_H = 42f;
    private static final float ROW_H = 50f;
    private static final float MENU_ROW_H = 48f;
    private static final float MENU_SEP_H = 11f;
    private static final float RADIUS = 20f;
    private static final float GUIDE_H = 46f;

    private static final int TARGET_NONE = -1;
    private static final int TARGET_BACK = 100;
    private static final int TARGET_SWITCH = 101;
    private static final int TARGET_GUIDE = 102;
    private static final int TARGET_HIDE_GUIDE = 103;
    private static final int TARGET_SEGMENT = 200;
    private static final int TARGET_SIDE = 300;
    private static final int TARGET_ROW = 1000;
    private static final int TARGET_KEY = 5000;
    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private static final String SETTINGS_NOTE = "字体、渲染等引擎设置在游戏详情页修改，下次启动生效。";

    private final float dp;
    private final float textScale;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int touchSlop;
    private final int minFling;
    private final int maxFling;
    private final OverScroller scroller;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blurPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint subPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint statPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint rowPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint badgePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint notePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final Path coverClip = new Path();
    private final RectF rect = new RectF();
    private final RectF coverDst = new RectF();
    private final Matrix blurMatrix = new Matrix();

    private KireiOverlayPalette palette = KireiOverlayPalette.of(true);
    private KireiMenuCard[] cards = new KireiMenuCard[0];
    private KireiMenuCard[] keys = new KireiMenuCard[0];
    private float u;
    private int columns = 3;
    /** The game is known to NextMoe or by refs, so the walkthrough row can show. */
    private boolean guideAvailable;
    /** The player switched the walkthrough row off in the menu settings. */
    private boolean guideHidden;
    private boolean guideRow;
    private float maxHeight;
    private String title = "";
    private String subtitle = "";
    private String cpuText = "CPU --";
    private String memText = "内存 --";
    private int cpuLevel;
    private int memLevel;
    private Bitmap cover;
    private Bitmap blur;
    private BitmapShader blurShader;
    private float blurAlpha;
    private ValueAnimator blurFade;
    /** Where the blur bitmap sits in the parent's coordinates. */
    private float blurLeft;
    private float blurTop;
    private float blurWidth;
    private float blurHeight;

    private int page = PAGE_MAIN;
    private boolean upscaleOn;
    private int upscaleTier = KireiOverlayPrefs.DEFAULT_TIER;
    private boolean tuck = true;
    private boolean sideRight = true;
    private float animatedHeight = -1f;
    private float contentAlpha = 1f;
    private ValueAnimator heightAnimator;
    private ValueAnimator fadeAnimator;
    private StaticLayout upscaleNote;
    private int upscaleNoteTier = -1;
    private float upscaleGpuMs = -1f;
    private StaticLayout settingsNote;

    /** Game menu: one list per open level, the first being the menu root. */
    private final List<List<KireiGameMenuItem>> menuLevels = new ArrayList<>();
    private final List<KireiGameMenuItem> menuParents = new ArrayList<>();
    private float menuScroll;

    private int pressedTarget = TARGET_NONE;
    private float downX;
    private float downY;
    private float downScroll;
    private boolean scrolling;
    private VelocityTracker velocity;

    KireiPanelView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        dp = context.getResources().getDisplayMetrics().density;
        float fontScale = context.getResources().getConfiguration().fontScale;
        // A large system font may enlarge the text a little, never break the layout.
        textScale = Math.max(1f, Math.min(1.1f, fontScale));
        ViewConfiguration config = ViewConfiguration.get(context);
        touchSlop = config.getScaledTouchSlop();
        minFling = config.getScaledMinimumFlingVelocity();
        maxFling = config.getScaledMaximumFlingVelocity();
        scroller = new OverScroller(context);
        u = dp;
        stroke.setStyle(Paint.Style.STROKE);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        titlePaint.setTypeface(medium);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        badgePaint.setTextAlign(Paint.Align.CENTER);
        badgePaint.setTypeface(medium);
        statPaint.setTextAlign(Paint.Align.RIGHT);
        statPaint.setFontFeatureSettings("tnum");
        subPaint.setFontFeatureSettings("tnum");
        applyScale();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    // ---- size ----------------------------------------------------------------------------------

    /**
     * Picks the column count and scale that fit {@code maxW × maxH} pixels: as large as the
     * design size on phones, a little larger on tablets, smaller only when the room is short.
     */
    void fit(float maxW, float maxH) {
        maxHeight = maxH;
        float heightDp = maxH / dp;
        // 0.9 of the design size on phones; tablets grow a little.
        float cap = Math.max(0.9f, Math.min(1.2f, heightDp / 420f));
        float s3 = Math.min(cap, Math.min(maxH * 0.94f / (mainHeightUnits(3) * dp), maxW / (widthUnits(3) * dp)));
        int newColumns = 3;
        float s = s3;
        if (s3 < 0.74f) {
            float s2 = Math.min(cap, Math.min(maxH * 0.94f / (mainHeightUnits(2) * dp), maxW / (widthUnits(2) * dp)));
            if (s2 > s3) {
                newColumns = 2;
                s = s2;
            }
        }
        s = Math.max(0.55f, s);
        columns = newColumns;
        u = dp * s;
        applyScale();
        // The sub-pages must fit as well, or their last lines are cut off at the screen edge.
        for (int i = 0; i < 3; i++) {
            float tallest = Math.max(pageHeight(PAGE_UPSCALE), pageHeight(PAGE_SETTINGS));
            if (tallest <= maxH * 0.96f || s <= 0.5f) break;
            s = Math.max(0.5f, s * maxH * 0.96f / tallest);
            u = dp * s;
            applyScale();
        }
        animatedHeight = -1f;
        requestLayout();
    }

    private void applyScale() {
        float t = u * textScale;
        titlePaint.setTextSize(15.5f * t);
        subPaint.setTextSize(12.5f * t);
        statPaint.setTextSize(11.5f * t);
        labelPaint.setTextSize(13.5f * t);
        rowPaint.setTextSize(14.5f * t);
        badgePaint.setTextSize(9.5f * t);
        notePaint.setTextSize(12f * t);
        iconPaint.setStrokeWidth(1.7f * u);
        upscaleNote = null;
        settingsNote = null;
    }

    private int rows(int cols) {
        int count = Math.max(1, cards.length);
        return (count + cols - 1) / cols;
    }

    private float widthUnits(int cols) {
        return cols * CARD_W + (cols - 1) * CARD_GAP + 2 * PAD;
    }

    private float mainHeightUnits(int cols) {
        int r = rows(cols);
        return PAD + HEADER + GAP + r * CARD_H + (r - 1) * CARD_GAP + (guideRow ? CARD_GAP + GUIDE_H : 0f) + PAD;
    }

    void setGuide(boolean available, boolean hidden) {
        guideAvailable = available;
        guideHidden = hidden;
        boolean show = available && !hidden;
        if (guideRow == show) {
            invalidate();
            return;
        }
        guideRow = show;
        requestLayout();
        invalidate();
    }

    /** Top of the walkthrough row in view coordinates. */
    private float guideTop() {
        int r = rows(columns);
        return (PAD + HEADER + GAP + r * CARD_H + r * CARD_GAP) * u;
    }

    float panelWidth() {
        return widthUnits(columns) * u;
    }

    float mainHeight() {
        return mainHeightUnits(columns) * u;
    }

    /** Height drawn right now (animates between pages). */
    float currentHeight() {
        return animatedHeight < 0f ? contentHeight() : animatedHeight;
    }

    private float contentHeight() {
        return pageHeight(page);
    }

    private float pageHeight(int which) {
        switch (which) {
            case PAGE_UPSCALE:
                return (PAD + PAGE_HEADER + 6 + SEG_H + 14 + PAD) * u + upscaleNote().getHeight();
            case PAGE_SETTINGS:
                return (PAD + PAGE_HEADER + 6 + 3 * ROW_H + 10 + PAD) * u + settingsNote().getHeight();
            case PAGE_GAME_MENU:
                return Math.min(maxHeightOrScreen(), (PAD + PAGE_HEADER + 4 + PAD * 0.6f) * u + listHeight());
            case PAGE_KEYS: {
                int r = Math.max(1, (keys.length + columns - 1) / columns);
                return (PAD + PAGE_HEADER + 6 + r * CARD_H + (r - 1) * CARD_GAP + PAD) * u;
            }
            default:
                return mainHeight();
        }
    }

    private float maxHeightOrScreen() {
        return maxHeight > 0f ? maxHeight : getResources().getDisplayMetrics().heightPixels;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (animatedHeight < 0f) animatedHeight = contentHeight();
        float height = Math.max(maxHeightOrScreen(), mainHeight());
        setMeasuredDimension((int) Math.ceil(panelWidth()), (int) Math.ceil(height));
    }

    // ---- state ---------------------------------------------------------------------------------

    void setPalette(KireiOverlayPalette palette) {
        this.palette = palette;
        invalidate();
    }

    void setHeader(String title, String subtitle, Bitmap cover) {
        this.title = title == null ? "" : title;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.cover = cover;
        invalidate();
    }

    void setSubtitle(String subtitle) {
        String text = subtitle == null ? "" : subtitle;
        if (text.equals(this.subtitle)) return;
        this.subtitle = text;
        if (page == PAGE_MAIN) invalidate();
    }

    /**
     * CPU: under 50% fine, under 80% high, above that critical. Memory: share of the device's
     * RAM (under 25% / under 40% / above); 1 GB / 2 GB when the total is unknown.
     */
    void setStats(int cpuPercent, long rssMb, long totalMb) {
        cpuText = cpuPercent < 0 ? "CPU --" : "CPU " + cpuPercent + "%";
        memText = rssMb < 0 ? "内存 --" : "内存 " + rssMb + " MB";
        cpuLevel = cpuPercent < 50 ? 0 : cpuPercent < 80 ? 1 : 2;
        if (rssMb < 0) {
            memLevel = 0;
        } else if (totalMb > 0) {
            double share = (double) rssMb / totalMb;
            memLevel = share < 0.25 ? 0 : share < 0.40 ? 1 : 2;
        } else {
            memLevel = rssMb < 1024 ? 0 : rssMb < 2048 ? 1 : 2;
        }
        if (page == PAGE_MAIN) invalidate();
    }

    private int statColor(int level) {
        return level == 2 ? palette.statHigh : level == 1 ? palette.statWarn : palette.statOk;
    }

    void setCards(KireiMenuCard[] cards) {
        this.cards = cards == null ? new KireiMenuCard[0] : cards;
        invalidate();
    }

    void setUpscale(boolean on, int tier) {
        upscaleOn = on;
        upscaleTier = tier;
        invalidate();
    }

    /** Measured GPU time of one super resolution run, or a negative value when unknown. */
    void setUpscaleGpuMs(float ms) {
        float rounded = ms < 0 ? -1f : Math.round(ms * 10f) / 10f;
        if (rounded == upscaleGpuMs) return;
        upscaleGpuMs = rounded;
        upscaleNote = null;
        invalidate();
    }

    void setButtonSettings(boolean tuck, boolean right) {
        this.tuck = tuck;
        this.sideRight = right;
        invalidate();
    }

    /**
     * A blurred, scaled-down copy of the game. It covers {@code width × height} pixels whose
     * top-left sits at ({@code left}, {@code top}) in the parent, so it stays put while the
     * panel moves. Fades in.
     */
    void setBlur(Bitmap bitmap, float left, float top, float width, float height) {
        blur = bitmap;
        blurShader = bitmap == null ? null : new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        blurPaint.setShader(blurShader);
        blurLeft = left;
        blurTop = top;
        blurWidth = width;
        blurHeight = height;
        if (blurFade != null) blurFade.cancel();
        if (bitmap == null) {
            blurAlpha = 0f;
            invalidate();
            return;
        }
        blurFade = ValueAnimator.ofFloat(0f, 1f);
        blurFade.setDuration(140L);
        blurFade.addUpdateListener(a -> {
            blurAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        blurFade.start();
    }

    int page() {
        return page;
    }

    /** Back inside the panel: a menu level, then a page. False when already on the main page. */
    boolean goBack() {
        if (page == PAGE_GAME_MENU && menuLevels.size() > 1) {
            menuLevels.remove(menuLevels.size() - 1);
            menuParents.remove(menuParents.size() - 1);
            menuScroll = 0f;
            changeContent(true);
            return true;
        }
        if (page != PAGE_MAIN) {
            showPage(PAGE_MAIN, true);
            return true;
        }
        return false;
    }

    void showPage(int newPage, boolean animate) {
        if (page == newPage) return;
        page = newPage;
        if (page != PAGE_GAME_MENU) {
            menuLevels.clear();
            menuParents.clear();
        }
        changeContent(animate);
    }

    /** Opens the key page with these key cards. */
    void showKeys(KireiMenuCard[] keyCards) {
        keys = keyCards == null ? new KireiMenuCard[0] : keyCards;
        showPage(PAGE_KEYS, true);
    }

    /** Key states changed (e.g. a held key); redraws the key page. */
    void refreshKeys() {
        if (page == PAGE_KEYS) invalidate();
    }

    /** Opens the game-menu page at its root. */
    void showGameMenu(List<KireiGameMenuItem> items) {
        menuLevels.clear();
        menuParents.clear();
        menuLevels.add(items);
        menuScroll = 0f;
        page = PAGE_GAME_MENU;
        changeContent(true);
    }

    /** New data for the open game menu (after a checkbox toggled); keeps the open levels. */
    void refreshGameMenu(List<KireiGameMenuItem> items) {
        if (page != PAGE_GAME_MENU || items == null) return;
        List<KireiGameMenuItem> parents = new ArrayList<>(menuParents);
        menuLevels.clear();
        menuParents.clear();
        menuLevels.add(items);
        List<KireiGameMenuItem> level = items;
        for (KireiGameMenuItem parent : parents) {
            KireiGameMenuItem match = null;
            for (KireiGameMenuItem item : level) {
                if (java.util.Arrays.equals(item.path, parent.path) && item.hasChildren()) match = item;
            }
            if (match == null) break;
            menuParents.add(match);
            menuLevels.add(match.children);
            level = match.children;
        }
        float max = Math.max(0f, listHeight() - listViewport());
        menuScroll = Math.min(menuScroll, max);
        invalidate();
    }

    private void changeContent(boolean animate) {
        cancelPress();
        scroller.forceFinished(true);
        float target = contentHeight();
        if (!animate || animatedHeight < 0f) {
            animatedHeight = target;
            contentAlpha = 1f;
            listener.onPanelResized(animatedHeight);
            invalidate();
            return;
        }
        if (heightAnimator != null) heightAnimator.cancel();
        heightAnimator = ValueAnimator.ofFloat(animatedHeight, target);
        heightAnimator.setDuration(200L);
        heightAnimator.setInterpolator(EASE);
        heightAnimator.addUpdateListener(a -> {
            animatedHeight = (float) a.getAnimatedValue();
            listener.onPanelResized(animatedHeight);
            invalidate();
        });
        heightAnimator.start();
        if (fadeAnimator != null) fadeAnimator.cancel();
        fadeAnimator = ValueAnimator.ofFloat(0.2f, 1f);
        fadeAnimator.setDuration(180L);
        fadeAnimator.addUpdateListener(a -> {
            contentAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        fadeAnimator.start();
    }

    /** Resets to the main page without animation, e.g. before opening again. */
    void reset() {
        if (heightAnimator != null) heightAnimator.cancel();
        if (fadeAnimator != null) fadeAnimator.cancel();
        page = PAGE_MAIN;
        menuLevels.clear();
        menuParents.clear();
        menuScroll = 0f;
        contentAlpha = 1f;
        animatedHeight = -1f;
        cancelPress();
        setBlur(null, 0, 0, 0, 0);
    }

    // ---- draw ----------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = currentHeight();
        float radius = RADIUS * u;
        rect.set(0, 0, w, h);
        clip.reset();
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        if (blurShader != null && blur != null && blurAlpha > 0f) {
            blurMatrix.setScale(blurWidth / blur.getWidth(), blurHeight / blur.getHeight());
            blurMatrix.postTranslate(blurLeft - getX(), blurTop - getY());
            blurShader.setLocalMatrix(blurMatrix);
            blurPaint.setAlpha(Math.round(255 * blurAlpha));
            canvas.drawRect(rect, blurPaint);
        }
        fill.setColor(blendColor(palette.panelSolid, palette.panelTint, blurAlpha));
        canvas.drawRect(rect, fill);
        int layer = contentAlpha < 1f ? canvas.saveLayerAlpha(rect, Math.round(contentAlpha * 255)) : -1;
        switch (page) {
            case PAGE_UPSCALE:
                drawUpscalePage(canvas, w);
                break;
            case PAGE_SETTINGS:
                drawSettingsPage(canvas, w);
                break;
            case PAGE_GAME_MENU:
                drawGameMenuPage(canvas, w, h);
                break;
            case PAGE_KEYS:
                drawKeysPage(canvas, w);
                break;
            default:
                drawMainPage(canvas, w);
                break;
        }
        if (layer >= 0) canvas.restoreToCount(layer);
        canvas.restore();
        stroke.setStrokeWidth(Math.max(1f, dp * 0.75f));
        stroke.setColor(palette.panelStroke);
        rect.set(0.5f, 0.5f, w - 0.5f, h - 0.5f);
        canvas.drawRoundRect(rect, radius, radius, stroke);
    }

    private void drawMainPage(Canvas canvas, float w) {
        float left = PAD * u;
        float top = PAD * u;
        float coverW = 38 * u;
        float coverH = 50 * u;
        float coverTop = top + (HEADER * u - coverH) / 2f;
        rect.set(left, coverTop, left + coverW, coverTop + coverH);
        if (cover != null) {
            canvas.save();
            coverClip.reset();
            coverClip.addRoundRect(rect, 8 * u, 8 * u, Path.Direction.CW);
            canvas.clipPath(coverClip);
            float scale = Math.max(coverW / cover.getWidth(), coverH / cover.getHeight());
            float dw = cover.getWidth() * scale;
            float dh = cover.getHeight() * scale;
            coverDst.set(left + (coverW - dw) / 2f, coverTop + (coverH - dh) / 2f,
                    left + (coverW + dw) / 2f, coverTop + (coverH + dh) / 2f);
            canvas.drawBitmap(cover, null, coverDst, coverPaint);
            canvas.restore();
        } else {
            fill.setColor(palette.cardPressed);
            canvas.drawRoundRect(rect, 8 * u, 8 * u, fill);
        }

        float mid = top + HEADER * u / 2f;
        float statRight = w - PAD * u;
        float statWidth = Math.max(statPaint.measureText("CPU 100%"), statPaint.measureText(memText));
        statPaint.setColor(statColor(cpuLevel));
        canvas.drawText(cpuText, statRight, mid - 3 * u, statPaint);
        statPaint.setColor(statColor(memLevel));
        canvas.drawText(memText, statRight, mid + 13 * u, statPaint);

        float textLeft = left + coverW + 12 * u;
        float textWidth = statRight - statWidth - 14 * u - textLeft;
        titlePaint.setColor(palette.text);
        subPaint.setColor(palette.subText);
        CharSequence titleText = TextUtils.ellipsize(title, titlePaint, textWidth, TextUtils.TruncateAt.END);
        CharSequence subText = TextUtils.ellipsize(subtitle, subPaint, textWidth, TextUtils.TruncateAt.END);
        canvas.drawText(titleText, 0, titleText.length(), textLeft, mid - 3 * u, titlePaint);
        canvas.drawText(subText, 0, subText.length(), textLeft, mid + 15 * u, subPaint);

        float gridTop = top + (HEADER + GAP) * u;
        float cardW = cardWidth(w);
        for (int i = 0; i < cards.length; i++) {
            float cl = PAD * u + (i % columns) * (cardW + CARD_GAP * u);
            float ct = gridTop + (i / columns) * (CARD_H + CARD_GAP) * u;
            drawCard(canvas, cards[i], cl, ct, cardW, pressedTarget == i);
        }
        if (guideRow) drawGuideRow(canvas, w);
    }

    /** A full-width row: route icon, "攻略", chevron. */
    private void drawGuideRow(Canvas canvas, float w) {
        float top = guideTop();
        boolean pressed = pressedTarget == TARGET_GUIDE;
        float inset = pressed ? 1.5f * u : 0f;
        float radius = 14 * u;
        rect.set(PAD * u + inset, top + inset, w - PAD * u - inset, top + GUIDE_H * u - inset);
        fill.setColor(pressed ? palette.cardPressed : palette.cardFill);
        canvas.drawRoundRect(rect, radius, radius, fill);
        stroke.setStrokeWidth(Math.max(1f, dp * 0.75f));
        stroke.setColor(palette.cardStroke);
        canvas.drawRoundRect(rect, radius, radius, stroke);
        float mid = top + GUIDE_H * u / 2f;
        iconPaint.setColor(palette.icon);
        KireiIcons.draw(canvas, KireiIcons.ROUTE, PAD * u + 26 * u, mid, 22 * u, iconPaint);
        rowPaint.setColor(palette.text);
        rowPaint.setTextAlign(Paint.Align.LEFT);
        Paint.FontMetrics m = rowPaint.getFontMetrics();
        canvas.drawText("攻略", PAD * u + 46 * u, mid - (m.ascent + m.descent) / 2f, rowPaint);
        iconPaint.setColor(palette.faintText);
        KireiIcons.draw(canvas, KireiIcons.CHEVRON, w - PAD * u - 20 * u, mid, 18 * u, iconPaint);
    }

    private float keysTop() {
        return (PAD + PAGE_HEADER + 6) * u;
    }

    private void drawKeysPage(Canvas canvas, float w) {
        drawPageHeader(canvas, "按键", null, 0f);
        float cardW = cardWidth(w);
        for (int i = 0; i < keys.length; i++) {
            float cl = PAD * u + (i % columns) * (cardW + CARD_GAP * u);
            float ct = keysTop() + (i / columns) * (CARD_H + CARD_GAP) * u;
            drawCard(canvas, keys[i], cl, ct, cardW, pressedTarget == TARGET_KEY + i);
        }
    }

    private float cardWidth(float w) {
        return (w - 2 * PAD * u - (columns - 1) * CARD_GAP * u) / columns;
    }

    private void drawCard(Canvas canvas, KireiMenuCard card, float left, float top, float width, boolean pressed) {
        float radius = 16 * u;
        float inset = pressed ? 1.5f * u : 0f;
        float height = CARD_H * u;
        rect.set(left + inset, top + inset, left + width - inset, top + height - inset);
        fill.setColor(card.on ? palette.onFill : (pressed ? palette.cardPressed : palette.cardFill));
        canvas.drawRoundRect(rect, radius, radius, fill);
        if (!card.on) {
            stroke.setStrokeWidth(Math.max(1f, dp * 0.75f));
            stroke.setColor(palette.cardStroke);
            canvas.drawRoundRect(rect, radius, radius, stroke);
        }
        int fg = card.on ? palette.onText : (card.danger ? palette.danger : palette.icon);
        int textColor = card.on ? palette.onText : (card.danger ? palette.danger : palette.text);
        iconPaint.setColor(fg);
        float cx = left + width / 2f;
        KireiIcons.draw(canvas, card.icon, cx, top + 33 * u, 26 * u, iconPaint);
        labelPaint.setColor(textColor);
        CharSequence label = TextUtils.ellipsize(card.label, labelPaint, width - 10 * u, TextUtils.TruncateAt.END);
        canvas.drawText(label, 0, label.length(), cx, top + 68 * u, labelPaint);
        if (card.badge != null) {
            float bw = badgePaint.measureText(card.badge) + 10 * u;
            float bh = 15 * u;
            rect.set(left + width - bw - 7 * u, top + 7 * u, left + width - 7 * u, top + 7 * u + bh);
            fill.setColor(palette.badgeFill);
            canvas.drawRoundRect(rect, bh / 2f, bh / 2f, fill);
            badgePaint.setColor(palette.badgeText);
            Paint.FontMetrics m = badgePaint.getFontMetrics();
            canvas.drawText(card.badge, rect.centerX(), rect.centerY() - (m.ascent + m.descent) / 2f, badgePaint);
        }
    }

    /** Draws the back chevron and title; returns the y where the page content starts. */
    private float drawPageHeader(Canvas canvas, String text, String badge, float rightReserve) {
        float top = PAD * u;
        float mid = top + PAGE_HEADER * u / 2f;
        if (pressedTarget == TARGET_BACK) {
            rect.set(PAD * u - 6 * u, mid - 17 * u, PAD * u + 30 * u, mid + 17 * u);
            fill.setColor(palette.cardPressed);
            canvas.drawRoundRect(rect, 10 * u, 10 * u, fill);
        }
        iconPaint.setColor(palette.text);
        KireiIcons.draw(canvas, KireiIcons.BACK, PAD * u + 11 * u, mid, 20 * u, iconPaint);
        titlePaint.setColor(palette.text);
        float textLeft = PAD * u + 32 * u;
        float maxText = getWidth() - textLeft - PAD * u - rightReserve - (badge == null ? 0 : 40 * u);
        CharSequence line = TextUtils.ellipsize(text, titlePaint, maxText, TextUtils.TruncateAt.END);
        Paint.FontMetrics tm = titlePaint.getFontMetrics();
        float baseline = mid - (tm.ascent + tm.descent) / 2f;
        canvas.drawText(line, 0, line.length(), textLeft, baseline, titlePaint);
        if (badge != null) {
            float x = textLeft + titlePaint.measureText(line, 0, line.length()) + 8 * u;
            float bw = badgePaint.measureText(badge) + 10 * u;
            float bh = 15 * u;
            rect.set(x, mid - bh / 2f, x + bw, mid + bh / 2f);
            fill.setColor(palette.badgeFill);
            canvas.drawRoundRect(rect, bh / 2f, bh / 2f, fill);
            badgePaint.setColor(palette.badgeText);
            Paint.FontMetrics m = badgePaint.getFontMetrics();
            canvas.drawText(badge, rect.centerX(), rect.centerY() - (m.ascent + m.descent) / 2f, badgePaint);
        }
        return top + PAGE_HEADER * u;
    }

    private void drawSwitch(Canvas canvas, float right, float cy, boolean on) {
        float tw = 40 * u;
        float th = 24 * u;
        rect.set(right - tw, cy - th / 2f, right, cy + th / 2f);
        fill.setColor(on ? palette.onFill : palette.segmentFill);
        canvas.drawRoundRect(rect, th / 2f, th / 2f, fill);
        if (!on) {
            stroke.setStrokeWidth(Math.max(1f, dp * 0.75f));
            stroke.setColor(palette.cardStroke);
            canvas.drawRoundRect(rect, th / 2f, th / 2f, stroke);
        }
        fill.setColor(on ? palette.onText : palette.faintText);
        float knob = th / 2f - 3.5f * u;
        canvas.drawCircle(on ? rect.right - th / 2f : rect.left + th / 2f, cy, knob, fill);
    }

    private void drawSegments(Canvas canvas, float left, float top, float width, float height,
                              String[] labels, int selected, int targetBase) {
        float segGap = 5 * u;
        float segW = (width - (labels.length - 1) * segGap) / labels.length;
        Paint.FontMetrics m = labelPaint.getFontMetrics();
        for (int i = 0; i < labels.length; i++) {
            float l = left + i * (segW + segGap);
            rect.set(l, top, l + segW, top + height);
            boolean isSelected = i == selected;
            boolean isPressed = pressedTarget == targetBase + i;
            fill.setColor(isSelected ? palette.onFill : (isPressed ? palette.cardPressed : palette.segmentFill));
            canvas.drawRoundRect(rect, 11 * u, 11 * u, fill);
            labelPaint.setColor(isSelected ? palette.onText : palette.text);
            canvas.drawText(labels[i], rect.centerX(), rect.centerY() - (m.ascent + m.descent) / 2f, labelPaint);
        }
    }

    private void drawUpscalePage(Canvas canvas, float w) {
        float y = drawPageHeader(canvas, "超分辨率", "BETA", 48 * u);
        drawSwitch(canvas, w - PAD * u, PAD * u + PAGE_HEADER * u / 2f, upscaleOn);
        y += 6 * u;
        drawSegments(canvas, PAD * u, y, w - 2 * PAD * u, SEG_H * u, KireiOverlayPrefs.UPSCALE_TIERS,
                upscaleTier, TARGET_SEGMENT);
        y += (SEG_H + 14) * u;
        canvas.save();
        canvas.translate(PAD * u, y);
        upscaleNote().draw(canvas);
        canvas.restore();
    }

    private void drawSettingsPage(Canvas canvas, float w) {
        float y = drawPageHeader(canvas, "悬浮窗设置", null, 0f) + 6 * u;
        float rowH = ROW_H * u;
        Paint.FontMetrics m = rowPaint.getFontMetrics();
        float textOffset = -(m.ascent + m.descent) / 2f;
        rowPaint.setColor(palette.text);
        canvas.drawText("空闲时收到屏幕边", PAD * u + 2 * u, y + rowH / 2f + textOffset, rowPaint);
        drawSwitch(canvas, w - PAD * u, y + rowH / 2f, tuck);
        fill.setColor(palette.divider);
        canvas.drawRect(PAD * u, y + rowH, w - PAD * u, y + rowH + Math.max(1f, dp * 0.5f), fill);
        y += rowH;
        canvas.drawText("按钮位置", PAD * u + 2 * u, y + rowH / 2f + textOffset, rowPaint);
        float segW = sideSegmentWidth(w);
        drawSegments(canvas, w - PAD * u - segW, y + 7 * u, segW, rowH - 14 * u,
                new String[] {"左侧", "右侧"}, sideRight ? 1 : 0, TARGET_SIDE);
        fill.setColor(palette.divider);
        canvas.drawRect(PAD * u, y + rowH, w - PAD * u, y + rowH + Math.max(1f, dp * 0.5f), fill);
        y += rowH;
        rowPaint.setColor(palette.text);
        canvas.drawText("隐藏攻略", PAD * u + 2 * u, y + rowH / 2f + textOffset, rowPaint);
        drawSwitch(canvas, w - PAD * u, y + rowH / 2f, guideHidden);
        y += rowH + 10 * u;
        canvas.save();
        canvas.translate(PAD * u, y);
        settingsNote().draw(canvas);
        canvas.restore();
    }

    private float sideSegmentWidth(float w) {
        return Math.min(150 * u, w - 2 * PAD * u - 120 * u);
    }

    // ---- game menu page ------------------------------------------------------------------------

    private List<KireiGameMenuItem> currentMenu() {
        return menuLevels.isEmpty() ? new ArrayList<>() : menuLevels.get(menuLevels.size() - 1);
    }

    private String currentMenuTitle() {
        return menuParents.isEmpty() ? "游戏菜单" : menuParents.get(menuParents.size() - 1).title;
    }

    private float rowHeight(KireiGameMenuItem item) {
        return (item.separator ? MENU_SEP_H : MENU_ROW_H) * u;
    }

    private float listHeight() {
        float total = 0f;
        for (KireiGameMenuItem item : currentMenu()) total += rowHeight(item);
        return total;
    }

    private float listTop() {
        return (PAD + PAGE_HEADER + 4) * u;
    }

    private float listViewport() {
        return currentHeight() - listTop() - PAD * 0.6f * u;
    }

    private void drawGameMenuPage(Canvas canvas, float w, float h) {
        drawPageHeader(canvas, currentMenuTitle(), null, 0f);
        float top = listTop();
        float bottom = h - PAD * 0.6f * u;
        canvas.save();
        canvas.clipRect(0, top, w, bottom);
        float y = top - menuScroll;
        Paint.FontMetrics m = rowPaint.getFontMetrics();
        float textOffset = -(m.ascent + m.descent) / 2f;
        List<KireiGameMenuItem> items = currentMenu();
        float left = PAD * u * 0.6f;
        float right = w - PAD * u * 0.6f;
        for (int i = 0; i < items.size(); i++) {
            KireiGameMenuItem item = items.get(i);
            float rh = rowHeight(item);
            if (y + rh < top || y > bottom) {
                y += rh;
                continue;
            }
            if (item.separator) {
                fill.setColor(palette.divider);
                canvas.drawRect(PAD * u, y + rh / 2f, w - PAD * u, y + rh / 2f + Math.max(1f, dp * 0.5f), fill);
                y += rh;
                continue;
            }
            if (pressedTarget == TARGET_ROW + i) {
                rect.set(left, y + 2 * u, right, y + rh - 2 * u);
                fill.setColor(palette.cardPressed);
                canvas.drawRoundRect(rect, 12 * u, 12 * u, fill);
            }
            int color = item.enabled ? palette.text : palette.faintText;
            float cy = y + rh / 2f;
            float textLeft = PAD * u + 2 * u;
            float trailing = w - PAD * u - 2 * u;
            iconPaint.setColor(item.enabled ? palette.subText : palette.faintText);
            if (item.hasChildren()) {
                KireiIcons.draw(canvas, KireiIcons.CHEVRON, trailing - 9 * u, cy, 18 * u, iconPaint);
                trailing -= 26 * u;
            } else if (item.radio) {
                stroke.setStrokeWidth(1.6f * u);
                stroke.setColor(item.checked ? color : palette.faintText);
                canvas.drawCircle(trailing - 9 * u, cy, 8 * u, stroke);
                if (item.checked) {
                    fill.setColor(color);
                    canvas.drawCircle(trailing - 9 * u, cy, 4.2f * u, fill);
                }
                trailing -= 26 * u;
            } else if (item.checked) {
                iconPaint.setColor(color);
                KireiIcons.draw(canvas, KireiIcons.CHECK, trailing - 9 * u, cy, 20 * u, iconPaint);
                trailing -= 26 * u;
            }
            rowPaint.setColor(color);
            CharSequence text = TextUtils.ellipsize(item.title, rowPaint, trailing - textLeft - 6 * u,
                    TextUtils.TruncateAt.END);
            canvas.drawText(text, 0, text.length(), textLeft, cy + textOffset, rowPaint);
            y += rh;
        }
        canvas.restore();
        float content = listHeight();
        float viewport = bottom - top;
        if (content > viewport + 1f) {
            float barH = Math.max(24 * u, viewport * viewport / content);
            float barTop = top + (viewport - barH) * (menuScroll / (content - viewport));
            rect.set(w - 5 * u, barTop, w - 2.5f * u, barTop + barH);
            fill.setColor(palette.divider);
            canvas.drawRoundRect(rect, 2 * u, 2 * u, fill);
        }
    }

    private StaticLayout upscaleNote() {
        if (upscaleNote == null || upscaleNoteTier != upscaleTier) {
            upscaleNoteTier = upscaleTier;
            upscaleNote = note(KireiOverlayPrefs.UPSCALE_TIER_NOTES[upscaleTier]
                    + "\n画面不变时不重复计算。只对这个游戏生效，切换立即生效。"
                    + (upscaleGpuMs >= 0 ? "\n最近每次重建的 GPU 耗时约 " + upscaleGpuMs + " ms。" : ""));
        }
        return upscaleNote;
    }

    private StaticLayout settingsNote() {
        if (settingsNote == null) settingsNote = note(SETTINGS_NOTE);
        return settingsNote;
    }

    private StaticLayout note(String text) {
        notePaint.setColor(palette.subText);
        int width = Math.max(1, Math.round(panelWidth() - 2 * PAD * u));
        return StaticLayout.Builder.obtain(text, 0, text.length(), notePaint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(3 * u, 1f)
                .setIncludePad(false)
                .build();
    }

    // ---- touch ---------------------------------------------------------------------------------

    /** All touches that started on the panel, in panel coordinates. */
    void touch(MotionEvent event, float x, float y) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (velocity == null) velocity = VelocityTracker.obtain(); else velocity.clear();
        }
        if (velocity != null) velocity.addMovement(event);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                touchDown(x, y);
                break;
            case MotionEvent.ACTION_MOVE:
                touchMove(x, y);
                break;
            case MotionEvent.ACTION_UP:
                touchUp(x, y);
                break;
            case MotionEvent.ACTION_CANCEL:
                cancelPress();
                scrolling = false;
                break;
            default:
                break;
        }
    }

    private boolean canScroll() {
        return page == PAGE_GAME_MENU && listHeight() > listViewport() + 1f;
    }

    private void touchDown(float x, float y) {
        downX = x;
        downY = y;
        downScroll = menuScroll;
        scrolling = false;
        if (!scroller.isFinished()) {
            // A tap that stops a fling only stops it.
            scroller.forceFinished(true);
            pressedTarget = TARGET_NONE;
            scrolling = true;
            return;
        }
        pressedTarget = hitTest(x, y);
        invalidate();
    }

    private void touchMove(float x, float y) {
        float dy = y - downY;
        if (!scrolling && canScroll() && Math.abs(dy) > touchSlop && downY >= listTop()) {
            scrolling = true;
            cancelPress();
            downY = y;
            downScroll = menuScroll;
            dy = 0f;
        }
        if (scrolling && canScroll()) {
            menuScroll = clampScroll(downScroll - dy);
            invalidate();
            return;
        }
        if (pressedTarget != TARGET_NONE && (Math.abs(x - downX) > touchSlop || Math.abs(dy) > touchSlop)) {
            cancelPress();
        }
    }

    private void touchUp(float x, float y) {
        if (scrolling) {
            scrolling = false;
            if (velocity != null && canScroll()) {
                velocity.computeCurrentVelocity(1000, maxFling);
                float vy = velocity.getYVelocity();
                if (Math.abs(vy) > minFling) {
                    scroller.fling(0, Math.round(menuScroll), 0, Math.round(-vy), 0, 0, 0,
                            Math.round(listHeight() - listViewport()));
                    postInvalidateOnAnimation();
                }
            }
            return;
        }
        int target = pressedTarget;
        pressedTarget = TARGET_NONE;
        invalidate();
        if (target == TARGET_NONE) return;
        if (page == PAGE_MAIN && target >= 0 && target < cards.length) {
            listener.onCardTap(cards[target]);
        } else if (page == PAGE_MAIN && target == TARGET_GUIDE) {
            listener.onGuideTap();
        } else if (page == PAGE_SETTINGS && target == TARGET_HIDE_GUIDE) {
            listener.onHideGuideSwitch(!guideHidden);
        } else if (page == PAGE_KEYS && target >= TARGET_KEY && target - TARGET_KEY < keys.length) {
            listener.onKeyCard(keys[target - TARGET_KEY]);
        } else if (target == TARGET_BACK) {
            goBack();
        } else if (target == TARGET_SWITCH) {
            if (page == PAGE_UPSCALE) listener.onUpscaleSwitch(!upscaleOn);
            else if (page == PAGE_SETTINGS) listener.onTuckSwitch(!tuck);
        } else if (target >= TARGET_ROW) {
            List<KireiGameMenuItem> items = currentMenu();
            int index = target - TARGET_ROW;
            if (index >= items.size()) return;
            KireiGameMenuItem item = items.get(index);
            if (item.hasChildren()) {
                menuParents.add(item);
                menuLevels.add(item.children);
                menuScroll = 0f;
                changeContent(true);
            } else {
                listener.onGameMenuItem(item);
            }
        } else if (target >= TARGET_SIDE) {
            listener.onSideChoice(target - TARGET_SIDE == 1);
        } else if (target >= TARGET_SEGMENT) {
            listener.onUpscaleTier(target - TARGET_SEGMENT);
        }
    }

    private float clampScroll(float value) {
        return Math.max(0f, Math.min(Math.max(0f, listHeight() - listViewport()), value));
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            menuScroll = clampScroll(scroller.getCurrY());
            postInvalidateOnAnimation();
        }
    }

    void cancelPress() {
        if (pressedTarget != TARGET_NONE) {
            pressedTarget = TARGET_NONE;
            invalidate();
        }
    }

    boolean contains(float x, float y) {
        return x >= 0 && x <= getWidth() && y >= 0 && y <= currentHeight();
    }

    private int hitTest(float x, float y) {
        float w = getWidth();
        if (page == PAGE_MAIN) {
            float gridTop = (PAD + HEADER + GAP) * u;
            float cardW = cardWidth(w);
            for (int i = 0; i < cards.length; i++) {
                float cl = PAD * u + (i % columns) * (cardW + CARD_GAP * u);
                float ct = gridTop + (i / columns) * (CARD_H + CARD_GAP) * u;
                if (x >= cl && x <= cl + cardW && y >= ct && y <= ct + CARD_H * u) return i;
            }
            float guideTop = guideTop();
            if (guideRow && x >= PAD * u && x <= w - PAD * u && y >= guideTop && y <= guideTop + GUIDE_H * u) {
                return TARGET_GUIDE;
            }
            return TARGET_NONE;
        }
        float headerBottom = (PAD + PAGE_HEADER) * u;
        if (y <= headerBottom + 2 * u) {
            if (x <= w * 0.55f) return TARGET_BACK;
            if (page == PAGE_UPSCALE && x >= w - PAD * u - 56 * u) return TARGET_SWITCH;
            return TARGET_NONE;
        }
        if (page == PAGE_KEYS) {
            float cardW = cardWidth(w);
            for (int i = 0; i < keys.length; i++) {
                float cl = PAD * u + (i % columns) * (cardW + CARD_GAP * u);
                float ct = keysTop() + (i / columns) * (CARD_H + CARD_GAP) * u;
                if (x >= cl && x <= cl + cardW && y >= ct && y <= ct + CARD_H * u) return TARGET_KEY + i;
            }
            return TARGET_NONE;
        }
        if (page == PAGE_GAME_MENU) {
            if (y < listTop() || y > currentHeight() - PAD * 0.6f * u) return TARGET_NONE;
            float rowY = listTop() - menuScroll;
            List<KireiGameMenuItem> items = currentMenu();
            for (int i = 0; i < items.size(); i++) {
                float rh = rowHeight(items.get(i));
                if (y >= rowY && y < rowY + rh) return items.get(i).separator ? TARGET_NONE : TARGET_ROW + i;
                rowY += rh;
            }
            return TARGET_NONE;
        }
        float top = headerBottom + 6 * u;
        if (page == PAGE_UPSCALE) {
            if (y >= top && y <= top + SEG_H * u) {
                int count = KireiOverlayPrefs.UPSCALE_TIERS.length;
                float segW = (w - 2 * PAD * u) / count;
                int index = (int) ((x - PAD * u) / segW);
                if (index >= 0 && index < count) return TARGET_SEGMENT + index;
            }
            return TARGET_NONE;
        }
        float rowH = ROW_H * u;
        if (y >= top && y <= top + rowH) return TARGET_SWITCH;
        if (y > top + rowH && y <= top + 2 * rowH) {
            float segW = sideSegmentWidth(w);
            float segLeft = w - PAD * u - segW;
            if (x >= segLeft) return TARGET_SIDE + (x >= segLeft + segW / 2f ? 1 : 0);
        }
        if (y > top + 2 * rowH && y <= top + 3 * rowH) return TARGET_HIDE_GUIDE;
        return TARGET_NONE;
    }

    private static int blendColor(int from, int to, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int a = Math.round(((from >>> 24) & 0xFF) + ((((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * k));
        int r = Math.round(((from >> 16) & 0xFF) + ((((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * k));
        int g = Math.round(((from >> 8) & 0xFF) + ((((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * k));
        int b = Math.round((from & 0xFF) + (((to & 0xFF) - (from & 0xFF)) * k));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null);
        if (heightAnimator != null) heightAnimator.cancel();
        if (fadeAnimator != null) fadeAnimator.cancel();
        if (blurFade != null) blurFade.cancel();
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
        super.onDetachedFromWindow();
    }
}
