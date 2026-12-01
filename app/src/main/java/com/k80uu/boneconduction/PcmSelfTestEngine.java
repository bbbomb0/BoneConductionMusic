package com.k80uu.boneconduction;

import android.content.Context;
import android.os.Process;

public final class PcmSelfTestEngine {
    private static final int RATE = 48000;
    private static final int FRAMES_PER_CHUNK = 960;
    private static final int TEST_FRAMES = RATE * 2;
    private static final int TONE_AMPLITUDE = 655;

    private final Context context;
    private final int gainPercent;
    private volatile boolean running;
    private volatile String result = "等待测试";
    private volatile PcmRouteSink sink;
    private volatile Thread thread;

    public PcmSelfTestEngine(Context context, int gainPercent) {
        this.context = context.getApplicationContext();
        this.gainPercent = Math.max(10, Math.min(200, gainPercent));
    }

    public synchronized boolean start() {
        if (running) return true;
        running = true;
        result = "正在初始化 0916C PCM 路由…";
        thread = new Thread(this::runTest, "k80u-pcm-self-test");
        thread.start();
        return true;
    }

    private void runTest() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        PcmRouteSink active = new PcmRouteSink(context, gainPercent);
        sink = active;
        try {
            if (!active.start()) {
                result = "PCM 自检启动失败\n" + active.statusLine();
                return;
            }
            result = "正在输出 2.5 kHz 低电平 PCM · ±655/32767 基准振幅";
            short[] stereo = new short[FRAMES_PER_CHUNK * 2];
            double phase = 0.0;
            double step = Math.PI * 2.0 * 2500.0 / RATE;
            for (int offset = 0; running && offset < TEST_FRAMES; offset += FRAMES_PER_CHUNK) {
                int count = Math.min(FRAMES_PER_CHUNK, TEST_FRAMES - offset);
                for (int i = 0; i < count; i++) {
                    int frame = offset + i;
                    boolean activePulse = frame % (RATE / 2) < (RATE / 4);
                    short sample = activePulse ? (short) Math.round(Math.sin(phase) * TONE_AMPLITUDE) : 0;
                    stereo[i * 2] = sample;
                    stereo[i * 2 + 1] = sample;
                    phase += step;
                    if (phase >= Math.PI * 2.0) phase -= Math.PI * 2.0;
                }
                active.onChunk(stereo, count * 2, TONE_AMPLITUDE);
                Thread.sleep(20); // Bounded asynchronous pipe is paced in real time.
            }
            if (running) result = "低电平 PCM 自检完成 · 请确认机身反馈\n" + active.statusLine();
            else result = "PCM 自检已停止";
        } catch (Throwable failure) {
            result = "PCM 自检失败：" + failure.getClass().getSimpleName() + " · " + failure.getMessage();
        } finally {
            active.stop();
            result += active.isReleased() ? "\n" + active.releaseStatus() : "\n路由释放未确认\n" + active.statusLine();
            sink = null;
            running = false;
        }
    }

    public boolean isRunning() {
        return running;
    }

    public String result() {
        return result;
    }

    public synchronized void stop() {
        running = false;
        PcmRouteSink activeSink = sink;
        if (activeSink != null) activeSink.stop();
        Thread activeThread = thread;
        if (activeThread != null && activeThread != Thread.currentThread()) {
            activeThread.interrupt();
            try {
                activeThread.join(1200L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        thread = null;
        if (result.startsWith("正在")) result = "PCM 自检已停止";
    }
}
