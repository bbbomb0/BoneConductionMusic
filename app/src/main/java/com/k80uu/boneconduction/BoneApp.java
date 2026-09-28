package com.k80uu.boneconduction;

import android.app.Application;

public final class BoneApp extends Application {
    private static BoneApp instance;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    public static BoneApp get() {
        return instance;
    }
}
