package com.k80uu.boneconduction;

/**
 * Quantities describe digital samples and successful API calls, never displacement or sound pressure.
 * Real-time audio threads only publish primitive volatile counters; immutable Snapshot objects are
 * materialized lazily on UI/export reader threads so zero heap allocations or locks occur on the
 * urgent capture thread.
 */
public final class EngineDiagnostics {
    public static final class Snapshot {
        public final long observedNanos, capturedFrames, processedFrames, submittedFrames, pipeFrames, nativeFrames, droppedFrames, clipped, oddShorts;
        public final int queuedFrames, processingQueueFrames;
        public final long processingDroppedFrames;
        public final long nativeObservedNanos, nativeRecoveredXruns;
        public final long nativeDiscardedFrames, nativeResyncs, nativeOverwrittenDoorbells;
        public final double inputRms, outputRms;
        public final String lifecycle;
        public final String nativeBufferStatus;
        public final String rtSched;
        private final double[] wave;

        Snapshot(long capture, PcmProcessor p, PcmPipe q, RouteEvidence route) {
            observedNanos = System.nanoTime();
            capturedFrames = lastCapture >= 0 ? lastCapture : capture;
            processedFrames = p.frames();
            processingDroppedFrames = lastProcessingDrops;
            processingQueueFrames = lastProcessingQueue;
            submittedFrames = q == null ? 0 : q.acceptedFrames();
            pipeFrames = q == null ? 0 : q.bytesWritten() / 2;
            nativeFrames = route.nativeFrames();
            droppedFrames = q == null ? 0 : q.droppedFrames();
            queuedFrames = q == null ? 0 : q.queuedFrames();
            nativeObservedNanos = route.nativeObservedNanos();
            nativeRecoveredXruns = route.nativeRecoveredXruns();
            nativeDiscardedFrames = route.nativeDiscardedFrames();
            nativeResyncs = route.nativeResyncs();
            nativeOverwrittenDoorbells = route.nativeOverwrittenDoorbells();
            nativeBufferStatus = route.bufferStatus();
            rtSched = route.rtSched();
            clipped = p.clipped();
            oddShorts = p.oddShorts();
            inputRms = p.inputRms();
            outputRms = p.outputRms();
            wave = p.waveform();
            lifecycle = route.state().name();
        }

        public double[] waveform() { return wave.clone(); }
    }

    private static final class Binding {
        final PcmProcessor processor;
        final PcmPipe pipe;
        final RouteEvidence route;

        Binding(PcmProcessor processor, PcmPipe pipe, RouteEvidence route) {
            this.processor = processor;
            this.pipe = pipe;
            this.route = route;
        }
    }

    private static volatile Binding activeBinding;
    private static volatile Snapshot latest;
    private static volatile long lastCapture = -1, lastProcessingDrops;
    private static volatile int lastProcessingQueue;
    private static volatile double lastHardwareF0Hz = -1.0;

    private EngineDiagnostics() {}

    /** Registers live RT sources so reader threads compute snapshots lazily (0 RT allocations). */
    static void bind(PcmProcessor processor, PcmPipe pipe, RouteEvidence route) {
        lastCapture = 0;
        lastProcessingDrops = 0;
        lastProcessingQueue = 0;
        activeBinding = new Binding(processor, pipe, route);
    }

    /** Freezes one final snapshot on session stop so diagnostics export retains end-of-run counts. */
    static void unbind() {
        Binding b = activeBinding;
        activeBinding = null;
        if (b != null) {
            double f0 = b.route.hardwareF0Hz();
            if (f0 > 0) lastHardwareF0Hz = f0;
            latest = new Snapshot(Math.max(0, lastCapture), b.processor, b.pipe, b.route);
        }
    }

    /** Legacy direct push retained for callers/tests; live PCM capture uses bind() + recordCapture(). */
    static void sample(long capture, PcmProcessor processor, PcmPipe pipe, RouteEvidence route) {
        latest = new Snapshot(capture, processor, pipe, route);
    }

    /** Single volatile primitive store safe to invoke from the urgent audio thread. */
    static void recordCapture(long frames) {
        lastCapture = frames;
    }

    static void capture(long frames, long drops, int queueFrames) {
        lastCapture = frames;
        lastProcessingDrops = drops;
        lastProcessingQueue = queueFrames;
    }

