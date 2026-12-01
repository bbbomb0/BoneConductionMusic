package com.k80uu.boneconduction;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Bounded audio queue: a blocked native pipe can never hold the capture/stop lock. */
final class PcmPipe {
    static final int RATE=48000,MAX_BLOCK_FRAMES=960,MAX_QUEUE_FRAMES=3840;
    static final long MAX_AGE_MS=120,WRITE_TIMEOUT_MS=500;
    private record Block(byte[] bytes,long queuedAt) {}
    private final ArrayDeque<Block> queue = new ArrayDeque<>();
    private final Object queueLock=new Object();
    private int queuedFrames;
    private final OutputStream stream;
    private final boolean framed;
    private final Thread writer;
    private volatile boolean accepting = true;
    private volatile String error;
    private final java.util.concurrent.atomic.AtomicLong dropped=new java.util.concurrent.atomic.AtomicLong();
    private volatile long bytesWritten;
    private volatile long acceptedFrames,writingSince;
    private final java.util.concurrent.atomic.AtomicLong droppedFrames=new java.util.concurrent.atomic.AtomicLong();

    PcmPipe(OutputStream stream) {
        this(stream, false);
    }

    PcmPipe(OutputStream stream, boolean framed) {
        this.stream = stream;
        this.framed = framed;
        writer = new Thread(this::loop, "pcm-pipe-writer");
        writer.setDaemon(true);
        writer.start();
    }

    void offer(byte[] data) {
        if(data.length%2!=0)throw new IllegalArgumentException("whole S16 frames required");
        synchronized(queueLock){
            if(!healthy())return;
            for(int offset=0;offset<data.length;offset+=MAX_BLOCK_FRAMES*2){
                int end=Math.min(data.length,offset+MAX_BLOCK_FRAMES*2),frames=(end-offset)/2;
                while(queuedFrames+frames>MAX_QUEUE_FRAMES){
                    Block old=queue.removeFirst();queuedFrames-=old.bytes.length/2;
                    dropped.incrementAndGet();droppedFrames.addAndGet(old.bytes.length/2);
                }
                queue.addLast(new Block(Arrays.copyOfRange(data,offset,end),System.nanoTime()));
                queuedFrames+=frames;acceptedFrames+=frames;
            }
            queueLock.notifyAll();
        }
    }

    private boolean healthy(){
        // One volatile read: the writer can clear the field between a nonzero check and subtraction.
        long started=writingSince;
        if(accepting&&started!=0&&System.nanoTime()-started>TimeUnit.MILLISECONDS.toNanos(WRITE_TIMEOUT_MS)){
            error="PCM pipe write exceeded 500 ms; native release required";accepting=false;
        }
        return accepting;
    }

    private void loop() {
        try {
            while (accepting) {
                Block next;
                synchronized(queueLock){
                    while(queue.isEmpty()&&accepting)queueLock.wait(100);
                    if(!accepting)break;
                    next=queue.removeFirst();queuedFrames-=next.bytes.length/2;
                }
                if(System.nanoTime()-next.queuedAt>TimeUnit.MILLISECONDS.toNanos(MAX_AGE_MS)){
                    dropped.incrementAndGet();droppedFrames.addAndGet(next.bytes.length/2);continue;
                }
                if(!accepting)break;
                writingSince=System.nanoTime();
                stream.write(framed ? PcmPacket.encode(next.bytes,next.queuedAt) : next.bytes);
                stream.flush(); // Process pipes may buffer; publish each 20-ms block to the native reader.
                bytesWritten+=next.bytes.length;writingSince=0;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException failure) {
            if (accepting) error = failure.toString();
        } finally {
            writingSince=0;
            accepting = false;
        }
    }

    void cancel() {
        synchronized(queueLock){accepting=false;queue.clear();queuedFrames=0;queueLock.notifyAll();}
        writer.interrupt();
    }

    boolean finish(long timeoutMillis) {
        // Caller first stops the native reader through the independent control path.
        try { stream.close(); } catch (IOException ignored) { }
        try { writer.join(timeoutMillis); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        return !writer.isAlive();
    }

    String error() { healthy();return error; }
    long bytesWritten() { return bytesWritten; }
    long droppedChunks() { return dropped.get(); }
    long acceptedFrames(){return acceptedFrames;}
    long droppedFrames(){return droppedFrames.get();}
    int queuedFrames(){synchronized(queueLock){return queuedFrames;}}
}
