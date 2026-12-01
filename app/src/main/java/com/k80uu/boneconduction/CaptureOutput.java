package com.k80uu.boneconduction;

interface CaptureOutput {
    boolean start();
    void onChunk(short[] stereo, int shortCount, int peakValue);
    int outputSessionId();
    boolean isRunning();
    String modeName();
    String statusLine();
    void stop();
    default boolean isReleased() { return true; }
    default boolean updateGain(int gain) { return false; }
}