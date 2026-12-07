package com.akira.tyranoemu.remote;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

/**
 * KireiBox engine launch screen ("表盘"): a plain backdrop tinted with the cover's hue, the cover
 * in a sharp round disc, and a bezel of fine ticks around it that light up with launch progress.
 * Only the title and a percentage are written on it. When the game is ready the ticks fade and
 * the disc grows until it fills the screen, and the caller then dissolves the whole view.
 *
 * <p>Everything is drawn here (one view, one canvas) and laid out in "design units" of
 * {@code min(width, height) / 540}, so a 20:9 phone in landscape matches the approved demo.
 */
public final class KrLaunchStageView extends View {
    private static final int TICKS = 96;
    private static final float CREEP_AHEAD = 6f;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint art = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint metaPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint monogramPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix artMatrix = new Matrix();
    private final Matrix liftMatrix = new Matrix();
    private final Interpolator decel = new DecelerateInterpolator(2f);
    private final Interpolator grow = new PathInterpolator(0.7f, 0f, 0.2f, 1f);

    private Bitmap cover;
    private KrCoverFocus focus;
    private BitmapShader artShader;
    private String title = "";
    private String hint;
    private boolean dark = true;
    private boolean failed;

    private int bgColor;
    private int liftColor;
    private int monogramFill;
    private int ink;
    private int failColor;
    private float dimAlpha;
    private int shadowColor;
    private int edgeColor;

    private RadialGradient liftShader;
    private int liftW;
    private int liftH;

    private float target;
    private float shown;
    private float wave;
    private long startAt = -1L;
    private long exitAt = -1L;
    private long lastFrame;
    private boolean running = true;
    private Runnable onCovered;
    private boolean coveredSent;

    public KrLaunchStageView(Context context) {
        super(context);
        tick.setStyle(Paint.Style.STROKE);
        tick.setStrokeCap(Paint.Cap.ROUND);
        edge.setStyle(Paint.Style.STROKE);
        titlePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titlePaint.setTextAlign(Paint.Align.CENTER);
        titlePaint.setLetterSpacing(0.06f);
        metaPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        metaPaint.setTextAlign(Paint.Align.CENTER);
        metaPaint.setLetterSpacing(0.08f);
        metaPaint.setFontFeatureSettings("tnum");
        monogramPaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        monogramPaint.setTextAlign(Paint.Align.CENTER);
        setContent(null, null, true);
    }

