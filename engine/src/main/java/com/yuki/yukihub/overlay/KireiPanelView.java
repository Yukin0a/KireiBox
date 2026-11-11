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
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;

/**
 * The card-table panel: a header with the game, a 3×2 (or 2×3 when narrow) grid of cards, and two
 * pages that open inside the same panel (super resolution, menu settings).
 *
 * Drawn on one canvas so opening the menu inflates no view tree. The overlay layer forwards
 * touches in panel coordinates through {@link #touchDown}, {@link #touchMove} and
 * {@link #touchUp}.
 */
final class KireiPanelView extends View {
    static final int PAGE_MAIN = 0;
    static final int PAGE_UPSCALE = 1;
    static final int PAGE_SETTINGS = 2;

    interface Listener {
        void onCardTap(KireiMenuCard card);

        void onCardLongPress(KireiMenuCard card);

        void onBack();

        void onUpscaleSwitch(boolean enabled);

        void onUpscaleTier(int tier);

        void onTuckSwitch(boolean tuck);

        void onSideChoice(boolean right);

        void onPanelResized();
    }

    private static final long LONG_PRESS_MS = 420L;
    private static final int TARGET_NONE = -1;
    private static final int TARGET_BACK = 100;
    private static final int TARGET_SWITCH = 101;
    private static final int TARGET_SEGMENT = 200;
    private static final int TARGET_SIDE = 300;

    private final float dp;
    private final float sp;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int touchSlop;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blurPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint subPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint badgePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF rect = new RectF();
    private final Matrix blurMatrix = new Matrix();
    private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path coverClip = new Path();
    private final RectF coverDst = new RectF();

    private KireiOverlayPalette palette = KireiOverlayPalette.of(true);
    private KireiMenuCard[] cards = new KireiMenuCard[0];
    private String title = "";
    private String subtitle = "";
    private Bitmap cover;
    private Bitmap blur;
    private BitmapShader blurShader;
    private int columns = 3;
    private int page = PAGE_MAIN;
    private boolean upscaleOn;
    private int upscaleTier = KireiOverlayPrefs.DEFAULT_TIER;
    private boolean tuck = true;
    private boolean sideRight = true;
    private float animatedHeight = -1f;
    private float contentAlpha = 1f;
    private ValueAnimator heightAnimator;
    private ValueAnimator fadeAnimator;

    private int pressedTarget = TARGET_NONE;
    private float downX;
    private float downY;
    private boolean longPressFired;
    private final Runnable longPress = this::fireLongPress;

    KireiPanelView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        dp = context.getResources().getDisplayMetrics().density;
        sp = context.getResources().getDisplayMetrics().scaledDensity;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        stroke.setStyle(Paint.Style.STROKE);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        iconPaint.setStrokeWidth(1.6f * dp);
        titlePaint.setTextSize(13 * sp);
        titlePaint.setFakeBoldText(false);
        subPaint.setTextSize(11 * sp);
        labelPaint.setTextSize(12 * sp);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        badgePaint.setTextSize(9 * sp);
        badgePaint.setTextAlign(Paint.Align.CENTER);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    // ---- state -------------------------------------------------------------------------------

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

    void setCards(KireiMenuCard[] cards) {
        this.cards = cards == null ? new KireiMenuCard[0] : cards;
        invalidate();
    }

    void setColumns(int columns) {
        if (this.columns == columns) return;
        this.columns = columns;
        animatedHeight = -1f;
        requestLayout();
    }

    void setUpscale(boolean on, int tier) {
        upscaleOn = on;
        upscaleTier = tier;
        invalidate();
    }

    void setButtonSettings(boolean tuck, boolean right) {
        this.tuck = tuck;
        this.sideRight = right;
        invalidate();
    }

    /** A blurred, already scaled-down copy of the game behind the panel, or null. */
    void setBlur(Bitmap bitmap) {
        blur = bitmap;
        blurShader = bitmap == null ? null : new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        blurPaint.setShader(blurShader);
        invalidate();
    }

    int page() {
        return page;
    }

