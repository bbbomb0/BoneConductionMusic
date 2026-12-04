package com.k80uu.boneconduction;

/** Private pipe protocol: mono S16 byte count and monotonic pipe-enqueue time. */
final class PcmPacket {
    static final int HEADER_BYTES = 16;
    static final int MAX_PAYLOAD_BYTES = 1920;
    private static final int MAGIC = 0x31504453; // "SDP1"

    static byte[] encode(byte[] samples, long capturedAt) {
        if (samples == null) throw new IllegalArgumentException("PCM packet");
        byte[] out = new byte[HEADER_BYTES + samples.length];
        encodeInto(samples, 0, samples.length, capturedAt, out);
        return out;
    }

    /** Zero-allocation packet encoder for the writer thread's reusable TX buffer. */
    static int encodeInto(byte[] samples, int offset, int length, long capturedAt, byte[] dst) {
        if (samples == null || dst == null
                || offset < 0 || length <= 0 || length > MAX_PAYLOAD_BYTES || (length & 1) != 0
                || offset + length > samples.length
                || capturedAt <= 0 || dst.length < HEADER_BYTES + length) {
            throw new IllegalArgumentException("PCM packet");
        }
        putIntLE(dst, 0, MAGIC);
        putIntLE(dst, 4, length);
        putLongLE(dst, 8, capturedAt);
        System.arraycopy(samples, offset, dst, HEADER_BYTES, length);
        return HEADER_BYTES + length;
    }

    private static void putIntLE(byte[] dst, int pos, int v) {
        dst[pos] = (byte) v;
        dst[pos + 1] = (byte) (v >>> 8);
        dst[pos + 2] = (byte) (v >>> 16);
        dst[pos + 3] = (byte) (v >>> 24);
    }

    private static void putLongLE(byte[] dst, int pos, long v) {
        dst[pos] = (byte) v;
        dst[pos + 1] = (byte) (v >>> 8);
        dst[pos + 2] = (byte) (v >>> 16);
        dst[pos + 3] = (byte) (v >>> 24);
        dst[pos + 4] = (byte) (v >>> 32);
        dst[pos + 5] = (byte) (v >>> 40);
        dst[pos + 6] = (byte) (v >>> 48);
        dst[pos + 7] = (byte) (v >>> 56);
    }

    private PcmPacket() {}
}
