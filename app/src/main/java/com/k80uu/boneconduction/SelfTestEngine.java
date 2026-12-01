package com.k80uu.boneconduction;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.SystemClock;

import com.gaolou.boneconduction.OggEncoder;

import java.io.File;
import java.io.IOException;

public final class SelfTestEngine {
    private static final int RATE = 48000;
    private static final int CHANNELS = 3;
    private static final int TEST_SECONDS = 2;

    private final Context context;
    private final File testFile;
    private final int gainPercent;
    private final boolean forceAndroidOggHaptics;
    private boolean hapticPlaybackSupported;
    private volatile Thread thread;
    private volatile MediaPlayer player;
    private volatile HapticOutput fallbackOutput;
    private volatile boolean running;
    private volatile boolean playbackComplete;
    private volatile String result = "尚未运行";

    public SelfTestEngine(Context context, int gainPercent, boolean forceAndroidOggHaptics) {
        this.context = context.getApplicationContext();
        this.testFile = new File(this.context.getCacheDir(), "bone_haptic_self_test.ogg");
        this.gainPercent = Math.max(10, Math.min(200, gainPercent));
        this.forceAndroidOggHaptics = forceAndroidOggHaptics;
    }

    public synchronized boolean start() {
        if (running) return true;
        hapticPlaybackSupported = Build.VERSION.SDK_INT >= 29 && AudioManager.isHapticPlaybackSupported();
        if (!hapticPlaybackSupported && !forceAndroidOggHaptics) {
            fallbackOutput = new HapticOutput(context, false, false, gainPercent);
            if (!fallbackOutput.start()) {
                result = "VibrationEffect 兼容后端启动失败";
                fallbackOutput = null;
                return false;
            }
            running = true;
            result = "系统报告不支持 Android 音频触觉，正在测试 VibrationEffect 波形兼容模式";
            thread = new Thread(this::playFallbackTest, "bone-vibrator-self-test");
            thread.start();
            return true;
        }
        if (!OggEncoder.isAvailable()) {
            result = (forceAndroidOggHaptics ? "强制 OGG 试验无法开始：" : "OGG 编码器不可用：") + OggEncoder.version();
            return false;
        }
        running = true;
        playbackComplete = false;
        result = forceAndroidOggHaptics && !hapticPlaybackSupported
                ? "系统报告不支持；强制试播 Android 三声道 OGG…"
                : "正在生成三声道 OGG 测试音…";
        thread = new Thread(this::playTest, "bone-ogg-self-test");
        thread.start();
        return true;
    }

