package com.k80uu.boneconduction;

final class PcmTone {
    private static final double LOW_PASS = 1 - Math.exp(-2 * Math.PI * 350 / 48000);
    private static final int FADE_SAMPLES = 240; // 5 ms at the fixed 48 kHz route rate
    private double low;
    private int fade;

    int sample(int left, int right, int gainPercent, boolean clarity) {
        return limit(scaled(left, right, gainPercent, clarity));
    }

    int scaled(int left, int right, int gainPercent, boolean clarity) {
        int mixed = (left + right) / 2;
        if (clarity || fade != 0) {
            low += LOW_PASS * (mixed - low);
            fade = clarity ? Math.min(FADE_SAMPLES, fade + 1) : fade - 1;
            mixed -= (int) Math.round(low * (0.5 / FADE_SAMPLES) * fade);
            if (fade == 0) low = 0;
        }
        return mixed * gainPercent / 100;
    }

    static int limit(int value) {
        return Math.max(-8192, Math.min(8192, value));
    }
}
