package com.k80uu.boneconduction;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Capture -> bounded 40-ms zero-alloc processing queue -> mono DSP -> bounded pipe writer. */
final class PcmProcessingOutput implements CaptureOutput {
    private static final int MAX_CHUNK_SHORTS = 1920;
    private static final int QUEUE_CAPACITY = 2;
    private static final int POOL_CAPACITY = QUEUE_CAPACITY + 2;
    private static final long MAX_AGE_NANOS = TimeUnit.MILLISECONDS.toNanos(60);

    private static final class Slot {
        final short[] samples = new short[MAX_CHUNK_SHORTS];
        int length;
        int peak;
        long queuedAt;
    }

    private final CaptureOutput delegate;
    private final ArrayBlockingQueue<Slot> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final ArrayBlockingQueue<Slot> freePool = new ArrayBlockingQueue<>(POOL_CAPACITY);
    private volatile boolean accepting;
    private volatile long capturedFrames;
    private final AtomicLong droppedFrames = new AtomicLong();
    private volatile String error;
    private Thread worker;

    PcmProcessingOutput(CaptureOutput delegate) {
        this.delegate = delegate;
        for (int i = 0; i < POOL_CAPACITY; i++) freePool.offer(new Slot());
    }

    @Override
    public boolean start() {
        EngineDiagnostics.capture(0, 0, 0);
        if (!delegate.start()) return false;
        accepting = true;
        worker = new Thread(this::loop, "pcm-processing");
        worker.setDaemon(true);
        worker.setPriority(Thread.MAX_PRIORITY);
        worker.start();
        return true;
    }

    @Override
    public void onChunk(short[] stereo, int count, int peak) {
        if (count < 0 || count > stereo.length) throw new IllegalArgumentException("count");
        if (!accepting) return;
        // Capture is configured for <=960 stereo frames per read. Split callers explicitly.
        long now = System.nanoTime();
        for (int offset = 0; offset < count; offset += MAX_CHUNK_SHORTS) {
            int len = Math.min(MAX_CHUNK_SHORTS, count - offset);
            capturedFrames += len >>> 1;
            Slot slot = borrowSlot();
            System.arraycopy(stereo, offset, slot.samples, 0, len);
            slot.length = len;
            slot.peak = peak;
            slot.queuedAt = now;
            if (!queue.offer(slot)) {
                Slot old = queue.poll();
                if (old != null) {
                    droppedFrames.addAndGet(old.length >>> 1);
                    recycleSlot(old);
                }
                if (!queue.offer(slot)) {
                    droppedFrames.addAndGet(len >>> 1);
                    recycleSlot(slot);
                }
            }
        }
        EngineDiagnostics.capture(capturedFrames, droppedFrames.get(), queue.size() * 960);
    }

    private Slot borrowSlot() {
        Slot reused = freePool.poll();
        return reused != null ? reused : new Slot();
    }

    private void recycleSlot(Slot slot) {
        freePool.offer(slot);
    }

    private void loop() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        } catch (Throwable ignored) {
            // Host JVM unit tests have stubbed android.os.Process.
        }
        try {
            while (accepting && delegate.isRunning()) {
                Slot next = queue.poll(100, TimeUnit.MILLISECONDS);
                if (next == null) continue;
                try {
                    if (System.nanoTime() - next.queuedAt > MAX_AGE_NANOS) {
                        droppedFrames.addAndGet(next.length >>> 1);
                        continue;
                    }
                    if (accepting) delegate.onChunk(next.samples, next.length, next.peak);
                } finally {
                    recycleSlot(next);
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            error = "DSP processing failed: " + failure;
        } finally {
            accepting = false;
            delegate.stop();
        }
    }

    @Override
    public void stop() {
        accepting = false;
        Slot drained;
        while ((drained = queue.poll()) != null) recycleSlot(drained);
        Thread current = worker;
        // A capture-finally or processing-finally caller may already own native cleanup.
        // Interrupting that worker before delegate.stop() returns can abort its receipt wait.
        // The delegate serializes stop callers; finish that transaction before waking/joining.
        delegate.stop(); // independent native control FIRST; never under queue lock
        if (current != null && current != Thread.currentThread()) {
            current.interrupt();
            try { current.join(1200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            if (current.isAlive()) error = "DSP thread exit unconfirmed";
        }
    }

    @Override public boolean isRunning() { return accepting && delegate.isRunning(); }
    @Override public boolean isReleased() { return delegate.isReleased() && (worker == null || !worker.isAlive()); }
    @Override public boolean updateGain(int gain) { return delegate.updateGain(gain); }
    @Override public boolean updateNativeBuffer(PcmBufferConfig config) { return delegate.updateNativeBuffer(config); }
    @Override public double syncOffsetMs() { return delegate.syncOffsetMs(); }
    @Override public int outputSessionId() { return delegate.outputSessionId(); }
    @Override public String modeName() { return delegate.modeName(); }
    @Override public String statusLine() { return delegate.statusLine() + "\n采集→处理丢弃 " + droppedFrames.get() + " 帧" + (error == null ? "" : "\n" + error); }
    @Override public String releaseStatus() { return delegate.releaseStatus(); }
    long droppedFrames() { return droppedFrames.get(); }
}
