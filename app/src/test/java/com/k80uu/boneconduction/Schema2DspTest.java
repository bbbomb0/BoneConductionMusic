package com.k80uu.boneconduction;

import java.lang.reflect.Method;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.junit.Test;
import static org.junit.Assert.*;

public class Schema2DspTest {
    @Test public void allTwelveScenePresetsRoundTripWithoutChangingCallerGain() {
        for (int preset = 1; preset <= 12; preset++) {
            DspParameters original = DspParameters.scenePreset(preset, 55);
            String encoded = DspSettings.encode(original);
            DspParameters decoded = DspSettings.decode(encoded, 55);
            assertEquals("schema version " + preset, original.schemaVersion, decoded.schemaVersion);
            assertEquals("gain is supplied by the caller", 55, decoded.gainPercent);
            assertTrue("preset " + preset, original.sameSignalPath(decoded));
        }
    }

    @Test public void highGainStagingIsNeutralUntilConsentAndOnlyWithinItsBands() {
        short[] input = PcmProcessorTest.tone(2048, 145, 24000);
        for (int gain : new int[]{66, 80, 120}) {
            DspParameters base = staged(gain, false, false);
            DspParameters locked = staged(gain, true, false);
            assertArrayEquals("gain=" + gain + " without consent",
                    new PcmProcessor(48000).process(input, input.length, base),
                    new PcmProcessor(48000).process(input, input.length, locked));
        }
        byte[] raw = new PcmProcessor(48000).process(input, input.length, staged(80, false, false));
        byte[] consented = new PcmProcessor(48000).process(input, input.length, staged(80, true, true));
        assertFalse("confirmed high-gain staging should alter the staged DSP path", java.util.Arrays.equals(raw, consented));

        assertFalse(java.util.Arrays.equals(
                new PcmProcessor(48000).process(input, input.length, staged(35, false, false)),
                new PcmProcessor(48000).process(input, input.length, staged(35, true, false))));
        assertArrayEquals("middle band has no additional compensation",
                new PcmProcessor(48000).process(input, input.length, staged(55, false, false)),
                new PcmProcessor(48000).process(input, input.length, staged(55, true, false)));
    }

    @Test public void attenuationOnlyBiquadsRemainInsideTheInputPeakBudget() {
        DspParameters p = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                .schema2().eq1(true, 145, 2.8, -12).eq2(true, 300, 1.2, -8)
                .eq3(true, 7500, .707, -6).build();
        short[] input = PcmProcessorTest.tone(48000, 145, 4000);
        byte[] output = new PcmProcessor(48000).process(input, input.length, p);
        assertTrue("negative-dB EQ cannot exceed the captured input budget", PcmProcessorTest.peak(output) <= 4000);
        double[] st = coherentStats(output, 24000, 145, 48000.0);
        double inRms = 4000.0 / Math.sqrt(2.0);
        double gainDb = 20.0 * Math.log10(Math.max(st[1], 1e-9) / inRms);
        assertTrue("expected ~-12 dB cut at 145 Hz, got " + gainDb + " dB", gainDb < -10.5 && gainDb > -14.0);
        assertTrue("linear EQ must not square-wave clip; THD+N=" + st[3] + "%", st[3] < 0.25);
    }

    @Test public void peakingBiquadMatchesAnalyticRbjWithoutBoostOrDistortion() {
        DspParameters p = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                .schema2().eq1(true, 130.0, 3.0, -4.5).build();
        double inRms = 4000.0 / Math.sqrt(2.0);
        for (int hz : new int[]{130, 300, 1000, 5000, 15000}) {
            short[] in = PcmProcessorTest.tone(48000 + 24000, hz, 4000);
            byte[] out = new PcmProcessor(48000).process(in, in.length, p);
            double[] st = coherentStats(out, 24000, hz, 48000.0);
            double measDb = 20.0 * Math.log10(Math.max(st[1], 1e-9) / inRms);
            double expDb = rbjPeakingDb(130.0, 3.0, -4.5, hz, 48000.0);
            assertEquals("peaking gain @" + hz + "Hz", expDb, measDb, 0.10);
            assertTrue("attenuation-only peaking boosted @" + hz + "Hz: " + measDb, measDb <= 0.05);
            assertTrue("peaking THD+N @" + hz + "Hz=" + st[3], st[3] <= 0.20);
        }
    }

