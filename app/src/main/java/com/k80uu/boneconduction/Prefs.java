package com.k80uu.boneconduction;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    public static final int SOURCE_SYSTEM = 0;
    public static final int SOURCE_MIC = 1;

    private final SharedPreferences data;

    public Prefs(Context context) {
        data = context.getApplicationContext().getSharedPreferences("bone_music", Context.MODE_PRIVATE);
    }

    public int gainPercent() {
        return clamp(data.getInt("gain", 120), 10, 200);
    }

    public void setGainPercent(int value) {
        data.edit().putInt("gain", clamp(value, 10, 200)).apply();
    }

    public boolean muteOriginal() {
        return data.getBoolean("mute_original", true);
    }

    public void setMuteOriginal(boolean value) {
        data.edit().putBoolean("mute_original", value).apply();
    }

    public boolean replayAudio() {
        // Captured system audio is already audible from the source app. Replaying it
        // by default creates a delayed duplicate when ROM-level muting is rejected.
        return data.getBoolean("replay_audio_v2", false);
    }

    public void setReplayAudio(boolean value) {
        data.edit().putBoolean("replay_audio_v2", value).apply();
    }

    public boolean earpiece() {
        return data.getBoolean("earpiece", false);
    }

    public void setEarpiece(boolean value) {
        data.edit().putBoolean("earpiece", value).apply();
    }

    public boolean forceAndroidOggHaptics() {
        return data.getBoolean("force_android_ogg_haptics", false);
    }

    public void setForceAndroidOggHaptics(boolean value) {
        data.edit().putBoolean("force_android_ogg_haptics", value).apply();
    }

    public int lastSource() {
        return data.getInt("last_source", SOURCE_SYSTEM);
    }

    public void setLastSource(int source) {
        data.edit().putInt("last_source", source).apply();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
