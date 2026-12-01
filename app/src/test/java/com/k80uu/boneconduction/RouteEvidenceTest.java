package com.k80uu.boneconduction;
import org.junit.Test;import static org.junit.Assert.*;
public class RouteEvidenceTest {
    @Test public void staleAudioRecoveryIsMonotonicAndSeparateFromUnderruns(){
        RouteEvidence r=new RouteEvidence("owner");
        r.accept("PCM_PROGRESS frames=48000 recovered_xruns=5");
        r.accept("PCM_RESYNC dropped_frames=3072 events=1 max_packet_age_ms=60");
        r.accept("PCM_RESYNC dropped_frames=2 events=0");
        r.accept("PCM_RESYNC dropped_frames=4096 events=2 events=3");
        assertEquals(3072,r.nativeDiscardedFrames());assertEquals(1,r.nativeResyncs());assertEquals(5,r.nativeRecoveredXruns());
        r.accept("PCM_PROGRESS frames=48000 recovered_xruns=5 discarded_frames=3584 resyncs=2");
        assertEquals(3584,r.nativeDiscardedFrames());assertEquals(2,r.nativeResyncs());
    }
    @Test public void unrelatedOrSubstringTokenAndFakeSuccessNeverRelease(){
        RouteEvidence r=new RouteEvidence("owner");r.starting();r.ready();r.stopping();
        for(String t:new String[]{"owner-extra","other"})r.accept("ROUTE_RESTORED source=Off verified=1 token="+t);
        r.accept("ROUTE_RESTORED source=Off verified=0 token=owner");r.accept("ROUTE_RESTORED source=PCM verified=1 token=owner");
        r.finish(true);assertFalse(r.released());assertEquals(RouteEvidence.State.RELEASE_UNCONFIRMED,r.state());
    }
    @Test public void releasedHalSelectedAndPhysicalRemainSeparate(){
        RouteEvidence r=new RouteEvidence("owner");r.starting();r.ready();r.stopping();
        r.accept("HAL_STOP=confirmed ack=0100 no_pcm_data_written=1 exit=0");
        r.accept("ROUTE_RESTORED source=Off verified=1 hal_stop=confirmed next_source=A2H token=owner");r.finish(true);
        assertTrue(r.released());assertTrue(r.halStopped());assertTrue(r.a2hSelected());
    }
    @Test public void wrongAckUnsupportedProfileOrNonzeroCannotClaimHalStop(){
        for(String ack:new String[]{"HAL_STOP=confirmed ack=0000 no_pcm_data_written=1 exit=0","HAL_STOP=confirmed ack=0100 no_pcm_data_written=1 exit=9","HAL_STOP=unsupported_profile exit=10"}){
            RouteEvidence r=new RouteEvidence("owner");r.accept(ack);r.accept("ROUTE_RESTORED source=Off verified=1 hal_stop=confirmed token=owner");r.finish(true);
            assertTrue(r.released());assertFalse(r.halStopped());assertFalse(r.a2hSelected());
        }
    }
    @Test public void restorationOrLocalThreadFailureDoesNotGetLost(){
        RouteEvidence r=new RouteEvidence("owner");r.accept("ROUTE_RESTORED source=Off verified=1 token=owner");r.finish(false);assertFalse(r.released());
        RouteEvidence q=new RouteEvidence("owner");q.acceptControl("owner ROUTE_RESTORED source=Off verified=1",7);q.finish(true);assertFalse(q.released());
    }
    @Test public void nativeProgressIsMonotonicAndNotPipeSubmission(){
        RouteEvidence r=new RouteEvidence("owner");assertEquals(-1,r.nativeFrames());r.accept("PCM_PROGRESS frames=512 padded_frames=0");
        r.accept("PCM_PROGRESS frames=2 padded_frames=0");r.accept("PCM_PROGRESS frames=1024 padded_frames=1200");assertEquals(512,r.nativeFrames());
        assertEquals(-1,r.nativeRecoveredXruns()); // old writers do not publish the counter
        r.accept("PCM_PROGRESS frames=1024 padded_frames=0 recovered_xruns=2");assertEquals(2,r.nativeRecoveredXruns());
        for(String x:new String[]{"-1","1","bad","9223372036854775808"})r.accept("PCM_PROGRESS frames=1536 padded_frames=0 recovered_xruns="+x);
        r.accept("PCM_PROGRESS frames=1536 padded_frames=0 recovered_xruns=3 recovered_xruns=9");assertEquals(2,r.nativeRecoveredXruns());
    }
    @Test public void duplicateFieldsAndLateReadyAreRejected(){
        RouteEvidence r=new RouteEvidence("owner");r.starting();r.stopping();r.ready();assertEquals(RouteEvidence.State.STOPPING,r.state());
        r.accept("ROUTE_RESTORED source=Off verified=1 token=other token=owner");assertFalse(r.released());
    }

    @Test public void sameSessionControlReceiptReleasesButWrongTokenOrExitDoesNot(){
        String reply="owner ROUTE_RESTORED source=Off verified=1 hal_stop=confirmed next_source=Off\n";
        RouteEvidence r=new RouteEvidence("owner");r.starting();r.ready();r.stopping();r.acceptControl(reply,0);r.finish(true);
        assertTrue(r.released());assertEquals(RouteEvidence.State.PCM_RELEASED,r.state());
        for(int exit:new int[]{0,7}){
            RouteEvidence rejected=new RouteEvidence(exit==0?"different-owner":"owner");
            rejected.acceptControl(reply,exit);rejected.finish(true);assertFalse(rejected.released());
        }
    }
}
