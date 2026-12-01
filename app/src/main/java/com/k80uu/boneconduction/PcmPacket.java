package com.k80uu.boneconduction;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Private pipe protocol: mono S16 byte count and monotonic pipe-enqueue time. */
final class PcmPacket {
    static byte[] encode(byte[] samples, long capturedAt) {
        if (samples.length == 0 || samples.length > 1920 || samples.length % 2 != 0 || capturedAt <= 0)
            throw new IllegalArgumentException("PCM packet");
        return ByteBuffer.allocate(16 + samples.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x31504453).putInt(samples.length).putLong(capturedAt).put(samples).array();
    }
    private PcmPacket() {}
}
