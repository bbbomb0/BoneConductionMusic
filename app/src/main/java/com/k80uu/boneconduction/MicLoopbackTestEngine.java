package com.k80uu.boneconduction;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Process;

public final class MicLoopbackTestEngine {
    private static final int RATE = 48000;
    private static final int FRAMES_PER_CHUNK = 480;
    private static final int TEST_SECONDS = 5;
    private static final int TEST_AMPLITUDE = 2600;

    private final Context context;
    private final int gainPercent;
    private volatile boolean running;
    private volatile int inputPeak;
    private volatile String result = "等待输入测试";
    private volatile PcmRouteSink sink;
    private volatile AudioRecord record;
    private volatile AudioTrack track;
    private volatile Thread thread;

    public MicLoopbackTestEngine(Context context, int gainPercent) {
        this.context = context.getApplicationContext();
        this.gainPercent = Math.max(10, Math.min(200, gainPercent));
    }

    public synchronized boolean start() {
        if (running) return true;
        running = true;
        result = "正在启动麦克风与 0916C PCM 联测…";
        thread = new Thread(this::runTest, "k80u-mic-pcm-loopback");
        thread.start();
        return true;
    }

    private void runTest() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        PcmRouteSink activeSink = new PcmRouteSink(context, gainPercent);
        sink = activeSink;
        short[] tone = new short[FRAMES_PER_CHUNK * 2];
        short[] captured = new short[FRAMES_PER_CHUNK * 2];
        AudioRecord activeRecord = null;
        AudioTrack activeTrack = null;
        try {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw new SecurityException("麦克风权限未授予");
            }
            if (!activeSink.start()) {
                result = "PCM 输出启动失败\n" + activeSink.statusLine();
                return;
            }
            int inputMin = AudioRecord.getMinBufferSize(
                    RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            int outputMin = AudioTrack.getMinBufferSize(
                    RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            int recordBytes = Math.max(inputMin, RATE / 5 * 4);
            int trackBytes = Math.max(outputMin, RATE / 5 * 4);
            AudioFormat inputFormat = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build();
            try {
                activeRecord = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.UNPROCESSED)
                        .setAudioFormat(inputFormat)
                        .setBufferSizeInBytes(recordBytes)
                        .build();
            } catch (Throwable unprocessedUnavailable) {
                activeRecord = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                        .setAudioFormat(inputFormat)
                        .setBufferSizeInBytes(recordBytes)
                        .build();
            }
            record = activeRecord;
            if (activeRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IllegalStateException("AudioRecord 初始化失败");
            }
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL)
                    .build();
            AudioFormat outputFormat = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build();
            activeTrack = new AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(outputFormat)
                    .setBufferSizeInBytes(trackBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track = activeTrack;
            if (activeTrack.getState() != AudioTrack.STATE_INITIALIZED) {
                throw new IllegalStateException("低音量测试音 AudioTrack 初始化失败");
            }

            activeRecord.startRecording();
            if (activeRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("AudioRecord 未开始录音");
            }
            activeTrack.setVolume(0.12f);
            activeTrack.play();
            result = "联测进行中：低音量 2.5 kHz 测试音经扬声器进入麦克风，再送往 0916C…";

            double phase = 0.0;
            double step = Math.PI * 2.0 * 2500.0 / RATE;
            int totalFrames = RATE * TEST_SECONDS;
            for (int offset = 0; running && offset < totalFrames; offset += FRAMES_PER_CHUNK) {
                for (int frame = 0; frame < FRAMES_PER_CHUNK; frame++) {
                    boolean pulseOn = ((offset + frame) % (RATE / 2)) < (RATE / 4);
                    short sample = pulseOn
                            ? (short) Math.round(Math.sin(phase) * TEST_AMPLITUDE)
                            : 0;
                    tone[frame * 2] = sample;
                    tone[frame * 2 + 1] = sample;
                    phase += step;
                    if (phase >= Math.PI * 2.0) phase -= Math.PI * 2.0;
                }
                int written = activeTrack.write(tone, 0, tone.length, AudioTrack.WRITE_BLOCKING);
                if (written < 0) throw new IllegalStateException("AudioTrack.write=" + written);
                int read = activeRecord.read(captured, 0, captured.length, AudioRecord.READ_BLOCKING);
                if (read < 0) throw new IllegalStateException("AudioRecord.read=" + read);
                inputPeak = Math.max(inputPeak, calculatePeak(captured, read));
                activeSink.onChunk(captured, read, calculatePeak(captured, read));
            }
            if (running) {
                result = "联测完成 · 麦克风峰值 " + inputPeak + " / 32767\n" + activeSink.statusLine();
            } else {
                result = "联测已停止 · 麦克风峰值 " + inputPeak + " / 32767";
            }
        } catch (Throwable failure) {
            result = running
                    ? "联测失败：" + failure.getClass().getSimpleName() + " · " + failure.getMessage()
                    : "联测已停止 · 麦克风峰值 " + inputPeak + " / 32767";
        } finally {
            running = false;
            stopAudio(activeTrack, activeRecord);
            activeSink.stop();
            sink = null;
            track = null;
            record = null;
        }
    }

    private static int calculatePeak(short[] data, int count) {
        int peak = 0;
        for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs((int) data[i]));
        return peak;
    }

    private static void stopAudio(AudioTrack activeTrack, AudioRecord activeRecord) {
        if (activeTrack != null) {
            try { activeTrack.pause(); activeTrack.flush(); activeTrack.stop(); } catch (Throwable ignored) { }
            try { activeTrack.release(); } catch (Throwable ignored) { }
        }
        if (activeRecord != null) {
            try { activeRecord.stop(); } catch (Throwable ignored) { }
            try { activeRecord.release(); } catch (Throwable ignored) { }
        }
    }

    public boolean isRunning() { return running; }
    public String result() { return result; }

    public synchronized void stop() {
        running = false;
        AudioTrack activeTrack = track;
        AudioRecord activeRecord = record;
        stopAudio(activeTrack, activeRecord);
        PcmRouteSink activeSink = sink;
        if (activeSink != null) activeSink.stop();
        Thread activeThread = thread;
        if (activeThread != null && activeThread != Thread.currentThread()) {
            activeThread.interrupt();
            try { activeThread.join(1200L); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        thread = null;
        if (result.startsWith("正在") || result.startsWith("联测进行中")) result = "联测已停止";
    }
}
