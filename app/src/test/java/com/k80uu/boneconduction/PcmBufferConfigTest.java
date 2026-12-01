package com.k80uu.boneconduction;
import org.junit.Test;
import static org.junit.Assert.*;

public class PcmBufferConfigTest {
    @Test public void nineExactCombinationsAndDefault(){
        assertEquals("128×4",PcmBufferConfig.at(PcmBufferConfig.DEFAULT_INDEX).label());
        for(int i=0;i<9;i++){PcmBufferConfig c=PcmBufferConfig.at(i);assertEquals(i,PcmBufferConfig.exact(c.periodFrames,c.periodCount).index);}
        for(Object bad:new Object[]{null,"3",-1,9,Long.MAX_VALUE,2.0})assertEquals(2,PcmBufferConfig.stored(bad).index);
        assertEquals(3,PcmBufferConfig.stored(3).index);
    }
    @Test public void pendingAppliedRejectedAndMalformedEvidence(){
        RouteEvidence r=new RouteEvidence("session");r.starting();
        r.accept("PCM_BUFFER_APPLIED revision=0 period=128 periods=4 buffer_frames=512");
        r.requestBuffer(PcmBufferConfig.at(3),1);
        assertTrue(r.bufferStatus().contains("等待切换到 256×2"));
        r.accept("PCM_BUFFER_APPLIED revision=1 period=256 periods=2 buffer_frames=512");
        assertTrue(r.bufferStatus().startsWith("已生效 256×2"));assertFalse(r.bufferStatus().contains("等待"));
        r.accept("PCM_BUFFER_APPLIED revision=0 period=128 periods=4 buffer_frames=512");
        r.accept("PCM_BUFFER_APPLIED revision=2 period=999 periods=2 buffer_frames=512");
        r.accept("PCM_BUFFER_APPLIED revision=2 revision=3 period=128 periods=4 buffer_frames=512");
        assertTrue(r.bufferStatus().startsWith("已生效 256×2"));
        r.requestBuffer(PcmBufferConfig.at(8),2);r.accept("PCM_BUFFER_REJECTED revision=2 reason=open_failed");
        assertTrue(r.bufferStatus().contains("切换失败，保留原配置"));
        r.accept("PCM_PROGRESS frames=48000 recovered_xruns=7");
        r.accept("PCM_BUFFER_APPLIED revision=3 period=128 periods=4 buffer_frames=512");
        r.accept("PCM_PROGRESS frames=96000 recovered_xruns=8");assertEquals(8,r.nativeRecoveredXruns());
    }
}
