package com.k80uu.boneconduction;

/** UI-only, elapsed-time envelope. Values are display levels, never PCM values. */
public final class SpectrumEnvelope {
    public final float[] levels=new float[SpectrumAnalyzer.BANDS],peaks=new float[SpectrumAnalyzer.BANDS];
    private final long[] holdUntil=new long[SpectrumAnalyzer.BANDS];
    private long previous;
    public void reset(){java.util.Arrays.fill(levels,0);java.util.Arrays.fill(peaks,0);previous=0;}
    public void step(RealtimeSpectrum.Frame frame,long now,boolean reduced){
        double dt=previous==0?1.0/60:Math.max(0,(now-previous)/1e9);previous=now;
        boolean fresh=frame!=null&&frame.fresh(now);
        for(int i=0;i<levels.length;i++){
            float target=fresh?frame.band(i):0;
            double tau=target>levels[i]?.035:.20;
            levels[i]=reduced?target:(float)(target+(levels[i]-target)*Math.exp(-dt/tau));
            if(levels[i]<.0001f)levels[i]=0;
            if(reduced){peaks[i]=0;continue;}
            if(levels[i]>=peaks[i]){peaks[i]=levels[i];holdUntil[i]=now+130_000_000L;}
            else if(now>holdUntil[i])peaks[i]=(float)(peaks[i]*Math.exp(-dt/.22));
        }
    }
}