    @Test public void highShelfBiquadMatchesAnalyticRbjAndHonorsQ() {
        DspParameters p = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                .schema2().eq3(true, 6000.0, 0.7071, -4.5).build();
        double inRms = 4000.0 / Math.sqrt(2.0);
        for (int hz : new int[]{300, 1000, 3000, 6000, 12000, 18000}) {
            short[] in = PcmProcessorTest.tone(48000 + 24000, hz, 4000);
            byte[] out = new PcmProcessor(48000).process(in, in.length, p);
            double[] st = coherentStats(out, 24000, hz, 48000.0);
            double measDb = 20.0 * Math.log10(Math.max(st[1], 1e-9) / inRms);
            double expDb = rbjHighShelfDb(6000.0, 0.7071, -4.5, hz, 48000.0);
            assertEquals("highShelf gain @" + hz + "Hz", expDb, measDb, 0.15);
            assertTrue("highShelf boosted passband @" + hz + "Hz: " + measDb, measDb <= 0.05);
            assertTrue("highShelf THD+N @" + hz + "Hz=" + st[3], st[3] <= 0.20);
        }
        DspParameters qLow = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                .schema2().eq3(true, 6000.0, 0.45, -6.0).build();
        DspParameters qHigh = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                .schema2().eq3(true, 6000.0, 1.40, -6.0).build();
        short[] probe = PcmProcessorTest.tone(48000 + 12000, 4200, 4000);
        double r1 = coherentStats(new PcmProcessor(48000).process(probe, probe.length, qLow), 12000, 4200, 48000.0)[1];
        double r2 = coherentStats(new PcmProcessor(48000).process(probe, probe.length, qHigh), 12000, 4200, 48000.0)[1];
        double qDiffDb = Math.abs(20.0 * Math.log10(Math.max(r1, 1e-9) / Math.max(r2, 1e-9)));
        assertTrue("highShelf ignored Q parameter; diffDb=" + qDiffDb, qDiffDb >= 0.30);
    }

    @Test public void biquadsRemainStableAcrossSampleRatesAndLookaheadScales() {
        double la48 = -1, la96 = -1;
        for (int rate : new int[]{8000, 16000, 44100, 48000, 96000, 192000}) {
            DspParameters extreme = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                    .schema2().eq1(true, 100.0, 20.0, -24.0).eq2(true, 220.0, 20.0, -24.0)
                    .eq3(true, 14000.0, 20.0, -24.0).build();
            short[] impulse = new short[(rate / 2) * 2];
            impulse[0] = impulse[1] = 10000;
            PcmProcessor dsp = new PcmProcessor(rate);
            byte[] out = dsp.process(impulse, impulse.length, extreme);
            assertTrue("non-finite RMS at rate=" + rate, Double.isFinite(dsp.outputRms()));
            int tailPeak = 0;
            for (int i = rate / 2 - 200; i < rate / 2; i++) tailPeak = Math.max(tailPeak, Math.abs(sampleAt(out, i)));
            assertTrue("unstable tail at rate=" + rate + " peak=" + tailPeak, tailPeak <= 50);
            if (rate == 48000 || rate == 96000) {
                DspParameters la = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                        .lookahead(true).build();
                short[] im = new short[1000 * 2];
                im[0] = im[1] = 2000;
                byte[] lo = new PcmProcessor(rate).process(im, im.length, la);
                int first = -1;
                for (int i = 0; i < 1000; i++) if (Math.abs(sampleAt(lo, i)) > 500) { first = i; break; }
                assertTrue("lookahead impulse missing at " + rate, first > 0);
                if (rate == 48000) la48 = first * 1000.0 / rate;
                else la96 = first * 1000.0 / rate;
            }
        }
        assertEquals("lookahead ms must scale with sample rate", la48, la96, 0.15);
    }