    /** Materializes a fresh snapshot on-demand while a session is bound, or returns the last frozen one. */
    public static Snapshot latest() {
        Binding b = activeBinding;
        if (b != null) {
            double f0 = b.route.hardwareF0Hz();
            if (f0 > 0) lastHardwareF0Hz = f0;
            Snapshot snap = new Snapshot(Math.max(0, lastCapture), b.processor, b.pipe, b.route);
            latest = snap;
            return snap;
        }
        return latest;
    }

    /** Lock-free cached buffer status without allocating a Snapshot. */
    public static String bufferStatus() {
        Binding b = activeBinding;
        if (b != null) return b.route.bufferStatus();
        Snapshot s = latest;
        return s == null ? "尚未确认本次缓冲" : s.nativeBufferStatus;
    }

    /** Hardware calibrated CS40L26 F0 reported by pcm_route.sh (-1.0 if unavailable). */
    public static double hardwareF0Hz() {
        Binding b = activeBinding;
        if (b != null) {
            double f0 = b.route.hardwareF0Hz();
            if (f0 > 0) {
                lastHardwareF0Hz = f0;
                return f0;
            }
        }
        return lastHardwareF0Hz;
    }

    public static String summary() {
        Snapshot s = latest();
        if (s == null) return "尚无本次 PCM 数字采样";
        Binding b = activeBinding;
        String extra = "";
        if (b != null) {
            long cushion = b.route.nativeCushionFrames();
            long bridges = b.route.nativeBridgePads();
            if (cushion >= 0) {
                extra += "\n原生突发缓冲垫 " + cushion + " 帧（"
                        + String.format(java.util.Locale.ROOT, "%.1f", cushion / 48.0)
                        + " ms）· 预防性静音桥接 " + bridges + " 次";
            }
            double f0 = b.route.hardwareF0Hz();
            if (f0 > 0) {
                extra += "\nCS40L26 校准 F0=" + String.format(java.util.Locale.ROOT, "%.2f", f0) + " Hz"
                        + (b.route.hardwareF0Raw().isEmpty() ? "" : " (" + b.route.hardwareF0Raw() + ")");
            }
            if (!b.route.irqAffinity().isEmpty()) {
                extra += "\n" + b.route.irqAffinity();
            }
        }
        return "采集 " + s.capturedFrames + " 帧 · 处理 " + s.processedFrames + " 帧\n提交队列 " + s.submittedFrames
                + " · 管道写入 " + s.pipeFrames + " · ALSA 成功调用 " + (s.nativeFrames < 0 ? "UNKNOWN" : s.nativeFrames)
                + "（native样本年龄 " + (s.nativeObservedNanos == 0 ? "UNKNOWN" : (System.nanoTime() - s.nativeObservedNanos) / 1_000_000 + " ms") + "）"
                + "\n库报告的欠载 " + (s.nativeRecoveredXruns < 0 ? "未提供" : s.nativeRecoveredXruns) + " 次（仅计写入遇到的 EPIPE，不代表全部硬件欠载）"
                + "\n过期音频清理 " + s.nativeResyncs + " 次 · 丢弃 " + s.nativeDiscardedFrames + " 帧 · 共享槽旧门铃 " + s.nativeOverwrittenDoorbells + " 次（独立于欠载计数）"
                + "\n原生输出缓冲：" + s.nativeBufferStatus + " · 调度 " + s.rtSched
                + extra
                + "\n队列 " + s.queuedFrames + " 帧 / " + String.format(java.util.Locale.ROOT, "%.1f", s.queuedFrames / 48.0)
                + " ms · 丢弃 " + s.droppedFrames + " 帧\n处理队列 ≤" + s.processingQueueFrames + " 帧 · 处理前丢弃 " + s.processingDroppedFrames
                + " 帧\n输入 stereo RMS（已处理块） " + s.inputRms + " · 最终 mono RMS " + s.outputRms
                + "\n硬限幅 " + s.clipped + " · 奇数尾采样丢弃 " + s.oddShorts
                + "\n" + s.lifecycle + " · 样本年龄 " + ((System.nanoTime() - s.observedNanos) / 1_000_000) + " ms\n"
                + RealtimeSpectrum.diagnostics() + "\n真实马达响应：未测量";
    }
}
