package com.k80uu.boneconduction;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

public final class BoneApp extends Application {
    public static final String CHANNEL_ID = "bone_engine";
    private static BoneApp instance;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        ensureNotificationChannel(this);
    }

    public static void ensureNotificationChannel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                context.getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(context.getString(R.string.channel_description));
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    public static BoneApp get() {
        return instance;
    }
}
