package com.k80uu.boneconduction;

import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Capture -> bounded 40-ms processing queue -> mono DSP -> bounded pipe writer. */
final class PcmProcessingOutput implements CaptureOutput {
    private record Input(short[] samples,int peak,long queuedAt) {}
    private final CaptureOutput delegate;
    private final ArrayBlockingQueue<Input> queue=new ArrayBlockingQueue<>(2);
    private volatile boolean accepting;
    private volatile long capturedFrames;
    private final java.util.concurrent.atomic.AtomicLong droppedFrames=new java.util.concurrent.atomic.AtomicLong();
    private volatile String error;
    private Thread worker;
    PcmProcessingOutput(CaptureOutput delegate){this.delegate=delegate;}
    @Override public boolean start(){
        EngineDiagnostics.capture(0,0,0);
        if(!delegate.start())return false;
        accepting=true;
        worker=new Thread(this::loop,"pcm-processing");worker.setDaemon(true);worker.setPriority(Thread.MAX_PRIORITY);worker.start();
        return true;
    }
    @Override public void onChunk(short[] stereo,int count,int peak){
        if(count<0||count>stereo.length)throw new IllegalArgumentException("count");
        if(!accepting)return;
        // Capture is configured for <=960 stereo frames per read. Split callers explicitly.
        for(int offset=0;offset<count;offset+=1920){
            short[] copy=Arrays.copyOfRange(stereo,offset,Math.min(count,offset+1920));
            capturedFrames+=copy.length/2;
            Input block=new Input(copy,peak,System.nanoTime());
            if(!queue.offer(block)){
                Input old=queue.poll();if(old!=null)droppedFrames.addAndGet(old.samples.length/2);
                if(!queue.offer(block))droppedFrames.addAndGet(copy.length/2);
            }
        }
        EngineDiagnostics.capture(capturedFrames,droppedFrames.get(),queue.size()*960);
    }
    private void loop(){
        try{
            while(accepting&&delegate.isRunning()){
                Input next=queue.poll(100,TimeUnit.MILLISECONDS);if(next==null)continue;
                if(System.nanoTime()-next.queuedAt>TimeUnit.MILLISECONDS.toNanos(60)){droppedFrames.addAndGet(next.samples.length/2);continue;}
                if(accepting)delegate.onChunk(next.samples,next.samples.length,next.peak);
            }
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
        catch(RuntimeException failure){error="DSP processing failed: "+failure;}
        finally{accepting=false;delegate.stop();}
    }
    @Override public void stop(){
        accepting=false;queue.clear();Thread current=worker;
        // A capture-finally or processing-finally caller may already own native cleanup.
        // Interrupting that worker before delegate.stop() returns can abort its receipt wait.
        // The delegate serializes stop callers; finish that transaction before waking/joining.
        delegate.stop(); // independent native control FIRST; never under queue lock
        if(current!=null&&current!=Thread.currentThread()){
            current.interrupt();
            try{current.join(1200);}catch(InterruptedException e){Thread.currentThread().interrupt();}
            if(current.isAlive())error="DSP thread exit unconfirmed";
        }
    }
    @Override public boolean isRunning(){return accepting&&delegate.isRunning();}
    @Override public boolean isReleased(){return delegate.isReleased()&&(worker==null||!worker.isAlive());}
    @Override public boolean updateGain(int gain){return delegate.updateGain(gain);}
    @Override public boolean updateNativeBuffer(PcmBufferConfig config){return delegate.updateNativeBuffer(config);}
    @Override public double syncOffsetMs(){return delegate.syncOffsetMs();}
    @Override public int outputSessionId(){return delegate.outputSessionId();}
    @Override public String modeName(){return delegate.modeName();}
    @Override public String statusLine(){return delegate.statusLine()+"\n采集→处理丢弃 "+droppedFrames.get()+" 帧"+(error==null?"":"\n"+error);}
    @Override public String releaseStatus(){return delegate.releaseStatus();}
    long droppedFrames(){return droppedFrames.get();}
}