    /** Title, cover (may be null) and theme. Safe to call before the view is attached. */
    public void setContent(String gameTitle, Bitmap coverBitmap, boolean darkMode) {
        title = gameTitle == null ? "" : gameTitle.trim();
        dark = darkMode;
        cover = coverBitmap;
        focus = null;
        artShader = null;
        float hue = -1f;
        if (coverBitmap != null) {
            try {
                focus = KrCoverFocus.analyse(coverBitmap);
                hue = focus.hue;
                artShader = new BitmapShader(coverBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            } catch (Throwable ignored) {
                cover = null;
            }
        }
        float sat = hue < 0f ? 0f : 0.22f;
        float h = hue < 0f ? 0f : hue;
        if (dark) {
            bgColor = hsl(h, sat, 0.07f, 1f);
            liftColor = hsl(h, hue < 0f ? 0f : 0.30f, 0.22f, 0.55f);
            monogramFill = hsl(h, sat, 0.16f, 1f);
            ink = Color.WHITE;
            dimAlpha = 0.14f;
            shadowColor = Color.argb(120, 0, 0, 0);
            edgeColor = Color.argb(26, 255, 255, 255);
        } else {
            bgColor = hsl(h, sat * 0.9f, 0.96f, 1f);
            liftColor = Color.argb(230, 255, 255, 255);
            monogramFill = hsl(h, sat, 0.88f, 1f);
            ink = Color.rgb(22, 20, 30);
            dimAlpha = 0.12f;
            shadowColor = hsl(h, hue < 0f ? 0f : 0.3f, 0.22f, 0.16f);
            edgeColor = Color.argb(16, 0, 0, 0);
        }
        titlePaint.setColor(dark ? Color.rgb(244, 243, 246) : Color.rgb(22, 20, 30));
        metaPaint.setColor(dark ? Color.argb(118, 255, 255, 255) : Color.argb(115, 22, 20, 30));
        monogramPaint.setColor(dark ? Color.argb(150, 255, 255, 255) : Color.argb(130, 22, 20, 30));
        liftShader = null;
        invalidate();
    }

    public int backdropColor() {
        return bgColor;
    }

    /** Real launch progress (0..100). Only moves forward. */
    public void setProgressTarget(int progress) {
        if (failed) return;
        target = Math.max(target, Math.max(0, Math.min(100, progress)));
        invalidate();
    }

    /** Replaces the percentage line (e.g. waiting for a startup dialog); null restores it. */
    public void setHint(String text) {
        hint = text;
        invalidate();
    }

    public void setError(int color, String message) {
        failed = true;
        failColor = color;
        if (message != null) {
            title = message;
            hint = "请返回后重试";
        }
        invalidate();
    }

    /**
     * Ticks fade, the disc grows to fill the screen; {@code covered} runs once it does, so the
     * caller can dissolve the launch screen into the game.
     */
    public void playExit(Runnable covered) {
        if (exitAt >= 0L) return;
        target = 100f;
        onCovered = covered;
        exitAt = SystemClock.uptimeMillis();
        invalidate();
    }

    /** Resets an interrupted exit (the engine showed a dialog after all). */
    public void cancelExit() {
        exitAt = -1L;
        onCovered = null;
        coveredSent = false;
        invalidate();
    }

    public void stopAnimations() {
        running = false;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        if (startAt < 0L) startAt = SystemClock.uptimeMillis();
        lastFrame = SystemClock.uptimeMillis();
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        running = false;
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(64f, now - lastFrame);
        lastFrame = now;
        long t = startAt < 0L ? 0L : now - startAt;
        float ex = exitAt < 0L ? -1f : now - exitAt;
        stepProgress(dt);
        wave = (wave + dt / 2600f) % 1f;

        float u = Math.min(w, h) / 540f;
        float cx = w / 2f;
        float cy = h * 0.44f;

        canvas.drawColor(bgColor);
        drawLift(canvas, w, h, cx, cy);

        float discR = 112f * u;
        float discAlpha = clamp((t - 100f) / 900f);
        float discScale = 0.965f + 0.035f * decel.getInterpolation(clamp((t - 100f) / 1200f));
        float r = discR * discScale;
        float shadowFade = 1f;
        if (ex >= 0f) {
            float maxR = (float) Math.hypot(Math.max(cx, w - cx), Math.max(cy, h - cy));
            float g = grow.getInterpolation(clamp((ex - 150f) / 950f));
            r = discR + (maxR * 1.02f - discR) * g;
            shadowFade = 1f - clamp(ex / 400f);
            if (!coveredSent && ex >= 620f) {
                coveredSent = true;
                Runnable covered = onCovered;
                if (covered != null) post(covered);
            }
        }
        drawDisc(canvas, cx, cy, r, discR, discAlpha, shadowFade, t);

        float tickAlpha = ex < 0f ? 1f : 1f - clamp(ex / 300f);
        float tickScale = ex < 0f ? 1f : 1f + 0.06f * decel.getInterpolation(clamp(ex / 500f));
        if (tickAlpha > 0f) drawBezel(canvas, cx, cy, u, t, tickAlpha, tickScale);

        float textAlpha = ex < 0f ? 1f : 1f - clamp(ex / 350f);
        if (textAlpha > 0f) drawText(canvas, w, cx, cy, u, t, textAlpha);

        // ~15 fps is plenty for this slow motion and leaves the main thread to the engine.
        if (running) postInvalidateDelayed(exitAt >= 0L ? 16L : 66L);
    }

    private void stepProgress(float dt) {
        if (shown < target) {
            shown += Math.max(0.02f, (target - shown) * (1f - (float) Math.exp(-dt / 220f)));
            if (shown > target) shown = target;
        } else if (!failed && target < 100f && startAt >= 0L) {
            // Creep slowly while a stage is running so the bezel never looks stuck,
            // but never get further than a few ticks ahead of what the engine reported.
            shown = Math.min(Math.min(99f, target + CREEP_AHEAD), shown + dt * 0.0012f);
        }
        if (target >= 100f) shown = Math.min(100f, shown + dt * 0.12f);
    }

    private void drawLift(Canvas canvas, int w, int h, float cx, float cy) {
        if (liftShader == null || liftW != w || liftH != h) {
            float rx = w * 550f / 1200f;
            liftShader = new RadialGradient(0f, 0f, rx, liftColor, Color.TRANSPARENT, Shader.TileMode.CLAMP);
            liftMatrix.reset();
            liftMatrix.setScale(1f, 380f / 550f);
            liftMatrix.postTranslate(cx, cy);
            liftShader.setLocalMatrix(liftMatrix);
            liftW = w;
            liftH = h;
        }
        fill.setShader(liftShader);
        canvas.drawRect(0, 0, w, h, fill);
        fill.setShader(null);
    }

    private void drawDisc(Canvas canvas, float cx, float cy, float r, float baseR,
                          float alpha, float shadowFade, long t) {
        if (alpha <= 0f) return;
        if (shadowFade > 0f) {
            // Soft contact shadow: offset down, fading out just past the disc edge.
            float sr = baseR * 1.28f;
            float sy = cy + baseR * 0.14f;
            int c = shadowColor;
            int a = Math.round(Color.alpha(c) * alpha * shadowFade);
            int rgb = c & 0x00FFFFFF;
            fill.setShader(new RadialGradient(cx, sy, sr,
                    new int[] {(a << 24) | rgb, (a << 24) | rgb, ((a / 3) << 24) | rgb, rgb},
                    new float[] {0f, 0.72f, 0.86f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, sy, sr, fill);
            fill.setShader(null);
        }
        int a = Math.round(255 * alpha);
        if (artShader != null && focus != null) {
            // Slow 14 s breathe of 1 → 1.045, like a camera easing in.
            float phase = (t % 28000L) / 14000f;
            float kb = 1f + 0.045f * (float) (0.5 - 0.5 * Math.cos(Math.PI * (phase > 1f ? 2f - phase : phase)));
            float scale = (2f * r * kb) / focus.side;
            artMatrix.reset();
            artMatrix.setTranslate(-(focus.left + focus.side / 2f), -(focus.top + focus.side / 2f));
            artMatrix.postScale(scale, scale);
            artMatrix.postTranslate(cx, cy);
            artShader.setLocalMatrix(artMatrix);
            art.setShader(artShader);
            art.setAlpha(a);
            canvas.drawCircle(cx, cy, r, art);
        } else {
            fill.setColor(monogramFill);
            fill.setAlpha(Math.round(Color.alpha(monogramFill) * alpha));
            canvas.drawCircle(cx, cy, r, fill);
            if (!title.isEmpty()) {
                monogramPaint.setTextSize(r * 0.8f);
                monogramPaint.setAlpha(Math.round(130 * alpha));
                Paint.FontMetrics m = monogramPaint.getFontMetrics();
                canvas.drawText(title.substring(0, title.offsetByCodePoints(0, 1)), cx,
                        cy - (m.ascent + m.descent) / 2f, monogramPaint);
            }
        }
        edge.setColor(edgeColor);
        edge.setAlpha(Math.round(Color.alpha(edgeColor) * alpha));
        edge.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density * 0.6f));
        canvas.drawCircle(cx, cy, r, edge);
    }

    private void drawBezel(Canvas canvas, float cx, float cy, float u, long t, float alpha, float scale) {
        float entry = clamp((t - 300f) / 900f);
        float r1 = 142f * u * scale;
        float r2 = 154f * u * scale;
        float lit = shown / 100f * TICKS;
        int color = failed ? failColor : ink;
        int red = Color.red(color);
        int green = Color.green(color);
        int blue = Color.blue(color);
        for (int i = 0; i < TICKS; i++) {
            float appear = clamp((entry * TICKS * 1.15f - i) / 6f);
            if (appear <= 0f) continue;
            double a = -Math.PI / 2 + i / (double) TICKS * Math.PI * 2;
            float c = (float) Math.cos(a);
            float s = (float) Math.sin(a);
            float fillAmount = clamp(lit - i);
            float wavePos = wave * Math.max(lit, 1f);
            float glow = fillAmount > 0f ? Math.max(0f, 1f - Math.abs(i - wavePos) / 7f) * 0.35f : 0f;
            float k = (dimAlpha + (1f - dimAlpha) * fillAmount * (0.72f + glow)) * appear * alpha;
            float lead = fillAmount > 0f && i >= (int) Math.floor(lit) - 1 ? 4f * u : 0f;
            tick.setColor(Color.argb(Math.round(255 * Math.min(1f, k)), red, green, blue));
            tick.setStrokeWidth((fillAmount > 0f ? 2.2f : 1.4f) * u);
            canvas.drawLine(cx + c * r1, cy + s * r1, cx + c * (r2 + lead), cy + s * (r2 + lead), tick);
        }
    }

    private void drawText(Canvas canvas, int w, float cx, float cy, float u, long t, float alpha) {
        float base = cy + 176f * u;
        float titleIn = decel.getInterpolation(clamp((t - 550f) / 800f));
        if (titleIn > 0f && !title.isEmpty()) {
            titlePaint.setTextSize(17f * u);
            int a = Math.round(255 * titleIn * alpha);
            titlePaint.setAlpha(a);
            CharSequence line = TextUtils.ellipsize(title, titlePaint, Math.min(600f * u, w - 48f * u),
                    TextUtils.TruncateAt.END);
            canvas.drawText(line, 0, line.length(), cx, base + 6f * u * (1f - titleIn), titlePaint);
        }
        float metaIn = clamp((t - 800f) / 800f);
        if (metaIn > 0f) {
            metaPaint.setTextSize(13f * u);
            int baseAlpha = dark ? 118 : 115;
            metaPaint.setAlpha(Math.round(baseAlpha * metaIn * alpha));
            String meta = hint != null ? hint : Math.round(Math.floor(shown)) + "%";
            if (failed && hint != null) metaPaint.setColor(failColor);
            canvas.drawText(meta, cx, base + 22f * u, metaPaint);
        }
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static int hsl(float h, float s, float l, float alpha) {
        float c = (1f - Math.abs(2f * l - 1f)) * s;
        float hp = (h % 360f) / 60f;
        float x = c * (1f - Math.abs(hp % 2f - 1f));
        float r = 0f;
        float g = 0f;
        float b = 0f;
        if (hp < 1f) { r = c; g = x; }
        else if (hp < 2f) { r = x; g = c; }
        else if (hp < 3f) { g = c; b = x; }
        else if (hp < 4f) { g = x; b = c; }
        else if (hp < 5f) { r = x; b = c; }
        else { r = c; b = x; }
        float m = l - c / 2f;
        return Color.argb(Math.round(alpha * 255), Math.round((r + m) * 255), Math.round((g + m) * 255),
                Math.round((b + m) * 255));
    }
}
