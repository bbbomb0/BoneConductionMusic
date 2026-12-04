package com.k80uu.boneconduction;

import android.annotation.SuppressLint;
import android.os.Build;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * File-backed shared-memory SPSC ring buffer (shm-v2) with a generation-checked slot commit.
 * Layout: 32 fixed cache-line-aligned slots of 2048 bytes each (24-byte header + up to 1920-byte
 * mono S16 payload; 64 KiB total = 85.3 ms at 128-frame reads, >4x a 1024-frame REMOTE_SUBMIX burst).
 * The 8-byte sequence doorbell wakes the native reader; the slot generation prevents a stale
 * doorbell from silently reading a later reuse of the same ring slot.
 */
final class PcmShmRing implements Closeable {
    static final int MAGIC = 0x32534453; // "SDS2"
    static final int SLOTS = 32;
    static final int SLOT_MASK = SLOTS - 1;
    static final int SLOT_STRIDE = 2048; // 32 x 64B cache lines; zero inter-slot false sharing.
    static final int SLOT_HEADER_BYTES = 24;
    static final int MAX_PAYLOAD_BYTES = 1920;
    static final int TOTAL_BYTES = SLOTS * SLOT_STRIDE;

    private static final boolean ANDROID_RUNTIME = detectAndroidRuntime();

    private final File file;
    private final RandomAccessFile raf;
    private final MappedByteBuffer map;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicInteger inFlightWrites = new AtomicInteger(0);
    private long sequence;

    /** The API 33 release store publishes the completed mapped slot to the native acquire load. */
    @SuppressLint("NewApi")
    private static final class Api33ReleaseStore {
        private static final VarHandle LONG_VIEW =
                MethodHandles.byteBufferViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

        static void putLong(MappedByteBuffer buffer, int offset, long value) {
            LONG_VIEW.setRelease(buffer, offset, value);
        }

        static void fullFence() {
            VarHandle.fullFence();
        }
    }

    private static boolean detectAndroidRuntime() {
        String vm = System.getProperty("java.vm.name");
        if (vm != null && vm.toLowerCase(Locale.ROOT).contains("dalvik")) return true;
        String runtime = System.getProperty("java.runtime.name");
        return runtime != null && runtime.toLowerCase(Locale.ROOT).contains("android");
    }

    /** Enforces API 33+ release stores on Android (and mocked SDK_INT) while permitting host JVM tests (SDK_INT == 0). */
    static boolean isSupportedRuntime() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk > 0) return sdk >= 33;
        return !ANDROID_RUNTIME;
    }

    private static void requireReleaseStoreSupport() {
        if (!isSupportedRuntime()) {
            throw new IllegalStateException("shm-v2 requires API 33 release stores (sdk=" + Build.VERSION.SDK_INT + ")");
        }
    }

    PcmShmRing(File file) throws IOException {
        requireReleaseStoreSupport();
        this.file = file;
        this.raf = new RandomAccessFile(file, "rw");
        this.raf.setLength(TOTAL_BYTES);
        this.map = this.raf.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, TOTAL_BYTES);
        this.map.order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Writes one committed mono S16 payload and returns its 64-bit doorbell generation. */
    long writeSlot(byte[] samples, int offset, int length, long capturedAt) {
        if (samples == null || offset < 0 || length <= 0 || length > MAX_PAYLOAD_BYTES
                || (length & 1) != 0 || offset + length > samples.length || capturedAt <= 0) {
            throw new IllegalArgumentException("SHM slot payload");
        }
        inFlightWrites.incrementAndGet();
        try {
            if (closed.get()) throw new IllegalStateException("SHM ring closed");
            long seq = ++sequence;
            int base = ((int) seq & SLOT_MASK) * SLOT_STRIDE;
            putGeneration(base, ~seq); // Invalidate this slot before changing its payload.
            Api33ReleaseStore.fullFence(); // Keep subsequent header/payload writes after invalidation.
            map.putInt(base, MAGIC);
            map.putInt(base + 4, length);
            map.putLong(base + 16, capturedAt);
            map.position(base + SLOT_HEADER_BYTES);
            map.put(samples, offset, length);
            putGeneration(base, seq); // Publish only after the complete header and payload are visible.
            return seq;
        } finally {
            inFlightWrites.decrementAndGet();
        }
    }

    private void putGeneration(int slotBase, long generation) {
        requireReleaseStoreSupport();
        Api33ReleaseStore.putLong(map, slotBase + 8, generation);
    }

    File file() { return file; }

    @Override
    public void close() {
        close(true);
    }

    /**
     * Closes the backing descriptor and unlinks the file. Explicit ByteBuffer unmapping is performed
     * ONLY on non-Android host JVMs (so Windows allows immediate temp-file deletion in unit tests)
     * AND ONLY when the caller confirms the writer thread stopped with zero in-flight writes.
     * On Android/POSIX, unlink succeeds while mapped and skipping invokeCleaner eliminates any
     * use-after-unmap SIGSEGV risk if writer teardown timed out.
     */
    void close(boolean writerStopped) {
        if (!closed.compareAndSet(false, true)) return;
        if (writerStopped && !ANDROID_RUNTIME && inFlightWrites.get() == 0) {
            try {
                Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
                java.lang.reflect.Field unsafeField = unsafeClass.getDeclaredField("theUnsafe");
                unsafeField.setAccessible(true);
                Object unsafe = unsafeField.get(null);
                java.lang.reflect.Method cleaner =
                        unsafeClass.getMethod("invokeCleaner", java.nio.ByteBuffer.class);
                cleaner.invoke(unsafe, map);
            } catch (Throwable ignored) {
                // Best-effort for Windows host JVM tests only.
            }
        }
        try { raf.close(); } catch (IOException ignored) {}
        file.delete();
    }
}
