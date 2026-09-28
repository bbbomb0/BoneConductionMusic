package com.k80uu.boneconduction;

import android.media.audiofx.AudioEffect;
import android.media.audiofx.DynamicsProcessing;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SessionMuter {
    private static final Pattern SESSION = Pattern.compile("sessionId[\\s:=]+(\\d+)");
    private static final Pattern UID = Pattern.compile("(?:u(?:id)?/pid|uid)\\s*[:=]?\\s*(\\d+)");
    private static final long POLL_MS = 1500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Integer, AudioEffect> effects = new HashMap<>();
    private final Set<Integer> ownSessions = new HashSet<>();
    private final int ownUid = Process.myUid();
    private boolean running;
    private int detected;
    private String note = "未启动";

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            pollOnce();
            if (running) handler.postDelayed(this, POLL_MS);
        }
    };

    public void noteOwnSession(int sessionId) {
        if (sessionId > 0) ownSessions.add(sessionId);
    }

    public void start() {
        if (running) return;
        if (!ShizukuBridge.hasPermission()) {
            note = "没有 Shizuku 权限，原声不会自动静音";
            return;
        }
        running = true;
        note = "正在检测外部音频会话";
        handler.post(poll);
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(poll);
        releaseAll();
        note = "已停止";
    }

    public String statusLine() {
        return "外部会话 " + detected + " · 已静音 " + effects.size() + " · " + note;
    }

    private void pollOnce() {
        String dump = ShizukuBridge.runShell("dumpsys audio", 6000);
        if (dump == null) {
            note = "dumpsys audio 失败";
            return;
        }
        ArrayList<Integer> externalSessions = new ArrayList<>();
        for (String line : dump.split("\\n")) {
            if (!line.contains("AudioPlaybackConfiguration")) continue;
            Matcher uidMatcher = UID.matcher(line);
            Matcher sessionMatcher = SESSION.matcher(line);
            if (!uidMatcher.find() || !sessionMatcher.find()) continue;
            try {
                int uid = Integer.parseInt(uidMatcher.group(1));
                int session = Integer.parseInt(sessionMatcher.group(1));
                if (uid != ownUid && session > 0 && !ownSessions.contains(session)) {
                    externalSessions.add(session);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        detected = externalSessions.size();
        for (int session : externalSessions) {
            if (!effects.containsKey(session)) {
                AudioEffect effect = attachMute(session);
                if (effect != null) effects.put(session, effect);
            }
        }
        Iterator<Map.Entry<Integer, AudioEffect>> iterator = effects.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, AudioEffect> entry = iterator.next();
            if (!externalSessions.contains(entry.getKey())) {
                release(entry.getValue());
                iterator.remove();
            }
        }
        note = effects.isEmpty()
                ? (detected == 0 ? "当前没有外部播放会话" : "检测到会话，但设备拒绝挂载静音效果")
                : "原声静音工作中";
    }

    private AudioEffect attachMute(int sessionId) {
        DynamicsProcessing effect = null;
        try {
            DynamicsProcessing.Config config = new DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION,
                    2, false, 0, false, 0, false, 0, false)
                    .setInputGainAllChannelsTo(-80.0f)
                    .build();
            effect = new DynamicsProcessing(Integer.MAX_VALUE, sessionId, config);
            if (effect.setEnabled(true) != AudioEffect.SUCCESS) {
                effect.release();
                return null;
            }
            return effect;
        } catch (Throwable ignored) {
            if (effect != null) effect.release();
            return null;
        }
    }

    private void releaseAll() {
        for (AudioEffect effect : effects.values()) release(effect);
        effects.clear();
        detected = 0;
    }

    private static void release(AudioEffect effect) {
        try {
            effect.setEnabled(false);
        } catch (Throwable ignored) {
        }
        try {
            effect.release();
        } catch (Throwable ignored) {
        }
    }
}
