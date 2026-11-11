package com.yuki.yukihub.overlay;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;

import java.io.File;
import java.util.Locale;

/**
 * Header data every engine reads the same way from its launch intent: the title and cover the
 * launcher attached ({@code launchTitle}, {@code launchCoverPath}), the play time of this run and
 * a per-game key. Engine hosts add their cards on top.
 */
public abstract class KireiIntentMenuHost implements KireiMenuHost {
    protected final Activity activity;
    private final String engineLabel;
    private final long startedAt = SystemClock.elapsedRealtime();
    private Bitmap cover;
    private boolean coverLoaded;

    protected KireiIntentMenuHost(Activity activity, String engineLabel) {
        this.activity = activity;
        this.engineLabel = engineLabel;
    }

    /** The game folder or file, for the fallback title and the settings key. */
    protected String gamePath() {
        Intent intent = activity.getIntent();
        if (intent == null) return null;
        for (String key : new String[] {"path", "gamePath", "rootUri", "gamedir"}) {
            String value = intent.getStringExtra(key);
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return null;
    }

    @Override
    public String title() {
        Intent intent = activity.getIntent();
        String title = intent == null ? null : intent.getStringExtra("launchTitle");
        if (title != null && !title.trim().isEmpty()) return title.trim();
        String path = gamePath();
        if (path == null) return engineLabel;
        String name = new File(path.replaceAll("/+$", "")).getName();
        return name.isEmpty() ? engineLabel : name;
    }

    @Override
    public String subtitle() {
        long seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000L;
        long hours = seconds / 3600L;
        String time = hours > 0
                ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, (seconds / 60L) % 60L, seconds % 60L)
                : String.format(Locale.ROOT, "%02d:%02d", seconds / 60L, seconds % 60L);
        return engineLabel + " · 本次 " + time;
    }

    @Override
    public Bitmap cover() {
        if (coverLoaded) return cover;
        coverLoaded = true;
        Intent intent = activity.getIntent();
        String path = intent == null ? null : intent.getStringExtra("launchCoverPath");
        if (path == null || path.isEmpty()) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int target = Math.round(34 * activity.getResources().getDisplayMetrics().density * 2);
            int sample = 1;
            while (bounds.outHeight / (sample * 2) >= target) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            cover = BitmapFactory.decodeFile(path, options);
        } catch (Throwable ignored) {
            cover = null;
        }
        return cover;
    }

    @Override
    public String gameKey() {
        String path = gamePath();
        return path == null ? engineLabel : path;
    }

    /** Whether the launcher was in dark mode; the panel follows it. */
    public static boolean darkPanel(Activity activity) {
        Intent intent = activity.getIntent();
        return intent != null && intent.getBooleanExtra("darkMode", false);
    }
}
