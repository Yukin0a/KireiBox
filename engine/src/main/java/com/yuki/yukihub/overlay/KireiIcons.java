package com.yuki.yukihub.overlay;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * Line icons of the in-game menu, drawn straight onto the canvas so the engine module needs no
 * drawable resources. Each icon fits a square of {@code size} centered on (cx, cy).
 */
final class KireiIcons {
    static final int LIST = 0;
    static final int SPARKLE = 1;
    static final int TOUCH = 2;
    static final int MOUSE = 3;
    static final int CAMERA = 4;
    static final int SLIDERS = 5;
    static final int EXIT = 6;
    static final int BACK = 7;
    static final int CHEVRON = 8;
    static final int CHECK = 9;
    static final int PLAY = 10;
    static final int FAST = 11;
    static final int ESCAPE = 12;
    static final int ROUTE = 13;
    static final int SEARCH = 14;

    private static final Path PATH = new Path();
    private static final RectF RECT = new RectF();

    private KireiIcons() { }

    /** {@code paint} must be a stroke paint; its color and width are kept. */
    static void draw(Canvas canvas, int icon, float cx, float cy, float size, Paint paint) {
        float u = size / 24f;
        float left = cx - size / 2f;
        float top = cy - size / 2f;
        Paint.Style style = paint.getStyle();
        paint.setStyle(Paint.Style.STROKE);
        switch (icon) {
            case LIST:
                for (int i = 0; i < 3; i++) {
                    float y = top + u * (7 + i * 5);
                    canvas.drawLine(left + u * 9, y, left + u * 20, y, paint);
                    canvas.drawPoint(left + u * 5, y, paint);
                }
                break;
            case SPARKLE:
                starPath(PATH, cx - u * 1.5f, cy + u * 1.5f, u * 8.5f, u * 2.4f, 0f);
                canvas.drawPath(PATH, paint);
                starPath(PATH, left + u * 19, top + u * 5, u * 3.2f, u * 1f, 0f);
                canvas.drawPath(PATH, paint);
                break;
            case TOUCH:
                // A hand pointing up with the index finger.
                PATH.reset();
                PATH.moveTo(left + u * 9, top + u * 13);
                PATH.lineTo(left + u * 9, top + u * 5);
                RECT.set(left + u * 9, top + u * 3.5f, left + u * 12, top + u * 6.5f);
                PATH.arcTo(RECT, 180, 180, false);
                PATH.lineTo(left + u * 12, top + u * 11);
                PATH.quadTo(left + u * 12, top + u * 9.5f, left + u * 13.5f, top + u * 9.5f);
                PATH.quadTo(left + u * 15, top + u * 9.5f, left + u * 15, top + u * 11);
                PATH.quadTo(left + u * 15, top + u * 10, left + u * 16.5f, top + u * 10);
                PATH.quadTo(left + u * 18, top + u * 10, left + u * 18, top + u * 11.5f);
                PATH.lineTo(left + u * 18, top + u * 15);
                PATH.quadTo(left + u * 18, top + u * 20.5f, left + u * 13, top + u * 20.5f);
                PATH.lineTo(left + u * 12, top + u * 20.5f);
                PATH.quadTo(left + u * 9.5f, top + u * 20.5f, left + u * 8, top + u * 18.5f);
                PATH.lineTo(left + u * 5.6f, top + u * 14.6f);
                PATH.quadTo(left + u * 5, top + u * 13.2f, left + u * 6.3f, top + u * 12.8f);
                PATH.quadTo(left + u * 7.4f, top + u * 12.5f, left + u * 9, top + u * 14.5f);
                canvas.drawPath(PATH, paint);
                break;
            case MOUSE:
                RECT.set(cx - u * 6, top + u * 3, cx + u * 6, top + u * 21);
                canvas.drawRoundRect(RECT, u * 6, u * 6, paint);
                canvas.drawLine(cx, top + u * 6.5f, cx, top + u * 10, paint);
                break;
            case CAMERA:
                RECT.set(left + u * 3, top + u * 7, left + u * 21, top + u * 19);
                canvas.drawRoundRect(RECT, u * 2.5f, u * 2.5f, paint);
                canvas.drawCircle(cx, top + u * 13, u * 3.4f, paint);
                canvas.drawLine(left + u * 9, top + u * 7, left + u * 10.5f, top + u * 4.5f, paint);
                canvas.drawLine(left + u * 10.5f, top + u * 4.5f, left + u * 13.5f, top + u * 4.5f, paint);
                canvas.drawLine(left + u * 13.5f, top + u * 4.5f, left + u * 15, top + u * 7, paint);
                break;
            case SLIDERS:
                float[] knobs = {8f, 15f, 11f};
                for (int i = 0; i < 3; i++) {
                    float y = top + u * (6 + i * 6);
                    float knob = left + u * knobs[i];
                    canvas.drawLine(left + u * 4, y, knob - u * 2, y, paint);
                    canvas.drawLine(knob + u * 2, y, left + u * 20, y, paint);
                    canvas.drawCircle(knob, y, u * 2, paint);
                }
                break;
            case EXIT:
                PATH.reset();
                PATH.moveTo(left + u * 13, top + u * 5);
                PATH.lineTo(left + u * 6, top + u * 5);
                PATH.lineTo(left + u * 6, top + u * 19);
                PATH.lineTo(left + u * 13, top + u * 19);
                canvas.drawPath(PATH, paint);
                canvas.drawLine(left + u * 10, cy, left + u * 20, cy, paint);
                canvas.drawLine(left + u * 17, cy - u * 3, left + u * 20, cy, paint);
                canvas.drawLine(left + u * 17, cy + u * 3, left + u * 20, cy, paint);
                break;
            case BACK:
                canvas.drawLine(left + u * 15, top + u * 5, left + u * 8, cy, paint);
                canvas.drawLine(left + u * 8, cy, left + u * 15, top + u * 19, paint);
                break;
            case CHEVRON:
                canvas.drawLine(left + u * 9, top + u * 6, left + u * 15, cy, paint);
                canvas.drawLine(left + u * 15, cy, left + u * 9, top + u * 18, paint);
                break;
            case CHECK:
                canvas.drawLine(left + u * 5, top + u * 12.5f, left + u * 10, top + u * 17.5f, paint);
                canvas.drawLine(left + u * 10, top + u * 17.5f, left + u * 19.5f, top + u * 7, paint);
                break;
            case PLAY:
                // A play triangle in a ring: auto-advance.
                canvas.drawCircle(cx, cy, u * 9, paint);
                PATH.reset();
                PATH.moveTo(left + u * 10, top + u * 8);
                PATH.lineTo(left + u * 16.5f, top + u * 12);
                PATH.lineTo(left + u * 10, top + u * 16);
                PATH.close();
                canvas.drawPath(PATH, paint);
                break;
            case FAST:
                // Two chevrons: skip ahead.
                canvas.drawLine(left + u * 5, top + u * 6, left + u * 11, cy, paint);
                canvas.drawLine(left + u * 11, cy, left + u * 5, top + u * 18, paint);
                canvas.drawLine(left + u * 12, top + u * 6, left + u * 18, cy, paint);
                canvas.drawLine(left + u * 18, cy, left + u * 12, top + u * 18, paint);
                break;
            case ESCAPE:
                // A return arrow: back out / the game's right-click menu.
                PATH.reset();
                PATH.moveTo(left + u * 19, top + u * 18);
                PATH.lineTo(left + u * 19, top + u * 13);
                PATH.quadTo(left + u * 19, top + u * 9, left + u * 15, top + u * 9);
                PATH.lineTo(left + u * 6, top + u * 9);
                canvas.drawPath(PATH, paint);
                canvas.drawLine(left + u * 6, top + u * 9, left + u * 10, top + u * 5, paint);
                canvas.drawLine(left + u * 6, top + u * 9, left + u * 10, top + u * 13, paint);
                break;
            case ROUTE:
                // One node splitting into two: a route chart.
                canvas.drawCircle(cx, top + u * 5, u * 2.2f, paint);
                canvas.drawLine(cx, top + u * 7.2f, cx, top + u * 11, paint);
                PATH.reset();
                PATH.moveTo(left + u * 6.5f, top + u * 16.8f);
                PATH.lineTo(left + u * 6.5f, top + u * 14);
                PATH.quadTo(left + u * 6.5f, top + u * 11, left + u * 9.5f, top + u * 11);
                PATH.lineTo(left + u * 14.5f, top + u * 11);
                PATH.quadTo(left + u * 17.5f, top + u * 11, left + u * 17.5f, top + u * 14);
                PATH.lineTo(left + u * 17.5f, top + u * 16.8f);
                canvas.drawPath(PATH, paint);
                canvas.drawCircle(left + u * 6.5f, top + u * 19, u * 2.2f, paint);
                canvas.drawCircle(left + u * 17.5f, top + u * 19, u * 2.2f, paint);
                break;
            case SEARCH:
                canvas.drawCircle(left + u * 10.5f, top + u * 10.5f, u * 6, paint);
                canvas.drawLine(left + u * 15, top + u * 15, left + u * 20, top + u * 20, paint);
                break;
            default:
                break;
        }
        paint.setStyle(style);
    }

    /**
     * A four-pointed star: points at {@code outer}, waist at {@code inner}, turned by
     * {@code degrees}. With a thin waist and a 45° turn it reads as an ×, which is how the floating
     * button morphs between its closed and open state.
     */
    static void starPath(Path path, float cx, float cy, float outer, float inner, float degrees) {
        path.reset();
        double base = Math.toRadians(degrees - 90);
        for (int i = 0; i < 8; i++) {
            double angle = base + Math.PI / 4 * i;
            float radius = (i % 2 == 0) ? outer : inner;
            float x = cx + (float) Math.cos(angle) * radius;
            float y = cy + (float) Math.sin(angle) * radius;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.close();
    }
}