    void showPage(int newPage, boolean animate) {
        if (page == newPage) return;
        page = newPage;
        cancelPress();
        float target = contentHeight();
        if (!animate || animatedHeight < 0f) {
            animatedHeight = target;
            contentAlpha = 1f;
            requestLayout();
            invalidate();
            return;
        }
        if (heightAnimator != null) heightAnimator.cancel();
        heightAnimator = ValueAnimator.ofFloat(animatedHeight, target);
        heightAnimator.setDuration(220L);
        heightAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        heightAnimator.addUpdateListener(a -> {
            animatedHeight = (float) a.getAnimatedValue();
            requestLayout();
            listener.onPanelResized();
        });
        heightAnimator.start();
        if (fadeAnimator != null) fadeAnimator.cancel();
        fadeAnimator = ValueAnimator.ofFloat(0f, 1f);
        fadeAnimator.setDuration(200L);
        fadeAnimator.addUpdateListener(a -> {
            contentAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        fadeAnimator.start();
    }

    /** Height of the main page at the current width, used to place the panel before it shows. */
    float mainHeight() {
        return pad() + headerHeight() + gap() + gridHeight() + pad();
    }

    // ---- measure -------------------------------------------------------------------------------

    float panelWidth() {
        return (columns == 3 ? 264 : 184) * dp;
    }

    private float pad() { return 10 * dp; }
    private float gap() { return 8 * dp; }
    private float headerHeight() { return 40 * dp; }
    private float pageHeaderHeight() { return 34 * dp; }
    private float cardHeight() { return 58 * dp; }
    private float cardGap() { return 6 * dp; }
    private int rows() { return (cards.length + columns - 1) / Math.max(1, columns); }

    private float gridHeight() {
        int rows = rows();
        return rows * cardHeight() + Math.max(0, rows - 1) * cardGap();
    }

    private float contentHeight() {
        if (page == PAGE_UPSCALE) {
            return pad() + pageHeaderHeight() + gap() + 34 * dp + 10 * dp
                    + noteLayout(upscaleNote()).getHeight() + pad();
        }
        if (page == PAGE_SETTINGS) {
            return pad() + pageHeaderHeight() + gap() + 2 * 42 * dp + 6 * dp
                    + noteLayout(SETTINGS_NOTE).getHeight() + pad();
        }
        return mainHeight();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (animatedHeight < 0f) animatedHeight = contentHeight();
        setMeasuredDimension(Math.round(panelWidth()), Math.round(animatedHeight));
    }

    // ---- draw ----------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float radius = 16 * dp;
        clip.reset();
        rect.set(0, 0, w, h);
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        if (blurShader != null && blur != null) {
            blurMatrix.setScale(w / blur.getWidth(), h / blur.getHeight());
            blurShader.setLocalMatrix(blurMatrix);
            canvas.drawRect(rect, blurPaint);
            fill.setColor(palette.panelTint);
        } else {
            fill.setColor(palette.panelSolid);
        }
        canvas.drawRect(rect, fill);
        int layer = contentAlpha < 1f
                ? canvas.saveLayerAlpha(rect, Math.round(contentAlpha * 255))
                : -1;
        if (page == PAGE_UPSCALE) {
            drawUpscalePage(canvas, w);
        } else if (page == PAGE_SETTINGS) {
            drawSettingsPage(canvas, w);
        } else {
            drawMainPage(canvas, w);
        }
        if (layer >= 0) canvas.restoreToCount(layer);
        canvas.restore();
        stroke.setStrokeWidth(Math.max(1f, dp * 0.75f));
        stroke.setColor(palette.panelStroke);
        rect.set(0.5f, 0.5f, w - 0.5f, h - 0.5f);
        canvas.drawRoundRect(rect, radius, radius, stroke);
    }

    private void drawMainPage(Canvas canvas, float w) {
        float left = pad();
        float top = pad();
        float coverW = 26 * dp;
        float coverH = 34 * dp;
        float coverTop = top + (headerHeight() - coverH) / 2f;
        rect.set(left, coverTop, left + coverW, coverTop + coverH);
        if (cover != null) {
            canvas.save();
            coverClip.reset();
            coverClip.addRoundRect(rect, 5 * dp, 5 * dp, Path.Direction.CW);
            canvas.clipPath(coverClip);
            float scale = Math.max(coverW / cover.getWidth(), coverH / cover.getHeight());
            float dw = cover.getWidth() * scale;
            float dh = cover.getHeight() * scale;
            coverDst.set(left + (coverW - dw) / 2f, coverTop + (coverH - dh) / 2f,
                    left + (coverW + dw) / 2f, coverTop + (coverH + dh) / 2f);
            canvas.drawBitmap(cover, null, coverDst, coverPaint);
            canvas.restore();
        } else {
            fill.setColor(KireiOverlayPalette.ACCENT_DEEP);
            canvas.drawRoundRect(rect, 5 * dp, 5 * dp, fill);
        }
        float textLeft = left + coverW + 9 * dp;
        float textWidth = w - textLeft - pad();
        titlePaint.setColor(palette.text);
        subPaint.setColor(palette.subText);
        CharSequence titleText = TextUtils.ellipsize(title, titlePaint, textWidth, TextUtils.TruncateAt.END);
        CharSequence subText = TextUtils.ellipsize(subtitle, subPaint, textWidth, TextUtils.TruncateAt.END);
        float mid = top + headerHeight() / 2f;
        canvas.drawText(titleText, 0, titleText.length(), textLeft, mid - 2 * dp, titlePaint);
        canvas.drawText(subText, 0, subText.length(), textLeft, mid + 13 * dp, subPaint);

        float gridTop = top + headerHeight() + gap();
        float cardW = (w - 2 * pad() - (columns - 1) * cardGap()) / columns;
        for (int i = 0; i < cards.length; i++) {
            int row = i / columns;
            int col = i % columns;
            float cl = pad() + col * (cardW + cardGap());
            float ct = gridTop + row * (cardHeight() + cardGap());
            drawCard(canvas, cards[i], cl, ct, cardW, pressedTarget == i);
        }
    }

    private void drawCard(Canvas canvas, KireiMenuCard card, float left, float top, float width, boolean pressed) {
        float radius = 11 * dp;
        float inset = pressed ? 1.5f * dp : 0f;
        rect.set(left + inset, top + inset, left + width - inset, top + cardHeight() - inset);
        fill.setColor(card.on ? KireiOverlayPalette.ACCENT : (pressed ? palette.cardPressed : palette.cardFill));
        canvas.drawRoundRect(rect, radius, radius, fill);
        stroke.setStrokeWidth(Math.max(1f, dp * 0.75f));
        stroke.setColor(card.on ? KireiOverlayPalette.ACCENT_LIGHT : palette.cardStroke);
        canvas.drawRoundRect(rect, radius, radius, stroke);
        int fg = card.on ? 0xFFFFFFFF : (card.danger ? palette.danger : palette.icon);
        int textColor = card.on ? 0xFFFFFFFF : (card.danger ? palette.danger : palette.text);
        iconPaint.setColor(fg);
        float cx = left + width / 2f;
        KireiIcons.draw(canvas, card.icon, cx, top + 21 * dp, 19 * dp, iconPaint);
        labelPaint.setColor(textColor);
        CharSequence label = TextUtils.ellipsize(card.label, labelPaint, width - 8 * dp, TextUtils.TruncateAt.END);
        canvas.drawText(label, 0, label.length(), cx, top + 45 * dp, labelPaint);
        if (card.badge != null) {
            float bw = badgePaint.measureText(card.badge) + 8 * dp;
            float bh = 13 * dp;
            rect.set(left + width - bw - 4 * dp, top + 4 * dp, left + width - 4 * dp, top + 4 * dp + bh);
            fill.setColor(card.on ? 0xFFFFFFFF : palette.badgeFill);
            canvas.drawRoundRect(rect, 5 * dp, 5 * dp, fill);
            badgePaint.setColor(card.on ? KireiOverlayPalette.ACCENT_DARKEST : palette.badgeText);
            canvas.drawText(card.badge, rect.centerX(), rect.bottom - 3.5f * dp, badgePaint);
        }
    }

    private float drawPageHeader(Canvas canvas, float w, String text, String badge) {
        float top = pad();
        float mid = top + pageHeaderHeight() / 2f;
        iconPaint.setColor(pressedTarget == TARGET_BACK ? KireiOverlayPalette.ACCENT : palette.text);
        KireiIcons.draw(canvas, KireiIcons.BACK, pad() + 9 * dp, mid, 18 * dp, iconPaint);
        titlePaint.setColor(palette.text);
        float textLeft = pad() + 24 * dp;
        canvas.drawText(text, textLeft, mid + 4.5f * dp, titlePaint);
        if (badge != null) {
            float x = textLeft + titlePaint.measureText(text) + 6 * dp;
            float bw = badgePaint.measureText(badge) + 8 * dp;
            rect.set(x, mid - 6.5f * dp, x + bw, mid + 6.5f * dp);
            fill.setColor(palette.badgeFill);
            canvas.drawRoundRect(rect, 5 * dp, 5 * dp, fill);
            badgePaint.setColor(palette.badgeText);
            canvas.drawText(badge, rect.centerX(), rect.bottom - 3.5f * dp, badgePaint);
        }
        return top + pageHeaderHeight() + gap();
    }

    private void drawSwitch(Canvas canvas, float right, float cy, boolean on) {
        float tw = 34 * dp;
        float th = 20 * dp;
        rect.set(right - tw, cy - th / 2f, right, cy + th / 2f);
        fill.setColor(on ? KireiOverlayPalette.ACCENT : palette.segmentFill);
        canvas.drawRoundRect(rect, th / 2f, th / 2f, fill);
        if (!on) {
            stroke.setColor(palette.cardStroke);
            canvas.drawRoundRect(rect, th / 2f, th / 2f, stroke);
        }
        fill.setColor(on ? 0xFFFFFFFF : (palette.dark ? 0xFFB4B2A9 : 0xFF888780));
        float knob = th / 2f - 3 * dp;
        canvas.drawCircle(on ? rect.right - th / 2f : rect.left + th / 2f, cy, knob, fill);
    }

    private void drawSegments(Canvas canvas, float left, float top, float width, float height,
                              String[] labels, int selected, int targetBase) {
        float segGap = 4 * dp;
        float segW = (width - (labels.length - 1) * segGap) / labels.length;
        for (int i = 0; i < labels.length; i++) {
            float l = left + i * (segW + segGap);
            rect.set(l, top, l + segW, top + height);
            boolean isSelected = i == selected;
            boolean isPressed = pressedTarget == targetBase + i;
            fill.setColor(isSelected ? KireiOverlayPalette.ACCENT : (isPressed ? palette.cardPressed : palette.segmentFill));
            canvas.drawRoundRect(rect, 8 * dp, 8 * dp, fill);
            labelPaint.setColor(isSelected ? 0xFFFFFFFF : palette.text);
            canvas.drawText(labels[i], rect.centerX(), rect.centerY() + 4.2f * dp, labelPaint);
        }
    }

    private void drawUpscalePage(Canvas canvas, float w) {
        float y = drawPageHeader(canvas, w, "超分辨率", "BETA");
        drawSwitch(canvas, w - pad(), pad() + pageHeaderHeight() / 2f, upscaleOn);
        drawSegments(canvas, pad(), y, w - 2 * pad(), 34 * dp, KireiOverlayPrefs.UPSCALE_TIERS,
                upscaleTier, TARGET_SEGMENT);
        y += 34 * dp + 10 * dp;
        StaticLayout note = noteLayout(upscaleNote());
        canvas.save();
        canvas.translate(pad(), y);
        note.draw(canvas);
        canvas.restore();
    }

    private static final String SETTINGS_NOTE = "字体、渲染等引擎设置在游戏详情页修改，下次启动生效。";

    private void drawSettingsPage(Canvas canvas, float w) {
        float y = drawPageHeader(canvas, w, "画面与引擎", null);
        float rowH = 42 * dp;
        titlePaint.setColor(palette.text);
        labelPaint.setTextAlign(Paint.Align.LEFT);
        labelPaint.setColor(palette.text);
        canvas.drawText("空闲时收到屏幕边", pad() + 2 * dp, y + rowH / 2f + 4.5f * dp, labelPaint);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        drawSwitch(canvas, w - pad(), y + rowH / 2f, tuck);
        fill.setColor(palette.divider);
        canvas.drawRect(pad(), y + rowH, w - pad(), y + rowH + Math.max(1f, dp * 0.5f), fill);
        y += rowH;
        labelPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("按钮位置", pad() + 2 * dp, y + rowH / 2f + 4.5f * dp, labelPaint);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        float segW = Math.min(124 * dp, w - 2 * pad() - 70 * dp);
        drawSegments(canvas, w - pad() - segW, y + 6 * dp, segW, rowH - 12 * dp,
                new String[] {"左侧", "右侧"}, sideRight ? 1 : 0, TARGET_SIDE);
        y += rowH + 6 * dp;
        StaticLayout note = noteLayout(SETTINGS_NOTE);
        canvas.save();
        canvas.translate(pad(), y);
        note.draw(canvas);
        canvas.restore();
    }

    private String upscaleNote() {
        return KireiOverlayPrefs.UPSCALE_TIER_NOTES[upscaleTier]
                + "\n只对这个游戏生效，发热或掉帧会自动降一档"
                + "\n预览版：画面处理正在接入，当前设置会先保存";
    }

    private StaticLayout noteLayout(String text) {
        subPaint.setColor(palette.subText);
        int width = Math.max(1, Math.round(panelWidth() - 2 * pad()));
        return StaticLayout.Builder.obtain(text, 0, text.length(), subPaint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(2 * dp, 1f)
                .setIncludePad(false)
                .build();
    }

    // ---- touch ---------------------------------------------------------------------------------

    void touchDown(float x, float y) {
        downX = x;
        downY = y;
        longPressFired = false;
        pressedTarget = hitTest(x, y);
        if (pressedTarget >= 0 && pressedTarget < cards.length) {
            handler.postDelayed(longPress, LONG_PRESS_MS);
        }
        invalidate();
    }

    void touchMove(float x, float y) {
        if (pressedTarget == TARGET_NONE) return;
        if (Math.abs(x - downX) > touchSlop || Math.abs(y - downY) > touchSlop) cancelPress();
    }

    void touchUp(float x, float y) {
        int target = pressedTarget;
        handler.removeCallbacks(longPress);
        pressedTarget = TARGET_NONE;
        invalidate();
        if (target == TARGET_NONE || longPressFired) return;
        if (target >= 0 && target < cards.length) {
            listener.onCardTap(cards[target]);
        } else if (target == TARGET_BACK) {
            listener.onBack();
        } else if (target == TARGET_SWITCH) {
            if (page == PAGE_UPSCALE) listener.onUpscaleSwitch(!upscaleOn);
            else if (page == PAGE_SETTINGS) listener.onTuckSwitch(!tuck);
        } else if (target >= TARGET_SEGMENT && target < TARGET_SIDE) {
            listener.onUpscaleTier(target - TARGET_SEGMENT);
        } else if (target >= TARGET_SIDE) {
            listener.onSideChoice(target - TARGET_SIDE == 1);
        }
    }

    void cancelPress() {
        handler.removeCallbacks(longPress);
        if (pressedTarget != TARGET_NONE) {
            pressedTarget = TARGET_NONE;
            invalidate();
        }
    }

    private void fireLongPress() {
        int target = pressedTarget;
        if (target < 0 || target >= cards.length) return;
        longPressFired = true;
        pressedTarget = TARGET_NONE;
        invalidate();
        listener.onCardLongPress(cards[target]);
    }

    private int hitTest(float x, float y) {
        float w = getWidth();
        if (page == PAGE_MAIN) {
            float gridTop = pad() + headerHeight() + gap();
            float cardW = (w - 2 * pad() - (columns - 1) * cardGap()) / columns;
            for (int i = 0; i < cards.length; i++) {
                float cl = pad() + (i % columns) * (cardW + cardGap());
                float ct = gridTop + (i / columns) * (cardHeight() + cardGap());
                if (x >= cl && x <= cl + cardW && y >= ct && y <= ct + cardHeight()) return i;
            }
            return TARGET_NONE;
        }
        float headerBottom = pad() + pageHeaderHeight();
        if (y <= headerBottom + 4 * dp) {
            if (x <= w * 0.5f) return TARGET_BACK;
            if (x >= w - pad() - 48 * dp) {
                return page == PAGE_UPSCALE ? TARGET_SWITCH : TARGET_NONE;
            }
            return TARGET_NONE;
        }
        float top = headerBottom + gap();
        if (page == PAGE_UPSCALE) {
            if (y >= top && y <= top + 34 * dp) {
                int count = KireiOverlayPrefs.UPSCALE_TIERS.length;
                float segW = (w - 2 * pad()) / count;
                int index = (int) ((x - pad()) / segW);
                if (index >= 0 && index < count) return TARGET_SEGMENT + index;
            }
            return TARGET_NONE;
        }
        float rowH = 42 * dp;
        if (y >= top && y <= top + rowH) return TARGET_SWITCH;
        if (y > top + rowH && y <= top + 2 * rowH) {
            float segW = Math.min(124 * dp, w - 2 * pad() - 70 * dp);
            float segLeft = w - pad() - segW;
            if (x >= segLeft) return TARGET_SIDE + (x >= segLeft + segW / 2f ? 1 : 0);
        }
        return TARGET_NONE;
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null);
        if (heightAnimator != null) heightAnimator.cancel();
        if (fadeAnimator != null) fadeAnimator.cancel();
        super.onDetachedFromWindow();
    }
}
