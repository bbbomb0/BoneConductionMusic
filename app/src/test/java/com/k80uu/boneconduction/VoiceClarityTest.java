package com.k80uu.boneconduction;

import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

/** PR #2 intent through the current transactional DSP and output budget. */
public class VoiceClarityTest {
    private static int sample(byte[] bytes,int frame){return (short)((bytes[frame*2]&255)|(bytes[frame*2+1]<<8));}
    private static double rms(byte[] bytes,int skip){double sum=0;for(int i=skip;i<bytes.length/2;i++){int x=sample(bytes,i);sum+=(double)x*x;}return Math.sqrt(sum/(bytes.length/2-skip));}
    @Test public void clarityAttenuatesLowBandAndKeepsHighBand(){
        DspParameters off=DspParameters.original(35),on=off.buildUpon().voiceClarity(true).build();
        for(int hz:new int[]{100,2000}){
            short[] input=PcmProcessorTest.tone(48000,hz,8000);
            double ratio=rms(new PcmProcessor(48000).process(input,input.length,on),4800)/rms(new PcmProcessor(48000).process(input,input.length,off),4800);
            if(hz==100)assertTrue("low ratio="+ratio,ratio>.50&&ratio<.60);
            else assertTrue("high ratio="+ratio,ratio>.95&&ratio<=1.0);
        }
    }
    @Test public void polarityReversalCannotExceedExistingInputGainBudget(){
        PcmProcessor dsp=new PcmProcessor(48000);DspParameters on=DspParameters.original(65).buildUpon().voiceClarity(true).build();
        short[] steady=new short[9600];Arrays.fill(steady,(short)-1000);dsp.process(steady,steady.length,on);
        short[] flipped=new short[1920];Arrays.fill(flipped,(short)1000);
        assertTrue(PcmProcessorTest.peak(dsp.process(flipped,flipped.length,on))<=650);
    }
    @Test public void disableCrossfadeReturnsToExactLegacyAndClarityHasNoLookahead(){
        PcmProcessor dsp=new PcmProcessor(48000);DspParameters off=DspParameters.original(35),on=off.buildUpon().voiceClarity(true).build();
        byte[] impulse=dsp.process(new short[]{1000,1000},2,on);assertNotEquals(0,sample(impulse,0));
        short[] constant=new short[1920];Arrays.fill(constant,(short)1000);
        dsp.process(constant,constant.length,on);dsp.process(constant,constant.length,off);
        short[] input={-1234,567,32767,-32768,123,-122};
        assertArrayEquals(new PcmProcessor(48000).process(input,input.length,off),dsp.process(input,input.length,off));
    }
    @Test public void silenceAntiPhaseAndBlockBoundariesRemainDeterministic(){
        DspParameters on=DspParameters.original(35).buildUpon().voiceClarity(true).build();
        assertEquals(0,PcmProcessorTest.peak(PcmProcessorTest.chunks(new short[1920],1920,on)));
        short[] inverse={1000,-1000,-1000,1000};assertEquals(0,PcmProcessorTest.peak(PcmProcessorTest.chunks(inverse,2,on)));
        short[] tone=PcmProcessorTest.tone(48000,500,7000);
        assertArrayEquals(PcmProcessorTest.chunks(tone,2,on),PcmProcessorTest.chunks(tone,1920,on));
    }
    @Test public void additivePayloadOldMissingFieldDefaultsOffAndResetKeepsGain(){
        DspParameters on=DspParameters.original(47).buildUpon().voiceClarity(true).build();
        String saved=DspSettings.encode(on);assertTrue(DspSettings.decode(saved,47).voiceClarity);
        assertFalse(DspSettings.decode(saved.replace("voiceClarity=true\n",""),47).voiceClarity);
        assertTrue(DspSettings.decode(saved.replace("voiceClarity=true","voiceClarity=oops"),47).isBypass());
        for(int preset=0;preset<4;preset++){DspParameters p=DspParameters.preset(preset,47);assertFalse(p.voiceClarity);assertEquals(47,p.gainPercent);}
        assertTrue(DspParameters.original(47).isBypass());
    }
    @Test public void clarityDoesNotCreateAnotherConsentEntrance(){
        HighGainConsent.revokeAll();assertFalse(ParameterStore.publish(DspParameters.original(66).buildUpon().voiceClarity(true).build()));
    }
}
