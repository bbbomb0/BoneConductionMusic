package com.k80uu.boneconduction;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    public static final int SOURCE_SYSTEM = 0;
    public static final int SOURCE_MIC = 1;
    private static final int DEFAULT_GAIN_PERCENT = 35;

    private final SharedPreferences data;

    public Prefs(Context context) {
        data = context.getApplicationContext().getSharedPreferences("bone_music", Context.MODE_PRIVATE);
    }

    public int gainPercent() {
        // Only applies when the user has not saved a value; preserve any stored gain.
        return DspSettings.gain(data.getAll().get("gain"));
    }

    public void setGainPercent(int value) {
        data.edit().putInt("gain", clamp(value, 10, 200)).apply();
    }

    public DspParameters dspParameters() {
        Object payload=data.getAll().get("dsp_parameters_v1");
        return DspSettings.decode(payload instanceof String?(String)payload:null,gainPercent());
    }

    public void setDspParameters(DspParameters p) {
        // Preserve old gain and route keys. Previous APK ignores this additive payload.
        data.edit().putString("dsp_parameters_v1",DspSettings.encode(p)).apply();
    }

    public void resetModeParameters() { data.edit().remove("dsp_parameters_v1").apply(); }
    public PcmBufferConfig pcmBufferConfig() { return PcmBufferConfig.stored(data.getAll().get("pcm_buffer_v1")); }
    public void setPcmBufferConfig(int index) { data.edit().putInt("pcm_buffer_v1",PcmBufferConfig.at(index).index).apply(); }
    public void clearPersonalSettings() { data.edit().clear().apply(); HighGainConsent.revokeAll(); }

    public boolean directPcmRoute() {
        return data.getBoolean("direct_pcm_route", K80UDevice.isTarget());
    }

    public void setDirectPcmRoute(boolean value) {
        data.edit().putBoolean("direct_pcm_route", value).apply();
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

    public int lastSource() {
        return data.getInt("last_source", SOURCE_SYSTEM);
    }

    public void setLastSource(int source) {
        data.edit().putInt("last_source", source).apply();
    }

    public int themeMode() {
        return clamp(data.getInt("theme_mode", 0), 0, 2);
    }

    public void setThemeMode(int value) {
        data.edit().putInt("theme_mode", clamp(value, 0, 2)).apply();
    }

    public int accentPalette() {
        return clamp(data.getInt("accent_palette", 0), 0, 5);
    }

    public void setAccentPalette(int value) {
        data.edit().putInt("accent_palette", clamp(value, 0, 5)).apply();
    }

    public boolean reducedMotion() { return data.getBoolean("reduced_motion", false); }
    public void setReducedMotion(boolean value) { data.edit().putBoolean("reduced_motion", value).apply(); }
    public boolean uiHaptics() { return data.getBoolean("ui_haptics", true); }
    public void setUiHaptics(boolean value) { data.edit().putBoolean("ui_haptics", value).apply(); }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
