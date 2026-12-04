package com.k80uu.boneconduction;

/** Native output only. Capture block, DSP, gain and system volume are independent. */
public final class PcmBufferConfig {
    public static final int DEFAULT_INDEX = 2;
    private static final int[] PERIODS = {128, 256, 512};
    private static final PcmBufferConfig[] CACHE = new PcmBufferConfig[9];

    static {
        for (int i = 0; i < CACHE.length; i++) CACHE[i] = new PcmBufferConfig(i);
    }

    public final int index;
    public final int periodFrames;
    public final int periodCount;

    private PcmBufferConfig(int index) {
        this.index = index;
        this.periodFrames = PERIODS[index / 3];
        this.periodCount = (index % 3) + 2;
    }

    public static PcmBufferConfig at(int index) {
        if (index < 0 || index >= CACHE.length) throw new IllegalArgumentException("buffer index");
        return CACHE[index];
    }

    static PcmBufferConfig stored(Object value) {
        return at(value instanceof Integer && (Integer) value >= 0 && (Integer) value < CACHE.length
                ? (Integer) value : DEFAULT_INDEX);
    }

    static PcmBufferConfig exact(int frames, int count) {
        for (PcmBufferConfig c : CACHE) {
            if (c.periodFrames == frames && c.periodCount == count) return c;
        }
        throw new IllegalArgumentException("unsupported native buffer");
    }

    public double ringMs() {
        return (periodFrames * periodCount) / 48.0;
    }

    public String label() { return periodFrames + "×" + periodCount; }
    public String choice() { return label() + (index == DEFAULT_INDEX ? "（默认）" : ""); }
}
