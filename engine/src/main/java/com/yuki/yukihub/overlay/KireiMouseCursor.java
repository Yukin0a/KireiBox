package com.yuki.yukihub.overlay;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.os.Build;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * The pointer of 鼠标模式 for engines without one of their own (Artemis, ONScripter): a small
 * untouchable window above the game, moved to where the trackpad put the cursor. Positions are in
 * the game window's coordinates. At most one move per frame reaches the window manager.
 */
public final class KireiMouseCursor {
    private static final float SIZE_DP = 22f;

    private final Activity activity;
    private final WindowManager windows;
    private final View decor;
    private final PointerView view;
    private final WindowManager.LayoutParams params;
    private final int[] decorOnScreen = new int[2];
    private final int pad;
    private boolean added;
    private boolean visible;
    private boolean released;
    private boolean framePosted;
    private float x = -1f;
    private float y = -1f;

    private final Choreographer.FrameCallback applyMove = frameTimeNanos -> {
        framePosted = false;
        place();
    };

    public KireiMouseCursor(Activity activity) {
        this.activity = activity;
        this.windows = activity.getWindowManager();
        this.decor = activity.getWindow().getDecorView();
        float dp = activity.getResources().getDisplayMetrics().density;
        int size = Math.round(SIZE_DP * dp);
        pad = Math.round(2 * dp);
        view = new PointerView(activity, size, pad);
        params = new WindowManager.LayoutParams(size + 2 * pad, size + 2 * pad,
                WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.windowAnimations = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.setFitInsetsTypes(0);
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        params.setTitle("KireiCursor");
    }

    /** Shows or hides the pointer; it keeps its place while hidden. */
    public void setVisible(boolean show) {
        visible = show;
        if (show) {
            ensureAdded();
            if (added) place();
        } else if (added) {
            view.setVisibility(View.GONE);
        }
    }

    /** Moves the pointer's tip to ({@code x}, {@code y}) in the game window. */
    public void moveTo(float x, float y) {
        if (Math.abs(x - this.x) < 0.5f && Math.abs(y - this.y) < 0.5f) return;
        this.x = x;
        this.y = y;
        if (!visible || framePosted) return;
        framePosted = true;
        Choreographer.getInstance().postFrameCallback(applyMove);
    }

    public void release() {
        released = true;
        visible = false;
        if (framePosted) Choreographer.getInstance().removeFrameCallback(applyMove);
        framePosted = false;
        if (added) {
            added = false;
            try { windows.removeViewImmediate(view); } catch (RuntimeException ignored) { }
        }
    }

    private void ensureAdded() {
        if (added || released || activity.isFinishing()) return;
        android.os.IBinder token = decor.getWindowToken();
        if (token == null) {
            decor.post(() -> { if (visible) setVisible(true); });
            return;
        }
        params.token = token;
        try {
            windows.addView(view, params);
            added = true;
        } catch (RuntimeException error) {
            android.util.Log.w("KireiCursor", "cursor window unavailable", error);
        }
    }

    private void place() {
        if (!added || !visible || x < 0f || y < 0f) return;
        decor.getLocationOnScreen(decorOnScreen);
        int nx = decorOnScreen[0] + Math.round(x) - pad;
        int ny = decorOnScreen[1] + Math.round(y) - pad;
        if (view.getVisibility() != View.VISIBLE) view.setVisibility(View.VISIBLE);
        if (nx == params.x && ny == params.y) return;
        params.x = nx;
        params.y = ny;
        try { windows.updateViewLayout(view, params); } catch (RuntimeException ignored) { }
    }

    // ---- remembered mode -----------------------------------------------------------------------

    /** Whether this game was last left in 鼠标模式. */
    public static boolean rememberedMouse(Context context, String gameKey) {
        return prefs(context).getBoolean(key(gameKey), false);
    }

    public static void rememberMouse(Context context, String gameKey, boolean mouse) {
        prefs(context).edit().putBoolean(key(gameKey), mouse).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("kirei_overlay", Context.MODE_PRIVATE);
    }

    private static String key(String gameKey) {
        return "g" + Integer.toHexString(gameKey == null ? 0 : gameKey.hashCode()) + "_mouse";
    }

    /** A classic arrow: white with a dark edge, tip at the top-left (the hot spot). */
    private static final class PointerView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();

        PointerView(Context context, int size, int pad) {
            super(context);
            float u = size / 22f;
            arrow.moveTo(pad, pad);
            arrow.lineTo(pad, pad + 17 * u);
            arrow.lineTo(pad + 4.2f * u, pad + 13.2f * u);
            arrow.lineTo(pad + 7f * u, pad + 19.5f * u);
            arrow.lineTo(pad + 9.6f * u, pad + 18.4f * u);
            arrow.lineTo(pad + 6.9f * u, pad + 12.2f * u);
            arrow.lineTo(pad + 12.4f * u, pad + 12.2f * u);
            arrow.close();
            fill.setColor(0xFFFFFFFF);
            fill.setShadowLayer(2f * u, 0f, u * 0.8f, 0x66000000);
            edge.setColor(0xFF1C1C22);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1f, 1.3f * u));
            edge.setStrokeJoin(Paint.Join.ROUND);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawPath(arrow, fill);
            canvas.drawPath(arrow, edge);
        }
    }
}