    private void playFallbackTest() {
        HapticOutput output = fallbackOutput;
        double phase = 0.0;
        double step = Math.PI * 2.0 * 170.0 / RATE;
        int pulseFrames = RATE * 3 / 10;
        int activeFrames = RATE * 17 / 100;
        double amplitude = 14000.0;
        short[] stereo = new short[960 * 2];
        try {
            int blocks = RATE * 12 / 5 / 960;
            for (int block = 0; running && block < blocks; block++) {
                for (int i = 0; i < stereo.length / 2; i++) {
                    long frame = (long) block * (stereo.length / 2) + i;
                    short sample = frame % pulseFrames < activeFrames
                            ? (short) (Math.sin(phase) * amplitude) : 0;
                    stereo[i * 2] = sample;
                    stereo[i * 2 + 1] = sample;
                    phase += step;
                    if (phase >= Math.PI * 2.0) phase -= Math.PI * 2.0;
                }
                if (output == null || output.write(stereo, stereo.length) < 0) break;
            }
            if (running) {
                Thread.sleep(300L);
                result = "VibrationEffect 波形兼容自检完成；请确认机身震感";
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            result = "触觉自检已停止";
        } finally {
            running = false;
            if (output != null) output.stop();
            fallbackOutput = null;
        }
    }

    private void playTest() {
        MediaPlayer activePlayer = null;
        try {
            int frames = RATE * TEST_SECONDS;
            short[] samples = new short[frames * CHANNELS];
            double phase = 0.0;
            double step = Math.PI * 2.0 * 170.0 / RATE;
            int pulseFrames = RATE * 3 / 10;
            int activeFrames = RATE * 17 / 100;
            double amplitude = 12000.0 * gainPercent / 100.0;
            for (int frame = 0; frame < frames; frame++) {
                boolean active = frame % pulseFrames < activeFrames;
                short haptic = active ? (short) (Math.sin(phase) * amplitude) : 0;
                int offset = frame * CHANNELS;
                samples[offset] = 0;
                samples[offset + 1] = 0;
                samples[offset + 2] = haptic;
                phase += step;
                if (phase >= Math.PI * 2.0) phase -= Math.PI * 2.0;
            }

            int encoded = OggEncoder.encode(samples, frames, CHANNELS, RATE, 0.3f, testFile.getAbsolutePath());
            if (encoded != 0) throw new IllegalStateException("OGG 编码失败 " + encoded);
            String format = probeFormat(testFile);
            if (!"OGG 声道 3 · 触觉声道 1".equals(format)) {
                throw new IllegalStateException("触觉声道格式不匹配：" + format);
            }
            if (!running) return;

            activePlayer = new MediaPlayer();
            player = activePlayer;
            AudioAttributes.Builder attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL);
            if (Build.VERSION.SDK_INT >= 31) attributes.setHapticChannelsMuted(false);
            activePlayer.setAudioAttributes(attributes.build());
            activePlayer.setDataSource(testFile.getAbsolutePath());
            activePlayer.setOnCompletionListener(completed -> {
                result = "三声道 OGG 播放完成（声道 3 · 触觉声道 1）；请确认机身震感"
                        + (forceAndroidOggHaptics && !hapticPlaybackSupported ? "；本次为强制试验" : "");
                playbackComplete = true;
            });
            activePlayer.setOnErrorListener((failed, what, extra) -> {
                result = "OGG 播放失败：" + what + "/" + extra;
                playbackComplete = true;
                return true;
            });
            activePlayer.prepare();
            if (!running) return;
            activePlayer.start();
            result = "正在播放三声道 OGG（左右声道静音，触觉声道开启"
                    + (forceAndroidOggHaptics && !hapticPlaybackSupported ? "；强制试验" : "") + "）";

            long deadline = SystemClock.uptimeMillis() + (TEST_SECONDS + 3L) * 1000L;
            while (running && !playbackComplete && SystemClock.uptimeMillis() < deadline) Thread.sleep(80L);
            if (running && !playbackComplete) {
                result = "OGG 播放超时，设备未回报播放完成";
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            result = "OGG 自检已停止";
        } catch (Throwable failure) {
            result = "OGG 自检失败：" + failure.getClass().getSimpleName() + " · " + failure.getMessage();
        } finally {
            running = false;
            if (activePlayer != null) {
                try {
                    activePlayer.setOnCompletionListener(null);
                    activePlayer.setOnErrorListener(null);
                    activePlayer.reset();
                    activePlayer.release();
                } catch (Throwable ignored) {
                }
            }
            player = null;
            testFile.delete();
        }
    }

    private static String probeFormat(File file) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            if (extractor.getTrackCount() == 0) return "OGG 无可读取音轨";
            MediaFormat format = extractor.getTrackFormat(0);
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : -1;
            int haptics = format.containsKey("haptic-channel-count")
                    ? format.getInteger("haptic-channel-count") : 0;
            return "OGG 声道 " + channels + " · 触觉声道 " + haptics;
        } catch (IOException failure) {
            throw new IllegalStateException("无法读取 OGG 自检文件", failure);
        } finally {
            extractor.release();
        }
    }

    public boolean isRunning() {
        return running;
    }

    public String result() {
        return result;
    }

    public synchronized void stop() {
        running = false;
        HapticOutput activeOutput = fallbackOutput;
        if (activeOutput != null) activeOutput.stop();
        MediaPlayer activePlayer = player;
        if (activePlayer != null) {
            try {
                activePlayer.setOnCompletionListener(null);
                activePlayer.setOnErrorListener(null);
                activePlayer.stop();
            } catch (Throwable ignored) {
            }
        }
        Thread activeThread = thread;
        if (activeThread != null) {
            activeThread.interrupt();
            try {
                activeThread.join(1200L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            thread = null;
        }
        if (result.startsWith("正在")) result = "触觉自检已停止";
    }
}
