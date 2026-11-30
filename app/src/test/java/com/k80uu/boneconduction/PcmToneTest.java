package com.k80uu.boneconduction;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Locale;
import java.util.Random;
import org.junit.Test;

public class PcmToneTest {
    @Test public void bypassMatchesOriginalAtAllGainSettings() {
        PcmTone tone = new PcmTone();
        Random random = new Random(1);
        for (int gain = 10; gain <= 200; gain++) {
            for (int i = 0; i < 300; i++) {
                int left = (short) random.nextInt();
                int right = (short) random.nextInt();
                int dry = ((left + right) / 2) * gain / 100;
                assertEquals(Math.max(-8192, Math.min(8192, dry)), tone.sample(left, right, gain, false));
            }
        }
    }

    @Test public void attenuatesBassButPreservesUpperMids() {
        double bass = responseDb(100);
        double speech = responseDb(2000);
        System.out.printf(Locale.ROOT, "100 Hz: %.2f dB; 2000 Hz: %.2f dB%n", bass, speech);
        assertTrue(bass < -4.5 && bass > -6.1);
        assertTrue(speech > -0.3 && speech <= 0);
    }

    private double responseDb(int hz) {
        PcmTone tone = new PcmTone();
        double input = 0, output = 0;
        for (int i = 0; i < 48000; i++) {
            int x = (int) Math.round(4000 * Math.sin(2 * Math.PI * hz * i / 48000));
            int y = tone.sample(x, x, 100, true);
            if (i >= 24000) { input += x * x; output += y * y; }
        }
        return 10 * Math.log10(output / input);
    }

    @Test public void fadesBothWaysAndReturnsToExactBypass() {
        PcmTone tone = new PcmTone();
        int last = 4000;
        for (boolean enabled : new boolean[]{true, false}) {
            for (int i = 0; i < 480; i++) {
                int next = tone.sample(4000, 4000, 100, enabled);
                assertTrue(Math.abs(next - last) < 16);
                last = next;
            }
            assertEquals(enabled ? 2000 : 4000, last);
        }
    }

    @Test public void fullScaleStepsStayWithinOriginalCeiling() {
        PcmTone tone = new PcmTone();
        for (int i = 0; i < 4000; i++) {
            int x = i % 800 < 400 ? -32768 : 32767;
            int y = tone.sample(x, x, 200, i % 1100 < 900);
            assertTrue(Math.abs(y) <= 8192);
            if (i % 400 == 0) assertEquals(x < 0 ? -8192 : 8192, y);
        }
    }
}
