package com.k80uu.boneconduction;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;

import com.gaolou.boneconduction.OggEncoder;

import java.io.File;
import java.util.ArrayDeque;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class HapticOggSink implements CaptureOutput {
    private static final String TAG = "BoneOgg";
    private static final int RATE = 48000;
    // Short segments keep the replay path responsive to pause/stop. A longer
    // queue would turn capture into a visibly delayed second player.
    private static final int SEGMENT_FRAMES = RATE / 5;
    private static final int INPUT_CH = 2;
    private static final int OUTPUT_CH = 3;
    private static final int QUEUE_CAPACITY = 3;

    public interface SessionListener {
        void onSessionId(int sessionId);
    }

    private final Context context;
    private final Prefs prefs;
    private final int segmentGainPercent;
    private final PcmProcessor monoProcessor = new PcmProcessor(RATE);
    private final DspParameters monoParameters;
    private final boolean replayAudio;
    private final boolean earpiece;
    private final short[] accumulator = new short[SEGMENT_FRAMES * INPUT_CH];
    private final ArrayBlockingQueue<short[]> encodeQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final ArrayDeque<File> playbackQueue = new ArrayDeque<>();
    private final AtomicInteger dropped = new AtomicInteger();
    private final AtomicInteger encoded = new AtomicInteger();
    private final AtomicInteger encodeErrors = new AtomicInteger();
    private volatile boolean running;
    private volatile int peak;
    private volatile int outputSessionId;
    private volatile int capturedSegments;
    private volatile String error;
    private volatile String formatProbe = "等待首个 OGG 分片";
    private volatile SessionListener sessionListener;
    private int accumulatorFrames;
    private long sequence;
    private File segmentDirectory;
    private Thread encoderThread;
    private HandlerThread playerThread;
    private Handler playerHandler;
    private boolean playerRunning;
    private MediaPlayer current;
    private MediaPlayer next;
    private File currentFile;
    private File nextFile;
    private HapticOutput fallback;
    private String fallbackReason;

    public HapticOggSink(Context context, Prefs prefs, int source) {
        this.context = context.getApplicationContext();
        this.prefs = prefs;
        this.segmentGainPercent = prefs.gainPercent();
        this.monoParameters=DspParameters.original(segmentGainPercent);
        this.replayAudio = source == Prefs.SOURCE_SYSTEM && prefs.replayAudio();
        this.earpiece = prefs.earpiece();
    }

    public void setSessionListener(SessionListener listener) {
        sessionListener = listener;
    }

    public boolean start() {
        if (running) return true;
        if(!HighGainConsent.isGainAllowed(segmentGainPercent)){
            error="66% 及以上兼容输出增益需先完成安全确认";return false;
        }
        boolean hapticPlaybackSupported = Build.VERSION.SDK_INT >= 29 && AudioManager.isHapticPlaybackSupported();
        boolean oggAvailable = OggEncoder.isAvailable();
        if (!hapticPlaybackSupported || !oggAvailable) {
            fallbackReason = !oggAvailable ? "OGG 编码器不可用" : "设备不支持系统音频触觉";
            fallback = new HapticOutput(context, replayAudio, earpiece, segmentGainPercent);
            return fallback.start();
        }
        segmentDirectory = new File(context.getCacheDir(), "bone_haptic_segments");
        clearDirectory(segmentDirectory);
        if (!segmentDirectory.mkdirs() && !segmentDirectory.isDirectory()) {
            error = "无法创建应用私有临时分片目录";
            return false;
        }
        running = true;
        playerRunning = true;
        playerThread = new HandlerThread("bone-ogg-player", Process.THREAD_PRIORITY_AUDIO);
        playerThread.start();
        playerHandler = new Handler(playerThread.getLooper());
        encoderThread = new Thread(this::encodeLoop, "bone-ogg-encoder");
        encoderThread.start();
        return true;
    }

    public int chunkFrames() {
        return 1920;
    }

    public void onChunk(short[] stereo, int shortCount, int peakValue) {
        peak = peakValue;
        if (!running) {
            if (fallback != null) fallback.write(stereo, shortCount);
            return;
        }
        int frames = shortCount / INPUT_CH;
        capturedSegments += frames;
        int offsetFrames = 0;
        while (offsetFrames < frames) {
            int count = Math.min(frames - offsetFrames, SEGMENT_FRAMES - accumulatorFrames);
            System.arraycopy(stereo, offsetFrames * INPUT_CH,
                    accumulator, accumulatorFrames * INPUT_CH, count * INPUT_CH);
            accumulatorFrames += count;
            offsetFrames += count;
            if (accumulatorFrames == SEGMENT_FRAMES) enqueueSegment();
        }
    }

    private void enqueueSegment() {
        short[] segment = accumulator.clone();
        accumulatorFrames = 0;
        if (!encodeQueue.offer(segment)) {
            encodeQueue.poll();
            dropped.incrementAndGet();
            encodeQueue.offer(segment);
        }
    }

    private void encodeLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        short[] output = new short[SEGMENT_FRAMES * OUTPUT_CH];
        while (running || !encodeQueue.isEmpty()) {
            short[] input;
            try {
                input = encodeQueue.poll(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                if (!running) break;
                continue;
            }
            if (input == null) continue;
            if(!HighGainConsent.isGainAllowed(segmentGainPercent)){
                error="兼容输出增益确认已撤销";running=false;break;
            }
            // Same averaged mono/output gain/final digital limit as PCM. OGG is packaging only.
            byte[] mono=monoProcessor.process(input,input.length,monoParameters);
            for (int frame = 0; frame < SEGMENT_FRAMES; frame++) {
                short left = input[frame * INPUT_CH];
                short right = input[frame * INPUT_CH + 1];
                int base = frame * OUTPUT_CH;
                output[base] = replayAudio ? scaleAndClip(left, segmentGainPercent) : 0;
                output[base + 1] = replayAudio ? scaleAndClip(right, segmentGainPercent) : 0;
                output[base + 2] = (short)((mono[frame*2]&255)|(mono[frame*2+1]<<8));
            }
            File file = new File(segmentDirectory, "segment-" + sequence++ + ".ogg");
            int result = OggEncoder.encode(output, SEGMENT_FRAMES, OUTPUT_CH, RATE, 0.3f, file.getAbsolutePath());
            if (result != 0) {
                encodeErrors.incrementAndGet();
                error = "OGG 编码失败 " + result;
                continue;
            }
            encoded.incrementAndGet();
            if (encoded.get() == 1) formatProbe = probeFormat(file);
            playerHandler.post(() -> enqueueForPlayback(file));
        }
    }

    private String probeFormat(File file) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            if (extractor.getTrackCount() == 0) return "OGG 无可读取音轨";
            MediaFormat format = extractor.getTrackFormat(0);
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : -1;
            int haptics = format.containsKey("haptic-channel-count")
                    ? format.getInteger("haptic-channel-count") : 0;
            return "OGG 声道 " + channels + " · 触觉声道 " + haptics;
        } catch (Throwable failure) {
            return "OGG 检查失败：" + failure.getClass().getSimpleName();
        } finally {
            extractor.release();
        }
    }

    private void enqueueForPlayback(File file) {
        if (!playerRunning) {
            file.delete();
            return;
        }
        while (playbackQueue.size() >= QUEUE_CAPACITY) {
            File stale = playbackQueue.pollFirst();
            if (stale != null) stale.delete();
            dropped.incrementAndGet();
        }
        playbackQueue.addLast(file);
        pumpPlayer();
    }

    private void pumpPlayer() {
        if (!playerRunning) return;
        if (current == null) {
            File file = playbackQueue.pollFirst();
            if (file == null) return;
            current = open(file);
            if (current == null) {
                pumpPlayer();
                return;
            }
            currentFile = file;
            try {
                current.start();
            } catch (Throwable failure) {
                release(current, currentFile);
                current = null;
                currentFile = null;
                error = "MediaPlayer 启动失败：" + failure.getClass().getSimpleName();
                pumpPlayer();
                return;
            }
        }
        if (next == null) {
            File file = playbackQueue.pollFirst();
            if (file == null) return;
            next = open(file);
            if (next == null) {
                pumpPlayer();
                return;
            }
            nextFile = file;
            try {
                current.setNextMediaPlayer(next);
            } catch (Throwable failure) {
                release(next, nextFile);
                next = null;
                nextFile = null;
                error = "OGG 分片衔接失败：" + failure.getClass().getSimpleName();
            }
        }
    }

    private MediaPlayer open(File file) {
        MediaPlayer player = new MediaPlayer();
        try {
            AudioAttributes.Builder attributes = new AudioAttributes.Builder()
                    .setUsage(earpiece
                            ? AudioAttributes.USAGE_VOICE_COMMUNICATION : AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL);
            if (Build.VERSION.SDK_INT >= 31) attributes.setHapticChannelsMuted(false);
            player.setAudioAttributes(attributes.build());
            player.setDataSource(file.getAbsolutePath());
            player.setOnCompletionListener(this::onCompletion);
            player.setOnErrorListener((failed, what, extra) -> {
                error = "MediaPlayer 错误 " + what + "/" + extra;
                onPlayerFailure(failed);
                return true;
            });
            player.prepare();
            SessionListener listener = sessionListener;
            outputSessionId = player.getAudioSessionId();
            if (listener != null) listener.onSessionId(outputSessionId);
            return player;
        } catch (Throwable failure) {
            try {
                player.release();
            } catch (Throwable ignored) {
            }
            file.delete();
            error = "打开 OGG 分片失败：" + failure.getClass().getSimpleName();
            return null;
        }
    }

    private void onCompletion(MediaPlayer player) {
        if (player == current) {
            release(current, currentFile);
            current = next;
            currentFile = nextFile;
            next = null;
            nextFile = null;
            pumpPlayer();
        } else if (player == next) {
            release(next, nextFile);
            next = null;
            nextFile = null;
        } else {
            release(player, null);
        }
    }

    private void onPlayerFailure(MediaPlayer player) {
        if (player == current) {
            release(current, currentFile);
            current = null;
            currentFile = null;
        } else if (player == next) {
            release(next, nextFile);
            next = null;
            nextFile = null;
        }
        pumpPlayer();
    }

    private static void release(MediaPlayer player, File file) {
        if (player != null) {
            try {
                player.setOnCompletionListener(null);
                player.setOnErrorListener(null);
                player.setNextMediaPlayer(null);
            } catch (Throwable ignored) {
            }
            try {
                player.reset();
                player.release();
            } catch (Throwable ignored) {
            }
        }
        if (file != null) file.delete();
    }

    private static short scaleAndClip(short value, int gainPercent) {
        return clip(value * gainPercent / 100);
    }

    private static short clip(int value) {
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
    }

    private static void clearDirectory(File directory) {
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isFile()) child.delete();
        }
    }

    public int outputSessionId() {
        return fallback == null ? outputSessionId : fallback.sessionId();
    }

    public boolean isRunning() {
        return running || (fallback != null && fallback.isRunning());
    }

    public String modeName() {
        return fallback == null ? "三声道 OGG ANDROID_HAPTIC=1"
                : fallback.modeName() + "（" + fallbackReason + "）";
    }

    public String statusLine() {
        if (fallback != null) return "兼容输出 · " + fallback.modeName();
        return modeName() + " · 峰值 " + peak + " · 已编 " + encoded.get()
                + " · 排队丢弃 " + dropped.get() + " · " + formatProbe
                + (error == null ? "" : "\n" + error);
    }

    public void stop() {
        if (fallback != null) {
            fallback.stop();
            fallback = null;
        }
        running = false;
        encodeQueue.clear();
        if (encoderThread != null) {
            encoderThread.interrupt();
            try {
                encoderThread.join(1500);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            encoderThread = null;
        }
        Handler handler = playerHandler;
        HandlerThread thread = playerThread;
        playerRunning = false;
        if (handler != null) {
            handler.post(() -> {
                release(current, currentFile);
                release(next, nextFile);
                current = null;
                next = null;
                currentFile = null;
                nextFile = null;
                File pending;
                while ((pending = playbackQueue.pollFirst()) != null) pending.delete();
            });
        }
        if (thread != null) {
            thread.quitSafely();
            try {
                thread.join(1200);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        playerHandler = null;
        playerThread = null;
        if (segmentDirectory != null) {
            clearDirectory(segmentDirectory);
            segmentDirectory.delete();
            segmentDirectory = null;
        }
        accumulatorFrames = 0;
    }
}
