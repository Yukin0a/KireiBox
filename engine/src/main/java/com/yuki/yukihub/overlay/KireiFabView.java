package com.yuki.yukihub.overlay;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * The round floating button. Drawing only: the overlay layer handles its touches, position,
 * opacity and the half-tucked idle state. Tucked, it drops the accent ring and turns a faint gray.
 *
 * Pressing squeezes it a little. Opening turns the glass button white while the four-pointed
 * star turns 45° and thins into an ×. The press scale is drawn here, not through View
 * properties, so it never competes with the overlay's own animations.
 */
final class KireiFabView extends View {
    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private static final long HINT_PING_MS = 900L;
    private static final int HINT_PINGS = 3;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path star = new Path();
    /** 0 = closed (star), 1 = open (×). */
    private float openFraction;
    private float pressScale = 1f;
    /** 0 = active, 1 = tucked at the edge (faint gray, no accent ring). */
    private float quiet;
    private ValueAnimator morph;
    private ValueAnimator squeeze;
    private ValueAnimator hint;
    /** Progress 0..1 of the first-use ping ring; negative when none is playing. */
    private float ping = -1f;
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);

    KireiFabView(Context context) {
        super(context);
        float density = context.getResources().getDisplayMetrics().density;
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.25f * density);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(1.5f * density);
        icon.setStyle(Paint.Style.FILL);
        setContentDescription("打开菜单");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    void setOpen(boolean open, boolean animate) {
        setContentDescription(open ? "关闭菜单" : "打开菜单");
        float target = open ? 1f : 0f;
        if (morph != null) morph.cancel();
        if (!animate) {
            openFraction = target;
            invalidate();
            return;
        }
        morph = ValueAnimator.ofFloat(openFraction, target);
        morph.setDuration(180L);
        morph.setInterpolator(EASE);
        morph.addUpdateListener(animation -> {
            openFraction = (float) animation.getAnimatedValue();
            invalidate();
        });
        morph.start();
    }

    float quiet() {
        return quiet;
    }

    /** How far the button has faded into its tucked look; follows the overlay's fade. */
    void setQuiet(float value) {
        float q = Math.max(0f, Math.min(1f, value));
        if (Math.abs(q - quiet) < 0.001f) return;
        quiet = q;
        invalidate();
    }

    /** Quick squeeze on finger down, ease back on release. */
    void press(boolean pressed) {
        float target = pressed ? 0.88f : 1f;
        if (squeeze != null) squeeze.cancel();
        squeeze = ValueAnimator.ofFloat(pressScale, target);
        squeeze.setDuration(pressed ? 80L : 160L);
        squeeze.setInterpolator(EASE);
        squeeze.addUpdateListener(animation -> {
            pressScale = (float) animation.getAnimatedValue();
            invalidate();
        });
        squeeze.start();
    }

    /**
     * First-use hint: the accent ring pings outward three times and the button breathes with it.
     * {@code done} runs when it ends or is cancelled.
     */
    void playHint(Runnable done) {
        if (hint != null) hint.cancel();
        hint = ValueAnimator.ofFloat(0f, 1f);
        hint.setDuration(HINT_PING_MS);
        hint.setRepeatCount(HINT_PINGS - 1);
        hint.setInterpolator(EASE);
        hint.addUpdateListener(animation -> {
            ping = (float) animation.getAnimatedValue();
            invalidate();
        });
        hint.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                ping = -1f;
                invalidate();
                if (done != null) done.run();
            }
        });
        hint.start();
    }

    void cancelAnimations() {
        if (morph != null) morph.cancel();
        if (squeeze != null) squeeze.cancel();
        if (hint != null) hint.cancel();
        pressScale = 1f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float t = Math.max(0f, Math.min(1f, openFraction));
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        canvas.save();
        canvas.scale(pressScale, pressScale, cx, cy);
        float radius = Math.min(cx, cy) - stroke.getStrokeWidth();
        int restFill = blend(KireiOverlayPalette.FAB_FILL, KireiOverlayPalette.FAB_QUIET_FILL, quiet);
        int restStroke = blend(KireiOverlayPalette.FAB_STROKE, KireiOverlayPalette.FAB_QUIET_STROKE, quiet);
        int restIcon = blend(KireiOverlayPalette.FAB_ICON, KireiOverlayPalette.FAB_QUIET_ICON, quiet);
        fill.setColor(blend(restFill, KireiOverlayPalette.FAB_OPEN_FILL, t));
        stroke.setColor(blend(restStroke, KireiOverlayPalette.FAB_OPEN_STROKE, t));
        icon.setColor(blend(restIcon, KireiOverlayPalette.FAB_OPEN_ICON, t));
        if (ping >= 0f) {
            // The ring grows into the button window's spare room and fades as it goes.
            ring.setColor(KireiOverlayPalette.FAB_STROKE);
            ring.setAlpha(Math.round(Color.alpha(KireiOverlayPalette.FAB_STROKE) * (1f - ping)));
            canvas.drawCircle(cx, cy, radius + ping * radius * 0.26f, ring);
        }
        canvas.drawCircle(cx, cy, radius, fill);
        canvas.drawCircle(cx, cy, radius, stroke);
        // Star: long points, soft waist. ×: slightly shorter arms, thin waist, turned 45°.
        float unit = radius / 21f;
        float outer = lerp(8.5f, 7.5f, t) * unit;
        float inner = lerp(2.7f, 1.1f, t) * unit;
        KireiIcons.starPath(star, cx, cy, outer, inner, 45f * t);
        canvas.drawPath(star, icon);
        canvas.restore();
    }

    private static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }

    private static int blend(int from, int to, float t) {
        int a = (int) lerp((from >>> 24) & 0xFF, (to >>> 24) & 0xFF, t);
        int r = (int) lerp((from >> 16) & 0xFF, (to >> 16) & 0xFF, t);
        int g = (int) lerp((from >> 8) & 0xFF, (to >> 8) & 0xFF, t);
        int b = (int) lerp(from & 0xFF, to & 0xFF, t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
