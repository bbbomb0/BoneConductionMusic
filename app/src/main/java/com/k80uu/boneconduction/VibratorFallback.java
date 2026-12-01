package com.k80uu.boneconduction;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

import java.util.Arrays;

public final class VibratorFallback {
    private static final int FRAMES_PER_STEP = 480;
    private static final int STEP_MS = 10;
    private static final int STEPS_PER_BLOCK = 24;

    private final Vibrator vibrator;
    private final int[] amplitudes = new int[STEPS_PER_BLOCK];
    private int amplitudeCount;
    private long squareSum;
    private int sampleCount;

    public VibratorFallback(Context context) {
        if (Build.VERSION.SDK_INT >= 31) {
            VibratorManager manager = context.getSystemService(VibratorManager.class);
            vibrator = manager == null ? null : manager.getDefaultVibrator();
        } else {
            vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        }
    }

    public boolean isAvailable() {
        return vibrator != null && vibrator.hasVibrator();
    }

    public void consume(short[] stereo, int shortCount, int gainPercent) {
        if (!isAvailable()) return;
        for (int i = 0; i + 1 < shortCount; i += 2) {
            int mono = (stereo[i] + stereo[i + 1]) / 2;
            squareSum += (long) mono * mono;
            sampleCount++;
            if (sampleCount >= FRAMES_PER_STEP) {
                double rms = Math.sqrt(squareSum / (double) sampleCount) / 32768.0;
                double shaped = Math.max(0.0, (rms - 0.008) * 5.2);
                int amplitude = (int) Math.round(Math.min(1.0, Math.sqrt(shaped)) * 255.0 * gainPercent / 100.0);
                amplitudes[amplitudeCount++] = Math.max(0, Math.min(255, amplitude));
                squareSum = 0;
                sampleCount = 0;
                if (amplitudeCount == STEPS_PER_BLOCK) emitBlock();
            }
        }
    }

    private void emitBlock() {
        long[] timings = new long[STEPS_PER_BLOCK];
        Arrays.fill(timings, STEP_MS);
        try {
            VibrationEffect effect = VibrationEffect.createWaveform(timings, amplitudes.clone(), -1);
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA));
            } else {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build();
                vibrator.vibrate(effect, attrs);
            }
        } catch (Throwable ignored) {
        }
        amplitudeCount = 0;
    }

    public void stop() {
        if (vibrator != null) vibrator.cancel();
        amplitudeCount = 0;
        squareSum = 0;
        sampleCount = 0;
    }
}
