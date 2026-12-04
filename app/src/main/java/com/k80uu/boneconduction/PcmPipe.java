package com.k80uu.boneconduction;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Bounded audio queue: a blocked native pipe can never hold the capture/stop lock. */
final class PcmPipe {
    static final int RATE = 48000;
    static final int MAX_BLOCK_FRAMES = 960;
    static final int MAX_BLOCK_BYTES = MAX_BLOCK_FRAMES * 2;
    static final int MAX_QUEUE_FRAMES = 3840;
    static final long MAX_AGE_MS = 65;
    static final long WRITE_TIMEOUT_MS = 500;
    private static final long MAX_AGE_NANOS = TimeUnit.MILLISECONDS.toNanos(MAX_AGE_MS);
    private static final long WRITE_TIMEOUT_NANOS = TimeUnit.MILLISECONDS.toNanos(WRITE_TIMEOUT_MS);
    // Covers a full 80-ms queue of 128-frame capture blocks plus in-flight and burst headroom.
    private static final int POOL_CAPACITY = 48;

    private static final class Block {
        final byte[] bytes = new byte[MAX_BLOCK_BYTES];
        int length;
        long queuedAt;
    }

    private final ArrayDeque<Block> queue = new ArrayDeque<>(POOL_CAPACITY);
    private final ArrayDeque<Block> pool = new ArrayDeque<>(POOL_CAPACITY);
    private final Object queueLock = new Object();
    private int queuedFrames;
    private volatile int queuedFramesSnapshot;
    private final OutputStream stream;
    private final boolean framed;
    private final PcmShmRing shmRing;
    private final Thread writer;
    private volatile boolean accepting = true;
    private volatile String error;
    private final AtomicLong dropped = new AtomicLong();
    private volatile long bytesWritten;
    private volatile long acceptedFrames;
    private volatile long writingSince;
    private final AtomicLong droppedFrames = new AtomicLong();

    PcmPipe(OutputStream stream) {
        this(stream, false);
    }

    PcmPipe(OutputStream stream, boolean framed) {
        this(stream, framed, null);
    }

    PcmPipe(OutputStream stream, boolean framed, PcmShmRing shmRing) {
        this.stream = stream;
        this.framed = framed;
        this.shmRing = shmRing;
        for (int i = 0; i < POOL_CAPACITY; i++) pool.addLast(new Block());
        writer = new Thread(this::loop, "pcm-pipe-writer");
        writer.setDaemon(true);
        writer.setPriority(Thread.MAX_PRIORITY);
        writer.start();
    }

    void offer(byte[] data) {
        offer(data, data.length);
    }

    void offer(byte[] data, int length) {
        offer(data, length, System.nanoTime());
    }

    void offer(byte[] data, int length, long capturedAtNanos) {
        if (data == null || length < 0 || length > data.length || (length & 1) != 0)
            throw new IllegalArgumentException("whole S16 frames required");
        if (length == 0) return;
        long now = capturedAtNanos > 0 ? capturedAtNanos : System.nanoTime();
        synchronized (queueLock) {
            if (!healthy(now)) return;
            boolean wasEmpty = queue.isEmpty();
            long accepted = acceptedFrames;
            for (int offset = 0; offset < length; offset += MAX_BLOCK_BYTES) {
                int len = Math.min(MAX_BLOCK_BYTES, length - offset);
                int frames = len >>> 1;
                while (queuedFrames + frames > MAX_QUEUE_FRAMES) {
                    Block old = queue.removeFirst();
                    int oldFrames = old.length >>> 1;
                    queuedFrames -= oldFrames;
                    dropped.incrementAndGet();
                    droppedFrames.addAndGet(oldFrames);
                    recycleLocked(old);
                }
                Block slot = borrowLocked();
                if (slot == null) {
                    dropped.incrementAndGet();
                    droppedFrames.addAndGet(frames);
                    continue;
                }
                System.arraycopy(data, offset, slot.bytes, 0, len);
                slot.length = len;
                slot.queuedAt = now;
                queue.addLast(slot);
                queuedFrames += frames;
                accepted += frames;
            }
            acceptedFrames = accepted;
            queuedFramesSnapshot = queuedFrames;
            if (wasEmpty) queueLock.notify();
        }
    }

    private Block borrowLocked() {
        Block reused = pool.pollFirst();
        if (reused != null) return reused;
        // Keep capture bounded under unusually small AudioRecord reads or a slow native writer.
        Block old = queue.pollFirst();
        if (old == null) return null;
        int oldFrames = old.length >>> 1;
        queuedFrames -= oldFrames;
        dropped.incrementAndGet();
        droppedFrames.addAndGet(oldFrames);
        return old;
    }

    private void recycleLocked(Block block) {
        if (block != null && pool.size() < POOL_CAPACITY) pool.addLast(block);
    }

    private boolean healthy() {
        long started = writingSince;
        if (started == 0) return accepting;
        return healthy(System.nanoTime(), started);
    }

