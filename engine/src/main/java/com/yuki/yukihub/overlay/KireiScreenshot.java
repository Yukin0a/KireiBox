package com.yuki.yukihub.overlay;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Copies the game surface with PixelCopy and saves it to Pictures/KireiBox. */
final class KireiScreenshot {
    interface Callback {
        /** Called on the UI thread; {@code captured} is true as soon as the pixels were copied. */
        void onCaptured(boolean captured);

        void onSaved(boolean saved);
    }

    private static final String TAG = "KireiScreenshot";

    private KireiScreenshot() { }

    /**
     * {@code letterbox} trims the engine's black bars; null keeps the whole surface. Without a
     * SurfaceView (NativeActivity engines draw into the window itself) the window is copied.
     */
    static void capture(Context context, SurfaceView surface, Window window, KireiLetterbox letterbox, Callback callback) {
        Handler main = new Handler(Looper.getMainLooper());
        boolean useSurface = surface != null && surface.getWidth() > 0 && surface.getHeight() > 0
                && surface.getHolder().getSurface().isValid();
        View decor = window == null ? null : window.peekDecorView();
        if (!useSurface && (decor == null || decor.getWidth() <= 0 || decor.getHeight() <= 0)) {
            callback.onCaptured(false);
            return;
        }
        int width = useSurface ? surface.getWidth() : decor.getWidth();
        int height = useSurface ? surface.getHeight() : decor.getHeight();
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        } catch (Throwable error) {
            callback.onCaptured(false);
            return;
        }
        Context app = context.getApplicationContext();
        try {
            PixelCopy.OnPixelCopyFinishedListener listener = result -> {
                boolean ok = result == PixelCopy.SUCCESS;
                callback.onCaptured(ok);
                if (!ok) {
                    bitmap.recycle();
                    return;
                }
                new Thread(() -> {
                    Bitmap picture = crop(bitmap, letterbox);
                    boolean saved = save(app, picture);
                    if (picture != bitmap) picture.recycle();
                    bitmap.recycle();
                    main.post(() -> callback.onSaved(saved));
                }, "KireiScreenshot").start();
            };
            if (useSurface) PixelCopy.request(surface, bitmap, listener, main);
            else PixelCopy.request(window, bitmap, listener, main);
        } catch (Throwable error) {
            Log.w(TAG, "PixelCopy failed", error);
            callback.onCaptured(false);
        }
    }

    private static Bitmap crop(Bitmap bitmap, KireiLetterbox letterbox) {
        if (letterbox == null) return bitmap;
        try {
            Rect content = letterbox.content(bitmap);
            if (content.width() == bitmap.getWidth() && content.height() == bitmap.getHeight()) return bitmap;
            return Bitmap.createBitmap(bitmap, content.left, content.top, content.width(), content.height());
        } catch (Throwable error) {
            Log.w(TAG, "letterbox crop failed", error);
            return bitmap;
        }
    }

    private static boolean save(Context context, Bitmap bitmap) {
        String name = "KireiBox_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date()) + ".jpg";
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = context.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/KireiBox");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
                Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return false;
                try (OutputStream out = resolver.openOutputStream(uri)) {
                    if (out == null || !bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                        resolver.delete(uri, null, null);
                        return false;
                    }
                }
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                resolver.update(uri, values, null, null);
                return true;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "KireiBox");
            if (!dir.isDirectory() && !dir.mkdirs()) return false;
            File file = new File(dir, name);
            try (FileOutputStream out = new FileOutputStream(file)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) return false;
            }
            MediaScannerConnection.scanFile(context, new String[] {file.getAbsolutePath()}, new String[] {"image/jpeg"}, null);
            return true;
        } catch (Throwable error) {
            Log.w(TAG, "save screenshot failed", error);
            return false;
        }
    }
}
