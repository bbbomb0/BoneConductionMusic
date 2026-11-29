import android.content.Context;
import android.media.AudioManager;
import android.os.Looper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/** One-shot HAL policy notification after verified PCM release; never selects a source. */
public final class PcmHandoff {
    public static void main(String[] args) {
        try {
            Process setting = new ProcessBuilder("/system/bin/cmd", "settings", "get", "system", "haptic_media_feedback").start();
            if (!setting.waitFor(2, TimeUnit.SECONDS)) {
                setting.destroyForcibly();
                throw new IllegalStateException("setting_timeout");
            }
            String enabled;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(setting.getInputStream()))) {
                enabled = reader.readLine();
            }
            if (setting.exitValue() != 0 || !"1".equals(enabled)) {
                System.out.println("HAL_REEVAL=skipped_system_setting_off_or_unknown");
                System.exit(0);
            }
            Looper.prepareMainLooper();
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object thread = activityThread.getMethod("systemMain").invoke(null);
            Context context = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) throw new IllegalStateException("audio_service_unavailable");
            audio.setParameters("mediaHapticFeedback=enable");
            System.out.println("HAL_REEVAL=requested source_not_forced=1");
            System.exit(0);
        } catch (Throwable failure) {
            System.err.println("HAL_REEVAL=failed " + failure);
            System.exit(1);
        }
    }
}
