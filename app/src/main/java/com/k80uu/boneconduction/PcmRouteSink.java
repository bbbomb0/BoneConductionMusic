package com.k80uu.boneconduction;

import android.content.Context;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;

public final class PcmRouteSink implements CaptureOutput {
    private static final int RATE = 48000;
    private static final int MAX_ABS_SAMPLE = 8192;
    private static final long ROUTE_TIMEOUT_SECONDS = 8L;
    private static final long WRITER_SETTLE_MS = 150L;

    private final Context context;
    private volatile int gainPercent;
    private final boolean liveParameters;
    private volatile DspParameters fixedParameters;
    private final PcmProcessor processor = new PcmProcessor(RATE);
    private final byte[] monoScratch = new byte[PcmPipe.MAX_BLOCK_BYTES];
    private final RealtimeSpectrum spectrum = new RealtimeSpectrum();
    private final Object stopLock = new Object();
    private final String token = java.util.UUID.randomUUID().toString();
    private final RouteEvidence routeEvidence = new RouteEvidence(token);
    private final CountDownLatch readersDone = new CountDownLatch(2);
    private final CountDownLatch routeConfigured = new CountDownLatch(1);
    private final CountDownLatch bufferApplied = new CountDownLatch(1);
    private volatile File routeScript;
    private volatile PcmPipe pipe;
    private volatile boolean stopRequested;
    private volatile boolean releaseConfirmed;
    private volatile boolean processExited;
    private final Object logLock = new Object();
    private final StringBuilder log = new StringBuilder();
    private volatile Process process;
    private volatile OutputStream input;
    private volatile boolean running;
    private volatile int peak;
    private volatile long frames;
    private volatile String error;
    private File bufferControl;
    private PcmShmRing shmRing;
    private long bufferRevision;
    private volatile String bufferError;

    public PcmRouteSink(Context context, int gainPercent) {
        this(context, DspParameters.original(gainPercent), false);
    }

    public PcmRouteSink(Context context, DspParameters parameters) {
        this(context, parameters, true);
    }

