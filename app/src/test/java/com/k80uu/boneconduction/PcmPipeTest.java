package com.k80uu.boneconduction;

import org.junit.Test;
import java.io.IOException;
import java.io.OutputStream;
import java.io.BufferedOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class PcmPipeTest {
    @Test public void blockedPipeDoesNotBlockCaptureOrCancel() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        OutputStream blocked = new OutputStream() {
            @Override public void write(int b) throws IOException {
                entered.countDown();
                for (;;) {
                    try { released.await(); break; }
                    catch (InterruptedException ignored) { /* emulate a native blocking write */ }
                }
            }
            @Override public void close() { released.countDown(); }
        };
        PcmPipe pipe = new PcmPipe(blocked);
        pipe.offer(new byte[64]);
        assertTrue(entered.await(1, TimeUnit.SECONDS));
        long before = System.nanoTime();
        for (int i = 0; i < 1000; i++) pipe.offer(new byte[64]);
        pipe.cancel();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before) < 500);
        assertTrue(pipe.droppedChunks() > 0);
        assertTrue(pipe.finish(1000));
    }

    @Test public void failedPipeReportsError() throws Exception {
        PcmPipe pipe = new PcmPipe(new OutputStream() {
            @Override public void write(int b) throws IOException { throw new IOException("injected"); }
        });
        pipe.offer(new byte[2]);
        for (int i = 0; i < 100 && pipe.error() == null; i++) Thread.sleep(10);
        assertTrue(pipe.error().contains("injected"));
        pipe.cancel();
        assertTrue(pipe.finish(1000));
    }
    @Test public void eachAudioBlockReachesBufferedProcessPipeBeforeBufferFills() throws Exception {
        CountDownLatch written=new CountDownLatch(1);
        PcmPipe pipe=new PcmPipe(new BufferedOutputStream(new OutputStream(){
            public void write(int b){written.countDown();}
        },8192));
        pipe.offer(new byte[1920]);
        assertTrue("native reader must receive the first audio block",written.await(1,TimeUnit.SECONDS));
        assertNull(pipe.error());pipe.cancel();assertTrue(pipe.finish(1000));
    }
    @Test public void completedFastWritesDoNotCreateFalseTimeouts() throws Exception {
        PcmPipe pipe=new PcmPipe(new OutputStream(){public void write(int b){} public void write(byte[] b){}});
        for(int i=0;i<250000;i++){pipe.offer(new byte[2]);assertNull(pipe.error());}
        pipe.cancel();assertTrue(pipe.finish(1000));
    }
}
