package com.k80uu.boneconduction;

/** A pending high-gain change stays unapplied until either completion condition holds. */
public final class HighGainConsent {
    public static final int THRESHOLD_PERCENT = 66;
    public static final long WAIT_MILLIS = 30_000L;
    public static final int REQUIRED_TAPS = 10;
    private static volatile int approvedGain;

    private int gain;
    private long deadline;
    private int taps;

    public static boolean isGainAllowed(int gain) {
        return gain >= 10 && gain <= 200 && (gain < THRESHOLD_PERCENT || approvedGain == gain);
    }

    public static void revokeAll() { approvedGain = 0; }

    public void begin(int gain, long now) {
        restore(gain, now + WAIT_MILLIS, 0);
    }

    public void restore(int gain, long deadline, int taps) {
        if (gain < THRESHOLD_PERCENT || gain > 200) throw new IllegalArgumentException("high gain required");
        this.gain = gain;
        this.deadline = deadline;
        this.taps = Math.max(0, Math.min(taps, REQUIRED_TAPS));
    }

    public int gain() { return gain; }
    public long deadline() { return deadline; }
    public int taps() { return taps; }

    public void acceptTap() {
        if (gain != 0 && taps < REQUIRED_TAPS) taps++;
    }

    public int secondsRemaining(long now) {
        return (int) Math.max(0L, (deadline - now + 999L) / 1000L);
    }

    public boolean complete(long now) {
        if (gain == 0 || (now < deadline && taps < REQUIRED_TAPS)) return false;
        approvedGain = gain;
        return true;
    }

    public void cancel() {
        gain = 0;
        taps = 0;
        deadline = 0L;
    }
}
