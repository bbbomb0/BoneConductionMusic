package com.k80uu.boneconduction;
import org.junit.Test;
import static org.junit.Assert.*;
public class SpectrumPresentationTest {
    @Test public void stoppedSilenceSignalAndStaleHaveDifferentSemantics(){
        long now=1_000_000_000;float[] bands=new float[32];RealtimeSpectrum.Frame silent=new RealtimeSpectrum.Frame(now,2048,bands);
        assertEquals("已停止",SpectrumPresentation.describe(false,true,false,silent,now));
        assertEquals("数字静音",SpectrumPresentation.describe(true,true,true,silent,now));
        assertEquals("等待音频数据",SpectrumPresentation.describe(true,true,true,silent,now+300_000_000));
        assertEquals("当前输出路径未提供 PCM 数字频谱",SpectrumPresentation.describe(true,false,false,null,now));
        bands[0]=.8f;bands[12]=.4f;bands[27]=.1f;
        assertEquals("低频较强，中频一般，高频较弱",SpectrumPresentation.describe(true,true,true,new RealtimeSpectrum.Frame(now,2048,bands),now));
    }
    @Test public void accessibilityGroupsAreActualBinPartitions(){
        SpectrumAnalyzer a=new SpectrumAnalyzer();
        assertEquals(234.375,a.lowerHz(8),0);
        assertEquals(2156.25,a.lowerHz(21),0);
    }
}
