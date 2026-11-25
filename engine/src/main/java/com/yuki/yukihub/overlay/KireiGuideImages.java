package com.yuki.yukihub.overlay;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Character pictures for the guide: downloaded once into the cache directory, decoded small. */
final class KireiGuideImages {
    interface Callback {
        void onImage(Bitmap bitmap);
    }

    private static final String USER_AGENT = "KireiBox (https://github.com/Yukin0a/KireiBox)";
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    private final File dir;
    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> memory = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private final Map<String, List<Callback>> pending = new HashMap<>();

    KireiGuideImages(File cacheDir) {
        this.dir = new File(cacheDir, "kirei-guide/img");
    }

    /** Delivers on the UI thread; nothing when the picture cannot be had. */
    void load(String url, int widthPx, Callback callback) {
        String key = url + "@" + widthPx;
        Bitmap hit = memory.get(key);
        if (hit != null) {
            callback.onImage(hit);
            return;
        }
        List<Callback> waiting = pending.get(key);
        if (waiting != null) {
            waiting.add(callback);
            return;
        }
        waiting = new ArrayList<>();
        waiting.add(callback);
        pending.put(key, waiting);
        worker.execute(() -> {
            Bitmap bitmap = decode(fetch(url), widthPx);
            main.post(() -> {
                List<Callback> callbacks = pending.remove(key);
                if (bitmap == null || callbacks == null) return;
                memory.put(key, bitmap);
                for (Callback c : callbacks) c.onImage(bitmap);
            });
        });
    }

    void release() {
        worker.shutdownNow();
        pending.clear();
    }

    private byte[] fetch(String url) {
        File file = new File(dir, sha1(url));
        if (file.isFile()) {
            try {
                return Files.readAllBytes(file.toPath());
            } catch (IOException ignored) {
                // Download again.
            }
        }
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(15_000);
            connection.setRequestProperty("User-Agent", USER_AGENT);
            if (connection.getResponseCode() != 200) return null;
            byte[] bytes;
            try (InputStream in = connection.getInputStream()) {
                bytes = readCapped(in);
            }
            if (bytes == null) return null;
            if (dir.isDirectory() || dir.mkdirs()) {
                File temp = new File(file.getPath() + ".part");
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(bytes);
                }
                if (!temp.renameTo(file)) temp.delete();
            }
            return bytes;
        } catch (IOException | RuntimeException error) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** The whole body, or null when it is larger than any character picture should be. */
    private static byte[] readCapped(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
            if (out.size() > MAX_BYTES) return null;
        }
        return out.toByteArray();
    }

    private static Bitmap decode(byte[] bytes, int widthPx) {
        if (bytes == null) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= Math.max(1, widthPx)) sample *= 2;
        options.inSampleSize = sample;
        try {
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        } catch (OutOfMemoryError error) {
            return null;
        }
    }

    private static String sha1(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : digest) out.append(String.format("%02x", b));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
