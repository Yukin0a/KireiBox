package com.yuki.yukihub.overlay;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.View;

/**
 * A character picture cropped to a 5:6 card, kept to the top of the image where the face is.
 * Shows the first letter of the name until the picture arrives, or when there is none.
 */
final class KireiGuidePortraitView extends View {
    private static final float ASPECT = 1.2f;

    private final KireiOverlayPalette palette;
    private final float dp;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint image = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint letter = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF rect = new RectF();
    private final RectF dst = new RectF();
    private Bitmap bitmap;
    private android.animation.ValueAnimator fade;
    private String initial = "";

    KireiGuidePortraitView(Context context, KireiOverlayPalette palette) {
        super(context);
        this.palette = palette;
        this.dp = context.getResources().getDisplayMetrics().density;
        letter.setTextAlign(Paint.Align.CENTER);
        letter.setColor(palette.faintText);
    }

    void setInitial(String name) {
        initial = name == null || name.isEmpty() ? "" : name.substring(0, name.offsetByCodePoints(0, 1));
        invalidate();
    }

    /** Fades the picture in over the placeholder, unless it was already there. */
    void setBitmap(Bitmap bitmap) {
        if (this.bitmap == bitmap) return;
        this.bitmap = bitmap;
        if (fade != null) fade.cancel();
        fade = android.animation.ValueAnimator.ofInt(0, 255);
        fade.setDuration(220L);
        fade.addUpdateListener(a -> {
            image.setAlpha((int) a.getAnimatedValue());
            invalidate();
        });
        fade.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (fade != null) fade.cancel();
        image.setAlpha(255);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(width, Math.round(width * ASPECT));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float radius = 14 * dp;
        rect.set(0, 0, w, h);
        clip.reset();
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        fill.setColor(palette.cardFill);
        canvas.drawRect(rect, fill);
        if (bitmap != null && !bitmap.isRecycled()) {
            float scale = Math.max(w / bitmap.getWidth(), h / bitmap.getHeight());
            float dw = bitmap.getWidth() * scale;
            float dh = bitmap.getHeight() * scale;
            // Centered across, top-aligned down: faces sit in the upper part of character art.
            float left = (w - dw) / 2f;
            float top = Math.min(0f, Math.max(h - dh, -(dh - h) * 0.12f));
            dst.set(left, top, left + dw, top + dh);
            if (image.getAlpha() < 255 && !initial.isEmpty()) drawInitial(canvas, w, h);
            canvas.drawBitmap(bitmap, null, dst, image);
        } else if (!initial.isEmpty()) {
            drawInitial(canvas, w, h);
        }
        canvas.restore();
    }

    private void drawInitial(Canvas canvas, float w, float h) {
        letter.setTextSize(w * 0.32f);
        Paint.FontMetrics m = letter.getFontMetrics();
        canvas.drawText(initial, w / 2f, h / 2f - (m.ascent + m.descent) / 2f, letter);
    }
}
