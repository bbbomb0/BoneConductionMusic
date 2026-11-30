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
        return clamp(data.getInt("gain", DEFAULT_GAIN_PERCENT), 10, 200);
    }

    public void setGainPercent(int value) {
        data.edit().putInt("gain", clamp(value, 10, 200)).apply();
    }

    public boolean directPcmRoute() {
        return data.getBoolean("direct_pcm_route", K80UDevice.isTarget());
    }

    public void setDirectPcmRoute(boolean value) {
        data.edit().putBoolean("direct_pcm_route", value).apply();
    }

    public boolean voiceClarity() {
        return data.getBoolean("pcm_voice_clarity", false);
    }

    public void setVoiceClarity(boolean value) {
        data.edit().putBoolean("pcm_voice_clarity", value).apply();
    }

    public int musicMode() {
        int mode = data.getInt("pcm_music_mode", -1);
        if (mode >= PcmLeveler.RAW && mode <= PcmLeveler.BOOST) return mode;
        return data.getBoolean("pcm_music_loudness", false) ? PcmLeveler.BOOST : PcmLeveler.RAW;
    }

    public void setMusicMode(int mode) {
        if (mode < PcmLeveler.RAW || mode > PcmLeveler.BOOST) throw new IllegalArgumentException("unknown PCM mode");
        data.edit().putInt("pcm_music_mode", mode).putBoolean("pcm_music_loudness", mode == PcmLeveler.BOOST).apply();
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
        return clamp(data.getInt("accent_palette", 0), 0, 2);
    }

    public void setAccentPalette(int value) {
        data.edit().putInt("accent_palette", clamp(value, 0, 2)).apply();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
