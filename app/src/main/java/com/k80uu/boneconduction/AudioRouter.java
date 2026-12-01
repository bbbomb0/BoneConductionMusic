package com.k80uu.boneconduction;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

public final class AudioRouter {
    private final AudioManager audioManager;
    private int previousMode = AudioManager.MODE_NORMAL;
    private boolean active;

    public AudioRouter(Context context) {
        audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
    }

    public boolean startEarpiece() {
        if (audioManager == null || active) return audioManager != null;
        try {
            previousMode = audioManager.getMode();
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            if (Build.VERSION.SDK_INT >= 31) {
                for (AudioDeviceInfo device : audioManager.getAvailableCommunicationDevices()) {
                    if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                        audioManager.setCommunicationDevice(device);
                        break;
                    }
                }
            } else {
                audioManager.setSpeakerphoneOn(false);
            }
            active = true;
            return true;
        } catch (Throwable ignored) {
            restore();
            return false;
        }
    }

    public void restore() {
        if (audioManager == null || !active) return;
        try {
            if (Build.VERSION.SDK_INT >= 31) audioManager.clearCommunicationDevice();
            else audioManager.setSpeakerphoneOn(false);
        } catch (Throwable ignored) {
        }
        try {
            audioManager.setMode(previousMode);
        } catch (Throwable ignored) {
        }
        active = false;
    }
}
