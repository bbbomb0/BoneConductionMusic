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
    private volatile int activeReadFrames=READ_FRAMES;
    private volatile double activeSyncMs;
    private volatile long readCalls;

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
        // Ask for the platform minimum or two read blocks, not an unconditional 200 ms.
        // Buffer capacity is diagnostic data, not a measurement of end-to-end latency.
        int bytes = Math.max(min, READ_FRAMES * 2 * 4);
        return new AudioRecord.Builder()
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .build())
                .setBufferSizeInBytes(bytes);
    }

    private void captureLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        short[] buffer = new short[READ_FRAMES * 2];
        AudioRecord activeRecord = record;
        long nextReport=0, intervalCalls=0, intervalMaxWait=0, instantReads=0;
        try {
            while (running && output.isRunning()) {
                double sync=output.syncOffsetMs();
                int readFrames=AudioSync.captureReadFrames(sync);
                if(readFrames!=activeReadFrames||sync!=activeSyncMs){
                    activeReadFrames=readFrames;activeSyncMs=sync;
                    android.util.Log.i("SoundEngineCapture","CAPTURE_SYNC offset_ms="+sync+" read_frames="+readFrames+" output_reopened=0");
                }
                long readStarted = System.nanoTime();
                int read = activeRecord.read(buffer, 0, readFrames*2, AudioRecord.READ_BLOCKING);
                long readEnded=System.nanoTime(),wait=readEnded-readStarted;
                maxReadWaitNanos = Math.max(maxReadWaitNanos,wait);
                readCalls++;intervalCalls++;intervalMaxWait=Math.max(intervalMaxWait,wait);
                if(wait<1_000_000)instantReads++;
                if(readEnded>=nextReport){
                    android.util.Log.i("SoundEngineCapture","CAPTURE_CADENCE read_frames="+readFrames+" offset_ms="+sync+" reads="+intervalCalls+" instant_reads="+instantReads+" max_wait_us="+intervalMaxWait/1000+" captured_frames="+frames);
                    nextReport=readEnded+1_000_000_000L;intervalCalls=0;intervalMaxWait=0;instantReads=0;
                }
                if (read < 0) {
                    error = "AudioRecord.read=" + read;
                    break;
                }
                if (read == 0) continue;
                peak = calculatePeak(buffer, read);
                frames += read / 2;
                output.onChunk(buffer, read, peak);
            }
        } catch (Throwable throwable) {
            error = throwable.getClass().getSimpleName() + ": " + throwable.getMessage();
        } finally {
            running = false;
            try {
                activeRecord.stop();
            } catch (Throwable ignored) {
            }
            output.stop();
        }
    }

    private static int calculatePeak(short[] data, int count) {
        int result = 0;
        for (int i = 0; i < count; i++) {
            int value = Math.abs((int) data[i]);
            if (value > result) result = value;
        }
        return result;
    }

    public int outputSessionId() {
        return output.outputSessionId();
    }

    public boolean isRunning() {
        return running;
    }

    public int peakValue() {
        return peak;
    }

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

    public String releaseStatus() {
        return output.releaseStatus();
    }

    public void stop() {
        running = false;
        if (record != null) {
            try {
                record.stop();
            } catch (Throwable ignored) {
            }
        }
        output.stop(); // Unblock native writer before joining capture.
        if (thread != null && thread != Thread.currentThread()) {
            thread.interrupt();
            try {
                thread.join(1200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            if (thread.isAlive()) { error = "捕获线程尚未退出"; return; }
            thread = null;
        }
        if (record != null) {
            try {
                record.release();
            } catch (Throwable ignored) {
            }
            record = null;
        }
    }
}
