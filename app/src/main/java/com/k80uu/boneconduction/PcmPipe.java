package com.k80uu.boneconduction;

import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Bounded audio queue: a blocked native pipe can never hold the capture/stop lock. */
final class PcmPipe {
    private final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(4);
    private final OutputStream stream;
    private final Thread writer;
    private volatile boolean accepting = true;
    private volatile String error;
    private volatile long dropped;
    private volatile long bytesWritten;

    PcmPipe(OutputStream stream) {
        this.stream = stream;
        writer = new Thread(this::loop, "pcm-pipe-writer");
        writer.setDaemon(true);
        writer.start();
    }

    void offer(byte[] data) {
        if (!accepting) return;
        if (!queue.offer(data)) {
            queue.poll();
            dropped++;
            queue.offer(data);
        }
    }

    private void loop() {
        try {
            while (accepting) {
                byte[] data = queue.poll(100, TimeUnit.MILLISECONDS);
                if (data != null && accepting) { stream.write(data); bytesWritten += data.length; }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException failure) {
            if (accepting) error = failure.toString();
        } finally {
            accepting = false;
        }
    }

    void cancel() {
        accepting = false;
        queue.clear();
        writer.interrupt();
    }

    boolean finish(long timeoutMillis) {
        // Caller first stops the native reader through the independent control path.
        try { stream.close(); } catch (IOException ignored) { }
        try { writer.join(timeoutMillis); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        return !writer.isAlive();
    }

    String error() { return error; }
    long bytesWritten() { return bytesWritten; }
    long droppedChunks() { return dropped; }
}
