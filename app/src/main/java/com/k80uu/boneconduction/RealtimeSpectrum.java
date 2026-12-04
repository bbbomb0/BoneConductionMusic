package com.k80uu.boneconduction;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.locks.LockSupport;

/** SPSC latest-value visual branch. No audio locks, queries, FFT or waits on the producer. */
public final class RealtimeSpectrum implements AutoCloseable {
    public static final long STALE_NANOS = 250_000_000L;
    private static final long INTERVAL_NANOS = 33_333_333L;
    private static final int BLOCKS = 32, MASK = BLOCKS - 1;
    private static final int FLAG_RESET = 1;
    private static final AtomicInteger observers = new AtomicInteger();
    private static volatile boolean foreground;
    private static volatile RealtimeSpectrum active;

    public static void foreground(boolean visible) {
        foreground = visible;
        wakeActive();
    }

    /** Additive alias for gating visual FFT processing when UI enters/leaves foreground. */
    public static void setActive(boolean visible) {
        foreground(visible);
    }

    public static boolean foreground() { return foreground; }
    public static void observe() { observers.incrementAndGet(); wakeActive(); }

    public static void unobserve() {
        if (observers.updateAndGet(n -> Math.max(0, n - 1)) == 0) {
            RealtimeSpectrum s = active;
            if (s != null) s.latest = null;
        }
        wakeActive();
    }

    private static void wakeActive() {
        RealtimeSpectrum s = active;
        Thread t = s == null ? null : s.worker;
        if (t != null) LockSupport.unpark(t);
    }

    public static Frame latest() { RealtimeSpectrum s = active; return s == null ? null : s.latest; }
    public static boolean active() { return active != null; }

    public static String diagnostics() {
        RealtimeSpectrum s = active;
        if (s == null) return "数字频谱：未运行";
        return "数字频谱：DSP/增益/限幅后、管道队列前 · 2048 Hann / 32 bands / ≤30Hz"
                + "\n窗口 " + s.computed + " · 平均 FFT " + (s.computed == 0 ? 0 : s.computeNanos / s.computed / 1000)
                + " µs · 最大 " + s.maxComputeNanos / 1000 + " µs · 取样支路跳过 " + s.droppedBlocks
                + " 块 · 输入槽≤32块，环形窗8192帧（溢出只丢旧视觉块）";
    }

    public static final class Frame {
        public final long observedNanos, sequence;
        private final float[] bands;

        Frame(long time, long sequence, float[] values) {
            observedNanos = time;
            this.sequence = sequence;
            bands = values.clone();
        }

        public float band(int index) { return bands[index]; }
        public boolean fresh(long now) { return now >= observedNanos && now - observedNanos <= STALE_NANOS; }
    }

    // Fixed slots make the visual branch independent of reusable audio-thread buffers.
    private static final int MAX_INPUT_BYTES = 1920;
    private final byte[][] input = new byte[BLOCKS][MAX_INPUT_BYTES];
    private final AtomicIntegerArray lengths = new AtomicIntegerArray(BLOCKS);
    private final AtomicIntegerArray flags = new AtomicIntegerArray(BLOCKS);
    private final AtomicLongArray stamp = new AtomicLongArray(BLOCKS), times = new AtomicLongArray(BLOCKS);
    private final byte[] drainBuffer = new byte[MAX_INPUT_BYTES];
    private volatile long written;
    private long consumed;
    private final double[] ring = new double[8192];
    private final AtomicLong version = new AtomicLong();
    private long frames, observedNanos;
    private volatile boolean closed;
    private volatile Frame latest;
    private volatile long computed, computeNanos, maxComputeNanos, droppedBlocks;
    private Thread worker;
    private int pendingByte = -1;

    public void start() {
        try {
            active = this;
            worker = new Thread(this::loop, "digital-spectrum");
            worker.setDaemon(true);
            worker.setPriority(Thread.MIN_PRIORITY);
            worker.start();
        } catch (RuntimeException failure) {
            closed = true;
            if (active == this) active = null;
        }
    }

    /** AFTER pipe.offer: bounded copy to preallocated visual storage, no allocation or thread wake. */
    public void offer(byte[] mono) {
        offer(mono, mono == null ? 0 : mono.length);
    }

    public void offer(byte[] mono, int length) {
        if (closed || !foreground || observers.get() == 0 || mono == null || length <= 0 || length > mono.length) return;
        offer(mono, length, System.nanoTime());
    }