    @Test public void lookaheadMaxDelayDoesNotAliasFutureRingSlots() {
        DspParameters p = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                .lookahead(true).delay(100.0).build();
        short[] s = new short[5400 * 2];
        s[0] = s[1] = 7000;
        s[2] = s[3] = -7000;
        byte[] clean = new PcmProcessor(48000).process(s, s.length, p);
        int delayIdx = 4800 + AudioSync.lookaheadFrames(48000);
        for (int k = -3; k <= 1; k++) {
            int idx = delayIdx + k;
            short v = (k & 1) == 0 ? (short) 8000 : (short) -8000;
            s[2 * idx] = s[2 * idx + 1] = v;
        }
        byte[] withFuture = new PcmProcessor(48000).process(s, s.length, p);
        for (int i = delayIdx - 10; i <= delayIdx + 10; i++) {
            assertEquals("ring aliasing at frame " + i, sampleAt(clean, i), sampleAt(withFuture, i));
        }
    }

    @Test public void lookaheadAttackAndDisableToggleHaveSmoothSteps() {
        DspParameters on = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                .lookahead(true).build();
        DspParameters off = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100).build();
        short[] stepIn = new short[600 * 2];
        for (int i = 0; i < 300; i++) stepIn[2 * i] = stepIn[2 * i + 1] = 4000;
        for (int i = 300; i < 340; i++) stepIn[2 * i] = stepIn[2 * i + 1] = 16000;
        for (int i = 340; i < 600; i++) stepIn[2 * i] = stepIn[2 * i + 1] = 4000;
        byte[] out = new PcmProcessor(48000).process(stepIn, stepIn.length, on);
        int maxPreStep = 0;
        for (int i = 150; i < 368; i++) maxPreStep = Math.max(maxPreStep, Math.abs(sampleAt(out, i) - sampleAt(out, i - 1)));
        assertTrue("pre-transient lookahead step click=" + maxPreStep, maxPreStep <= 120);

