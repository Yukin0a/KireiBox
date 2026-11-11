package com.yuki.yukihub.overlay;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * CPU and memory of the game process for the panel header, sampled from /proc/self once a
 * second on a background thread while the panel is open. CPU is the share of all cores (like a
 * task manager), memory is the resident set.
 */
final class KireiStats {
    interface Listener {
        /**
         * Main thread. {@code cpuPercent} is -1 until two samples exist; {@code totalMb} is the
         * device's RAM, -1 when unknown.
         */
        void onStats(int cpuPercent, long rssMb, long totalMb);
    }

    private static final long INTERVAL_MS = 1000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final byte[] buffer = new byte[4096];
    private final long clockTicks;
    private final int cores;
    private HandlerThread thread;
    private Handler worker;
    private long lastTicks = -1L;
    private long lastAt;
    private boolean running;
    private long totalMb = -2L;  // -2 = not read yet

    KireiStats(Listener listener) {
        this.listener = listener;
        long ticks = 100L;
        try {
            ticks = Os.sysconf(OsConstants._SC_CLK_TCK);
        } catch (Throwable ignored) {
            // 100 Hz on every Android kernel.
        }
        clockTicks = ticks > 0 ? ticks : 100L;
        cores = Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    void start() {
        if (running) return;
        running = true;
        if (thread == null) {
            thread = new HandlerThread("KireiStats");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        worker.removeCallbacksAndMessages(null);
        worker.post(sample);
    }

    void stop() {
        running = false;
        if (worker != null) worker.removeCallbacksAndMessages(null);
    }

    void release() {
        stop();
        if (thread != null) thread.quitSafely();
        thread = null;
        worker = null;
    }

    private final Runnable sample = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long now = SystemClock.elapsedRealtime();
            long ticks = readCpuTicks();
            long rss = readRssKb();
            int cpu = -1;
            if (ticks >= 0 && lastTicks >= 0 && now > lastAt) {
                double seconds = (now - lastAt) / 1000.0;
                double used = (ticks - lastTicks) / (double) clockTicks;
                cpu = (int) Math.round(Math.max(0, Math.min(100, used / seconds / cores * 100.0)));
            }
            if (ticks >= 0) {
                lastTicks = ticks;
                lastAt = now;
            }
            final int cpuValue = cpu;
            final long rssMb = rss < 0 ? -1 : (rss + 512) / 1024;
            if (totalMb == -2L) {
                long total = readKb("/proc/meminfo", "MemTotal:");
                totalMb = total < 0 ? -1 : total / 1024;
            }
            final long totalValue = totalMb;
            main.post(() -> {
                if (running) listener.onStats(cpuValue, rssMb, totalValue);
            });
            // The first reading only sets the baseline; follow it up quickly.
            if (worker != null) worker.postDelayed(this, cpu < 0 ? 400L : INTERVAL_MS);
        }
    };

    /** utime + stime of this process, in clock ticks. */
    private long readCpuTicks() {
        String stat = read("/proc/self/stat");
        if (stat == null) return -1;
        // The command name may contain spaces; fields restart after its closing parenthesis.
        int close = stat.lastIndexOf(')');
        if (close < 0) return -1;
        String[] fields = stat.substring(close + 2).trim().split("\\s+");
        // Field 3 is state; utime and stime are fields 14 and 15 overall.
        if (fields.length < 13) return -1;
        try {
            return Long.parseLong(fields[11]) + Long.parseLong(fields[12]);
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    private long readRssKb() {
        return readKb("/proc/self/status", "VmRSS:");
    }

    /** A "Name:   1234 kB" line of a /proc file, in kB. */
    private long readKb(String path, String name) {
        String status = read(path);
        if (status == null) return -1;
        int at = status.indexOf(name);
        if (at < 0) return -1;
        int end = status.indexOf('\n', at);
        String value = status.substring(at + name.length(), end < 0 ? status.length() : end).replace("kB", "").trim();
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            return -1;
        }
    }

    private String read(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            int total = 0;
            int count;
            while (total < buffer.length && (count = in.read(buffer, total, buffer.length - total)) > 0) {
                total += count;
            }
            return new String(buffer, 0, total, StandardCharsets.US_ASCII);
        } catch (IOException error) {
            return null;
        }
    }
}
