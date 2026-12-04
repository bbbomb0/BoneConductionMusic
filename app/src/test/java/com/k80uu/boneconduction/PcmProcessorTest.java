package com.k80uu.boneconduction;

import java.io.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class PcmProcessorTest {
    static short[] tone(int frames,double hz,int amp){short[] s=new short[frames*2];for(int i=0;i<frames;i++)s[2*i]=s[2*i+1]=(short)(amp*Math.sin(2*Math.PI*hz*i/48000));return s;}
    static int peak(byte[] b){int p=0;for(int i=0;i<b.length;i+=2)p=Math.max(p,Math.abs((short)((b[i]&255)|(b[i+1]<<8))));return p;}
    static byte[] chunks(short[] data,int shorts,DspParameters p){
        PcmProcessor processor=new PcmProcessor(48000);ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(int i=0;i<data.length;i+=shorts){short[] block=Arrays.copyOfRange(data,i,Math.min(data.length,i+shorts));byte[] b=processor.process(block,block.length,p);out.write(b,0,b.length);}return out.toByteArray();
    }
    @Test public void exactLegacyGoldenAndEvenBlockBoundaries()throws Exception{
        try(DataInputStream in=new DataInputStream(getClass().getResourceAsStream("/legacy-v125.bin"))){
            int cases=in.readInt();assertEquals(24,cases);
            for(int k=0;k<cases;k++){
                int gain=in.readInt(),n=in.readInt();short[] s=new short[n];for(int i=0;i<n;i++)s[i]=in.readShort();
                byte[] expected=in.readNBytes(in.readInt());DspParameters p=DspParameters.original(gain);
                assertArrayEquals("legacy case "+k,expected,new PcmProcessor(48000).process(s,n,p));
                for(int boundary:new int[]{2,14,256,1920})assertArrayEquals(expected,chunks(s,boundary,p));
            }
        }
    }
    @Test public void bypassReallyIgnoresInactiveValues(){
        short[] input=tone(10000,7000,20000);
        DspParameters p=new DspParameters.Builder().gain(35).highPass(false,999,4).lowPass(false,20000)
                .gate(false,-20).softClip(false,0.05).compressor(false,-60,20,0.1,2000).build();
        assertTrue(p.isBypass());assertArrayEquals(chunks(input,1920,DspParameters.original(35)),chunks(input,1920,p));
    }
    @Test public void silenceAndAntiPhaseStayZero(){
        for(int preset=0;preset<=3;preset++){
            DspParameters p=DspParameters.preset(preset,35);
            assertEquals(0,peak(chunks(new short[96000],1920,p)));
            short[] inverse=tone(10000,170,10000);for(int i=1;i<inverse.length;i+=2)inverse[i]=(short)-inverse[i];
            assertEquals(0,peak(chunks(inverse,1920,p)));
        }
    }
    @Test public void compressionAndGateAreBlockIndependent(){
        DspParameters p=new DspParameters.Builder().compressor(true,-25,8,7,200).gate(true,-60).build();
        short[] s=tone(96000,170,23000);byte[] whole=chunks(s,s.length,p);
        for(int boundary:new int[]{2,128,960,1920,4096})assertArrayEquals(whole,chunks(s,boundary,p));
    }
    @Test public void millisecondTimeConstantsScaleAcrossSampleRates(){
        DspParameters p=new DspParameters.Builder().compressor(true,-30,4,10,180).build();
        int reference=-1;
        for(int rate:new int[]{44100,48000,96000}){
            short[] dc=new short[(rate/10)*2];Arrays.fill(dc,(short)20000);
            byte[] b=new PcmProcessor(rate).process(dc,dc.length,p);
            int last=(short)((b[b.length-2]&255)|(b[b.length-1]<<8));
            if(reference<0)reference=last;else assertTrue("rate="+rate,Math.abs(reference-last)<=2);
        }
    }
    @Test public void carrierGateDoesNotRegenerateSilence(){
        DspParameters p=DspParameters.preset(3,35).buildUpon().carrier(true,170).gate(true,-50).build();
        PcmProcessor dsp=new PcmProcessor(48000);dsp.process(tone(4800,170,12000),9600,p);
        byte[] tail=dsp.process(new short[192000],192000,p);
        assertEquals(0,peak(Arrays.copyOfRange(tail,tail.length-9600,tail.length)));
    }
    @Test public void presetsAndCarrierCannotAmplifyBeyondInputPeakBudget(){
        short[] weak=tone(48000,80,100);
        for(int i=0;i<=3;i++){
            DspParameters p=DspParameters.preset(i,65);
            if(i==3)p=p.buildUpon().carrier(true,170).build();
            assertTrue("preset "+i,peak(chunks(weak,1920,p))<=65);
        }
    }
    @Test public void tailAndMicrophoneNoiseRemainFiniteAndBounded(){
        Random r=new Random(9);short[] noise=new short[96000];for(int i=0;i<noise.length;i++)noise[i]=(short)(r.nextInt(21)-10);
        DspParameters p=new DspParameters.Builder().gate(true,-55).softClip(true,.8).build();
        PcmProcessor dsp=new PcmProcessor(48000);byte[] b=dsp.process(noise,noise.length,p);
        assertTrue(peak(b)<=3);assertTrue(Double.isFinite(dsp.inputRms()));assertTrue(Double.isFinite(dsp.outputRms()));
    }
    @Test public void parameterChangeStartsAtPreviousOutputThenConverges(){
        short[] dc=new short[1920];Arrays.fill(dc,(short)4000);
        PcmProcessor dsp=new PcmProcessor(48000);DspParameters a=DspParameters.original(35);
        dsp.process(dc,dc.length,a);DspParameters b=a.buildUpon().gain(10).build();byte[] out=dsp.process(dc,dc.length,b);
        assertEquals(1400,(short)((out[0]&255)|(out[1]<<8)));assertEquals(400,(short)((out[out.length-2]&255)|(out[out.length-1]<<8)));
        int maxStep=0;for(int i=2;i<out.length;i+=2){int old=(short)((out[i-2]&255)|(out[i-1]<<8));int now=(short)((out[i]&255)|(out[i+1]<<8));maxStep=Math.max(maxStep,Math.abs(now-old));}
        assertTrue("digital ramp step="+maxStep,maxStep<=5);
    }
    @Test public void delayIsPositiveAndExactAtSteadyConfiguration(){
        DspParameters p=new DspParameters.Builder().delay(10).build();short[] impulse=new short[2000];impulse[0]=impulse[1]=1000;
        byte[] b=new PcmProcessor(48000).process(impulse,impulse.length,p);
        assertEquals(0,peak(Arrays.copyOfRange(b,0,960)));assertTrue(peak(Arrays.copyOfRange(b,960,964))>0);
        assertThrows(IllegalArgumentException.class,()->new DspParameters.Builder().delay(-9).build());
    }
    @Test public void lookaheadLimitsInterpolatedPeaksAndKeepsOriginalBypassUntouched(){
        DspParameters dry=new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100).build();
        DspParameters limited=dry.buildUpon().lookahead(true).build();
        short[] stereo=new short[1024*2];
        short[] pattern={-7000,7000,7000,-7000};
        for(int frame=0;frame<stereo.length/2;frame++)stereo[frame*2]=stereo[frame*2+1]=pattern[frame&3];
        byte[] baseline=new PcmProcessor(48000).process(stereo,stereo.length,dry);
        byte[] protectedPcm=new PcmProcessor(48000).process(stereo,stereo.length,limited);
        assertEquals(7000,PcmProcessorTest.peak(baseline));
        assertTrue("inter-sample overshoot should engage the lookahead limiter",
                PcmProcessorTest.peak(protectedPcm)<PcmProcessorTest.peak(baseline));
        int first=-1;
        for(int frame=0;frame<protectedPcm.length/2;frame++){
            if((protectedPcm[frame*2]|protectedPcm[frame*2+1])!=0){first=frame;break;}
        }
        assertEquals(72,first);

        DspParameters longDelay=limited.buildUpon().delay(100).build();
        short[] impulse=new short[6000*2];impulse[0]=impulse[1]=1000;
        byte[] delayed=new PcmProcessor(48000).process(impulse,impulse.length,longDelay);
        first=-1;
        for(int frame=0;frame<delayed.length/2;frame++){
            if((delayed[frame*2]|delayed[frame*2+1])!=0){first=frame;break;}
        }
        assertEquals("maximum sync delay plus 72-frame lookahead",4800+72,first);

        DspParameters original=DspParameters.original(35).buildUpon().lookahead(true).build();
        short[] shortInput={1000,1000,-1200,-1200,3000,3000};
        assertArrayEquals(new PcmProcessor(48000).process(shortInput,shortInput.length,DspParameters.original(35)),
                new PcmProcessor(48000).process(shortInput,shortInput.length,original));
    }
    @Test public void invalidNaNAndCarrierInOriginalAreRejected(){
        assertThrows(IllegalArgumentException.class,()->new DspParameters.Builder().lowMix(Double.NaN).build());
        assertThrows(IllegalArgumentException.class,()->new DspParameters.Builder().carrier(true,170).build());
    }
    @Test public void waveformIndexAndCountersStayBoundedForMillionsOfSamples(){
        PcmProcessor p=new PcmProcessor(48000);DspParameters config=DspParameters.preset(3,35);short[] s=tone(960,170,1000);
        long begin=System.nanoTime();for(int i=0;i<6000;i++)p.process(s,s.length,config);
        assertEquals(5760000,p.frames());assertEquals(64,p.waveform().length);
        System.out.println("HOST_DSP frames="+p.frames()+" signal_ms=120000 elapsed_ms="+(System.nanoTime()-begin)/1000000+" physical_acceptance=false");
    }
}
