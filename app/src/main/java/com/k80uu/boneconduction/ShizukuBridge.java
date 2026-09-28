package com.k80uu.boneconduction;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

public final class ShizukuBridge {
    public static final int REQUEST_CODE = 23063;

    private ShizukuBridge() {}

    public static boolean binderAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean hasPermission() {
        try {
            return binderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void requestPermission() {
        if (!binderAlive()) return;
        try {
            Shizuku.requestPermission(REQUEST_CODE);
        } catch (Throwable ignored) {
        }
    }

    public static boolean openManager(Context context) {
        try {
            Intent intent = context.getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (intent == null) return false;
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String statusText() {
        if (!binderAlive()) return "Shizuku 未运行";
        return hasPermission() ? "Shizuku 已授权" : "Shizuku 等待授权";
    }

    @SuppressWarnings("deprecation")
    public static String runShell(String command, long timeoutMs) {
        if (!hasPermission()) return null;
        Process process = null;
        try {
            Method factory = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            factory.setAccessible(true);
            process = (Process) factory.invoke(null,
                    new String[]{"sh", "-c", command}, null, null);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            Process target = process;
            Thread reader = new Thread(() -> copy(target.getInputStream(), bytes), "shizuku-output");
            reader.start();
            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroy();
                return null;
            }
            reader.join(500);
            return bytes.toString(StandardCharsets.UTF_8.name());
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void copy(InputStream input, ByteArrayOutputStream output) {
        byte[] buffer = new byte[4096];
        try (InputStream in = input) {
            int read;
            while ((read = in.read(buffer)) >= 0) {
                output.write(buffer, 0, read);
            }
        } catch (Throwable ignored) {
        }
    }
}
