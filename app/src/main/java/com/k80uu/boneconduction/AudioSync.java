package com.k80uu.boneconduction;

/** Signed sync policy. Negative offsets reduce real capture batching, never read future samples.
 * The negative number is a requested reduction in the application's read-wait budget at 48 kHz,
 * not a measured advance relative to another application's speaker or the system capture mixer.
 */
public final class AudioSync {
    public static final double MIN_MS=-8, MAX_MS=100;
    public static final int BASE_READ_FRAMES=512, MIN_READ_FRAMES=128;
    private AudioSync() {}

    public static int captureReadFrames(double offsetMs) {
        check(offsetMs);
        return BASE_READ_FRAMES-(int)Math.round(Math.max(0,-offsetMs)*48);
    }
    public static int addedDelayFrames(double offsetMs,int sampleRate) {
        check(offsetMs);
        return (int)Math.round(Math.max(0,offsetMs)*sampleRate/1000);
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
