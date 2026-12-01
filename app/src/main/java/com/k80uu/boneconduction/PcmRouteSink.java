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
    private final boolean liveParameters;
    private volatile DspParameters fixedParameters;
    private final PcmProcessor processor = new PcmProcessor(RATE);
    private final RealtimeSpectrum spectrum = new RealtimeSpectrum();
    private long nextDiagnostic;
    private final Object stopLock = new Object();
    private final String token = java.util.UUID.randomUUID().toString();
    private final RouteEvidence routeEvidence = new RouteEvidence(token);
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
    private File bufferControl;
    private long bufferRevision;
    private volatile String bufferError;

    public PcmRouteSink(Context context, int gainPercent) {
        this(context,DspParameters.original(gainPercent),false);
    }

    public PcmRouteSink(Context context,DspParameters parameters) {
        this(context,parameters,true);
    }

    private PcmRouteSink(Context context,DspParameters parameters,boolean live) {
        this.context = context.getApplicationContext();
        this.gainPercent = parameters.gainPercent;
        fixedParameters=parameters;liveParameters=live;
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
            PcmBufferConfig buffer=new Prefs(context).pcmBufferConfig();
            bufferControl=new File(context.getFilesDir(),"pcm_buffer_"+token);
            writeBufferRequest(buffer,0);
            String command = "sh " + quote(route.getAbsolutePath()) + " " + quote(streamer.getAbsolutePath())
                    + " " + token + " " + android.os.Process.myPid() + " " + start
                    + " " + buffer.periodFrames + " " + buffer.periodCount + " " + quote(bufferControl.getAbsolutePath()) + " framed-v1";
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
                pipe = new PcmPipe(input,true);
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

    private void writeBufferRequest(PcmBufferConfig config,long revision) throws IOException {
        File temporary=new File(bufferControl.getPath()+".new");
        try(java.io.FileOutputStream out=new java.io.FileOutputStream(temporary,false)){
            out.write((revision+" "+config.periodFrames+" "+config.periodCount+"\n").getBytes(StandardCharsets.US_ASCII));
        }
        java.nio.file.Files.move(temporary.toPath(),bufferControl.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }
    @Override public boolean updateNativeBuffer(PcmBufferConfig config){
        synchronized(stopLock){
            if(!running||stopRequested||bufferControl==null)return false;
            try{long revision=bufferRevision+1;writeBufferRequest(config,revision);bufferRevision=revision;
                routeEvidence.requestBuffer(config,revision);bufferError=null;return true;
            }catch(IOException failure){bufferError="缓冲请求未送达，保持当前输出";return false;}
        }
    }

    @Override public double syncOffsetMs(){
        return (liveParameters?ParameterStore.snapshot():fixedParameters).delayMs;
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
                    routeEvidence.accept(line);
                    // Native reports at most once per written second. No audio samples
                    // or ownership token in logcat; retain counters for same-run deltas.
                    if(line.startsWith("PCM_PROGRESS "))android.util.Log.i("SoundEnginePcm",line);
                    if (line.startsWith("PCM_READY ")) routeConfigured.countDown();
                    if (line.startsWith("ROUTE_OWNER ") && line.contains("token=" + token + " ")) { releaseConfirmed = false; }
                    releaseConfirmed = routeEvidence.released();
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
        DspParameters parameters=liveParameters?ParameterStore.snapshot():fixedParameters;
        if(!HighGainConsent.isGainAllowed(parameters.gainPercent)) {
            error="运行参数未通过输出增益确认";running=false;return;
        }
        gainPercent=parameters.gainPercent;
        int framesInChunk = shortCount / 2;
        byte[] mono=processor.process(stereo,shortCount,parameters);
        current.offer(mono);
        spectrum.offer(mono); // optional visual copy only after audio submission
        frames += framesInChunk;
        if(System.nanoTime()>=nextDiagnostic){
            EngineDiagnostics.sample(frames,processor,current,routeEvidence);
            nextDiagnostic=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(100);
        }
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
        if(liveParameters)return ParameterStore.publish(ParameterStore.snapshot().buildUpon().gain(gain).build());
        fixedParameters=fixedParameters.buildUpon().gain(gain).build();
        return true;
    }

    @Override
    public String modeName() {
        return "K80U PCM mono · "+(liveParameters?ParameterStore.snapshot().mode:"自检原曲")+" · gain="+gainPercent+"% · 数字限幅 ±8192";
    }

    @Override
    public String statusLine() {
        String detail;
        synchronized (logLock) { detail = log.toString().trim(); }
        PcmPipe current = pipe;
        long submitted = current == null ? frames : current.bytesWritten() / 2;
        return modeName() + " · 管道写入 " + submitted / RATE + "s · 输入峰值 " + peak
                + "\n" + routeEvidence.bufferStatus()+(bufferError==null?"":"；"+bufferError)
                + " · ALSA 成功调用帧="+(routeEvidence.nativeFrames()<0?"UNKNOWN":routeEvidence.nativeFrames())
                + (current == null || current.droppedChunks() == 0 ? "" : " · 丢弃过期块 " + current.droppedChunks())
                + (error == null ? "" : "\n错误：" + error)
                + (error == null || detail.isEmpty() ? "" : "\n" + detail);
    }

    @Override
    public void stop() {
        // Cancellation may arrive on an already-interrupted capture/processing worker.
        // Releasing our native transaction must still await its receipt; restore the flag afterwards.
        spectrum.close(); // visual worker never delays native stop
        boolean interruptedOnEntry=Thread.interrupted();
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
                        routeEvidence.acceptControl(reply,control.exitValue());
                        releaseConfirmed=routeEvidence.released();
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
            } else {routeEvidence.noProcess();releaseConfirmed=true;}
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
            if (old != null && old.isAlive()) {
                old.destroy();releaseConfirmed=false;error="本次路由包装进程尚未退出，释放未确认";
            }
            routeEvidence.finish(releaseConfirmed);
            releaseConfirmed=routeEvidence.released();
            process = null;
            input = null;
            pipe = null;
            if(bufferControl!=null){bufferControl.delete();new File(bufferControl.getPath()+".new").delete();}
        }
        } finally { if(interruptedOnEntry)Thread.currentThread().interrupt(); }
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
