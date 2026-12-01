package com.k80uu.boneconduction;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;
public class SpectrumEnvelopeTest {
    static RealtimeSpectrum.Frame full(long time){float[] b=new float[32];Arrays.fill(b,1);return new RealtimeSpectrum.Frame(time,2048,b);}
    @Test public void smoothingUsesElapsedTimeAcrossRefreshRates(){
        float[] results=new float[3];int k=0;
        for(int hz:new int[]{30,60,120}){SpectrumEnvelope e=new SpectrumEnvelope();long t=1_000_000_000L;e.step(null,t,false);
            for(int i=1;i<=hz/2;i++)e.step(full(t+i*1_000_000_000L/hz),t+i*1_000_000_000L/hz,false);results[k++]=e.levels[0];}
        assertEquals(results[0],results[1],.00001);assertEquals(results[1],results[2],.00001);
    }
    @Test public void attackReleaseAndReducedMotionAreBounded(){
        SpectrumEnvelope e=new SpectrumEnvelope();long now=1_000_000_000L;e.step(null,now,false);
        e.step(full(now+35_000_000),now+35_000_000,false);assertEquals(.63212,e.levels[0],.0001);
        float before=e.levels[0];e.step(null,now+235_000_000,false);assertEquals(before/Math.E,e.levels[0],.0001);
        e.step(full(now+240_000_000),now+240_000_000,true);assertEquals(1,e.levels[0],0);assertEquals(0,e.peaks[0],0);
        e.reset();assertEquals(0,e.levels[0],0);assertEquals(0,e.peaks[0],0);
    }
}
