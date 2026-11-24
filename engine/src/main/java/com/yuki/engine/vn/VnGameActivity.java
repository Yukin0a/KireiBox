package com.yuki.engine.vn;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.system.Os;
import android.util.Log;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.yuki.yukihub.overlay.KireiIntentMenuHost;
import com.yuki.yukihub.overlay.KireiOverlay;

import org.tvp.kirikiri2.EnginePlaySessionJournal;

import java.io.File;

/**
 * Host for the Rust engines that are stepped frame by frame (SiglusEngine, FVP): Java owns the
 * surface and the frame loop (Choreographer), the engine renders into the SurfaceView's window.
 * Leaving for the background keeps the engine (and the player's progress) and only re-attaches
 * the new window when the activity comes back. Each engine runs in its own process.
 */
public abstract class VnGameActivity extends Activity
        implements SurfaceHolder.Callback, Choreographer.FrameCallback, View.OnTouchListener {
    private static final String TAG = "KireiVn";
    private static final long BACK_EXIT_WINDOW_MS = 2000L;
    /** "vulkan" or "gl" to force the renderer backend; default picks by device. */
    public static final String EXTRA_BACKEND = "vn_backend";
    /** Keep the screen awake while playing (default true). */
    public static final String EXTRA_KEEP_SCREEN_ON = "vn_keep_screen_on";
    /** Draw under the punch hole / notch (default true). */
    public static final String EXTRA_FILL_CUTOUT = "vn_fill_cutout";
    private static final int VULKAN_1_1 = 0x401000;

    private SurfaceView surfaceView;
    private long handle;
    private boolean running;
    private volatile boolean surfaceReady;
    private long lastFrameNs;
    private long lastBackMs;
    private boolean failed;
    private String gameRoot;
    private EnginePlaySessionJournal playSessionJournal;
    private VnMenuHost menuHost;
    private KireiOverlay menuOverlay;
    private FrameLayout rootView;
    private long letterboxedSize;

    /** {@link VnNative#KIND_SIGLUS}, {@link VnNative#KIND_FVP} or {@link VnNative#KIND_FRAMEBUFFER}. */
    protected abstract int engineKind();

    /** Short engine name for the menu header, e.g. "Siglus". */
    protected abstract String engineLabel();

    /**
     * Last chance before the engine starts: set up its environment and return the folder it
     * should open (usually {@code gameRoot}). Null aborts with {@link #failureMessage()}.
     */
    protected String prepareGame(String gameRoot) {
        return gameRoot;
    }

    /** Text encoding passed to the engine (FVP), or null. */
    protected String textEncoding() {
        return null;
    }

    /** Right after the engine instance exists. */
    protected void onEngineCreated(long handle) { }

    protected String failureMessage() {
        return "无法启动游戏";
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        playSessionJournal = EnginePlaySessionJournal.attach(this, getIntent());
        gameRoot = firstNonEmpty(getIntent().getStringExtra("path"), getIntent().getStringExtra("gamePath"));
        if (gameRoot != null) gameRoot = gameRoot.replaceAll("/+$", "");
        setRequestedOrientation(getIntent().getIntExtra("orientation", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE));
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (getIntent().getBooleanExtra(EXTRA_KEEP_SCREEN_ON, true)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && getIntent().getBooleanExtra(EXTRA_FILL_CUTOUT, true)) {
            WindowManager.LayoutParams lp = window.getAttributes();
            // Full-screen phones: draw under the punch hole / notch; the engine letterboxes itself
            // and centers the picture on the whole screen.
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }
        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.setBackgroundColor(Color.BLACK);
        surfaceView = new SurfaceView(this);
        root.addView(surfaceView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        immersive();

        if (gameRoot == null || !new File(gameRoot).isDirectory()) {
            fail("找不到游戏目录");
            return;
        }
        if (!VnNative.load(this, engineKind())) {
            fail(engineLabel() + " 引擎库加载失败");
            return;
        }
        VnNative.setMessageboxTarget(this);
        surfaceView.getHolder().addCallback(this);
        surfaceView.setOnTouchListener(this);
        surfaceView.setFocusable(true);
        surfaceView.setFocusableInTouchMode(true);
        surfaceView.requestFocus();

        menuHost = new VnMenuHost(this, engineLabel());
        menuOverlay = KireiOverlay.attach(this, null, menuHost, KireiIntentMenuHost.darkPanel(this));
        menuHost.bind(menuOverlay);
        window.getDecorView().postDelayed(() -> {
            if (!isFinishing() && menuOverlay != null) menuOverlay.show();
        }, 800L);
    }

    private void fail(String message) {
        failed = true;
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        finish();
    }

    SurfaceView gameSurface() {
        return surfaceView;
    }

    /** Presses or releases a Windows virtual key in the engine. */
    void sendKey(int vk, boolean down) {
        if (handle != 0) VnNative.nativeKey(handle, vk, down);
    }

    void tapKey(int vk) {
        sendKey(vk, true);
        sendKey(vk, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        immersive();
        if (playSessionJournal != null) playSessionJournal.resume();
        startLoop();
    }

    @Override
    protected void onPause() {
        stopLoop();
        if (menuHost != null) menuHost.releaseHeldKeys();
        if (playSessionJournal != null) playSessionJournal.pause();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    @Override
    protected void onDestroy() {
        stopLoop();
        if (menuOverlay != null) {
            menuOverlay.detach();
            menuOverlay = null;
        }
        if (handle != 0) {
            VnNative.nativeDestroy(handle);
            handle = 0;
        }
        if (playSessionJournal != null) {
            playSessionJournal.finish();
            playSessionJournal = null;
        }
        super.onDestroy();
        if (!failed) {
            // Dedicated process: the engine's audio and GPU threads go with it.
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        View decor = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    // ---- surface ----

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        int w = Math.max(1, holder.getSurfaceFrame().width());
        int h = Math.max(1, holder.getSurfaceFrame().height());
        if (handle != 0) {
            // Back from the background: same engine, new window.
            surfaceReady = VnNative.nativeSetSurface(handle, holder.getSurface(), w, h);
        } else {
            createEngine(holder, w, h);
        }
        startLoop();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (handle == 0) {
            createEngine(holder, Math.max(1, width), Math.max(1, height));
            startLoop();
        } else {
            VnNative.nativeResize(handle, width, height);
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        stopLoop();
    }

    private void createEngine(SurfaceHolder holder, int width, int height) {
        if (handle != 0 || failed) return;
        String dir = prepareGame(gameRoot);
        if (dir == null) {
            fail(failureMessage());
            return;
        }
        double scale = getResources().getDisplayMetrics().density;
        String backend = preferredBackend();
        setBackend(backend);
        long created = VnNative.nativeCreate(holder.getSurface(), width, height, scale, dir, textEncoding());
        if (created == 0 && !"gl".equals(backend)) {
            // Some drivers expose Vulkan but cannot present to this window: GLES instead.
            Log.w(TAG, "create with " + backend + " failed, retrying with gl");
            setBackend("gl");
            created = VnNative.nativeCreate(holder.getSurface(), width, height, scale, dir, textEncoding());
        }
        if (created == 0) {
            fail(engineLabel() + " 引擎无法打开这个游戏");
            return;
        }
        handle = created;
        surfaceReady = true;
        onEngineCreated(handle);
        Log.i(TAG, engineLabel() + " started: " + dir + " " + width + "x" + height);
    }

    /**
     * The renderer both engines use (wgpu) tries every backend when left alone; on some devices
     * (the emulator among them) the window is then taken by a Vulkan surface that cannot present
     * and the GLES fallback fails. Pick one: Vulkan where the hardware reports Vulkan 1.1.
     */
    private String preferredBackend() {
        String requested = getIntent().getStringExtra(EXTRA_BACKEND);
        if (requested != null && (requested.equals("vulkan") || requested.equals("gl"))) return requested;
        boolean vulkan = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, VULKAN_1_1)
                && !isEmulator();
        return vulkan ? "vulkan" : "gl";
    }

    private static boolean isEmulator() {
        String hardware = Build.HARDWARE == null ? "" : Build.HARDWARE;
        return hardware.contains("ranchu") || hardware.contains("goldfish");
    }

    private static void setBackend(String backend) {
        try {
            Os.setenv("WGPU_BACKEND", backend, true);
        } catch (Exception error) {
            Log.w(TAG, "cannot set WGPU_BACKEND", error);
        }
    }

    // ---- frame loop ----

    private void startLoop() {
        if (running || handle == 0 || !surfaceReady || failed) return;
        running = true;
        lastFrameNs = 0;
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void stopLoop() {
        if (!running) return;
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running || handle == 0) return;
        long dtNs = lastFrameNs == 0 ? 0 : frameTimeNanos - lastFrameNs;
        lastFrameNs = frameTimeNanos;
        int dtMs = (int) Math.max(0, Math.min(250, dtNs / 1_000_000L));
        int status = VnNative.nativeStep(handle, dtMs);
        if (engineKind() == VnNative.KIND_FRAMEBUFFER) letterbox();
        if (status > 0) {
            // The game itself ended.
            finish();
            return;
        }
        if (status < 0) {
            // A script error: stop stepping (it would fail again every frame) but keep the picture.
            running = false;
            Toast.makeText(this, "游戏脚本出错，已暂停。可从菜单退出", Toast.LENGTH_LONG).show();
            return;
        }
        Choreographer.getInstance().postFrameCallback(this);
    }

    /**
     * Framebuffer engines hand over frames at the game's own size; the view is fitted to that
     * aspect ratio and centred, and the compositor scales the frame into it.
     */
    private void letterbox() {
        long size = VnNative.nativeFrameSize(handle);
        if (size == 0 || size == letterboxedSize || rootView == null) return;
        int fw = (int) (size >>> 32);
        int fh = (int) (size & 0xFFFFFFFFL);
        int rw = rootView.getWidth();
        int rh = rootView.getHeight();
        if (fw <= 0 || fh <= 0 || rw <= 0 || rh <= 0) return;
        letterboxedSize = size;
        float scale = Math.min(rw / (float) fw, rh / (float) fh);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(fw * scale), Math.round(fh * scale));
        lp.gravity = android.view.Gravity.CENTER;
        surfaceView.setLayoutParams(lp);
        Log.i(TAG, "picture " + fw + "x" + fh + " shown at " + lp.width + "x" + lp.height);
    }

    // ---- input ----

    @Override
    public boolean onTouch(View view, MotionEvent event) {
        if (handle == 0) return false;
        // One finger is the mouse; extra fingers are ignored (their down/up have own actions).
        int phase;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                phase = 0;
                break;
            case MotionEvent.ACTION_MOVE:
                phase = 1;
                break;
            case MotionEvent.ACTION_UP:
                phase = 2;
                break;
            case MotionEvent.ACTION_CANCEL:
                phase = 3;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                // Framebuffer engines: a second finger is the right mouse button (menu / hide text).
                if (engineKind() != VnNative.KIND_FRAMEBUFFER) return true;
                phase = 4;
                break;
            default:
                return true;
        }
        VnNative.nativeTouch(handle, phase, event.getX(), event.getY());
        return true;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (menuOverlay != null && menuOverlay.handleKey(event)) return true;
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) onBack();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** Back is the game's own cancel key (Escape); twice in a row leaves the game. */
    private void onBack() {
        long now = SystemClock.uptimeMillis();
        if (handle == 0 || (lastBackMs != 0 && now - lastBackMs <= BACK_EXIT_WINDOW_MS)) {
            finish();
            return;
        }
        lastBackMs = now;
        tapKey(VnNative.VK_ESCAPE);
        Toast.makeText(this, "再按一次返回键退出游戏", Toast.LENGTH_SHORT).show();
    }

    // ---- message boxes ----

    static long cancelValue(int kind) {
        switch (kind) {
            case 1:
            case 2:
                return 1;
            case 3:
                return 2;
            default:
                return 0;
        }
    }

    void showMessagebox(long engine, long requestId, int kind, String title, String message) {
        if (isFinishing() || isDestroyed()) {
            VnNative.nativeSubmitMessagebox(engine, requestId, cancelValue(kind));
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(title == null || title.isEmpty() ? engineLabel() : title)
                .setMessage(message == null ? "" : message)
                .setOnCancelListener(d -> VnNative.nativeSubmitMessagebox(engine, requestId, cancelValue(kind)));
        switch (kind) {
            case 1:
                builder.setPositiveButton("确定", (d, w) -> VnNative.nativeSubmitMessagebox(engine, requestId, 0));
                builder.setNegativeButton("取消", (d, w) -> VnNative.nativeSubmitMessagebox(engine, requestId, 1));
                break;
            case 2:
                builder.setPositiveButton("是", (d, w) -> VnNative.nativeSubmitMessagebox(engine, requestId, 0));
                builder.setNegativeButton("否", (d, w) -> VnNative.nativeSubmitMessagebox(engine, requestId, 1));
                break;
            case 3:
                builder.setPositiveButton("是", (d, w) -> VnNative.nativeSubmitMessagebox(engine, requestId, 0));
                builder.setNegativeButton("否", (d, w) -> VnNative.nativeSubmitMessagebox(engine, requestId, 1));
                builder.setNeutralButton("取消", (d, w) -> VnNative.nativeSubmitMessagebox(engine, requestId, 2));
                break;
            default:
                builder.setPositiveButton("确定", (d, w) -> VnNative.nativeSubmitMessagebox(engine, requestId, 0));
                break;
        }
        builder.show();
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return null;
    }
}
