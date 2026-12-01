package com.k80uu.boneconduction;
import org.junit.Test;import static org.junit.Assert.*;
public class FilterResponseTest {
    private double response(double hz,DspParameters p){
        PcmProcessor dsp=new PcmProcessor(48000);short[] input=PcmProcessorTest.tone(48000,hz,2000);
        dsp.process(input,input.length,p);return dsp.outputRms();
    }
    @Test public void enabledLowPassAttenuatesHighBand(){
        DspParameters p=new DspParameters.Builder().lowPass(true,350).build();
        assertTrue(response(8000,p)<response(100,p)*0.1);
    }
    @Test public void enabledHighPassAttenuatesLowBand(){
        DspParameters p=new DspParameters.Builder().highPass(true,120,2).build();
        assertTrue(response(20,p)<response(1000,p)*0.08);
    }
    @Test public void fullLowMixIsOriginalAmplitudeNotDoubleGain(){
        short[] input=PcmProcessorTest.tone(4800,170,2000);
        DspParameters p=new DspParameters.Builder().highPass(true,120,4).lowMix(1).build();
        assertArrayEquals(new PcmProcessor(48000).process(input,input.length,DspParameters.original(35)),new PcmProcessor(48000).process(input,input.length,p));
    }
}
