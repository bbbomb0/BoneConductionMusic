package com.k80uu.boneconduction;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.service.quicksettings.TileService;

public final class HapticService extends Service {
    public static final String ACTION_START_SYSTEM = "com.k80uu.boneconduction.START_SYSTEM";
    public static final String ACTION_START_MIC = "com.k80uu.boneconduction.START_MIC";
    public static final String ACTION_STOP = "com.k80uu.boneconduction.STOP";
    public static final String ACTION_RELOAD = "com.k80uu.boneconduction.RELOAD";
    public static final String EXTRA_RESULT_CODE = "projection_result_code";
    public static final String EXTRA_RESULT_DATA = "projection_result_data";

    private static final String CHANNEL = BoneApp.CHANNEL_ID;
    private static final int NOTIFICATION_ID = 64018;
    private static volatile boolean alive;
    private static volatile boolean running;
    private static volatile int activeSource = Prefs.SOURCE_SYSTEM;
    private static volatile int publicPeak;
    private static volatile String publicStatus = "已停止";
    private static HapticService instance;

    /** Called on the main thread; finishes native cleanup before the Activity exits. */
    public static void stopForSafetyExit() {
        HapticService current = instance;
        if (current != null) current.stopEverything(true);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateStatus();
            if (alive) handler.postDelayed(this, 1000);
        }
    };

    private Prefs prefs;
    private CaptureEngine engine;
    private AudioRouter router;
    private MediaProjection projection;
    private boolean directPcmActive;
    private PowerManager.WakeLock wakeLock;

    public static boolean isAlive() {
        return alive;
    }

    public static boolean isRunning() {
        return running;
    }

    public static int activeSource() {
        return activeSource;
    }

    public static String status() {
        return publicStatus;
    }

    public static int inputPeak() {
        return publicPeak;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        alive = true;
        prefs = new Prefs(this);
        router = new AudioRouter(this);
        ensureChannel();
        handler.post(ticker);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_RELOAD : intent.getAction();
        if (action == null) action = ACTION_RELOAD;
        if (ACTION_STOP.equals(action)) {
            stopEverything(true);
            return START_NOT_STICKY;
        }
        if (ACTION_START_MIC.equals(action)) {
            startForegroundCompat(Prefs.SOURCE_MIC);
            releaseProjection();
            startEngine(Prefs.SOURCE_MIC);
        } else if (ACTION_START_SYSTEM.equals(action)) {
            startForegroundCompat(Prefs.SOURCE_SYSTEM);
            if (obtainProjection(intent)) startEngine(Prefs.SOURCE_SYSTEM);
            else {
                publicStatus = "录屏授权无效";
                stopEverything(true);
            }
        } else if (ACTION_RELOAD.equals(action) && running) {
            startForegroundCompat(activeSource);
            startEngine(activeSource);
        }
        return START_NOT_STICKY;
    }

    private void startForegroundCompat(int source) {
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            int type = source == Prefs.SOURCE_MIC
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    : ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            startForeground(NOTIFICATION_ID, notification, type);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private boolean obtainProjection(Intent intent) {
        if (projection != null) return true;
        int code = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent data;
        if (Build.VERSION.SDK_INT >= 33) data = intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent.class);
        else data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        if (code == 0 || data == null) return false;
        try {
            MediaProjectionManager manager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            projection = manager.getMediaProjection(code, data);
            if (projection == null) return false;
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    publicStatus = "录屏授权已被系统撤销";
                    projection = null;
                    stopEverything(true);
                }
            }, handler);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void startEngine(int source) {
        stopPipeline();
        if (!HighGainConsent.isGainAllowed(prefs.gainPercent())) {
            publicStatus = "高增益尚未确认，请打开应用完成安全提示";
            updateNotification();
            return;
        }
        activeSource = source;
        prefs.setLastSource(source);
        directPcmActive = K80UDevice.isTarget()
                && (prefs.directPcmRoute() || source == Prefs.SOURCE_MIC);
        if (prefs.earpiece() && !directPcmActive) router.startEarpiece();
        CaptureOutput output = directPcmActive
                ? new PcmRouteSink(this, prefs.gainPercent(), prefs, source == Prefs.SOURCE_SYSTEM)
                : new HapticOggSink(this, prefs, source);
        engine = new CaptureEngine(this, source, projection, output);
        if (!engine.start()) {
            publicStatus = "引擎启动失败：" + engine.statusLine();
            stopPipeline();
            updateNotification();
            return;
        }
        acquireWakeLock();
        running = true;
        updateStatus();
        requestTileRefresh();
    }

    private void stopPipeline() {
        running = false;
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        router.restore();
        directPcmActive = false;
        publicPeak = 0;
        releaseWakeLock();
    }

    private void stopEverything(boolean stopService) {
        stopPipeline();
        releaseProjection();
        publicStatus = "已停止";
        requestTileRefresh();
        if (stopService) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } catch (Throwable ignored) {
            }
            stopSelf();
        }
    }

    private void releaseProjection() {
        MediaProjection old = projection;
        projection = null;
        if (old != null) {
            try {
                old.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    private void updateStatus() {
        if (engine != null && running) {
            publicStatus = engine.statusLine();
            publicPeak = engine.peakValue();
        }
        updateNotification();
    }

    private void ensureChannel() {
        BoneApp.ensureNotificationChannel(this);
    }

    private Notification buildNotification() {
        Intent settings = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent content = PendingIntent.getActivity(this, 1, settings, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stop = new Intent(this, HapticService.class).setAction(ACTION_STOP);
        PendingIntent stopAction = PendingIntent.getService(this, 2, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String title = getString(running
                ? R.string.notification_title_running
                : R.string.notification_title_ready);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_haptic)
                .setContentTitle(title)
                .setContentText(publicStatus.replace('\n', ' '))
                .setStyle(new Notification.BigTextStyle().bigText(publicStatus))
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "停止", stopAction).build())
                .build();
    }

    private void updateNotification() {
        if (!alive) return;
        try {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification());
        } catch (Throwable ignored) {
        }
    }

    private void acquireWakeLock() {
        if (wakeLock != null) return;
        PowerManager manager = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bone:engine");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }

    private void releaseWakeLock() {
        if (wakeLock == null) return;
        try {
            if (wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {
        }
        wakeLock = null;
    }

    private void requestTileRefresh() {
        try {
            TileService.requestListeningState(this, new ComponentName(this, HapticTileService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        instance = null;
        alive = false;
        handler.removeCallbacks(ticker);
        stopPipeline();
        releaseProjection();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public static void startMicrophone(Context context) {
        Intent intent = new Intent(context, HapticService.class).setAction(ACTION_START_MIC);
        context.startForegroundService(intent);
    }

    public static void startSystem(Context context, int resultCode, Intent resultData) {
        Intent intent = new Intent(context, HapticService.class)
                .setAction(ACTION_START_SYSTEM)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, resultData);
        context.startForegroundService(intent);
    }

    public static void stop(Context context) {
        context.startService(new Intent(context, HapticService.class).setAction(ACTION_STOP));
    }

    public static void reload(Context context) {
        if (alive) context.startService(new Intent(context, HapticService.class).setAction(ACTION_RELOAD));
    }
}
