package com.k80uu.boneconduction;

/** Quantities describe digital samples and successful API calls, never displacement or sound pressure. */
public final class EngineDiagnostics {
    public static final class Snapshot {
        public final long observedNanos,capturedFrames,processedFrames,submittedFrames,pipeFrames,nativeFrames,droppedFrames,clipped,oddShorts;
        public final int queuedFrames,processingQueueFrames;
        public final long processingDroppedFrames;
        public final long nativeObservedNanos,nativeRecoveredXruns;
        public final long nativeDiscardedFrames,nativeResyncs;
        public final double inputRms,outputRms;
        public final String lifecycle;
        public final String nativeBufferStatus;
        private final double[] wave;
        Snapshot(long capture,PcmProcessor p,PcmPipe q,RouteEvidence route){
            observedNanos=System.nanoTime();capturedFrames=lastCapture>=0?lastCapture:capture;processedFrames=p.frames();
            processingDroppedFrames=lastProcessingDrops;processingQueueFrames=lastProcessingQueue;
            submittedFrames=q==null?0:q.acceptedFrames();pipeFrames=q==null?0:q.bytesWritten()/2;
            nativeFrames=route.nativeFrames();droppedFrames=q==null?0:q.droppedFrames();queuedFrames=q==null?0:q.queuedFrames();
            nativeObservedNanos=route.nativeObservedNanos();
            nativeRecoveredXruns=route.nativeRecoveredXruns();
            nativeDiscardedFrames=route.nativeDiscardedFrames();nativeResyncs=route.nativeResyncs();
            nativeBufferStatus=route.bufferStatus();
            clipped=p.clipped();oddShorts=p.oddShorts();inputRms=p.inputRms();outputRms=p.outputRms();wave=p.waveform();
            lifecycle=route.state().name();
        }
        public double[] waveform(){return wave.clone();}
    }
    private static volatile Snapshot latest;
    private static volatile long lastCapture=-1,lastProcessingDrops;
    private static volatile int lastProcessingQueue;
    private EngineDiagnostics() {}
    static void sample(long capture,PcmProcessor processor,PcmPipe pipe,RouteEvidence route){latest=new Snapshot(capture,processor,pipe,route);}
    public static Snapshot latest(){return latest;}
    public static String bufferStatus(){Snapshot s=latest;return s==null?"尚未确认本次缓冲":s.nativeBufferStatus;}
    static void capture(long frames,long drops,int queueFrames){lastCapture=frames;lastProcessingDrops=drops;lastProcessingQueue=queueFrames;}
    public static String summary(){
        Snapshot s=latest;if(s==null)return "尚无本次 PCM 数字采样";
        return "采集 "+s.capturedFrames+" 帧 · 处理 "+s.processedFrames+" 帧\n提交队列 "+s.submittedFrames
                +" · 管道写入 "+s.pipeFrames+" · ALSA 成功调用 "+(s.nativeFrames<0?"UNKNOWN":s.nativeFrames)
                +"（native样本年龄 "+(s.nativeObservedNanos==0?"UNKNOWN":(System.nanoTime()-s.nativeObservedNanos)/1_000_000+" ms")+"）"
                +"\n库报告的欠载 "+(s.nativeRecoveredXruns<0?"未提供":s.nativeRecoveredXruns)+" 次（仅计写入遇到的 EPIPE，不代表全部硬件欠载）"
                +"\n过期音频清理 "+s.nativeResyncs+" 次 · 丢弃 "+s.nativeDiscardedFrames+" 帧（独立于欠载计数）"
                +"\n原生输出缓冲："+s.nativeBufferStatus
                +"\n队列 "+s.queuedFrames+" 帧 / "+String.format(java.util.Locale.ROOT,"%.1f",s.queuedFrames/48.0)
                +" ms · 丢弃 "+s.droppedFrames+" 帧\n处理队列 ≤"+s.processingQueueFrames+" 帧 · 处理前丢弃 "+s.processingDroppedFrames
                +" 帧\n输入 stereo RMS（已处理块） "+s.inputRms+" · 最终 mono RMS "+s.outputRms
                +"\n硬限幅 "+s.clipped+" · 奇数尾采样丢弃 "+s.oddShorts
                +"\n"+s.lifecycle+" · 样本年龄 "+((System.nanoTime()-s.observedNanos)/1_000_000)+" ms\n"+RealtimeSpectrum.diagnostics()+"\n真实马达响应：未测量";
    }
}
