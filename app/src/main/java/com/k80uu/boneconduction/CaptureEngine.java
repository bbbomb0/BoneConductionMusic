package com.k80uu.boneconduction;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Process;

public final class CaptureEngine {
    private static final int RATE = 48000;
    private static final int READ_FRAMES = AudioSync.BASE_READ_FRAMES;

    private final Context context;
    private final int source;
    private final MediaProjection projection;
    private final CaptureOutput output;
    private volatile AudioRecord record;
    private Thread thread;
    private volatile boolean running;
    private volatile int peak;
    private volatile long frames;
    private volatile String error;
    private int actualBufferFrames;
    private volatile long maxReadWaitNanos;
    private volatile int activeReadFrames = READ_FRAMES;
    private volatile double activeSyncMs;
    private volatile long readCalls;

    // Lock-free telemetry slots published by bone-capture and logged off the RT thread.
    private volatile int cadenceReadFrames = READ_FRAMES;
    private volatile double cadenceSyncMs;
    private volatile long cadenceReads;
    private volatile long cadenceInstantReads;
    private volatile long cadenceMaxWaitUs;
    private volatile long cadenceCapturedFrames;
    private volatile long cadenceSeq;
    private long loggedCadenceSeq;
    private volatile int syncLogReadFrames = READ_FRAMES;
    private volatile double syncLogOffsetMs;
    private volatile long syncLogSeq;
    private long loggedSyncLogSeq;

    public CaptureEngine(Context context, int source, MediaProjection projection, CaptureOutput output) {
        this.context = context.getApplicationContext();
        this.source = source;
        this.projection = projection;
        this.output = output;
    }

