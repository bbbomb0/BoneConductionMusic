package com.k80uu.boneconduction;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class PcmRouteSink implements CaptureOutput {
    private static final int RATE = 48000;

    private final Context context;
    private final int gainPercent;
    private final Prefs livePrefs;
    private final PcmTone tone = new PcmTone();
    private final PcmLeveler leveler;
    private final Object logLock = new Object();
    private final StringBuilder log = new StringBuilder();
    private final CountDownLatch routeConfigured = new CountDownLatch(1);
    private volatile Process process;
    private volatile OutputStream input;
    private volatile boolean running;
    private volatile int peak;
    private volatile long frames;
    private volatile String error;

    public PcmRouteSink(Context context, int gainPercent) {
        this(context, gainPercent, null, false);
    }

    PcmRouteSink(Context context, int gainPercent, Prefs livePrefs, boolean systemMusic) {
        this.context = context.getApplicationContext();
        this.gainPercent = gainPercent;
        this.livePrefs = livePrefs;
        leveler = systemMusic ? new PcmLeveler(gainPercent) : null;
    }

    @Override
    public boolean start() {
        if (running) return true;
        if (!HighGainConsent.isGainAllowed(gainPercent)) {
            error = "66% 及以上 PCM 增益需先完成安全确认";
            return false;
        }
        if (!K80UDevice.isTarget()) {
            error = "PCM 直通仅为 REDMI K80 Ultra（dali / 25060RK16C）开启";
            return false;
        }
        try {
            File streamer = copyAsset("pcm_streamer", "pcm_streamer");
            File route = copyAsset("pcm_route.sh", "pcm_route.sh");
            streamer.setExecutable(true, true);
            streamer.setReadable(true, true);
            route.setReadable(true, true);
            String command = "sh " + quote(route.getAbsolutePath()) + " " + quote(streamer.getAbsolutePath());
            process = new ProcessBuilder("/system/bin/su", "-c", command).start();
            input = process.getOutputStream();
            startReader(process.getInputStream(), "pcm-route-out");
            startReader(process.getErrorStream(), "pcm-route-err");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            while (routeConfigured.getCount() != 0 && process.isAlive() && System.nanoTime() < deadline) {
                routeConfigured.await(100, TimeUnit.MILLISECONDS);
            }
            if (routeConfigured.getCount() != 0) {
                error = process.isAlive()
                        ? "PCM 路由未在 8 秒内完成；检查 KernelSU 授权与 mixer 状态"
                        : "PCM 路由脚本在完成配置前退出";
                stop();
                return false;
            }
            if (error != null) {
                stop();
                return false;
            }
            // Existing shipped writer does not print a ready banner. The route
            // script does so immediately before exec; allow the writer time to
            // open the PCM node and fail fast if it exits before accepting input.
            long openDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
            while (process.isAlive() && error == null && System.nanoTime() < openDeadline) {
                Thread.sleep(20);
            }
            if (!process.isAlive() || error != null) {
                if (error == null) error = "PCM writer 在接受输入前退出" + diagnosticLog();
                stop();
                return false;
            }
            running = true;
            return true;
        } catch (Throwable failure) {
            error = failure.getClass().getSimpleName() + ": " + failure.getMessage();
            stop();
            return false;
        }
    }

    private File copyAsset(String assetName, String outputName) throws IOException {
        File destination = new File(context.getFilesDir(), outputName);
        File temporary = new File(context.getFilesDir(), outputName + ".new");
        try (InputStream source = context.getAssets().open(assetName);
             OutputStream target = new java.io.FileOutputStream(temporary, false)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = source.read(buffer)) >= 0) target.write(buffer, 0, count);
            target.flush();
        }
        if (!temporary.renameTo(destination)) {
            if (destination.exists() && !destination.delete()) throw new IOException("cannot replace " + outputName);
            if (!temporary.renameTo(destination)) throw new IOException("cannot install " + outputName);
        }
        return destination;
    }

    private static String quote(String path) {
        return "'" + path.replace("'", "'\\''") + "'";
    }

    private String diagnosticLog() {
        synchronized (logLock) {
            return log.length() == 0 ? "" : "\n" + log.toString().trim();
        }
    }

    private void startReader(InputStream stream, String name) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    synchronized (logLock) {
                        if (log.length() > 2048) log.delete(0, log.length() - 1024);
                        log.append(line).append('\n');
                    }
                    if (line.startsWith("PCM_READY")) routeConfigured.countDown();
                    if (line.startsWith("ROUTE_CONFIGURED")) routeConfigured.countDown();
                    if (line.startsWith("ROUTE_ERROR=")) {
                        error = line;
                        routeConfigured.countDown();
                    }
                    if (line.startsWith("PCM_ERROR=")) {
                        error = line;
                        routeConfigured.countDown();
                    }
                    if (line.startsWith("PCM_EXIT=") && !"PCM_EXIT=0".equals(line)) {
                        error = line;
                        routeConfigured.countDown();
                    }
                }
            } catch (IOException failure) {
                if (running) error = name + ": " + failure.getMessage();
            }
        }, name);
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public synchronized void onChunk(short[] stereo, int shortCount, int peakValue) {
        peak = peakValue;
        if (!running || input == null) return;
        int framesInChunk = shortCount / 2;
        byte[] mono = new byte[framesInChunk * 2];
        boolean clarity = livePrefs != null && livePrefs.voiceClarity();
        int mode = leveler == null ? PcmLeveler.RAW : livePrefs.musicMode();
        for (int frame = 0; frame < framesInChunk; frame++) {
            int sample = tone.scaled(stereo[frame * 2], stereo[frame * 2 + 1], gainPercent, clarity);
            int scaled = leveler == null ? PcmTone.limit(sample) : leveler.sample(sample, mode);
            mono[frame * 2] = (byte) (scaled & 0xff);
            mono[frame * 2 + 1] = (byte) ((scaled >>> 8) & 0xff);
        }
        try {
            input.write(mono);
            frames += framesInChunk;
        } catch (IOException failure) {
            error = "PCM 管道写入失败：" + failure.getMessage();
            running = false;
        }
    }

    @Override
    public int outputSessionId() { return 0; }

    @Override
    public boolean isRunning() {
        Process current = process;
        return running && current != null && current.isAlive();
    }

    @Override
    public String modeName() {
        return "K80U 0916C PCM 直通（48 kHz mono，gain=" + gainPercent + "%，限幅 ±8192）";
    }

    @Override
    public String statusLine() {
        String detail;
        synchronized (logLock) { detail = log.toString().trim(); }
        return modeName() + " · 已送 " + frames / RATE + "s · 输入峰值 " + peak
                + (error == null ? "" : "\n错误：" + error)
                + (detail.isEmpty() ? "" : "\n" + detail);
    }

    @Override
    public synchronized void stop() {
        running = false;
        OutputStream out = input;
        input = null;
        if (out != null) {
            try { out.close(); } catch (IOException ignored) { }
        }
        Process old = process;
        process = null;
        if (old != null) {
            try {
                if (!old.waitFor(2, TimeUnit.SECONDS)) old.destroy();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                old.destroy();
            }
        }
    }
}
