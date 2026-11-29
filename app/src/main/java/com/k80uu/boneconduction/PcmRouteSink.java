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
    private static final int MAX_ABS_SAMPLE = 8192;

    private final Context context;
    private volatile int gainPercent;
    private final Object stopLock = new Object();
    private final String token = java.util.UUID.randomUUID().toString();
    private final CountDownLatch readersDone = new CountDownLatch(2);
    private volatile File routeScript;
    private volatile PcmPipe pipe;
    private volatile boolean stopRequested;
    private volatile boolean releaseConfirmed;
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
        this.context = context.getApplicationContext();
        this.gainPercent = gainPercent;
    }

    @Override
    public boolean start() {
        if (running) return true;
        if (stopRequested) { error = "PCM 启动已取消"; return false; }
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
            File route = copyAsset("pcm_route.sh", "pcm_route_v126.sh");
            streamer.setExecutable(true, true);
            streamer.setReadable(true, true);
            route.setReadable(true, true);
            File handoff = copyAsset("pcm_handoff", "pcm_handoff_v126");
            handoff.setReadable(true, true);
            handoff.setExecutable(true, true);
            routeScript = route;
            String stat = new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("/proc/self/stat")), StandardCharsets.UTF_8);
            String start = stat.substring(stat.lastIndexOf(')') + 2).split(" ")[19];
            String command = "sh " + quote(route.getAbsolutePath()) + " " + quote(streamer.getAbsolutePath())
                    + " " + token + " " + android.os.Process.myPid() + " " + start;
            synchronized (stopLock) {
                if (stopRequested) return false;
                process = new ProcessBuilder("/system/bin/su", "-c", command).start();
                input = process.getOutputStream();
            }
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
            // PCM_READY confirms pcm_open; observe early writer exits before
            // accepting capture data. A route-only banner is not readiness.
            long openDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
            while (process.isAlive() && error == null && System.nanoTime() < openDeadline) {
                Thread.sleep(20);
            }
            if (!process.isAlive() || error != null) {
                if (error == null) error = "PCM writer 在接受输入前退出" + diagnosticLog();
                stop();
                return false;
            }
            synchronized (stopLock) {
                if (stopRequested) return false;
                pipe = new PcmPipe(input);
                running = true;
            }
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

    private static String readText(InputStream stream) throws IOException {
        java.io.ByteArrayOutputStream text = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int count;
        while ((count = stream.read(buffer)) >= 0) text.write(buffer, 0, count);
        return text.toString(StandardCharsets.UTF_8.name());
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
                    if (line.startsWith("ROUTE_OWNER ") && line.contains("token=" + token + " ")) { releaseConfirmed = false; }
                    if (line.startsWith("ROUTE_RESTORED ") && line.contains("token=" + token)) releaseConfirmed = true;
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
            } finally { readersDone.countDown(); }
        }, name);
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void onChunk(short[] stereo, int shortCount, int peakValue) {
        peak = peakValue;
        PcmPipe current = pipe;
        if (!running || current == null) return;
        int gain = gainPercent;
        int framesInChunk = shortCount / 2;
        byte[] mono = new byte[framesInChunk * 2];
        for (int frame = 0; frame < framesInChunk; frame++) {
            int mixed = ((int) stereo[frame * 2] + stereo[frame * 2 + 1]) / 2;
            int scaled = mixed * gain / 100;
            scaled = Math.max(-MAX_ABS_SAMPLE, Math.min(MAX_ABS_SAMPLE, scaled));
            mono[frame * 2] = (byte) (scaled & 0xff);
            mono[frame * 2 + 1] = (byte) ((scaled >>> 8) & 0xff);
        }
        current.offer(mono);
        frames += framesInChunk;
        if (current.error() != null) { error = current.error(); running = false; }

    }

    @Override
    public int outputSessionId() { return 0; }

    @Override
    public boolean isRunning() {
        Process current = process;
        return running && current != null && current.isAlive() && (pipe == null || pipe.error() == null);
    }

    @Override
    public boolean updateGain(int gain) {
        if (!HighGainConsent.isGainAllowed(gain)) return false;
        gainPercent = gain;
        return true;
    }

    @Override
    public String modeName() {
        return "K80U 0916C PCM 直通（48 kHz mono，gain=" + gainPercent + "%，限幅 ±8192）";
    }

    @Override
    public String statusLine() {
        String detail;
        synchronized (logLock) { detail = log.toString().trim(); }
        PcmPipe current = pipe;
        long submitted = current == null ? frames : current.bytesWritten() / 2;
        return modeName() + " · 已送 " + submitted / RATE + "s · 输入峰值 " + peak
                + (current == null || current.droppedChunks() == 0 ? "" : " · 丢弃过期块 " + current.droppedChunks())
                + (error == null ? "" : "\n错误：" + error)
                + (detail.isEmpty() ? "" : "\n" + detail);
    }

    @Override
    public void stop() {
        synchronized (stopLock) {
            if (stopRequested) return;
            stopRequested = true;
            running = false;
            PcmPipe oldPipe = pipe;
            if (oldPipe != null) oldPipe.cancel();
            Process old = process;
            if (old != null) {
                try {
                    String command = "sh " + quote(routeScript.getAbsolutePath()) + " --stop " + token;
                    Process control = new ProcessBuilder("/system/bin/su", "-c", command)
                            .redirectErrorStream(true).start();
                    if (!control.waitFor(5, TimeUnit.SECONDS)) {
                        control.destroy();
                        error = "PCM 释放确认超时；监督器将继续回收，请勿启动其他触感路径";
                    } else {
                        String reply = readText(control.getInputStream());
                        synchronized (logLock) { log.append(reply); }
                        if (control.exitValue() == 0 && (reply.contains(token + " ROUTE_RESTORED ")
                                || reply.contains("ROUTE_CANCELLED token=" + token + " "))) releaseConfirmed = true;
                    }
                    old.waitFor(1, TimeUnit.SECONDS);
                    readersDone.await(300, TimeUnit.MILLISECONDS);

                    if (!releaseConfirmed) error = "PCM 路由释放未确认：" + diagnosticLog();
                } catch (IOException failure) {
                    error = "PCM 停止控制失败：" + failure.getMessage();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    error = "PCM 停止等待被中断，释放未确认";
                }
            } else releaseConfirmed = true;
            if (oldPipe != null) {
                Thread closer = new Thread(() -> {
                    if (!oldPipe.finish(500)) { releaseConfirmed = false; error = "PCM 写入线程尚未退出，释放未确认"; }
                }, "pcm-pipe-close");
                closer.setDaemon(true);
                closer.start();
                try { closer.join(700); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                if (closer.isAlive()) { releaseConfirmed = false; error = "PCM 管道仍在关闭，释放未确认"; }
            } else if (input != null) {
                try { input.close(); } catch (IOException ignored) { }
            }
            if (old != null && old.isAlive()) old.destroy();
            process = null;
            input = null;
            pipe = null;
        }
    }

    @Override
    public boolean isReleased() { return process == null && releaseConfirmed; }

    public String releaseStatus() {
        String detail = diagnosticLog();
        if (!releaseConfirmed) return "PCM 释放未确认";
        if (detail.contains("hal_stop=confirmed")) return detail.contains("next_source=A2H")
                ? "PCM 已释放 · HAL 停止通知已确认 · A2H 已选中（出振未测）"
                : "PCM 已释放 · HAL 停止通知已确认 · 等待系统 A2H 策略";
        if (detail.contains("hal_stop=unsupported")) return "PCM 已释放 · 当前 ROM 尚未验证 HAL 交接";
        return "PCM 已释放 · HAL 停止通知未确认";
    }
}
