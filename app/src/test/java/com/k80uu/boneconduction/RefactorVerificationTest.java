package com.k80uu.boneconduction;

import org.junit.Test;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class RefactorVerificationTest {

    @Test
    public void encodeIntoMatchesEncodeByteForByte() {
        byte[] payload = new byte[1024];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i * 31 + 7);
        long ts = 1234567890123L;
        byte[] legacy = PcmPacket.encode(payload, ts);
        byte[] reusable = new byte[PcmPacket.HEADER_BYTES + PcmPacket.MAX_PAYLOAD_BYTES];
        int written = PcmPacket.encodeInto(payload, 0, payload.length, ts, reusable);
        assertEquals(legacy.length, written);
        assertArrayEquals(legacy, Arrays.copyOf(reusable, written));
    }

    @Test
    public void pooledFramedPipeWritesValidPackets() throws Exception {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        CountDownLatch received = new CountDownLatch(1);
        PcmPipe pipe = new PcmPipe(new java.io.OutputStream() {
            @Override public void write(int b) { sink.write(b); }
            @Override public void write(byte[] b, int off, int len) {
                sink.write(b, off, len);
                if (sink.size() >= PcmPacket.HEADER_BYTES + 256) received.countDown();
            }
        }, true);
        byte[] chunk = new byte[256];
        for (int i = 0; i < chunk.length; i++) chunk[i] = (byte) (i & 0xFF);
        pipe.offer(chunk);
        assertTrue("framed packet should reach output stream", received.await(1, TimeUnit.SECONDS));
        pipe.cancel();
        assertTrue(pipe.finish(1000));
        byte[] raw = sink.toByteArray();
        assertEquals(PcmPacket.HEADER_BYTES + 256, raw.length);
        // Little-endian magic 0x31504453 ("SDP1")
        assertEquals((byte) 0x53, raw[0]);
        assertEquals((byte) 0x44, raw[1]);
        assertEquals((byte) 0x50, raw[2]);
        assertEquals((byte) 0x31, raw[3]);
    }

    @Test
    public void processingPoolSurvivesSustainedThroughputWithoutBlocking() throws Exception {
        AtomicInteger processedChunks = new AtomicInteger();
        CaptureOutput delegate = new CaptureOutput() {
            @Override public boolean start() { return true; }
            @Override public void onChunk(short[] s, int n, int peak) { processedChunks.incrementAndGet(); }
            @Override public void stop() {}
            @Override public boolean isRunning() { return true; }
            @Override public int outputSessionId() { return 0; }
            @Override public String modeName() { return "pool-test"; }
            @Override public String statusLine() { return "ok"; }
        };
        PcmProcessingOutput out = new PcmProcessingOutput(delegate);
        assertTrue(out.start());
        short[] frame = new short[1024];
        for (int i = 0; i < 500; i++) {
            out.onChunk(frame, frame.length, 1000);
        }
        out.stop();
        assertTrue(out.isReleased());
        assertTrue("at least one chunk processed or accounted as dropped",
                processedChunks.get() > 0 || out.droppedFrames() > 0);
    }

    @Test
    public void bufferConfigCacheAndRingMsAreExact() {
        assertSame(PcmBufferConfig.at(0), PcmBufferConfig.at(0));
        assertEquals(256.0 / 48.0, PcmBufferConfig.at(0).ringMs(), 1e-6);
        assertEquals(512.0 / 48.0, PcmBufferConfig.at(PcmBufferConfig.DEFAULT_INDEX).ringMs(), 1e-6);
    }

    @Test
    public void shmRingWritesValidMagicLengthAndPayload() throws Exception {
        assertTrue("shm-v2 requires >=32 slots for 1024fr burst headroom", PcmShmRing.SLOTS >= 32);
        java.io.File tmp = java.io.File.createTempFile("soundengine-shm-test", ".bin");
        byte[] payload = new byte[512];
        byte[] readBuf = new byte[PcmShmRing.SLOT_HEADER_BYTES + payload.length];
        try (PcmShmRing ring = new PcmShmRing(tmp);
             java.io.RandomAccessFile reader = new java.io.RandomAccessFile(tmp, "r")) {
            assertTrue(tmp.length() >= PcmShmRing.TOTAL_BYTES);
            for (int iter = 1; iter <= PcmShmRing.SLOTS * 3 + 5; iter++) {
                for (int i = 0; i < payload.length; i++) payload[i] = (byte) ((i * 17 + iter) ^ 0x5A);
                long ts = 987654321L + iter * 2_666_666L;
                long seq = ring.writeSlot(payload, 0, payload.length, ts);
                assertEquals(iter, seq);
                int slotIdx = (int) (seq & (PcmShmRing.SLOTS - 1));
                reader.seek((long) slotIdx * PcmShmRing.SLOT_STRIDE);
                reader.readFully(readBuf);
                java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(readBuf).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                assertEquals(PcmShmRing.MAGIC, bb.getInt(0));
                assertEquals(payload.length, bb.getInt(4));
                assertEquals(seq, bb.getLong(8));
                assertEquals(ts, bb.getLong(16));
                assertArrayEquals(payload, Arrays.copyOfRange(readBuf, PcmShmRing.SLOT_HEADER_BYTES, readBuf.length));
            }
            assertThrows(IllegalArgumentException.class, () -> ring.writeSlot(new byte[3], 0, 3, 1L));
            assertThrows(IllegalArgumentException.class, () -> ring.writeSlot(payload, 0, payload.length, 0L));
        }
        assertFalse(tmp.exists());
    }

    @Test
    public void shmRingCloseWithoutWriterStopRejectsSubsequentWritesSafely() throws Exception {
        java.io.File tmp = java.io.File.createTempFile("soundengine-shm-close", ".bin");
        PcmShmRing ring = new PcmShmRing(tmp);
        try {
            assertEquals(1L, ring.writeSlot(new byte[64], 0, 64, 12345L));
            ring.close(false);
            assertThrows(IllegalStateException.class, () -> ring.writeSlot(new byte[64], 0, 64, 12346L));
        } finally {
            tmp.delete();
            tmp.deleteOnExit();
        }
    }

    @Test
    public void engineDiagnosticsLazySnapshotAndHardwareF0Binding() {
        PcmProcessor proc = new PcmProcessor(48000);
        RouteEvidence route = new RouteEvidence("diag-owner");
        route.starting();
        route.ready();
        route.accept("PCM_HW_F0 raw=00208000 hz=130.000");
        EngineDiagnostics.bind(proc, null, route);
        try {
            EngineDiagnostics.recordCapture(2048L);
            assertEquals(130.0, EngineDiagnostics.hardwareF0Hz(), 1e-4);
            EngineDiagnostics.Snapshot snap = EngineDiagnostics.latest();
            assertNotNull(snap);
            assertEquals(2048L, snap.capturedFrames);
        } finally {
            EngineDiagnostics.unbind();
        }
    }

    @Test
    public void softClipCeilingGuardEliminatesHardClippingAtHighInput() {
        short[] loud = PcmProcessorTest.tone(4800, 220, 30000);
        DspParameters clean = new DspParameters.Builder()
                .gain(50)
                .highPass(true, 45.0, 1).lowMix(0.15)
                .compressor(true, -10.0, 2.5, 3.0, 80.0)
                .softClip(true, 0.72)
                .build();
        PcmProcessor dsp = new PcmProcessor(48000);
        byte[] out = dsp.process(loud, loud.length, clean);
        assertEquals("soft-knee ceiling guard must eliminate ±8192 hard clipping", 0L, dsp.clipped());
        assertTrue("output must remain strong and audible", PcmProcessorTest.peak(out) > 7000);
        assertTrue("output must stay strictly within ±8192", PcmProcessorTest.peak(out) <= 8192);
    }

    @Test
    public void shmPipeSendsEightByteDoorbellAndWritesValidSlot() throws Exception {
        java.io.File tmp = java.io.File.createTempFile("soundengine-shm-pipe", ".bin");
        ByteArrayOutputStream doorbells = new ByteArrayOutputStream();
        CountDownLatch got = new CountDownLatch(1);
        try (PcmShmRing ring = new PcmShmRing(tmp)) {
            PcmPipe pipe = new PcmPipe(new java.io.OutputStream() {
                @Override public void write(int b) { doorbells.write(b); }
                @Override public void write(byte[] b, int off, int len) {
                    doorbells.write(b, off, len);
                    if (doorbells.size() >= 8) got.countDown();
                }
            }, true, ring);
            byte[] payload = new byte[512];
            pipe.offer(payload);
            assertTrue("8-byte doorbell should arrive", got.await(1, TimeUnit.SECONDS));
            pipe.cancel();
            assertTrue(pipe.finish(1000));
            assertEquals(8, doorbells.size());
            long seqVal = java.nio.ByteBuffer.wrap(doorbells.toByteArray()).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(0);
            assertEquals(1L, seqVal);
            assertEquals(512L, pipe.bytesWritten());
        }
    }
}
