package com.k80uu.boneconduction;

import org.junit.Before;import org.junit.Test;import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class ParametersTest {
    @Before public void reset(){HighGainConsent.revokeAll();ParameterStore.publish(DspParameters.original(35));}
    @Test public void firstUse35AndSavedGainsPreserved(){
        assertEquals(35,DspSettings.gain(null));for(int gain:new int[]{10,35,65,66,80,100,200})assertEquals(gain,DspSettings.gain(gain));
        assertEquals(35,DspSettings.gain("broken"));
    }
    @Test public void allPresetAmplificationEntrancesRequireExactConsent(){
        for(int i=0;i<4;i++)assertFalse(ParameterStore.publish(DspParameters.preset(i,66)));
        assertEquals(35,ParameterStore.snapshot().gainPercent);
        HighGainConsent consent=new HighGainConsent();consent.begin(66,0);assertTrue(consent.complete(30000));
        assertTrue(ParameterStore.publish(DspParameters.preset(1,66)));
        assertFalse(ParameterStore.publish(DspParameters.preset(2,67)));
        assertFalse(HighGainConsent.isGainAllowed(-1));assertFalse(HighGainConsent.isGainAllowed(201));
    }
    @Test public void presetAlwaysCoversEverySwitchAndNeverTakesGainFromPreset(){
        DspParameters p=DspParameters.preset(0,47);
        assertTrue(p.isBypass());assertEquals(47,p.gainPercent);
        for(int i=1;i<=3;i++){DspParameters q=DspParameters.preset(i,47);assertEquals(47,q.gainPercent);assertFalse(q.carrier);assertFalse(q.softClip);assertEquals(0,q.delayMs,0);}
    }
    @Test public void additiveMigrationRoundTripPreservesGainAndLegacyKeys(){
        DspParameters p=new DspParameters.Builder().gain(65).highPass(true,200,2).gate(true,-60).delay(15).build();
        String payload=DspSettings.encode(p);assertFalse(payload.contains("gain="));
        DspParameters q=DspSettings.decode(payload,47);assertEquals(47,q.gainPercent);assertTrue(q.highPass);assertTrue(q.gate);assertEquals(15,q.delayMs,0);
        assertEquals(payload,DspSettings.encode(q));
    }
    @Test public void corruptAndFutureSettingsFallBackToBypassWithoutResettingGain(){
        for(String data:new String[]{null,"schema=9", "schema=1\nmode=BOGUS",DspSettings.encode(DspParameters.original(35)).replace("hp=false","hp=garbage")}){
            DspParameters p=DspSettings.decode(data,80);assertTrue(p.isBypass());assertEquals(80,p.gainPercent);
        }
        assertFalse(ParameterStore.publish(DspSettings.decode("broken",80)));
    }
    @Test public void experimentalModeCannotBeEnabledBySavedConfig(){
        DspParameters p=DspSettings.decode(DspSettings.encode(DspParameters.preset(3,35)),35);
        assertTrue(p.isBypass());assertFalse(ParameterStore.TACTILE_UI_ENABLED);
    }
    @Test public void snapshotCannotContainHalfOfAnotherPreset()throws Exception{
        DspParameters a=DspParameters.preset(1,35),b=DspParameters.preset(2,35);AtomicBoolean bad=new AtomicBoolean();
        ParameterStore.publish(a);Thread writer=new Thread(()->{for(int i=0;i<100000;i++)ParameterStore.publish((i&1)==0?a:b);});
        writer.start();while(writer.isAlive()){DspParameters p=ParameterStore.snapshot();if(p!=a&&p!=b)bad.set(true);if(p.highPass&&p.compressor)bad.set(true);}writer.join();assertFalse(bad.get());
    }
}
