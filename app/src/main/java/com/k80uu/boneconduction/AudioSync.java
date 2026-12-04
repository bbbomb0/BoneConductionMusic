package com.k80uu.boneconduction;

/** Signed sync policy. Negative offsets reduce real capture batching, never read future samples.
 * The negative number is a requested reduction in the application's read-wait budget at 48 kHz,
 * not a measured advance relative to another application's speaker or the system capture mixer.
 */
public final class AudioSync {
    public static final double MIN_MS=-8, MAX_MS=100;
    public static final int BASE_READ_FRAMES=512, MIN_READ_FRAMES=128;
    /** Target true-peak lookahead window in milliseconds (72 frames at 48 kHz). */
    public static final double LOOKAHEAD_MS = 1.5;
    private AudioSync() {}

    public static int captureReadFrames(double offsetMs) {
        check(offsetMs);
        return BASE_READ_FRAMES-(int)Math.round(Math.max(0,-offsetMs)*48);
    }
    public static int addedDelayFrames(double offsetMs,int sampleRate) {
        check(offsetMs);
        return (int)Math.round(Math.max(0,offsetMs)*sampleRate/1000);
    }
    /** Sample-rate scaled lookahead window in frames (72 at 48 kHz, 66 at 44.1 kHz, 144 at 96 kHz). */
    public static int lookaheadFrames(int sampleRate) {
        if (sampleRate < 8000 || sampleRate > 192000) throw new IllegalArgumentException("rate");
        return Math.max(8, (int) Math.round(sampleRate * LOOKAHEAD_MS / 1000.0));
    }
    /** Actual lookahead group delay added by the DSP limiter in milliseconds. */
    public static double lookaheadMs(boolean lookaheadEnabled, int sampleRate) {
        return lookaheadEnabled ? lookaheadFrames(sampleRate) * 1000.0 / sampleRate : 0.0;
    }
    /** Effective signed sync offset including active DSP lookahead delay (surfaces +1.5 ms transparently). */
    public static double effectiveOffsetMs(DspParameters p, int sampleRate) {
        if (p == null) return 0.0;
        boolean laActive = p.lookahead && !p.isSignalBypass();
        return p.delayMs + lookaheadMs(laActive, sampleRate);
    }
    /** Two labelled scales share a true zero at the geometric centre. */
    public static double fromSlider(double position) {
        if(!Double.isFinite(position))throw new IllegalArgumentException("position");
        double v=Math.max(-1,Math.min(1,position));
        return Math.rint(v<0?v*-MIN_MS:v*MAX_MS);
    }
    public static double toSlider(double offsetMs) {
        check(offsetMs);
        return offsetMs<0?offsetMs/-MIN_MS:offsetMs/MAX_MS;
    }
    private static void check(double value) {
        if(!Double.isFinite(value)||value<MIN_MS||value>MAX_MS)throw new IllegalArgumentException("sync -8..100 ms");
    }
}
