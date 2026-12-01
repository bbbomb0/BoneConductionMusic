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
    default boolean updateNativeBuffer(PcmBufferConfig config) { return false; }
    default double syncOffsetMs() { return 0; }
    default String releaseStatus() { return "路由已释放"; }
}
