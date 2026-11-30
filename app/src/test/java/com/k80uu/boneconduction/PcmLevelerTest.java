package com.k80uu.boneconduction;

import static org.junit.Assert.*;

import java.util.Locale;
import java.util.Random;
import org.junit.Test;

public class PcmLevelerTest {
    private static final int RATE = 48000;

    @Test public void peakOnlyPreservesQuietAndFitsLoudSignalsWithoutFlattening() {
        PcmLeveler peak = new PcmLeveler(50), boost = new PcmLeveler(50);
        for (int i = 0; i < RATE; i++) {
            int quiet = i < RATE / 2 ? 3000 : 7700;
            int p = peak.sample(quiet, PcmLeveler.PEAK_ONLY);
            int b = boost.sample(quiet, PcmLeveler.BOOST);
            if (i > 240 && i < RATE / 2) { assertEquals(quiet, p); assertEquals(3900, b); }
            if (i > RATE / 2 + 240) assertEquals(quiet, p);
        }
        for (int i = 0; i < RATE; i++) {
            int x = (int) Math.round(15000 * Math.sin(2 * Math.PI * 1000 * i / RATE));
            int y = peak.sample(x, PcmLeveler.PEAK_ONLY);
            assertTrue(Math.abs(y) <= 8000);
            if (i >= RATE / 2) assertEquals(Math.round(x * 8000.0 / 15000), y, 1);
        }
    }

    @Test public void switchingBoostAndPeakOnlyKeepsDelayAndRamps() {
        PcmLeveler proc = new PcmLeveler(50);
        int prev = 0;
        for (int i = 0; i < RATE; i++) {
            int mode = i < 10000 || i >= 20000 ? PcmLeveler.BOOST : PcmLeveler.PEAK_ONLY;
            int y = proc.sample(3000, mode);
            if (i > 240) assertTrue(Math.abs(y - prev) <= 10);
            if (i == 15000) assertEquals(3000, y);
            if (i == 9999 || i == RATE - 1) assertEquals(3900, y);
            prev = y;
        }
    }

    @Test public void quietAndLoudTones() {
        for (int hz : new int[]{20, 37, 40, 1000}) {
            for (int amplitude : new int[]{4000, 30000}) {
                PcmLeveler proc = new PcmLeveler(35);
                double dryPower = 0, wetPower = 0, sin = 0, cos = 0;
                int dryClip = 0, peak = 0;
                for (int i = 0; i < 2 * RATE; i++) {
                    double phase = i * (2 * Math.PI * hz / RATE);
                    int raw = (int) Math.round(amplitude * Math.sin(phase)) * 35 / 100;
                    int dry = PcmTone.limit(raw), wet = proc.sample(raw, PcmLeveler.BOOST);
                    assertTrue(Math.abs(wet) <= 8000);
                    if (i < RATE) continue;
                    dryPower += (double) dry * dry;
                    wetPower += (double) wet * wet;
                    sin += wet * Math.sin(phase);
                    cos += wet * Math.cos(phase);
                    peak = Math.max(peak, Math.abs(wet));
                    if (Math.abs(raw) > 8192) dryClip++;
                }
                double fundamental = 2 * (sin * sin + cos * cos) / RATE;
                double residual = 100 * Math.sqrt(Math.max(0, wetPower - fundamental) / fundamental);
                double db = 10 * Math.log10(wetPower / dryPower);
                System.out.printf(Locale.ROOT, "%d Hz input=%d: RMS %+.2f dB; THD+N %.3f%%; peak %d; hard clips %d -> 0%n",
                        hz, amplitude, db, residual, peak, dryClip);
                assertTrue(residual < 0.12);
                if (amplitude == 4000) assertEquals(3.52, db, 0.02);
                else { assertTrue(dryClip > 0); assertEquals(8000, peak); }
            }
        }
    }

    @Test public void impulsesAtEveryBlockOffsetStayBelowHeadroomWithoutLosingThePeak() {
        for (int offset = 0; offset < 240; offset++) {
            PcmLeveler proc = new PcmLeveler(200);
            int at = 720 + offset;
            for (int i = 0; i <= at + 241; i++) {
                int x = i == at ? 65534 : i == at + 1 ? -65536 : 0;
                int y = proc.sample(x, PcmLeveler.BOOST);
                if (i == at + 240) assertTrue(y >= 7999 && y <= 8000);
                else if (i == at + 241) assertEquals(-8000, y);
                else assertEquals(0, y);
            }
        }
    }

