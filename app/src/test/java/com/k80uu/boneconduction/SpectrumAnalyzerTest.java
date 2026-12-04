package com.k80uu.boneconduction;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;

public class SpectrumAnalyzerTest {
    static double[] tone(double hz,double amplitude){double[] x=new double[2048];for(int i=0;i<x.length;i++)x[i]=Math.round(32767*amplitude*Math.sin(2*Math.PI*hz*i/48000))/32768.0;return x;}
    static float[] analyze(double[] x){float[] y=new float[32];new SpectrumAnalyzer().analyze(x,y);return y;}
    static int peak(float[] y){int p=0;for(int i=1;i<y.length;i++)if(y[i]>y[p])p=i;return p;}
    @Test public void specifiedTonesHaveDistinctExpectedFrequencyRanges(){
        SpectrumAnalyzer a=new SpectrumAnalyzer();int previous=-1;
        for(int hz:new int[]{100,250,1000,4000,8000}){
            int band=peak(analyze(tone(hz,.2)));double binHz=Math.rint(hz/23.4375)*23.4375;
            assertTrue("tone="+hz+" band="+band,a.lowerHz(band)<=binHz&&a.upperHz(band)>binHz);
            assertTrue(band>previous);previous=band;
        }
    }
    @Test public void twoTonesAppearInTwoSeparatedBands(){
        double[] x=tone(250,.12),high=tone(4000,.12);for(int i=0;i<x.length;i++)x[i]+=high[i];
        float[] bands=analyze(x);SpectrumAnalyzer a=new SpectrumAnalyzer();
        assertTrue(bands[a.bandForHz(250)]>.75);assertTrue(bands[a.bandForHz(4000)]>.75);assertTrue(bands[a.bandForHz(1000)]<.05);
    }
    @Test public void silenceDcAndSubFloorRemainQuiet(){
        for(double value:new double[]{0,.25,-1,32767/32768.0}){double[] x=new double[2048];Arrays.fill(x,value);assertArrayEquals(new float[32],analyze(x),0);}
        for(float level:analyze(tone(1000,1.0/32768)))assertEquals(0,level,0); // one S16 step ~-90dBFS
    }
    @Test public void coherentBinAmplitudeAndDbScaleHaveIndependentValues(){
        // 1024/32768=1/32=-30.103dBFS; exact bin 64=1500Hz.
        float actual=analyze(tone(1500,1024.0/32767))[new SpectrumAnalyzer().bandForHz(1500)];
        assertEquals(.725711f,actual,.001f);
        assertEquals(0,SpectrumAnalyzer.displayLevel(0),0);assertEquals(0,SpectrumAnalyzer.displayLevel(.0001),0);
        assertEquals(.575758,SpectrumAnalyzer.displayLevel(.01),.00001); // -40dBFS
        assertEquals(1,SpectrumAnalyzer.displayLevel(1),0);assertEquals(0,SpectrumAnalyzer.displayLevel(Double.NaN),0);
    }
    @Test public void fullScaleAndNegativeSamplesStayFinite(){for(double amp:new double[]{1,-1,.25})for(float f:analyze(tone(1500,amp)))assertTrue(Float.isFinite(f)&&f>=0&&f<=1);}
    @Test public void rangesAreUniqueContiguousAndExcludeDcAndNyquist(){
        SpectrumAnalyzer a=new SpectrumAnalyzer();assertEquals(46.875,a.lowerHz(0),0);
        for(int i=0;i<32;i++){assertTrue(a.upperHz(i)>a.lowerHz(i));assertTrue(a.upperHz(i)<24000);if(i<31)assertEquals(a.upperHz(i),a.lowerHz(i+1),0);}
        assertEquals(-1,a.bandForHz(0));assertEquals(-1,a.bandForHz(24000));assertEquals(0,peak(analyze(tone(46.875,.2))));
        for(float f:analyze(tone(21000,.2)))assertEquals(0,f,.001);
    }
    @Test public void s16LittleEndianOddReadsAndWrapKeepExactLatestSamples(){
        RealtimeSpectrum.observe();RealtimeSpectrum.foreground(true);
        try(RealtimeSpectrum tap=new RealtimeSpectrum()){
            byte[] data=new byte[20002];for(int i=0;i<10001;i++){short value=(short)(i-5000);data[2*i]=(byte)value;data[2*i+1]=(byte)(value>>>8);}
            for(int start=0;start<data.length;start+=137){tap.offer(Arrays.copyOfRange(data,start,Math.min(start+137,data.length)));tap.drainLatest();}
            double[] last=new double[2048];assertEquals(10001,tap.copyLatest(last));
            for(int i=0;i<2048;i++)assertEquals((7953+i-5000)/32768.0,last[i],0);
        }finally{RealtimeSpectrum.unobserve();RealtimeSpectrum.foreground(false);}
    }
    @Test public void signedNormalizationBoundaries(){
        RealtimeSpectrum.observe();RealtimeSpectrum.foreground(true);
        try(RealtimeSpectrum tap=new RealtimeSpectrum()){
            tap.offer(new byte[]{0, (byte)128, (byte)255,127, (byte)255,(byte)255,0,0});tap.drainLatest();double[] x=new double[4];
            assertEquals(4,tap.copyLatest(x));assertArrayEquals(new double[]{-1,32767/32768.0,-1/32768.0,0},x,0);
        }finally{RealtimeSpectrum.unobserve();RealtimeSpectrum.foreground(false);}
    }
    @Test public void postDspTapCannotMutatePcmAndReflectsFilter(){
        short[] stereo=PcmProcessorTest.tone(10000,8000,16000);DspParameters original=DspParameters.original(35);
        byte[] dry=new PcmProcessor(48000).process(stereo,stereo.length,original),before=dry.clone();
        RealtimeSpectrum.observe();RealtimeSpectrum.foreground(true);
        try(RealtimeSpectrum tap=new RealtimeSpectrum()){
            for(int offset=0;offset<dry.length;offset+=1024)tap.offer(Arrays.copyOfRange(dry,offset,Math.min(offset+1024,dry.length)));
            tap.drainLatest();assertArrayEquals(before,dry);double[] x=new double[2048];tap.copyLatest(x);
            assertTrue(analyze(x)[new SpectrumAnalyzer().bandForHz(8000)]>.8);
            byte[] filtered=new PcmProcessor(48000).process(stereo,stereo.length,original.buildUpon().lowPass(true,100).build());
            for(int offset=0;offset<filtered.length;offset+=1024)tap.offer(Arrays.copyOfRange(filtered,offset,Math.min(offset+1024,filtered.length)));
            tap.drainLatest();tap.copyLatest(x);
            assertTrue(analyze(x)[new SpectrumAnalyzer().bandForHz(8000)]<.5);
        }finally{RealtimeSpectrum.unobserve();RealtimeSpectrum.foreground(false);}
    }
    @Test public void snapshotsAreImmutableAndExpire(){
        float[] levels=new float[32];levels[0]=1;RealtimeSpectrum.Frame f=new RealtimeSpectrum.Frame(100,2048,levels);
        levels[0]=0;assertEquals(1,f.band(0),0);assertTrue(f.fresh(100));assertFalse(f.fresh(250_000_101));assertFalse(f.fresh(99));
    }
    @Test public void visualOverflowKeepsOnlyLatestThirtyTwoBlocks(){
        RealtimeSpectrum.observe();RealtimeSpectrum.foreground(true);
        try(RealtimeSpectrum tap=new RealtimeSpectrum()){
            for(int block=0;block<64;block++){
                byte[] pcm=new byte[1024];for(int i=0;i<512;i++){pcm[2*i]=(byte)block;pcm[2*i+1]=0;}tap.offer(pcm);
            }
            tap.drainLatest();double[] x=new double[2048];assertEquals(16384,tap.copyLatest(x));
            for(int i=0;i<2048;i++)assertEquals((60+i/512)/32768.0,x[i],0);
        }finally{RealtimeSpectrum.unobserve();RealtimeSpectrum.foreground(false);}
    }
    @Test public void workerPublishesAndCloseClearsItsSession()throws Exception{
        RealtimeSpectrum.observe();RealtimeSpectrum.foreground(true);
        try(RealtimeSpectrum tap=new RealtimeSpectrum()){
            tap.start();byte[] pcm=new byte[1024];for(int i=0;i<512;i++){short value=(short)(4096*Math.sin(2*Math.PI*1000*i/48000));pcm[2*i]=(byte)value;pcm[2*i+1]=(byte)(value>>>8);}
            for(int i=0;i<5;i++)tap.offer(pcm);
            long deadline=System.nanoTime()+1_000_000_000L;
            while(RealtimeSpectrum.latest()==null&&System.nanoTime()<deadline)Thread.sleep(5);
            assertNotNull(RealtimeSpectrum.latest());tap.close();assertFalse(RealtimeSpectrum.active());assertNull(RealtimeSpectrum.latest());
        }finally{RealtimeSpectrum.unobserve();RealtimeSpectrum.foreground(false);}
    }
    @Test public void smallest128FrameCaptureStillBuildsOverlappingWindows(){
        RealtimeSpectrum.observe();RealtimeSpectrum.foreground(true);
        try(RealtimeSpectrum tap=new RealtimeSpectrum()){
            long total=0;
            for(int tick=0;tick<5;tick++){
                for(int block=0;block<13;block++){
                    byte[] pcm=new byte[256];for(int i=0;i<128;i++){short value=(short)(4096*Math.sin(2*Math.PI*1000*(total+i)/48000));pcm[2*i]=(byte)value;pcm[2*i+1]=(byte)(value>>>8);}
                    total+=128;tap.offer(pcm);
                }
                tap.drainLatest();
            }
            double[] x=new double[2048];assertEquals(total,tap.copyLatest(x));
            float[] levels=analyze(x);SpectrumAnalyzer mapping=new SpectrumAnalyzer();
            assertEquals(mapping.bandForHz(1000),peak(levels));
        }finally{RealtimeSpectrum.unobserve();RealtimeSpectrum.foreground(false);}
    }
    @Test public void oversizedOddOfferPreservesS16ByteAlignmentAndSetActiveGates(){
        RealtimeSpectrum.observe();RealtimeSpectrum.setActive(true);
        try(RealtimeSpectrum tap=new RealtimeSpectrum()){
            byte[] oddBig=new byte[1921];
            for(int i=0;i<960;i++){oddBig[2*i]=1;oddBig[2*i+1]=0;}
            oddBig[1920]=0x55;
            tap.offer(oddBig);
            byte[] next=new byte[1920];
            for(int i=0;i<960;i++){next[2*i]=0x02;next[2*i+1]=0x00;}
            tap.offer(next);
            tap.drainLatest();
            double[] last=new double[4];
            assertTrue(tap.copyLatest(last)>0);
            for(int i=0;i<4;i++)assertEquals(2.0/32768.0,last[i],1e-12);
            RealtimeSpectrum.setActive(false);
            assertFalse(RealtimeSpectrum.foreground());
        }finally{RealtimeSpectrum.unobserve();RealtimeSpectrum.setActive(false);}
    }
}
