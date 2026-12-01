package com.k80uu.boneconduction;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class AudioSyncTest {
    @Test public void signedSliderHasRealCentreAndDistinctLeftPolicy() {
        assertEquals(-8,AudioSync.fromSlider(-1),0);
        assertEquals(0,AudioSync.fromSlider(0),0);
        assertEquals(100,AudioSync.fromSlider(1),0);
        for(int ms=-8;ms<=100;ms++)assertEquals(ms,AudioSync.fromSlider(AudioSync.toSlider(ms)),0);
        for(int ms=-8;ms<=0;ms++)assertEquals(512+ms*48,AudioSync.captureReadFrames(ms));
        assertEquals(512,AudioSync.captureReadFrames(100));
    }
    @Test public void negativeSyncNeverIndexesFutureOrInsertsBaselineDelay() {
        short[] impulse=new short[1024];impulse[0]=impulse[1]=1000;
        for(int ms=-8;ms<=0;ms++) {
            DspParameters p=DspParameters.original(35).buildUpon().delay(ms).build();
            byte[] out=new PcmProcessor(48000).process(impulse,impulse.length,p);
            assertEquals(350,sample(out,0));
            for(int i=1;i<512;i++)assertEquals(0,sample(out,i));
        }
    }
    @Test public void earlierPositiveAndZeroChangesLeaveNoAdditionalDelay() {
        PcmProcessor processor=new PcmProcessor(48000);
        DspParameters p=DspParameters.original(35);
        for(int round=0;round<100;round++) {
            for(double ms:new double[]{0,100,-8,-1,0}) {
                processor.process(constant(9600),19200,p.buildUpon().delay(ms).build());
            }
            short[] now=constant(960);Arrays.fill(now,(short)-2000);
            byte[] out=processor.process(now,now.length,p);
            for(int i=240;i<960;i++)assertEquals(-700,sample(out,i));
        }
    }
    @Test public void signedOffsetsRoundTripWithAllOtherSettingsPreserved() {
        DspParameters original=DspParameters.preset(3,55).buildUpon().voiceClarity(true).build();
        for(int ms=-8;ms<=100;ms++) {
            DspParameters changed=original.buildUpon().delay(ms).build();
            // Tactile remains gated for UI persistence; use original mode for the persistence assertion.
            DspParameters allowed=changed.buildUpon().mode(DspParameters.Mode.ORIGINAL).carrier(false,170).build();
            assertEquals(ms,DspSettings.decode(DspSettings.encode(allowed),55).delayMs,0);
            assertTrue(changed.sameSignalPath(original));
            assertEquals(DspSettings.encode(original),DspSettings.encode(changed.buildUpon().delay(0).build()));
        }
    }
    private static short[] constant(int frames) {
        short[] data=new short[frames*2];Arrays.fill(data,(short)1000);return data;
    }
    private static int sample(byte[] data,int frame) {
        return (short)((data[frame*2]&255)|(data[frame*2+1]<<8));
    }
    @Test public void delayRetargetUsesWarmHistoryWithoutRefillSilence() {
        PcmProcessor processor=new PcmProcessor(48000);
        DspParameters p=DspParameters.original(35);
        processor.process(constant(9600),19200,p.buildUpon().delay(100).build());
        byte[] out=processor.process(constant(9600),19200,p.buildUpon().delay(90).build());
        for(int i=0;i<9600;i++)assertEquals("frame="+i,350,sample(out,i));
    }
    @Test public void bypassHistoryAllowsAddingDelayWithoutSilence() {
        PcmProcessor processor=new PcmProcessor(48000);
        DspParameters p=DspParameters.original(35);
        processor.process(constant(9600),19200,p);
        byte[] out=processor.process(constant(9600),19200,p.buildUpon().delay(100).build());
        for(int i=0;i<9600;i++)assertEquals(350,sample(out,i));
    }
    @Test public void repeatedDelayChangesReturnToCurrentInputAfterFade() {
        PcmProcessor processor=new PcmProcessor(48000);
        DspParameters p=DspParameters.original(35);
        for(int iteration=0;iteration<100;iteration++) {
            processor.process(constant(5760),11520,p.buildUpon().delay(iteration%11*10).build());
            short[] current=constant(960);Arrays.fill(current,(short)-2000);
            byte[] out=processor.process(current,current.length,p);
            for(int i=240;i<960;i++)assertEquals(-700,sample(out,i));
        }
    }
    @Test public void changingOnlyDelayPreservesFilterState() {
        PcmProcessor changed=new PcmProcessor(48000),reference=new PcmProcessor(48000);
        DspParameters p=new DspParameters.Builder().highPass(true,20,1).build();
        short[] dc=constant(960);
        for(int i=0;i<10;i++){changed.process(dc,dc.length,p);reference.process(dc,dc.length,p);}
        changed.process(dc,dc.length,p.buildUpon().delay(1).build());reference.process(dc,dc.length,p);
        byte[] actual=changed.process(dc,dc.length,p),expected=reference.process(dc,dc.length,p);
        for(int i=240;i<960;i++)assertEquals(sample(expected,i),sample(actual,i));
    }
    @Test public void syncSettingChangesNoOtherPersistedFields() {
        DspParameters p=DspParameters.preset(3,55).buildUpon().voiceClarity(true).build();
        for(int i=0;i<=100;i++) {
            DspParameters changed=p.buildUpon().delay(i).build();
            assertEquals(DspSettings.encode(p),DspSettings.encode(changed.buildUpon().delay(0).build()));
            assertEquals(55,changed.gainPercent);
        }
    }
    @Test public void freshProcessorAtZeroHasNoPriorSessionTail() {
        DspParameters p=DspParameters.original(35);
        PcmProcessor previous=new PcmProcessor(48000);
        previous.process(constant(9600),19200,p.buildUpon().delay(100).build());
        short[] impulse=new short[1920];impulse[0]=impulse[1]=1000;
        byte[] out=new PcmProcessor(48000).process(impulse,impulse.length,p);
        assertEquals(350,sample(out,0));
        for(int i=1;i<960;i++)assertEquals(0,sample(out,i));
    }
    @Test public void longFixedDelayDoesNotAccumulateAcrossBlocks() {
        PcmProcessor p=new PcmProcessor(48000);
        DspParameters config=DspParameters.original(35).buildUpon().delay(10).build();
        short[] impulse=new short[1920];impulse[0]=impulse[1]=1000;
        for(int block=0;block<2000;block++) {
            byte[] out=p.process(impulse,impulse.length,config);
            for(int i=0;i<960;i++)assertEquals(i==480?350:0,sample(out,i));
        }
    }
}
