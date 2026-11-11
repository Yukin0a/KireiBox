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
 *
 * GPU load is whole-device, read from the GPU driver's sysfs node when the vendor exposes one
 * readable to apps (Adreno kgsl, Mali, Pixel/Exynos, MediaTek GED). Many phones block these with
 * SELinux; then it stays -1 and the panel shows no GPU line.
 */
final class KireiStats {
    interface Listener {
        /**
         * Main thread. {@code cpuPercent} is -1 until two samples exist; {@code gpuPercent} is -1
         * when this device does not let apps read GPU load.
         */
        void onStats(int cpuPercent, int gpuPercent, long rssMb);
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
    /** Index into GPU_NODES of the node that answered, -1 before the search, -2 if none does. */
    private int gpuNode = -1;
    private long lastGpuBusy = -1L;
    private long lastGpuTotal = -1L;

    // Percent nodes give a number first ("45", "45 %"). gpubusy gives "busy total" cycles.
    private static final String[] GPU_NODES = {
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/kernel/gpu/gpu_busy",
            "/sys/class/misc/mali0/device/utilization",
            "/sys/devices/platform/mali.0/utilization",
            "/sys/kernel/ged/hal/gpu_utilization",
            "/sys/class/devfreq/gpufreq/mali_ondemand/utilisation",
    };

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
            final int gpuValue = readGpuPercent();
            final long rssMb = rss < 0 ? -1 : (rss + 512) / 1024;
            main.post(() -> {
                if (running) listener.onStats(cpuValue, gpuValue, rssMb);
            });
            // The first reading only sets the baseline; follow it up quickly.
            if (worker != null) worker.postDelayed(this, cpu < 0 ? 400L : INTERVAL_MS);
        }
    };

    /** Device GPU load in percent, or -1 when no node is readable. */
    private int readGpuPercent() {
        if (gpuNode == -2) return -1;
        if (gpuNode >= 0) return parseGpu(gpuNode);
        for (int i = 0; i < GPU_NODES.length; i++) {
            int percent = parseGpu(i);
            if (percent >= 0) {
                gpuNode = i;
                return percent;
            }
        }
        gpuNode = -2;
        return -1;
    }

    private int parseGpu(int node) {
        String text = read(GPU_NODES[node]);
        if (text == null) return -1;
        if (GPU_NODES[node].endsWith("/gpubusy")) {
            long busy = firstNumber(text, 0);
            long total = firstNumber(text, 1);
            if (busy < 0 || total <= 0) return -1;
            // The driver reports the last window directly on most kernels; on the rest the counters
            // only grow, so use the difference when they do.
            int percent;
            if (lastGpuTotal >= 0 && total > lastGpuTotal && busy >= lastGpuBusy) {
                percent = (int) Math.round(100.0 * (busy - lastGpuBusy) / (total - lastGpuTotal));
            } else {
                percent = (int) Math.round(100.0 * busy / total);
            }
            lastGpuBusy = busy;
            lastGpuTotal = total;
            return Math.max(0, Math.min(100, percent));
        }
        long value = firstNumber(text, 0);
        return value < 0 ? -1 : (int) Math.min(100, value);
    }

    /** The index-th unsigned integer in text, or -1. */
    private static long firstNumber(String text, int index) {
        int i = 0;
        int n = text.length();
        int seen = 0;
        while (i < n) {
            while (i < n && !Character.isDigit(text.charAt(i))) i++;
            if (i >= n) return -1;
            long value = 0;
            while (i < n && Character.isDigit(text.charAt(i))) {
                value = value * 10 + (text.charAt(i) - '0');
                if (value > 1_000_000_000_000_000L) return -1;
                i++;
            }
            if (seen++ == index) return value;
        }
        return -1;
    }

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
        String status = read("/proc/self/status");
        if (status == null) return -1;
        int at = status.indexOf("VmRSS:");
        if (at < 0) return -1;
        int end = status.indexOf('\n', at);
        String value = status.substring(at + 6, end < 0 ? status.length() : end).replace("kB", "").trim();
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
