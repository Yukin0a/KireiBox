package com.yuki.yukihub.overlay;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import com.yuki.yukihub.guide.GuideClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Character pictures for the guide, decoded small; {@link GuideClient} keeps the files. */
final class KireiGuideImages {
    interface Callback {
        void onImage(Bitmap bitmap);

        /** No source gave the picture. */
        default void onFailed() { }
    }

    private final GuideClient client;
    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> memory = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private final Map<String, List<Callback>> pending = new HashMap<>();

    KireiGuideImages(GuideClient client) {
        this.client = client;
    }

    /** Delivers on the UI thread; nothing when the picture cannot be had. */
    void load(GuideClient.Portrait portrait, int widthPx, Callback callback) {
        String key = portrait.key() + "@" + widthPx;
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
            Bitmap bitmap = decode(client.imageBytes(portrait), widthPx);
            main.post(() -> {
                List<Callback> callbacks = pending.remove(key);
                if (callbacks == null) return;
                if (bitmap == null) {
                    for (Callback c : callbacks) c.onFailed();
                    return;
                }
                memory.put(key, bitmap);
                for (Callback c : callbacks) c.onImage(bitmap);
            });
        });
    }

    void release() {
        worker.shutdownNow();
        pending.clear();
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
}
