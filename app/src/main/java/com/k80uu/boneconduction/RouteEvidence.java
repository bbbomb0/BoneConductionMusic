package com.k80uu.boneconduction;

import java.util.HashMap;
import java.util.Map;

/** Parses evidence from this session's root process; strings are not ownership authority. */
final class RouteEvidence {
    enum State { IDLE, STARTING, RUNNING, STOPPING, PCM_RELEASED, RELEASE_UNCONFIRMED }
    private final String token;
    private volatile State state=State.IDLE;
    private volatile boolean released,halStopped,a2hSelected;
    private boolean exactAck;
    private volatile long nativeFrames=-1,paddedFrames,nativeObservedNanos,nativeRecoveredXruns=-1;
    private volatile long nativeDiscardedFrames,nativeResyncs;
    private PcmBufferConfig activeBuffer,requestedBuffer;
    private long requestedRevision=-1,appliedRevision=-1,rejectedRevision=-1;
    private int bufferFrames;
    RouteEvidence(String token){this.token=token;}
    synchronized void starting(){if(state!=State.IDLE)throw new IllegalStateException("single-use session");state=State.STARTING;}
    synchronized void ready(){if(state==State.STARTING)state=State.RUNNING;}
    synchronized void stopping(){state=State.STOPPING;}
    synchronized void finish(boolean localWriterGone){
        released=released&&localWriterGone;
        state=released?State.PCM_RELEASED:State.RELEASE_UNCONFIRMED;
    }
    synchronized void noProcess(){released=true;state=State.PCM_RELEASED;}
    synchronized void accept(String line) {
        Map<String,String> f=fields(line);
        if(line.startsWith("PCM_BUFFER_APPLIED ")) {
            try {
                long revision=Long.parseLong(f.getOrDefault("revision","-1"));
                PcmBufferConfig config=PcmBufferConfig.exact(Integer.parseInt(f.get("period")),Integer.parseInt(f.get("periods")));
                int actual=Integer.parseInt(f.get("buffer_frames"));
                if(revision>=0&&revision>=appliedRevision&&actual>0){activeBuffer=config;bufferFrames=actual;appliedRevision=revision;}
            }catch(IllegalArgumentException ignored){}
        }
        if(line.startsWith("PCM_BUFFER_REJECTED ")) {
            try {long revision=Long.parseLong(f.getOrDefault("revision","-1"));if(revision>=0)rejectedRevision=Math.max(rejectedRevision,revision);}
            catch(NumberFormatException ignored){}
        }
        if(line.startsWith("PCM_RESYNC ")) {
            try {
                long drops=Long.parseLong(f.get("dropped_frames")),events=Long.parseLong(f.get("events"));
                if(drops>=nativeDiscardedFrames&&events>=nativeResyncs){nativeDiscardedFrames=drops;nativeResyncs=events;}
            }catch(IllegalArgumentException ignored){}
        }
        if(line.startsWith("HAL_STOP=confirmed ")&&"0100".equals(f.get("ack"))
                &&"1".equals(f.get("no_pcm_data_written"))&&"0".equals(f.get("exit")))exactAck=true;
        if(line.startsWith("PCM_PROGRESS ")) {
            try {long n=Long.parseLong(f.getOrDefault("frames","-1"));long pad=Long.parseLong(f.getOrDefault("padded_frames","0"));
                if(n>=nativeFrames&&n>=0&&pad>=0&&pad<=n){
                    nativeFrames=n;paddedFrames=pad;nativeObservedNanos=System.nanoTime();
                    try {long x=Long.parseLong(f.getOrDefault("recovered_xruns","-1"));if(x>=0&&x>=nativeRecoveredXruns)nativeRecoveredXruns=x;}catch(NumberFormatException ignored){}
                    try {long d=Long.parseLong(f.get("discarded_frames")),e=Long.parseLong(f.get("resyncs"));
                        if(d>=nativeDiscardedFrames&&e>=nativeResyncs){nativeDiscardedFrames=d;nativeResyncs=e;}
                    }catch(NumberFormatException ignored){}
                }
            }catch(NumberFormatException ignored){}
        }
        if(line.startsWith("ROUTE_RESTORED ") && token.equals(f.get("token"))
                &&"1".equals(f.get("verified"))&&"Off".equals(f.get("source"))) {
            released=true;
            halStopped=exactAck&&"confirmed".equals(f.get("hal_stop"));
            a2hSelected="A2H".equals(f.get("next_source"));
        }
    }
    synchronized void acceptControl(String reply,int exit) {
        if(exit!=0)return;
        for(String line:reply.split("\\r?\\n")) {
            // --stop receipt is token-prefixed; parse as the same strict event.
            if(line.startsWith(token+" ROUTE_RESTORED "))accept(line.substring(token.length()+1)+" token="+token);
            else if(line.startsWith("ROUTE_CANCELLED ")&&token.equals(fields(line).get("token")))released=true;
            else accept(line);
        }
    }
    static Map<String,String> fields(String line){
        Map<String,String> result=new HashMap<>();
        for(String part:line.trim().split("\\s+")){int i=part.indexOf('=');if(i>0){String key=part.substring(0,i);if(result.put(key,part.substring(i+1))!=null)return new HashMap<>();}}
        return result;
    }
    State state(){return state;}
    boolean released(){return released;}
    boolean halStopped(){return halStopped;}
    boolean a2hSelected(){return a2hSelected;}
    long nativeFrames(){return nativeFrames;}
    long paddedFrames(){return paddedFrames;}
    long nativeObservedNanos(){return nativeObservedNanos;}
    long nativeRecoveredXruns(){return nativeRecoveredXruns;}
    long nativeDiscardedFrames(){return nativeDiscardedFrames;}
    long nativeResyncs(){return nativeResyncs;}
    synchronized void requestBuffer(PcmBufferConfig config,long revision){requestedBuffer=config;requestedRevision=revision;}
    synchronized String bufferStatus(){
        String actual=activeBuffer==null?"尚未确认本次缓冲":"已生效 "+activeBuffer.label()+" · 实际缓冲 "+bufferFrames+" 帧";
        if(requestedRevision>appliedRevision&&requestedBuffer!=null)
            return actual+(rejectedRevision>=requestedRevision?"；切换失败，保留原配置":"；等待切换到 "+requestedBuffer.label());
        return actual;
    }
}
