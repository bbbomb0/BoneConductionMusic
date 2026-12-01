package com.k80uu.boneconduction;

import java.util.concurrent.atomic.AtomicReference;

/** Runtime only. UI drafts and persistence never run on the audio thread. */
public final class ParameterStore {
    public static final boolean TACTILE_UI_ENABLED = false; // new-device acceptance gate
    private static final AtomicReference<DspParameters> CURRENT =
            new AtomicReference<>(DspParameters.original(35));
    private ParameterStore() {}
    public static DspParameters snapshot(){return CURRENT.get();}
    public static boolean publish(DspParameters p) {
        if(!HighGainConsent.isGainAllowed(p.gainPercent)) return false;
        CURRENT.set(p); return true;
    }
}