        // Test lookahead on->off while limiter is actively releasing on steady 4000 input
        // (after the 16000 burst has completely exited the 72-frame lookahead pipe, avoiding input-edge jump).
        PcmProcessor dsp = new PcmProcessor(48000);
        short[] burst = new short[400 * 2];
        for (int i = 0; i < 400; i++) burst[2 * i] = burst[2 * i + 1] = (short) (i >= 100 && i < 200 ? 16000 : 4000);
        byte[] b1 = dsp.process(burst, burst.length, on);
        short[] steady = new short[256 * 2];
        for (int i = 0; i < 256; i++) steady[2 * i] = steady[2 * i + 1] = 4000;
        byte[] b2 = dsp.process(steady, steady.length, off);
        int toggleStep = Math.abs(sampleAt(b2, 0) - sampleAt(b1, 399));
        for (int i = 1; i < 256; i++) toggleStep = Math.max(toggleStep, Math.abs(sampleAt(b2, i) - sampleAt(b2, i - 1)));
        assertTrue("lookahead disable step click=" + toggleStep, toggleStep <= 120);
    }

    @Test public void gainStagingCoversUpTo200PercentAndSurvivesHpLpCrossing() {
        short[] in = PcmProcessorTest.tone(4800, 130, 20000);
        for (int gain : new int[]{66, 80, 120, 121, 150, 200}) {
            byte[] raw = new PcmProcessor(48000).process(in, in.length, staged(gain, false, true));
            byte[] active = new PcmProcessor(48000).process(in, in.length, staged(gain, true, true));
            assertFalse("high-gain staging dropped off at gain=" + gain + "%", java.util.Arrays.equals(raw, active));
            byte[] noConsent = new PcmProcessor(48000).process(in, in.length, staged(gain, true, false));
            byte[] baseNoC = new PcmProcessor(48000).process(in, in.length, staged(gain, false, false));
            assertArrayEquals("staging leaked without consent at gain=" + gain + "%", baseNoC, noConsent);
        }
        DspParameters nearCross = new DspParameters.Builder().gain(100)
                .highPass(true, 190, 1).lowPass(true, 200).lowMix(0.1)
                .schema2().gainStaging(true).highGainConsent(true).build();
        PcmProcessor dsp = new PcmProcessor(48000);
        dsp.process(in, in.length, nearCross);
        assertTrue(Double.isFinite(dsp.outputRms()));
    }

    @Test public void highGainConsentIsNeverPersistedAndBindsToLiveSession() {
        HighGainConsent.revokeAll();
        DspParameters safeStrip = new DspParameters.Builder().gain(50).schema2().highGainConsent(true).build();
        assertFalse("safe gain <66% must strip highGainConsent", safeStrip.highGainConsent);

        DspParameters consented = DspParameters.scenePreset(1, 80).buildUpon().highGainConsent(true).build();
        String encoded = DspSettings.encode(consented);
        assertTrue("encoded payload must always write highGainConsent=false", encoded.contains("highGainConsent=false"));
        assertFalse("cold decode with tampered flag must stay unconsented",
                DspSettings.decode(encoded.replace("highGainConsent=false", "highGainConsent=true"), 80).highGainConsent);

        HighGainConsent gate = new HighGainConsent();
        gate.begin(80, 0L);
        assertTrue(gate.complete(HighGainConsent.WAIT_MILLIS));
        try {
            assertTrue("active session consent for matching gain should bind true",
                    DspSettings.decode(encoded, 80).highGainConsent);
            assertFalse("different gain must not inherit session consent",
                    DspSettings.decode(encoded, 100).highGainConsent);
            assertFalse("safe gain must never receive consent",
                    DspSettings.decode(encoded, 55).highGainConsent);
        } finally {
            HighGainConsent.revokeAll();
        }
    }

    @Test public void dcOffsetIsRejectedAndSplitDynamicsBoundsKickPumping() {
        short[] withDc = new short[48000 * 3 * 2];
        for (int i = 0; i < 48000 * 3; i++) {
            short v = (short) Math.round(6000.0 * Math.sin(2.0 * Math.PI * 1000.0 * i / 48000.0) - 65.08);
            withDc[2 * i] = withDc[2 * i + 1] = v;
        }
        for (int preset = 1; preset <= 11; preset++) {
            byte[] out = new PcmProcessor(48000).process(withDc, withDc.length, DspParameters.scenePreset(preset, 50));
            double mean = coherentStats(out, 48000, 1000, 48000.0)[4];
            assertTrue("scene " + preset + " DC leaked=" + mean, Math.abs(mean) <= 1.0);
        }

        short[] mix = new short[48000 * 2 * 2];
        for (int i = 0; i < 48000 * 2; i++) {
            double t = i / 48000.0;
            double mid = 0.125 * Math.sin(2.0 * Math.PI * 1200.0 * t);
            double kick = (t >= 1.0 && t < 1.25)
                    ? 0.78 * Math.exp(-(t - 1.0) * 14.0) * (0.65 * Math.sin(2.0 * Math.PI * 82.0 * t) + 0.35 * Math.sin(2.0 * Math.PI * 130.0 * t))
                    : 0.0;
            short v = (short) Math.round(Math.max(-1.0, Math.min(1.0, mid + kick)) * 32767.0);
            mix[2 * i] = mix[2 * i + 1] = v;
        }
        for (int preset : new int[]{1, 2}) {
            byte[] out = new PcmProcessor(48000).process(mix, mix.length, DspParameters.scenePreset(preset, 50));
            double ref = bandAmp(out, 24000, 480, 1200.0);
            double minDuring = ref;
            for (int s = 48000; s <= 48000 + 12000 - 480; s += 120) {
                minDuring = Math.min(minDuring, bandAmp(out, s, 480, 1200.0));
            }
            double dipDb = 20.0 * Math.log10(Math.max(ref, 1e-9) / Math.max(minDuring, 1e-9));
            assertTrue("scene " + preset + " kick->mid dip=" + dipDb + " dB", dipDb <= 1.0);
        }
    }

    @Test public void schema2CorruptFieldsFallbackAndF0HexParserWorks() {
        assertEquals(130.0, DspParameters.DEFAULT_RESONANT_HZ, 0.0);
        assertEquals(130.0, DspParameters.parseCs40l26F0StoredHex("00208000"), 1e-4);
        assertEquals(130.0, DspParameters.parseCs40l26F0StoredHex("0x00208000"), 1e-4);
        assertEquals(130.0, DspParameters.parseCs40l26F0StoredHex("not-hex"), 0.0);
        assertEquals(130.0, DspParameters.parseCs40l26F0StoredHz(0L), 0.0);

        String base = DspSettings.encode(DspParameters.scenePreset(2, 50));
        String[] bad = {
                base.replaceAll("(?m)^eq1GainDb=.*$", "eq1GainDb=3.0"),
                base.replaceAll("(?m)^eq3Hz=.*$", "eq3Hz=99999.0"),
                base.replaceAll("(?m)^lookahead=.*$", "lookahead=maybe"),
                base.replaceAll("(?m)^eq1Q=.*$", "eq1Q=NaN"),
                base.replaceAll("(?m)^highGainConsent=.*$", "highGainConsent=bogus"),
        };
        for (String payload : bad) {
            assertNotEquals("regex must mutate payload", base, payload);
            DspParameters decoded = DspSettings.decode(payload, 61);
            assertTrue("corrupt schema=2 must fall back to bypass", decoded.isBypass());
            assertEquals(61, decoded.gainPercent);
        }
        DspParameters prev = DspParameters.scenePreset(4, 55).buildUpon().delay(-8.0).gainStaging(true).build();
        DspParameters switched = DspParameters.scenePresetPreservingPrefs(3, prev);
        assertFalse("preset 3 must not inherit preset 4 voiceClarity", switched.voiceClarity);
        assertFalse("preset 3 must not inherit preset 4 eq3", switched.eq3Enabled);
        assertTrue("preset 3 must preserve user gainStaging", switched.gainStaging);
        assertEquals(-8.0, switched.delayMs, 0.0);
        assertEquals(55, switched.gainPercent);

        PcmProcessor dsp = new PcmProcessor(48000);
        dsp.setCalibratedF0Hz(142.5);
        assertEquals(142.5, dsp.calibratedF0Hz(), 1e-6);
        dsp.setCalibratedF0Hz(0.0);
        assertEquals(0.0, dsp.calibratedF0Hz(), 1e-6);
    }

    @Test public void splitDynamicsKeepsSymmetricSignalAtZeroMean() {
        DspParameters p = new DspParameters.Builder().mode(DspParameters.Mode.TACTILE).gain(100)
                .schema2().splitDynamics(true).build();
        byte[] output = new PcmProcessor(48000).process(PcmProcessorTest.tone(48000, 220, 6000), 96000, p);
        long sum = 0;
        for (int i = 0; i < output.length; i += 2) sum += (short) ((output[i] & 255) | (output[i + 1] << 8));
        assertTrue("mean PCM bias=" + (sum / (output.length / 2.0)), Math.abs(sum / (output.length / 2.0)) < 1.0);
    }

    @Test public void allElevenSoftClippedScenesAvoidTheHardClipCounterAtSafeGain() {
        short[] loud = PcmProcessorTest.tone(12000, 220, 32767);
        for (int preset = 1; preset <= 11; preset++) {
            PcmProcessor processor = new PcmProcessor(48000);
            processor.process(loud, loud.length, DspParameters.scenePreset(preset, 65));
            assertEquals("scene " + preset, 0, processor.clipped());
        }
    }

    @Test public void warmedProcessIntoLoopAllocatesNoBytesOnTheCallingThread() throws Throwable {
        try {
            Class<?> factory = Class.forName("java.lang.management.ManagementFactory");
            Object bean = factory.getMethod("getThreadMXBean").invoke(null);
            Class<?> allocationApi = Class.forName("com.sun.management.ThreadMXBean");
            assertTrue("host allocation counter required", allocationApi.isInstance(bean));
            Method supported = allocationApi.getMethod("isThreadAllocatedMemorySupported");
            assertEquals(Boolean.TRUE, supported.invoke(bean));
            Method enabled = allocationApi.getMethod("isThreadAllocatedMemoryEnabled");
            Method enable = allocationApi.getMethod("setThreadAllocatedMemoryEnabled", boolean.class);
            if (!Boolean.TRUE.equals(enabled.invoke(bean))) enable.invoke(bean, true);
            MethodHandle getBytes = MethodHandles.publicLookup()
                    .findVirtual(allocationApi, "getThreadAllocatedBytes", MethodType.methodType(long.class, long.class))
                    .asType(MethodType.methodType(long.class, Object.class, long.class));

            short[] input = PcmProcessorTest.tone(256, 1000, 28000);
            byte[] output = new byte[512];
            long threadId = Thread.currentThread().threadId();
            for (int preset = 1; preset <= 12; preset++) {
                PcmProcessor processor = new PcmProcessor(48000);
                DspParameters p = DspParameters.scenePreset(preset, 55);
                for (int i = 0; i < 3000; i++) processor.processInto(input, input.length, p, output);
                long before = (long) getBytes.invokeExact(bean, threadId);
                for (int i = 0; i < 1000; i++) processor.processInto(input, input.length, p, output);
                long allocated = (long) getBytes.invokeExact(bean, threadId) - before;
                assertEquals("steady-state processInto bytes allocated scene=" + preset, 0L, allocated);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("host JVM allocation counter unavailable", e);
        }
    }

    private static int sampleAt(byte[] b, int frame) {
        return (short) ((b[frame * 2] & 255) | (b[frame * 2 + 1] << 8));
    }

    private static double bandAmp(byte[] mono, int start, int win, double hz) {
        double re = 0, im = 0, w = 2.0 * Math.PI * hz / 48000.0;
        for (int i = 0; i < win; i++) {
            double x = sampleAt(mono, start + i);
            re += x * Math.cos(w * i);
            im -= x * Math.sin(w * i);
        }
        return 2.0 * Math.hypot(re, im) / win;
    }

    private static double[] coherentStats(byte[] b, int skip, double hz, double fs) {
        int n = b.length / 2 - skip;
        double sum = 0, sumSq = 0, re = 0, im = 0, w = 2.0 * Math.PI * hz / fs;
        int peak = 0;
        for (int i = 0; i < n; i++) {
            int x = sampleAt(b, skip + i);
            sum += x;
            sumSq += (double) x * x;
            peak = Math.max(peak, Math.abs(x));
            re += x * Math.cos(w * i);
            im -= x * Math.sin(w * i);
        }
        double fundRms = (2.0 * Math.hypot(re, im) / n) / Math.sqrt(2.0);
        double totalRms = Math.sqrt(sumSq / n);
        double thdNPct = fundRms > 1e-9 ? 100.0 * Math.sqrt(Math.max(0.0, totalRms * totalRms - fundRms * fundRms)) / fundRms : 0.0;
        return new double[]{totalRms, fundRms, peak, thdNPct, sum / n};
    }

    private static double magDb(double b0, double b1, double b2, double a0, double a1, double a2, double f, double fs) {
        double w = 2.0 * Math.PI * f / fs;
        double nr = b0 + b1 * Math.cos(-w) + b2 * Math.cos(-2 * w);
        double ni = b1 * Math.sin(-w) + b2 * Math.sin(-2 * w);
        double dr = a0 + a1 * Math.cos(-w) + a2 * Math.cos(-2 * w);
        double di = a1 * Math.sin(-w) + a2 * Math.sin(-2 * w);
        return 20.0 * Math.log10(Math.max(Math.hypot(nr, ni) / Math.max(Math.hypot(dr, di), 1e-30), 1e-15));
    }

    private static double rbjPeakingDb(double f0, double q, double gDb, double f, double fs) {
        double a = Math.pow(10.0, gDb / 40.0), w = 2.0 * Math.PI * Math.min(f0, fs * 0.45) / fs;
        double s = Math.sin(w), c = Math.cos(w), alpha = s / (2.0 * q);
        return magDb(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a, f, fs);
    }

    private static double rbjHighShelfDb(double f0, double q, double gDb, double f, double fs) {
        double a = Math.pow(10.0, gDb / 40.0), w = 2.0 * Math.PI * Math.min(f0, fs * 0.45) / fs;
        double s = Math.sin(w), c = Math.cos(w), beta = 2 * Math.sqrt(a) * s / (2.0 * q);
        return magDb(a * ((a + 1) + (a - 1) * c + beta), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - beta),
                (a + 1) - (a - 1) * c + beta, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - beta, f, fs);
    }

    private static DspParameters staged(int gain, boolean enabled, boolean consent) {
        return new DspParameters.Builder().gain(gain).highPass(true, 110, 1).lowMix(.38)
                .compressor(true, -7.5, 2, 2, 65).softClip(true, .88)
                .schema2().gainStaging(enabled).highGainConsent(consent).build();
    }
}