    @Test public void switchesPreserveBypassAndOldClarityProcessing() {
        Random rng = new Random(42);
        PcmTone old = new PcmTone(), current = new PcmTone();
        int[] aligned = new int[240];
        PcmLeveler proc = new PcmLeveler(57);
        for (int i = 0; i < RATE; i++) {
            int l = (short) rng.nextInt(), r = (short) rng.nextInt();
            boolean clarity = i % 2000 < 1500;
            int mode = i >= 5000 && i < 20000 ? PcmLeveler.BOOST : PcmLeveler.RAW;
            int dry = old.sample(l, r, 57, clarity);
            int y = proc.sample(current.scaled(l, r, 57, clarity), mode);
            assertTrue(Math.abs(y) <= 8192);
            if (i < 5000 || i >= 20240) assertEquals(aligned[i % aligned.length], y);
            aligned[i % aligned.length] = dry;
            if (i >= 5240 && i < 20000) assertTrue(Math.abs(y) <= 8000);
        }
    }

    @Test public void doesNotIncreaseEffectiveGainPastConsent() {
        for (int gain : new int[]{10, 35, 64, 65, 66, 100, 200}) {
            PcmLeveler proc = new PcmLeveler(gain);
            int y = 0;
            for (int i = 0; i < 1000; i++) y = proc.sample(10 * gain, PcmLeveler.BOOST);
            int expected = gain < 66 ? Math.min(650, 15 * gain) : 10 * gain;
            assertEquals(expected, y);
        }
    }

    @Test public void quietMusicWithDrumHitsGainsAverageLevel() {
        int gain = 40;
        PcmLeveler proc = new PcmLeveler(gain);
        double dryPower = 0, wetPower = 0;
        int dryClip = 0, wetPeak = 0;
        for (int i = 0; i < 5 * RATE + 240; i++) {
            double t = i / (double) RATE, beat = (i % RATE) / (double) RATE;
            int raw = i < 5 * RATE ? (int) Math.round((3200 * Math.sin(2 * Math.PI * 440 * t)
                    + 1800 * Math.sin(2 * Math.PI * 660 * t)
                    + 26000 * Math.exp(-beat * 65) * Math.sin(2 * Math.PI * 80 * t)) * gain / 100) : 0;
            int dry = PcmTone.limit(raw), wet = proc.sample(raw, PcmLeveler.BOOST);
            dryPower += (double) dry * dry;
            wetPower += (double) wet * wet;
            if (Math.abs(raw) > 8192) dryClip++;
            wetPeak = Math.max(wetPeak, Math.abs(wet));
        }
        double db = 10 * Math.log10(wetPower / dryPower);
        System.out.printf(Locale.ROOT, "5 s synthetic music, gain %d%%: RMS %+.2f dB; peak %d; hard clips %d -> 0%n", gain, db, wetPeak, dryClip);
        assertTrue(db > 1 && dryClip > 0 && wetPeak <= 8000);
    }

    @Test public void midrangeRecoversAfterAnIsolatedKick() {
        PcmLeveler hit = new PcmLeveler(40), reference = new PcmLeveler(40);
        double after = 0, withoutKick = 0;
        for (int i = 0; i < RATE; i++) {
            double t = i / (double) RATE, kickTime = t - 0.5;
            double mid = 3000 * Math.sin(2 * Math.PI * 1000 * t);
            double kick = kickTime >= 0 && kickTime < .05 ? 28600 * Math.pow(Math.sin(Math.PI * kickTime / .05), 2)
                    * Math.sin(2 * Math.PI * 80 * kickTime) : 0;
            int y = hit.sample((int) Math.round(mid + kick) * 40 / 100, PcmLeveler.BOOST);
            int ref = reference.sample((int) Math.round(mid) * 40 / 100, PcmLeveler.BOOST);
            assertTrue(Math.abs(y) <= 8000);
            if (i >= 31440 && i < 31920) { // 100–110 ms after the delayed kick ends
                after += (double) y * y;
                withoutKick += (double) ref * ref;
            }
        }
        double db = 10 * Math.log10(after / withoutKick);
        System.out.printf(Locale.ROOT, "100-110 ms post-kick: %+.2f dB%n", db);
        assertTrue(db > -1.0 && db <= 0.01);
    }

    @Test public void switchingDoesNotCancelOppositePhaseAudio() {
        PcmLeveler proc = new PcmLeveler(40);
        for (int i = 0; i < 2880; i++) {
            int x = (int) Math.round(1200 * Math.cos(2 * Math.PI * 500 * i / RATE));
            int mode = i >= 960 && i < 1920 ? PcmLeveler.BOOST : PcmLeveler.RAW;
            int y = proc.sample(x, mode);
            if (i >= 240) assertTrue("dip at " + i, Math.abs(y) >= Math.abs(x) - 1);
        }
    }
}
