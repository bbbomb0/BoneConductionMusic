package com.k80uu.boneconduction;

import android.os.Build;

/** Shared hardware guard for the K80 Ultra PCM path. */
public final class K80UDevice {
    private K80UDevice() {}

    public static boolean isTarget() {
        return "dali".equalsIgnoreCase(Build.DEVICE)
                || "25060RK16C".equalsIgnoreCase(Build.MODEL);
    }
}