    void offer(byte[] mono, int length, long nowNanos) {
        if (closed || !foreground || observers.get() == 0 || mono == null || length <= 0 || length > mono.length) return;
        int sourceOffset = 0;
        int slotFlags = 0;
        if (length > MAX_INPUT_BYTES) {
            // Keep S16 sample boundary aligned, discard any trailing odd byte, and reset the
            // consumer window so skipped prefix bytes can never leave pendingByte misaligned (D-11).
            sourceOffset = length - MAX_INPUT_BYTES;
            if ((sourceOffset & 1) != 0) sourceOffset++;
            length = (length - sourceOffset) & ~1;
            if (length <= 0) return;
            slotFlags = FLAG_RESET;
        }
        long n = written;
        int index = (int) (n & MASK);
        stamp.set(index, -(n + 1)); // Invalidate the slot before copying into it.
        System.arraycopy(mono, sourceOffset, input[index], 0, length);
        lengths.lazySet(index, length);
        flags.lazySet(index, slotFlags);
        times.lazySet(index, nowNanos);
        stamp.set(index, n + 1); // Release-publishes slot payload + metadata.
        written = n + 1;
    }

    private void append(byte[] mono, int length, long time, boolean resetWindow) {
        version.incrementAndGet();
        if (resetWindow || observedNanos == 0 || time - observedNanos > 100_000_000L) {
            frames = 0;
            pendingByte = -1;
        }
        long end = frames;
        int offset = 0;
        if (pendingByte >= 0 && length > 0) {
            ring[(int) (end++ & 8191)] = (short) (pendingByte | (mono[0] << 8)) / 32768.0;
            offset = 1;
            pendingByte = -1;
        }
        for (; offset + 1 < length; offset += 2) {
            ring[(int) (end++ & 8191)] = (short) ((mono[offset] & 255) | (mono[offset + 1] << 8)) / 32768.0;
        }
        if (offset < length) pendingByte = mono[offset] & 255;
        frames = end;
        observedNanos = time;
        version.incrementAndGet();
    }

    // One bounded drain per visual tick; overflow discards history and resets the FFT window.
    void drainLatest() {
        long end = written, first = Math.max(consumed, end - BLOCKS);
        if (first > consumed) {
            droppedBlocks += first - consumed;
            frames = 0;
            pendingByte = -1;
        }
        for (long n = first; n < end; n++) {
            int i = (int) (n & MASK);
            long expected = n + 1;
            if (stamp.get(i) != expected) {
                droppedBlocks++;
                frames = 0;
                pendingByte = -1;
                continue;
            }
            int length = lengths.get(i);
            int slotFlags = flags.get(i);
            long time = times.get(i);
            if (length <= 0 || length > MAX_INPUT_BYTES) {
                droppedBlocks++;
                frames = 0;
                pendingByte = -1;
                continue;
            }
            System.arraycopy(input[i], 0, drainBuffer, 0, length);
            if (stamp.get(i) == expected) {
                if ((slotFlags & FLAG_RESET) != 0) droppedBlocks++;
                append(drainBuffer, length, time, (slotFlags & FLAG_RESET) != 0);
            } else {
                droppedBlocks++;
                frames = 0;
                pendingByte = -1;
            }
        }
        consumed = end;
    }

    long copyLatest(double[] target) {
        long v = version.get(), end = frames;
        if ((v & 1) != 0 || end < target.length) return 0;
        for (int i = 0; i < target.length; i++) target[i] = ring[(int) ((end - target.length + i) & 8191)];
        return version.compareAndSet(v, v) ? end : 0;
    }

    private void loop() {
        SpectrumAnalyzer analyzer = new SpectrumAnalyzer();
        double[] samples = new double[SpectrumAnalyzer.SIZE];
        float[] bands = new float[SpectrumAnalyzer.BANDS];
        long lastVersion = -1, lastAttempt = 0;
        while (!closed) {
            if (!foreground || observers.get() == 0) {
                consumed = written;
                frames = 0;
                pendingByte = -1;
                latest = null;
                LockSupport.park();
                continue;
            }
            long now = System.nanoTime();
            if (now - lastAttempt >= INTERVAL_NANOS) {
                lastAttempt = now;
                drainLatest();
                long v = version.get(), time = observedNanos;
                if (v != lastVersion && now - time <= STALE_NANOS) {
                    long copied = copyLatest(samples);
                    if (copied > 0) {
                        long began = System.nanoTime();
                        analyzer.analyze(samples, bands);
                        long took = System.nanoTime() - began;
                        computeNanos += took;
                        maxComputeNanos = Math.max(maxComputeNanos, took);
                        computed++;
                        if (!closed) latest = new Frame(time, copied, bands);
                        lastVersion = v;
                    }
                }
            }
            LockSupport.parkNanos(Math.max(1_000_000L, INTERVAL_NANOS - (System.nanoTime() - lastAttempt)));
        }
    }

    @Override
    public void close() {
        closed = true;
        latest = null;
        for (int i = 0; i < BLOCKS; i++) stamp.set(i, 0);
        if (active == this) active = null;
        Thread t = worker;
        if (t != null) {
            t.interrupt();
            LockSupport.unpark(t);
        }
    }
}
