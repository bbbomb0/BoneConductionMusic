package com.gaolou.boneconduction;

public final class OggEncoder {
    private static final boolean loaded;
    private static final String loadError;

    private static native int nativeEncode(short[] samples, int frames, int channels,
                                           int sampleRate, float quality, String path);
    private static native String nativeVersion();

    static {
        boolean success;
        String error = null;
        try {
            System.loadLibrary("hapticogg");
            nativeVersion();
            success = true;
        } catch (Throwable failure) {
            success = false;
            error = failure.getClass().getSimpleName() + ": " + failure.getMessage();
        }
        loaded = success;
        loadError = error;
    }

    private OggEncoder() {}

    public static boolean isAvailable() {
        return loaded;
    }

    public static String version() {
        return loaded ? nativeVersion() : loadError;
    }

    public static int encode(short[] samples, int frames, int channels,
                             int sampleRate, float quality, String path) {
        if (!loaded) return -100;
        try {
            return nativeEncode(samples, frames, channels, sampleRate, quality, path);
        } catch (Throwable ignored) {
            return -3;
        }
    }
}