    private PcmRouteSink(Context context, DspParameters parameters, boolean live) {
        this.context = context.getApplicationContext();
        this.gainPercent = parameters.gainPercent;
        this.fixedParameters = parameters;
        this.liveParameters = live;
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
            routeEvidence.starting();
            cleanupStaleSessionFiles();
            File streamer = syncAsset("pcm_streamer", "pcm_streamer");
            File route = syncAsset("pcm_route.sh", "pcm_route_v126.sh");
            File handoff = syncAsset("pcm_handoff", "pcm_handoff_v126");
            streamer.setExecutable(true, true);
            streamer.setReadable(true, true);
            route.setReadable(true, true);
            handoff.setReadable(true, true);
            handoff.setExecutable(true, true);
            routeScript = route;

            String stat = new String(Files.readAllBytes(Paths.get("/proc/self/stat")), StandardCharsets.UTF_8);
            String start = stat.substring(stat.lastIndexOf(')') + 2).split(" ")[19];
            PcmBufferConfig buffer = new Prefs(context).pcmBufferConfig();
            bufferControl = new File(context.getFilesDir(), "pcm_buffer_" + token);
            writeBufferRequest(buffer, 0);
            shmRing = openShmRing();

            String command = "sh " + quote(route.getAbsolutePath()) + " " + quote(streamer.getAbsolutePath())
                    + " " + token + " " + android.os.Process.myPid() + " " + start
                    + " " + buffer.periodFrames + " " + buffer.periodCount
                    + " " + quote(bufferControl.getAbsolutePath())
                    + (shmRing != null ? " shm-v2 " + quote(shmRing.file().getAbsolutePath()) : " framed-v1");
            synchronized (stopLock) {
                if (stopRequested) return false;
                processExited = false;
                process = new ProcessBuilder("/system/bin/su", "-c", command).start();
                input = process.getOutputStream();
            }
            startReader(process.getInputStream(), "pcm-route-out", true);
            startReader(process.getErrorStream(), "pcm-route-err", false);

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(ROUTE_TIMEOUT_SECONDS);
            while (routeConfigured.getCount() != 0 && process.isAlive() && System.nanoTime() < deadline) {
                routeConfigured.await(50, TimeUnit.MILLISECONDS);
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
            // PCM_READY confirms pcm_open; await initial PCM_BUFFER_APPLIED and
            // observe a short settle window for early writer exits before accepting capture data.
            long settleDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WRITER_SETTLE_MS);
            while (process.isAlive() && error == null && System.nanoTime() < settleDeadline) {
                if (bufferApplied.await(20, TimeUnit.MILLISECONDS)) {
                    long remainMs = TimeUnit.NANOSECONDS.toMillis(settleDeadline - System.nanoTime());
                    if (remainMs > 0) Thread.sleep(Math.min(remainMs, 20L));
                }
            }
            if (!process.isAlive() || error != null) {
                if (error == null) error = "PCM writer 在接受输入前退出" + diagnosticLog();
                stop();
                return false;
            }
            synchronized (stopLock) {
                if (stopRequested) return false;
                pipe = new PcmPipe(input, true, shmRing);
                EngineDiagnostics.bind(processor, pipe, routeEvidence);
                running = true;
                routeEvidence.ready();
                spectrum.start();
            }
            return true;
        } catch (Throwable failure) {
            error = failure.getClass().getSimpleName() + ": " + failure.getMessage();
            stop();
            return false;
        }
    }

    /** Prefers tmpfs (/dev/shm) if writable under SELinux to avoid flash dirty writeback, else app-private files dir. */
    private PcmShmRing openShmRing() {
        if (!PcmShmRing.isSupportedRuntime()) {
            return null; // shm-v2 requires API 33+ release/acquire slot commit.
        }
        String name = "pcm_shm_" + token;
        File devShm = new File("/dev/shm");
        if (devShm.isDirectory() && devShm.canWrite()) {
            File tmpFile = new File(devShm, name);
            try {
                PcmShmRing ring = new PcmShmRing(tmpFile);
                android.util.Log.i("SoundEnginePcm", "SHM_BACKING=tmpfs slots=" + PcmShmRing.SLOTS);
                return ring;
            } catch (IOException | SecurityException ignored) {
                tmpFile.delete();
            }
        }
        try {
            PcmShmRing ring = new PcmShmRing(new File(context.getFilesDir(), name));
            android.util.Log.i("SoundEnginePcm", "SHM_BACKING=files slots=" + PcmShmRing.SLOTS);
            return ring;
        } catch (IOException ignored) {
            return null;
        }
    }

    /** Removes orphaned pcm_shm_* and pcm_buffer_* artifacts left by prior crashes / SIGKILL. */
    private void cleanupStaleSessionFiles() {
        File dir = context.getFilesDir();
        if (dir == null) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            String name = child.getName();
            if ((name.startsWith("pcm_shm_") || name.startsWith("pcm_buffer_")) && !name.contains(token)) {
                child.delete();
            }
        }
    }

    /** Idempotent atomic asset sync: skips flash write when size and CRC-32 match. */
    private File syncAsset(String assetName, String outputName) throws IOException {
        File destination = new File(context.getFilesDir(), outputName);
        byte[] assetBytes;
        try (InputStream source = context.getAssets().open(assetName)) {
            assetBytes = readAllBytes(source);
        }
        if (destination.isFile() && destination.length() == assetBytes.length) {
            CRC32 expected = new CRC32();
            expected.update(assetBytes);
            if (fileCrc32(destination) == expected.getValue()) {
                return destination;
            }
        }
        File temporary = new File(context.getFilesDir(), outputName + ".new");
        try (OutputStream target = new FileOutputStream(temporary, false)) {
            target.write(assetBytes);
            target.flush();
        }
        if (!temporary.renameTo(destination)) {
            if (destination.exists() && !destination.delete()) throw new IOException("cannot replace " + outputName);
            if (!temporary.renameTo(destination)) throw new IOException("cannot install " + outputName);
        }
        return destination;
    }

    private static byte[] readAllBytes(InputStream stream) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[8192];
        int count;
        while ((count = stream.read(buffer)) >= 0) out.write(buffer, 0, count);
        return out.toByteArray();
    }

    private static long fileCrc32(File file) throws IOException {
        CRC32 crc = new CRC32();
        byte[] buffer = new byte[8192];
        try (InputStream in = new FileInputStream(file)) {
            int count;
            while ((count = in.read(buffer)) >= 0) crc.update(buffer, 0, count);
        }
        return crc.getValue();
    }

    private static String readText(InputStream stream) throws IOException {
        return new String(readAllBytes(stream), StandardCharsets.UTF_8);
    }

    private static String quote(String path) {
        return "'" + path.replace("'", "'\\''") + "'";
    }

    private void writeBufferRequest(PcmBufferConfig config, long revision) throws IOException {
        File temporary = new File(bufferControl.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(temporary, false)) {
            out.write((revision + " " + config.periodFrames + " " + config.periodCount + "\n")
                    .getBytes(StandardCharsets.US_ASCII));
        }
        Files.move(temporary.toPath(), bufferControl.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    @Override
    public boolean updateNativeBuffer(PcmBufferConfig config) {
        synchronized (stopLock) {
            if (!running || stopRequested || bufferControl == null) return false;
            try {
                long revision = bufferRevision + 1;
                writeBufferRequest(config, revision);
                bufferRevision = revision;
                routeEvidence.requestBuffer(config, revision);
                bufferError = null;
                return true;
            } catch (IOException failure) {
                bufferError = "缓冲请求未送达，保持当前输出";
                return false;
            }
        }
    }

    @Override
    public double syncOffsetMs() {
        return (liveParameters ? ParameterStore.snapshot() : fixedParameters).delayMs;
    }

    private String diagnosticLog() {
        synchronized (logLock) {
            return log.length() == 0 ? "" : "\n" + log.toString().trim();
        }
    }

    private void startReader(InputStream stream, String name, boolean marksStdoutExit) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    synchronized (logLock) {
                        if (log.length() > 2048) log.delete(0, log.length() - 1024);
                        log.append(line).append('\n');
                    }
                    routeEvidence.accept(line);
                    if (line.startsWith("PCM_HW_F0 ")) {
                        double f0 = routeEvidence.hardwareF0Hz();
                        if (f0 > 0.0) processor.setCalibratedF0Hz(f0);
                    }
                    // Native reports at most once per written second. No audio samples
                    // or ownership token in logcat; retain counters for same-run deltas.
                    if (line.startsWith("PCM_PROGRESS ")
                            || line.startsWith("PCM_RT_SCHED=")
                            || line.startsWith("PCM_APP_RT_HINT ")
                            || line.startsWith("PCM_HW_F0 ")
                            || line.startsWith("PCM_IRQ_AFFINITY ")
                            || line.startsWith("PCM_RESYNC ")) {
                        android.util.Log.i("SoundEnginePcm", line);
                    }
                    if (line.startsWith("PCM_READY ")) routeConfigured.countDown();
                    if (line.startsWith("PCM_BUFFER_APPLIED ")) bufferApplied.countDown();
                    if (line.startsWith("ROUTE_OWNER ") && line.contains("token=" + token + " ")) {
                        releaseConfirmed = false;
                    }
                    releaseConfirmed = routeEvidence.released();
                    if (line.startsWith("ROUTE_ERROR=")) {
                        error = line;
                        routeConfigured.countDown();
                        bufferApplied.countDown();
                    }
                    if (line.startsWith("PCM_ERROR=")) {
                        error = line;
                        routeConfigured.countDown();
                        bufferApplied.countDown();
                    }
                    if (line.startsWith("PCM_EXIT=") && !"PCM_EXIT=0".equals(line)) {
                        error = line;
                        routeConfigured.countDown();
                        bufferApplied.countDown();
                    }
                }
            } catch (IOException failure) {
                if (running) error = name + ": " + failure.getMessage();
            } finally {
                if (marksStdoutExit) processExited = true;
                readersDone.countDown();
            }
        }, name);
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void onChunk(short[] stereo, int shortCount, int peakValue) {
        onChunkAt(stereo, shortCount, peakValue, System.nanoTime());
    }

    /** Zero-allocation RT audio entry reusing CaptureEngine's monotonic read-completion timestamp. */
    void onChunkAt(short[] stereo, int shortCount, int peakValue, long capturedAtNanos) {
        peak = peakValue;
        PcmPipe current = pipe;
        if (!running || current == null) return;
        DspParameters parameters = liveParameters ? ParameterStore.snapshot() : fixedParameters;
        if (!HighGainConsent.isGainAllowed(parameters.gainPercent)) {
            error = "运行参数未通过输出增益确认";
            running = false;
            return;
        }
        gainPercent = parameters.gainPercent;
        int framesInChunk = shortCount >>> 1;
        int monoBytes = processor.processInto(stereo, shortCount, parameters, monoScratch);
        current.offer(monoScratch, monoBytes, capturedAtNanos);
        spectrum.offer(monoScratch, monoBytes, capturedAtNanos);
        long updatedFrames = frames + framesInChunk;
        frames = updatedFrames;
        EngineDiagnostics.recordCapture(updatedFrames); // Single volatile store; 0 allocs, 0 locks.
        String pipeError = current.errorFast();
        if (pipeError != null) {
            error = pipeError;
            running = false;
        }
    }

    @Override
    public int outputSessionId() { return 0; }

    @Override
    public boolean isRunning() {
        PcmPipe currentPipe = pipe;
        return running && !processExited && process != null
                && (currentPipe == null || currentPipe.errorFast() == null);
    }

    @Override
    public boolean updateGain(int gain) {
        if (!HighGainConsent.isGainAllowed(gain)) return false;
        gainPercent = gain;
        if (liveParameters) return ParameterStore.publish(ParameterStore.snapshot().buildUpon().gain(gain).build());
        fixedParameters = fixedParameters.buildUpon().gain(gain).build();
        return true;
    }

    @Override
    public String modeName() {
        return "K80U PCM mono · " + (liveParameters ? ParameterStore.snapshot().mode : "自检原曲")
                + " · gain=" + gainPercent + "% · 数字限幅 ±" + MAX_ABS_SAMPLE;
    }

    @Override
    public String statusLine() {
        String detail;
        synchronized (logLock) { detail = log.toString().trim(); }
        PcmPipe current = pipe;
        long submitted = current == null ? frames : current.bytesWritten() / 2;
        return modeName() + " · 管道写入 " + submitted / RATE + "s · 输入峰值 " + peak
                + "\n" + routeEvidence.bufferStatus() + (bufferError == null ? "" : "；" + bufferError)
                + " · ALSA 成功调用帧=" + (routeEvidence.nativeFrames() < 0 ? "UNKNOWN" : routeEvidence.nativeFrames())
                + (current == null || current.droppedChunks() == 0 ? "" : " · 丢弃过期块 " + current.droppedChunks())
                + (error == null ? "" : "\n错误：" + error)
                + (error == null || detail.isEmpty() ? "" : "\n" + detail);
    }

    @Override
    public void stop() {
        // Cancellation may arrive on an already-interrupted capture/processing worker.
        // Releasing our native transaction must still await its receipt; restore the flag afterwards.
        spectrum.close(); // visual worker never delays native stop
        boolean interruptedOnEntry = Thread.interrupted();
        try {
            synchronized (stopLock) {
                if (stopRequested) return;
                stopRequested = true;
                routeEvidence.stopping();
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
                            routeEvidence.acceptControl(reply, control.exitValue());
                            releaseConfirmed = routeEvidence.released();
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
                } else {
                    routeEvidence.noProcess();
                    releaseConfirmed = true;
                }
                final boolean[] pipeFinished = new boolean[] { oldPipe == null };
                if (oldPipe != null) {
                    Thread closer = new Thread(() -> {
                        if (oldPipe.finish(500)) {
                            pipeFinished[0] = true;
                        } else {
                            releaseConfirmed = false;
                            error = "PCM 写入线程尚未退出，释放未确认";
                        }
                    }, "pcm-pipe-close");
                    closer.setDaemon(true);
                    closer.start();
                    try { closer.join(700); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                    if (closer.isAlive()) {
                        pipeFinished[0] = false;
                        releaseConfirmed = false;
                        error = "PCM 管道仍在关闭，释放未确认";
                    }
                } else if (input != null) {
                    try { input.close(); } catch (IOException ignored) {}
                }
                if (old != null && old.isAlive()) {
                    old.destroy();
                    releaseConfirmed = false;
                    error = "本次路由包装进程尚未退出，释放未确认";
                }
                routeEvidence.finish(releaseConfirmed);
                releaseConfirmed = routeEvidence.released();
                EngineDiagnostics.unbind();
                process = null;
                input = null;
                pipe = null;
                if (shmRing != null) {
                    // D-12: never attempt explicit unmap unless writer exit is confirmed.
                    shmRing.close(pipeFinished[0]);
                    shmRing = null;
                }
                if (bufferControl != null) {
                    bufferControl.delete();
                    new File(bufferControl.getPath() + ".new").delete();
                }
            }
        } finally {
            if (interruptedOnEntry) Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isReleased() { return process == null && releaseConfirmed; }

    public String releaseStatus() {
        String detail = diagnosticLog();
        if (!releaseConfirmed) return "PCM 释放未确认";
        if (routeEvidence.halStopped()) return routeEvidence.a2hSelected()
                ? "PCM 已释放 · HAL 停止通知已确认 · A2H 已选中（出振未测）"
                : "PCM 已释放 · HAL 停止通知已确认 · 等待系统 A2H 策略";
        if (detail.contains("hal_stop=unsupported")) return "PCM 已释放 · 当前 ROM 尚未验证 HAL 交接";
        return "PCM 已释放 · HAL 停止通知未确认";
    }
}
