package com.yuki.yukihub.overlay;

import android.view.MotionEvent;

/**
 * 鼠标模式 for engines that take mouse input from Java (ONScripter through SDL): one finger moves
 * the cursor like a laptop trackpad, a tap clicks where the cursor is, a two-finger tap is a
 * right click. The same gestures as Kirikiroid2's mouse mode and the Artemis hook
 * ({@code kirei_cursor.cpp}).
 */
public final class KireiTrackpad {
    /** Where the game is told about the cursor. */
    public interface Target {
        void onCursorMoved(float x, float y);

        void onClick(float x, float y, boolean right);
    }

    private static final long TAP_MAX_MS = 350L;

    private final Target target;
    private final float slop;
    private float width = 1f;
    private float height = 1f;
    private float x = -1f;
    private float y = -1f;
    private boolean down;
    private float lastX;
    private float lastY;
    private float travel;
    private long downTime;
    private int maxPointers;

    public KireiTrackpad(float slopPx, Target target) {
        this.slop = slopPx;
        this.target = target;
    }

    /** The game view's size; the cursor stays inside it. */
    public void setBounds(float width, float height) {
        this.width = Math.max(1f, width);
        this.height = Math.max(1f, height);
        if (x >= 0f) {
            x = clamp(x, this.width);
            y = clamp(y, this.height);
        }
    }

    public float x() {
        return x;
    }

    public float y() {
        return y;
    }

    /**
     * Puts the cursor in the middle the first time mouse mode is used; waits while the game view
     * has no size yet (mouse mode remembered from last time, switched on before the first layout).
     */
    public void ensureCursor() {
        if (x >= 0f && y >= 0f || width <= 1f || height <= 1f) return;
        x = width / 2f;
        y = height / 2f;
        target.onCursorMoved(x, y);
    }

    /** Consumes a finger event. */
    public void onTouch(MotionEvent event) {
        int action = event.getActionMasked();
        float ex = event.getX(0);
        float ey = event.getY(0);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                ensureCursor();
                down = true;
                lastX = ex;
                lastY = ey;
                travel = 0f;
                downTime = event.getEventTime();
                maxPointers = 1;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                maxPointers = Math.max(maxPointers, event.getPointerCount());
                break;
            case MotionEvent.ACTION_MOVE: {
                if (!down) break;
                float dx = ex - lastX;
                float dy = ey - lastY;
                lastX = ex;
                lastY = ey;
                travel += Math.abs(dx) + Math.abs(dy);
                if (maxPointers == 1) {
                    x = clamp(x + dx, width);
                    y = clamp(y + dy, height);
                    target.onCursorMoved(x, y);
                }
                break;
            }
            case MotionEvent.ACTION_UP: {
                boolean tap = down && travel < slop && event.getEventTime() - downTime < TAP_MAX_MS;
                down = false;
                if (tap) target.onClick(x, y, maxPointers >= 2);
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                down = false;
                break;
            default:
                break;
        }
    }

    private static float clamp(float v, float limit) {
        return v < 0f ? 0f : Math.min(v, limit - 1f);
    }
}
