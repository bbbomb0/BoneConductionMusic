package com.k80uu.boneconduction;
import org.junit.Test;import static org.junit.Assert.*;
import java.io.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;

public class PipelineFaultTest {
    @Test public void variableSizedOffersAreBoundedInFramesAndTimeoutIsVisible()throws Exception{
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        PcmPipe p=new PcmPipe(new OutputStream(){public void write(int b){entered.countDown();while(true){try{release.await();return;}catch(InterruptedException ignored){}}}public void close(){release.countDown();}});
        p.offer(new byte[1920]);assertTrue(entered.await(1,TimeUnit.SECONDS));
        for(int i=0;i<100;i++){p.offer(new byte[15360]);assertTrue(p.queuedFrames()<=3840);}
        assertTrue(p.droppedFrames()>0);Thread.sleep(520);assertTrue(p.error().contains("500 ms"));
        p.cancel();assertTrue(p.finish(1000));assertEquals(0,p.queuedFrames());
    }
    @Test public void processingBlockedDoesNotHoldStopAndQueueDropsOldData()throws Exception{
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);AtomicBoolean running=new AtomicBoolean();
        CaptureOutput delegate=new CaptureOutput(){
            public boolean start(){running.set(true);return true;}
            public void onChunk(short[] s,int n,int peak){entered.countDown();while(true){try{release.await();return;}catch(InterruptedException ignored){}}}
            public void stop(){running.set(false);release.countDown();}
            public boolean isRunning(){return running.get();}public int outputSessionId(){return 0;}
            public String modeName(){return "mock";}public String statusLine(){return "mock";}
        };
        PcmProcessingOutput p=new PcmProcessingOutput(delegate);assertTrue(p.start());
        p.onChunk(new short[1920],1920,0);assertTrue(entered.await(1,TimeUnit.SECONDS));
        for(int i=0;i<100;i++)p.onChunk(new short[1920],1920,0);
        assertTrue(p.droppedFrames()>0);long begin=System.nanoTime();p.stop();
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-begin)<1200);assertTrue(p.isReleased());
    }
    @Test public void simultaneousProducerAndStopDoNotResumeWrites()throws Exception{
        AtomicInteger writes=new AtomicInteger();PcmPipe p=new PcmPipe(new OutputStream(){public void write(int b){writes.incrementAndGet();}});
        Thread producer=new Thread(()->{for(int i=0;i<5000;i++)p.offer(new byte[128]);});producer.start();
        p.cancel();producer.join();assertTrue(p.finish(1000));int finalWrites=writes.get();p.offer(new byte[128]);Thread.sleep(10);assertEquals(finalWrites,writes.get());
    }
    @Test public void releaseRequiresProcessingThreadToExit()throws Exception{
        CountDownLatch entered=new CountDownLatch(1),unblock=new CountDownLatch(1);
        CaptureOutput delegate=new CaptureOutput(){public boolean start(){return true;}public void onChunk(short[]s,int n,int peak){entered.countDown();while(true){try{unblock.await();return;}catch(InterruptedException ignored){}}}public void stop(){}public boolean isRunning(){return true;}public int outputSessionId(){return 0;}public String modeName(){return "mock";}public String statusLine(){return "mock";}};
        PcmProcessingOutput p=new PcmProcessingOutput(delegate);p.start();p.onChunk(new short[2],2,0);assertTrue(entered.await(1,TimeUnit.SECONDS));
        p.stop();assertFalse(p.isReleased());unblock.countDown();for(int i=0;i<100&&!p.isReleased();i++)Thread.sleep(10);assertTrue(p.isReleased());
    }

    @Test public void inFlightNativeStopIsNotInterruptedByAnotherStop() throws Exception {
        CountDownLatch cleanupEntered=new CountDownLatch(1),receipt=new CountDownLatch(1);
        AtomicBoolean interrupted=new AtomicBoolean(),finished=new AtomicBoolean();
        CaptureOutput delegate=new CaptureOutput(){
            public boolean start(){return true;}
            public void onChunk(short[] s,int n,int peak){}
            public synchronized void stop(){
                if(finished.get())return;
                boolean initialInterrupt=Thread.interrupted();
                cleanupEntered.countDown();
                try{if(!receipt.await(2,TimeUnit.SECONDS))throw new AssertionError("receipt timeout");}
                catch(InterruptedException e){interrupted.set(true);}
                finally{finished.set(true);if(initialInterrupt)Thread.currentThread().interrupt();}
            }
            public boolean isRunning(){return false;}
            public boolean isReleased(){return finished.get()&&!interrupted.get();}
            public int outputSessionId(){return 0;}
            public String modeName(){return "receipt-fixture";}
            public String statusLine(){return isReleased()?"RELEASED":"RELEASE_UNCONFIRMED";}
        };
        PcmProcessingOutput p=new PcmProcessingOutput(delegate);assertTrue(p.start());
        assertTrue(cleanupEntered.await(1,TimeUnit.SECONDS));
        Thread caller=new Thread(p::stop,"external-stop");caller.start();
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(1);
        while(caller.isAlive()&&caller.getState()!=Thread.State.BLOCKED&&!interrupted.get()&&System.nanoTime()<deadline)Thread.yield();
        receipt.countDown();caller.join(3000);
        assertFalse("native release receipt wait was interrupted by a second stop",interrupted.get());
        assertFalse("stop caller did not finish",caller.isAlive());
        assertTrue("successful native release was incorrectly left unconfirmed",p.isReleased());
    }
}
