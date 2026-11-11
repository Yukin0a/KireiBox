package com.yuki.yukihub.overlay;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * The round floating button. Drawing only: the overlay layer handles its touches, position and
 * the half-tucked idle state.
 *
 * Tapping it shrinks it briefly, then the fill turns purple while the four-pointed star turns
 * 45° and thins into an ×. No ripple: the motion stays quiet.
 */
final class KireiFabView extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path star = new Path();
    private final float density;
    /** 0 = closed (star), 1 = open (×). */
    private float openFraction;
    private ValueAnimator morph;

    KireiFabView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.5f * density);
        icon.setStyle(Paint.Style.FILL);
        icon.setColor(KireiOverlayPalette.FAB_ICON);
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
        morph.setDuration(320L);
        morph.setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.3f, 1.15f));
        morph.addUpdateListener(animation -> {
            openFraction = (float) animation.getAnimatedValue();
            invalidate();
        });
        morph.start();
    }

    /** Quick squeeze on finger down, spring back on release. */
    void press(boolean pressed, boolean animate) {
        float scale = pressed ? 0.86f : 1f;
        animate().cancel();
        if (!animate) {
            setScaleX(scale);
            setScaleY(scale);
            return;
        }
        animate().scaleX(scale).scaleY(scale)
                .setDuration(pressed ? 90L : 260L)
                .setInterpolator(pressed ? null : new PathInterpolator(0.3f, 1.4f, 0.5f, 1f))
                .start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float t = Math.max(0f, Math.min(1f, openFraction));
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float radius = Math.min(cx, cy) - stroke.getStrokeWidth();
        fill.setColor(blend(KireiOverlayPalette.FAB_FILL, KireiOverlayPalette.FAB_OPEN_FILL, t));
        stroke.setColor(blend(KireiOverlayPalette.FAB_STROKE, KireiOverlayPalette.FAB_OPEN_STROKE, t));
        canvas.drawCircle(cx, cy, radius, fill);
        canvas.drawCircle(cx, cy, radius, stroke);
        // Star: long points, soft waist. ×: slightly shorter arms, thin waist, turned 45°.
        float outer = lerp(9.5f, 8.5f, t) * density;
        float inner = lerp(3.0f, 1.25f, t) * density;
        KireiIcons.starPath(star, cx, cy, outer, inner, 45f * t);
        canvas.drawPath(star, icon);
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
