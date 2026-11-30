package com.k80uu.boneconduction;

/** 48 kHz system music. Two 2.5 ms blocks give the gain ramp advance notice of peaks. */
final class PcmLeveler {
    static final int RAW = 0, PEAK_ONLY = 1, BOOST = 2;
    private static final int BLOCK = 120;
    private static final int HEADROOM = 8000;
    private final int[] delay = new int[2 * BLOCK];
    private final double makeupGain;
    private int pos, peak, previousPeak, hold, mix;
    private double gain, endGain, step;
    private boolean first = true;

    PcmLeveler(int gainPercent) {
        int highestUnconfirmed = HighGainConsent.THRESHOLD_PERCENT - 1;
        makeupGain = gainPercent > highestUnconfirmed ? 1 : Math.min(1.5, (double) highestUnconfirmed / gainPercent);
    }

    int sample(int input, int mode) {
        boolean enabled = mode != RAW;
        double maxGain = mode == PEAK_ONLY ? 1 : makeupGain;
        int delayed = delay[pos];
        delay[pos++] = input;
        peak = Math.max(peak, Math.abs(input));
        // Dry and wet must use the same 5 ms timeline during a live switch.
        int dry = PcmTone.limit(delayed);
        if (first) {
            gain = endGain = maxGain;
            mix = enabled ? delay.length : 0;
            first = false;
        }
        mix = enabled ? Math.min(delay.length, mix + 1) : Math.max(0, mix - 1);
        int output = mix == 0 ? dry : (int) Math.round(dry + (delayed * gain - dry) * mix / delay.length);
        gain += step;
        if (pos == BLOCK || pos == delay.length) {
            if (pos == delay.length) pos = 0;
            // Both ends of each ramp must be safe for every sample in its block.
            double cap = Math.min(maxGain, (double) HEADROOM / Math.max(1, Math.max(previousPeak, peak)));
            gain = endGain;
            if (cap <= gain) {
                endGain = cap;
                hold = 12; // 30 ms covers successive peaks of a 20 Hz bass note.
            } else if (hold > 0) {
                hold--;
            } else {
                // Recover quickly only after the signal no longer needs limiting.
                endGain += (cap - gain) / (cap == maxGain ? 16 : 60);
            }
            step = (endGain - gain) / BLOCK;
            previousPeak = peak;
            peak = 0;
        }
        return PcmTone.limit(output);
    }
}
