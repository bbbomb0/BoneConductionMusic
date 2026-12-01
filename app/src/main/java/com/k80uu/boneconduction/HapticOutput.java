package com.k80uu.boneconduction;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.audiofx.HapticGenerator;
import android.os.Build;

public final class HapticOutput {
    private static final int RATE = 48000;

    private final Context context;
    private final boolean replayAudio;
    private final boolean earpiece;
    private final int gainPercent;
    private final VibratorFallback fallback;
    private AudioTrack track;
    private HapticGenerator generator;
    private String mode = "未启动";

    public HapticOutput(Context context, boolean replayAudio, boolean earpiece, int gainPercent) {
        this.context = context.getApplicationContext();
        this.replayAudio = replayAudio;
        this.earpiece = earpiece;
        this.gainPercent = gainPercent;
        this.fallback = new VibratorFallback(context);
    }

    public boolean start() {
        int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bufferBytes = Math.max(min * 2, RATE / 5 * 4);
        try {
            AudioAttributes.Builder attrs = new AudioAttributes.Builder()
                    .setUsage(earpiece ? AudioAttributes.USAGE_VOICE_COMMUNICATION : AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE);
            if (Build.VERSION.SDK_INT >= 31) attrs.setHapticChannelsMuted(false);
            AudioManager audioManager = context.getSystemService(AudioManager.class);
            int sessionId = audioManager == null ? AudioManager.AUDIO_SESSION_ID_GENERATE
                    : audioManager.generateAudioSessionId();
            track = new AudioTrack.Builder()
                    .setAudioAttributes(attrs.build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setSessionId(sessionId)
                    .build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                mode = "AudioTrack 初始化失败";
                stop();
                return false;
            }
            if (Build.VERSION.SDK_INT >= 31 && AudioManager.isHapticPlaybackSupported() && HapticGenerator.isAvailable()) {
                try {
                    generator = HapticGenerator.create(sessionId);
                    if (generator != null && generator.setEnabled(true) == 0) {
                        mode = "HapticGenerator 原生音频触觉";
                    } else {
                        releaseGenerator();
                    }
                } catch (Throwable ignored) {
                    releaseGenerator();
                }
            }
            if (generator == null) {
                mode = fallback.isAvailable() ? "VibrationEffect 波形兼容模式" : "设备无可用马达";
            }
            float compensation = Math.min(1.0f, 100.0f / Math.max(100, gainPercent));
            track.setVolume(replayAudio ? compensation : 0.0f);
            track.play();
            return true;
        } catch (Throwable error) {
            mode = "输出启动失败: " + error.getClass().getSimpleName();
            stop();
            return false;
        }
    }

    public int sessionId() {
        return track == null ? 0 : track.getAudioSessionId();
    }

    public String modeName() {
        return mode;
    }

    public boolean isNativeHaptic() {
        return generator != null;
    }

    public boolean isRunning() {
        return track != null && track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING;
    }

    public int write(short[] stereo, int shortCount) {
        if (track == null) return AudioTrack.ERROR_INVALID_OPERATION;
        short[] scaled = stereo;
        if (gainPercent != 100) {
            scaled = new short[shortCount];
            for (int i = 0; i < shortCount; i++) {
                int value = stereo[i] * gainPercent / 100;
                scaled[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
            }
        }
        if (generator == null) fallback.consume(stereo, shortCount, gainPercent);
        return track.write(scaled, 0, shortCount, AudioTrack.WRITE_BLOCKING);
    }

    public void stop() {
        fallback.stop();
        releaseGenerator();
        if (track != null) {
            try {
                track.pause();
                track.flush();
                track.stop();
            } catch (Throwable ignored) {
            }
            try {
                track.release();
            } catch (Throwable ignored) {
            }
            track = null;
        }
    }

    private void releaseGenerator() {
        if (generator == null) return;
        try {
            generator.setEnabled(false);
        } catch (Throwable ignored) {
        }
        try {
            generator.release();
        } catch (Throwable ignored) {
        }
        generator = null;
    }
}
