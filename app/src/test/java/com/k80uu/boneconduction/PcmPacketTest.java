package com.k80uu.boneconduction;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;
import static org.junit.Assert.*;

public class PcmPacketTest {
    @Test public void nativeHeaderMatchesAndPipeCountsOnlyAudioFrames() throws Exception {
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        PcmPipe pipe=new PcmPipe(output,true);
        byte[] samples=new byte[1024];samples[5]=97;
        long before=System.nanoTime();pipe.offer(samples);
        for(int i=0;i<100&&pipe.bytesWritten()!=1024;i++)Thread.sleep(10);
        assertEquals(1024,pipe.bytesWritten());pipe.cancel();assertTrue(pipe.finish(1000));
        byte[] actual=output.toByteArray();assertEquals(1040,actual.length);
        ByteBuffer packet=ByteBuffer.wrap(actual).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(0x31504453,packet.getInt());assertEquals(1024,packet.getInt());
        assertTrue(packet.getLong()>=before);byte[] audio=new byte[1024];packet.get(audio);
        assertArrayEquals(samples,audio);
    }
    @Test public void rejectsInvalidLengthsAndTimes() {
        for(int length:new int[]{0,1,1922}) {
            try{PcmPacket.encode(new byte[length],1);fail("invalid size");}catch(IllegalArgumentException expected){}
        }
        try{PcmPacket.encode(new byte[2],0);fail("invalid time");}catch(IllegalArgumentException expected){}
    }
}