    public boolean start() {
        if (running) return true;
        try {
            record = source == Prefs.SOURCE_SYSTEM ? buildPlaybackRecord() : buildMicrophoneRecord();
            if (record == null || record.getState() != AudioRecord.STATE_INITIALIZED) {
                error = "AudioRecord 初始化失败";
                stop();
                return false;
            }
            actualBufferFrames = record.getBufferSizeInFrames();
            // Root route setup can take longer than the capture buffer. Do not collect
            // stale audio while waiting for the writer to become ready.
            if (!output.start()) {
                error = output.statusLine();
                stop();
                return false;
            }
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                error = "AudioRecord 未进入 RECORDSTATE_RECORDING";
                stop();
                return false;
            }
            running = true;
            thread = new Thread(this::captureLoop, "bone-capture");
            thread.setPriority(Thread.MAX_PRIORITY);
            thread.start();
            return true;
        } catch (Throwable throwable) {
            error = throwable.getClass().getSimpleName() + ": " + throwable.getMessage();
            stop();
            return false;
        }
    }

    private AudioRecord buildPlaybackRecord() {
        if (projection == null) throw new IllegalStateException("没有录屏授权");
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("麦克风权限未授予，无法开始音频捕获");
        }
        AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .addMatchingUsage(AudioAttributes.USAGE_ASSISTANT)
                .excludeUid(Process.myUid())
                .build();
        return commonBuilder().setAudioPlaybackCaptureConfig(config).build();
    }

    private AudioRecord buildMicrophoneRecord() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("麦克风权限未授予");
        }
        try {
            return commonBuilder().setAudioSource(MediaRecorder.AudioSource.UNPROCESSED).build();
        } catch (Throwable ignored) {
            return commonBuilder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION).build();
        }
    }

    private AudioRecord.Builder commonBuilder() {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) throw new IllegalStateException("AudioRecord minimum buffer=" + min);
        // Request the platform minimum (or two minimum-sync blocks) without inflating buffer latency.
        int bytes = Math.max(min, AudioSync.BASE_READ_FRAMES * 2 * 4);
        return new AudioRecord.Builder()
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .build())
                .setBufferSizeInBytes(bytes);
    }

    private void captureLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        }
        final short[] buffer = new short[READ_FRAMES * 2];
        final AudioRecord activeRecord = record;
        final PcmRouteSink directSink = (output instanceof PcmRouteSink) ? (PcmRouteSink) output : null;
        long nextReport = System.nanoTime() + 1_000_000_000L;
        long intervalCalls = 0;
        long intervalMaxWait = 0;
        long instantReads = 0;
        long localFrames = 0;
        long localReadCalls = 0;
        long localMaxWait = 0;
        int lastReadFrames = activeReadFrames;
        double lastSyncMs = activeSyncMs;
        long localCadenceSeq = 0;
        long localSyncSeq = 0;
        try {
            while (running && output.isRunning()) {
                double sync = output.syncOffsetMs();
                int readFrames = AudioSync.captureReadFrames(sync);
                if (readFrames != lastReadFrames || sync != lastSyncMs) {
                    lastReadFrames = readFrames;
                    lastSyncMs = sync;
                    activeReadFrames = readFrames;
                    activeSyncMs = sync;
                    syncLogReadFrames = readFrames;
                    syncLogOffsetMs = sync;
                    syncLogSeq = ++localSyncSeq;
                }
                long readStarted = System.nanoTime();
                int read = activeRecord.read(buffer, 0, readFrames << 1, AudioRecord.READ_BLOCKING);
                long readEnded = System.nanoTime();
                long wait = readEnded - readStarted;
                if (wait > localMaxWait) {
                    localMaxWait = wait;
                    maxReadWaitNanos = localMaxWait;
                }
                readCalls = ++localReadCalls;
                intervalCalls++;
                if (wait > intervalMaxWait) intervalMaxWait = wait;
                if (wait < 1_000_000L) instantReads++;
                if (readEnded >= nextReport) {
                    // Publish primitives only; zero StringBuilder allocations or logd IPC on RT thread.
                    cadenceReadFrames = readFrames;
                    cadenceSyncMs = sync;
                    cadenceReads = intervalCalls;
                    cadenceInstantReads = instantReads;
                    cadenceMaxWaitUs = intervalMaxWait / 1000L;
                    cadenceCapturedFrames = localFrames;
                    cadenceSeq = ++localCadenceSeq;
                    nextReport = readEnded + 1_000_000_000L;
                    intervalCalls = 0;
                    intervalMaxWait = 0;
                    instantReads = 0;
                }
                if (read < 0) {
                    error = "AudioRecord.read=" + read;
                    break;
                }
                if (read == 0) continue;
                int blockPeak = calculatePeak(buffer, read);
                peak = blockPeak;
                localFrames += read >>> 1;
                frames = localFrames;
                if (directSink != null) {
                    directSink.onChunkAt(buffer, read, blockPeak, readEnded);
                } else {
                    output.onChunk(buffer, read, blockPeak);
                }
            }
        } catch (Throwable throwable) {
            error = throwable.getClass().getSimpleName() + ": " + throwable.getMessage();
        } finally {
            running = false;
            try { activeRecord.stop(); } catch (Throwable ignored) {}
            output.stop();
        }
    }

    /** Emits pending sync/cadence logcat lines from a non-RT control thread (zero RT allocation). */
    void flushCadenceLog() {
        long sSeq = syncLogSeq;
        if (sSeq != loggedSyncLogSeq) {
            loggedSyncLogSeq = sSeq;
            android.util.Log.i("SoundEngineCapture",
                    "CAPTURE_SYNC offset_ms=" + syncLogOffsetMs
                            + " read_frames=" + syncLogReadFrames + " output_reopened=0");
        }
        long cSeq = cadenceSeq;
        if (cSeq != loggedCadenceSeq) {
            loggedCadenceSeq = cSeq;
            android.util.Log.i("SoundEngineCapture",
                    "CAPTURE_CADENCE read_frames=" + cadenceReadFrames + " offset_ms=" + cadenceSyncMs
                            + " reads=" + cadenceReads + " instant_reads=" + cadenceInstantReads
                            + " max_wait_us=" + cadenceMaxWaitUs + " captured_frames=" + cadenceCapturedFrames);
        }
    }

    private static int calculatePeak(short[] data, int count) {
        int result = 0;
        for (int i = 0; i < count; i++) {
            int s = data[i];
            int abs = s < 0 ? -s : s;
            if (abs > result) result = abs;
        }
        return result;
    }

    public int outputSessionId() { return output.outputSessionId(); }
    public boolean isRunning() { return running; }
    public int peakValue() { return peak; }

    public String statusLine() {
        String sourceName = source == Prefs.SOURCE_SYSTEM ? "系统音频" : "麦克风";
        String line = sourceName + " · " + output.modeName() + " · 峰值 " + peak + " · " + frames / RATE + "s";
        line += "\n" + output.statusLine();
        line += "\n同步请求 " + activeSyncMs + " ms · 实际采集读取块 " + activeReadFrames + " 帧 · 读取次数 " + readCalls;
        line += "\n系统采集缓冲容量 " + actualBufferFrames + " 帧（不是总延迟）";
        line += "\n单次读取最大等待 " + maxReadWaitNanos / 1_000_000.0 + " ms（不是总延迟）";
        return error == null ? line : line + "\n错误：" + error;
    }

    public boolean updateGain(int gain) { return output.updateGain(gain); }
    public boolean updateNativeBuffer(PcmBufferConfig config) { return output.updateNativeBuffer(config); }
    public boolean isReleased() { return output.isReleased() && (thread == null || !thread.isAlive()); }
    public String releaseStatus() { return output.releaseStatus(); }

    public void stop() {
        running = false;
        if (record != null) {
            try { record.stop(); } catch (Throwable ignored) {}
        }
        output.stop(); // Unblock native writer before joining capture.
        if (thread != null && thread != Thread.currentThread()) {
            thread.interrupt();
            try { thread.join(1200); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            if (thread.isAlive()) { error = "捕获线程尚未退出"; return; }
            thread = null;
        }
        if (record != null) {
            try { record.release(); } catch (Throwable ignored) {}
            record = null;
        }
    }
}