    private boolean healthy(long now) {
        long started = writingSince;
        if (started == 0) return accepting;
        return healthy(now, started);
    }

    private boolean healthy(long now, long started) {
        if (accepting && now - started > WRITE_TIMEOUT_NANOS) {
            error = "PCM pipe write exceeded 500 ms; native release required";
            accepting = false;
        }
        return accepting;
    }

    private void loop() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {
            // Host JVM unit tests have stubbed android.os.Process.
        }
        final boolean useShm = shmRing != null;
        final byte[] txBuf = useShm ? new byte[8]
                : (framed ? new byte[PcmPacket.HEADER_BYTES + MAX_BLOCK_BYTES] : null);
        // Zero-latency coalescing buffer for back-to-back burst blocks already in the queue
        // (e.g. 8x 128-frame reads delivered inside a 544 us REMOTE_SUBMIX burst -> 2 SHM doorbells).
        final byte[] coalesceBuf = useShm ? new byte[MAX_BLOCK_BYTES] : null;
        Block toRecycle = null;
        long totalWritten = 0;
        try {
            while (accepting) {
                Block next;
                int payloadLen;
                long payloadTs;
                byte[] payloadBytes;
                synchronized (queueLock) {
                    if (toRecycle != null) {
                        recycleLocked(toRecycle);
                        toRecycle = null;
                    }
                    while (queue.isEmpty() && accepting) queueLock.wait(100);
                    if (!accepting) break;
                    next = queue.removeFirst();
                    queuedFrames -= next.length >>> 1;
                    payloadBytes = next.bytes;
                    payloadLen = next.length;
                    payloadTs = next.queuedAt;
                    if (useShm && !queue.isEmpty()) {
                        Block peek = queue.peekFirst();
                        if (peek != null && payloadLen + peek.length <= MAX_BLOCK_BYTES) {
                            System.arraycopy(next.bytes, 0, coalesceBuf, 0, payloadLen);
                            recycleLocked(next);
                            next = null;
                            payloadBytes = coalesceBuf;
                            while (!queue.isEmpty()) {
                                Block more = queue.peekFirst();
                                if (more == null || payloadLen + more.length > MAX_BLOCK_BYTES) break;
                                queue.removeFirst();
                                queuedFrames -= more.length >>> 1;
                                System.arraycopy(more.bytes, 0, coalesceBuf, payloadLen, more.length);
                                payloadLen += more.length;
                                // Track freshest capture timestamp inside the merged burst so tail frames stay accurate.
                                if (more.queuedAt > payloadTs) payloadTs = more.queuedAt;
                                recycleLocked(more);
                            }
                        }
                    }
                    queuedFramesSnapshot = queuedFrames;
                }
                toRecycle = next;
                long now = System.nanoTime();
                if (now - payloadTs > MAX_AGE_NANOS) {
                    dropped.incrementAndGet();
                    droppedFrames.addAndGet(payloadLen >>> 1);
                    continue;
                }
                if (!accepting) break;
                writingSince = now;
                if (useShm) {
                    long seq = shmRing.writeSlot(payloadBytes, 0, payloadLen, payloadTs);
                    for (int i = 0; i < Long.BYTES; i++) txBuf[i] = (byte) (seq >>> (i * 8));
                    stream.write(txBuf, 0, Long.BYTES);
                } else if (framed) {
                    int packetLen = PcmPacket.encodeInto(payloadBytes, 0, payloadLen, payloadTs, txBuf);
                    stream.write(txBuf, 0, packetLen);
                } else {
                    stream.write(payloadBytes, 0, payloadLen);
                }
                stream.flush(); // Process pipes may buffer; publish each batch to the native reader.
                totalWritten += payloadLen;
                bytesWritten = totalWritten;
                writingSince = 0;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException failure) {
            if (accepting) error = failure.toString();
        } catch (IllegalStateException closedRing) {
            if (accepting) error = closedRing.toString();
        } finally {
            writingSince = 0;
            accepting = false;
            if (toRecycle != null) {
                synchronized (queueLock) {
                    recycleLocked(toRecycle);
                }
            }
        }
    }

    void cancel() {
        synchronized (queueLock) {
            accepting = false;
            while (!queue.isEmpty()) recycleLocked(queue.removeFirst());
            queuedFrames = 0;
            queuedFramesSnapshot = 0;
            queueLock.notifyAll();
        }
        writer.interrupt();
    }

    boolean finish(long timeoutMillis) {
        // Caller first stops the native reader through the independent control path.
        try { stream.close(); } catch (IOException ignored) {}
        try { writer.join(timeoutMillis); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        return !writer.isAlive();
    }

    String error() { healthy(); return error; }
    String errorFast() { return error; }
    long bytesWritten() { return bytesWritten; }
    long droppedChunks() { return dropped.get(); }
    long acceptedFrames() { return acceptedFrames; }
    long droppedFrames() { return droppedFrames.get(); }
    int queuedFrames() { return queuedFramesSnapshot; }
}
