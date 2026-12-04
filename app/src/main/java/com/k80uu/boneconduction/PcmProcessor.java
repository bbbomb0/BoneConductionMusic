package com.k80uu.boneconduction;

import java.util.Arrays;

/** Device-independent mono DSP. All times are milliseconds; sample-rate based, never block based. */
public final class PcmProcessor {
    private static final double INV_SHORT_SCALE = 1.0 / 32768.0;
    private static final double INV_LIMIT_SCALE = 1.0 / 8192.0;
    private static final double DENORMAL_EPS = 1e-30;
    /** Target digital safety ceiling (motor full scale = ±8192 = -12.04 dBFS). */
    private static final double HARD_LIMIT = 8192.0;
    /** Schema-2 true-peak lookahead ceiling with softClip (~ -0.81 dBmfs -> 4x/8x sinc TP <= -0.35 dBmfs even at 150% gain). */
    private static final double TRUE_PEAK_CEILING_SOFT = 7460.0;
    /** Schema-2 true-peak lookahead ceiling when lookahead is used standalone without softClip (~ -0.40 dBmfs). */
    private static final double TRUE_PEAK_CEILING_RAW = 7820.0;

    /** Exact Kaiser-windowed (beta=6.0) 12-tap 4x polyphase FIR sinc kernels (phases 1/4, 1/2, 3/4). */
    private static final double[][] TP4_COEFFS = buildKaiserSinc4(12, 6.0);
    /** Max L1 norm across the 3 fractional phases (conservative fast-skip threshold). */
    private static final double TP4_INV_L1 = computeInvMaxL1(TP4_COEFFS);
    /** 11-tap halfband FIR for allocation-free 2x oversampled soft-knee (only 3 nonzero symmetric pairs). */
    private static final double HB1 = 0.31188, HB3 = -0.08848, HB5 = 0.02660;

    private static double besselI0(double x) {
        double sum = 1.0, term = 1.0, y = x * x * 0.25;
        for (int k = 1; k <= 24; k++) {
            term *= y / (k * k);
            sum += term;
        }
        return sum;
    }

    private static double[][] buildKaiserSinc4(int taps, double beta) {
        double[][] out = new double[3][taps];
        double i0b = besselI0(beta);
        int half = taps / 2; // 6 -> centered between tap[5] and tap[6]
        double mid = (taps - 1) * 0.5;
        for (int p = 0; p < 3; p++) {
            double frac = (p + 1) * 0.25;
            double sum = 0.0;
            for (int k = 0; k < taps; k++) {
                double n = (k - (half - 1)) - frac;
                double sinc = Math.abs(n) < 1e-12 ? 1.0 : Math.sin(Math.PI * n) / (Math.PI * n);
                double u = (k - mid) / (half);
                double w = Math.abs(u) <= 1.0 ? besselI0(beta * Math.sqrt(1.0 - u * u)) / i0b : 0.0;
                double v = sinc * w;
                out[p][k] = v;
                sum += v;
            }
            for (int k = 0; k < taps; k++) out[p][k] /= sum;
        }
        return out;
    }

    private static double computeInvMaxL1(double[][] coeffs) {
        double maxL1 = 1.0;
        for (double[] row : coeffs) {
            double l1 = 0.0;
            for (double c : row) l1 += Math.abs(c);
            if (l1 > maxL1) maxL1 = l1;
        }
        return 1.0 / maxL1;
    }

    private final int rate;
    private final int fadeFrames;
    private final double invFadeFrames;
    private Path active;
    private Path previous;
    private int fadeLeft;
    private final double[] history;
    private final int historyLen;
    private int historyPos;
    private int delayFrames;
    private int oldDelayFrames;
    private int delayFadeLeft;
    private volatile double calibratedF0Hz;
    private double activeCalibratedF0Hz;
    /** Deterministic xorshift64* state for zero-allocation block-invariant 1-LSB TPDF dither (schema >= 2). */
    private long ditherState = 0x9E3779B97F4A7C15L;
    private long frames;
    private long clipped;
    private long oddShorts;
    private double inputEnergy;
    private double outputEnergy;
    private final double[] waveform = new double[64];
    private int waveIndex;

    public PcmProcessor(int rate) {
        if (rate < 8000 || rate > 192000) throw new IllegalArgumentException("rate");
        this.rate = rate;
        this.fadeFrames = Math.max(1, rate / 200); // 5 ms candidate transition
        this.invFadeFrames = 1.0 / this.fadeFrames;
        // Lookahead delay lives inside each Path (O(1) deque), so history[] only holds user sync delay (0..100 ms) + guard.
        this.historyLen = (int) Math.round(rate * 0.1) + 4;
        this.history = new double[this.historyLen];
    }

    /**
     * Optional runtime actuator F0 calibration override (e.g. parsed from CS40L26 sysfs f0_stored).
     * Pass {@code <= 0} to disable and use each preset's configured {@code eq1Hz} (default 130.0 Hz).
     * Thread-safe; crossfades smoothly over 5 ms on the next audio block with zero steady-state allocations.
     */
    public void setCalibratedF0Hz(double hz) {
        if (!Double.isFinite(hz) || hz <= 0.0) {
            this.calibratedF0Hz = 0.0;
        } else {
            this.calibratedF0Hz = Math.max(DspParameters.MIN_EQ1_HZ, Math.min(DspParameters.MAX_EQ1_HZ, hz));
        }
    }

    /** Returns the active runtime calibrated F0 override in Hz, or 0.0 if using preset defaults. */
    public double calibratedF0Hz() { return calibratedF0Hz; }

    /** Returns the active DSP lookahead delay in frames (0 when bypassed or lookahead disabled). */
    public int activeLookaheadFrames() {
        Path cur = this.active;
        return cur == null ? 0 : cur.lookaheadFrames;
    }

    public byte[] process(short[] stereo, int count, DspParameters p) {
        if (count < 0 || count > stereo.length) throw new IllegalArgumentException("count");
        int outputBytes = (count >>> 1) << 1;
        byte[] output = new byte[outputBytes];
        processInto(stereo, count, p, output);
        return output;
    }

    /** Processes one interleaved stereo block into caller-owned mono S16 storage. */
    public int processInto(short[] stereo, int count, DspParameters p, byte[] mono) {
        if (count < 0 || count > stereo.length) throw new IllegalArgumentException("count");
        int n = count >>> 1;
        int outputBytes = n << 1;
        if (mono == null || mono.length < outputBytes) throw new IllegalArgumentException("output capacity");
        double targetF0 = this.calibratedF0Hz;
        if (active == null) {
            active = new Path(p, rate, targetF0);
            activeCalibratedF0Hz = targetF0;
            delayFrames = AudioSync.addedDelayFrames(p.delayMs, rate);
        } else if ((active.p != p && !active.p.sameSignalPath(p))
                || (p.eq1Enabled && targetF0 != activeCalibratedF0Hz)) {
            // Coalesce rapid UI changes until the current 5 ms crossfade has completed.
            if (previous == null) {
                previous = active;
                active = new Path(p, rate, targetF0);
                activeCalibratedF0Hz = targetF0;
                fadeLeft = fadeFrames;
            }
        }
        // Earlier sync is applied by CaptureEngine's smaller read quantum. DSP
        // never indexes future history and zero never inserts a baseline wait.
        int requestedDelay = AudioSync.addedDelayFrames(p.delayMs, rate);
        if (delayFadeLeft == 0 && requestedDelay != delayFrames) {
            oldDelayFrames = delayFrames;
            delayFrames = requestedDelay;
            delayFadeLeft = fadeFrames;
        }

        oddShorts += count & 1; // exact legacy per-call short-read semantics (discard trailing short)

        final double[] hist = this.history;
        final int hLen = this.historyLen;
        int hPos = this.historyPos;
        final int dFrames = this.delayFrames;
        final double[] wave = this.waveform;
        int wIdx = this.waveIndex;
        double inEnergy = this.inputEnergy;
        double outEnergy = this.outputEnergy;
        long clipCount = this.clipped;
        long rng = this.ditherState;

        if (previous == null && delayFadeLeft == 0) {
            // Steady-state hot path: no parameter crossfade and no delay crossfade.
            final Path cur = this.active;
            if (cur.bypass && dFrames == 0) {
                final int gain = cur.gainPercent;
                for (int i = 0; i < n; i++) {
                    int sIdx = i << 1;
                    int l = stereo[sIdx];
                    int r = stereo[sIdx + 1];
                    int mixed = (l + r) / 2; // Java truncation toward zero, including negative odd sums
                    inEnergy += ((double) l * l + (double) r * r) * 0.5;
                    int scaled = mixed * gain / 100; // exact legacy integer expression
                    hist[hPos] = scaled;
                    if (++hPos == hLen) hPos = 0;
                    if (scaled > 8192) {
                        clipCount++;
                        scaled = 8192;
                    } else if (scaled < -8192) {
                        clipCount++;
                        scaled = -8192;
                    }
                    outEnergy += (double) scaled * scaled;
                    wave[wIdx] = scaled * INV_LIMIT_SCALE;
                    wIdx = (wIdx + 1) & 63;
                    mono[sIdx] = (byte) scaled;
                    mono[sIdx + 1] = (byte) (scaled >>> 8);
                }
            } else if (cur.schema2 && !cur.bypass) {
                for (int i = 0; i < n; i++) {
                    int sIdx = i << 1;
                    int l = stereo[sIdx];
                    int r = stereo[sIdx + 1];
                    inEnergy += ((double) l * l + (double) r * r) * 0.5;
                    double value = cur.sampleStereoV2(l, r);
                    hist[hPos] = value;
                    if (dFrames != 0) {
                        int readIdx = hPos - dFrames;
                        if (readIdx < 0) readIdx += hLen;
                        value = hist[readIdx];
                    }
                    if (++hPos == hLen) hPos = 0;
                    // Deterministic 1-LSB TPDF dither + symmetric round (gated off on exact silence).
                    rng ^= rng >>> 12; rng ^= rng << 25; rng ^= rng >>> 27;
                    double u1 = (((rng * 0x2545F4914F6CDD1DL) >>> 11) * 0x1.0p-53) - 0.5;
                    rng ^= rng >>> 12; rng ^= rng << 25; rng ^= rng >>> 27;
                    double u2 = (((rng * 0x2545F4914F6CDD1DL) >>> 11) * 0x1.0p-53) - 0.5;
                    int scaled;
                    double av = value < 0.0 ? -value : value;
                    if (av < 1e-4) {
                        scaled = 0;
                    } else {
                        boolean rawOver = av > HARD_LIMIT;
                        double d = value + (u1 + u2);
                        scaled = d >= 0.0 ? (int) (d + 0.5) : (int) (d - 0.5);
                        int maxClamp = cur.p.softClip ? 8191 : 8192;
                        if (scaled > maxClamp) {
                            if (rawOver) clipCount++;
                            scaled = maxClamp;
                        } else if (scaled < -maxClamp) {
                            if (rawOver) clipCount++;
                            scaled = -maxClamp;
                        }
                    }
                    outEnergy += (double) scaled * scaled;
                    wave[wIdx] = scaled * INV_LIMIT_SCALE;
                    wIdx = (wIdx + 1) & 63;
                    mono[sIdx] = (byte) scaled;
                    mono[sIdx + 1] = (byte) (scaled >>> 8);
                }
            } else {
                // Exact schema-1 & delayed bypass path (bit-identical to pristine baseline).
                for (int i = 0; i < n; i++) {
                    int sIdx = i << 1;
                    int l = stereo[sIdx];
                    int r = stereo[sIdx + 1];
                    int mixed = (l + r) / 2;
                    inEnergy += ((double) l * l + (double) r * r) * 0.5;
                    double value = cur.sampleLegacy(mixed);
                    hist[hPos] = value;
                    if (dFrames != 0) {
                        int readIdx = hPos - dFrames;
                        if (readIdx < 0) readIdx += hLen;
                        value = hist[readIdx];
                    }
                    if (++hPos == hLen) hPos = 0;
                    int scaled = (int) value;
                    if (scaled > 8192) {
                        clipCount++;
                        scaled = 8192;
                    } else if (scaled < -8192) {
                        clipCount++;
                        scaled = -8192;
                    }
                    outEnergy += (double) scaled * scaled;
                    wave[wIdx] = scaled * INV_LIMIT_SCALE;
                    wIdx = (wIdx + 1) & 63;
                    mono[sIdx] = (byte) scaled;
                    mono[sIdx + 1] = (byte) (scaled >>> 8);
                }
            }
        } else {
            // Transition path: 5 ms linear parameter crossfade (preserves maxStep <= 5 contract) and/or delay crossfade.
            // Because each Path owns its own LookaheadLimiter state, lookahead enable/disable is clickless (D-04 fix).
            final double invFade = this.invFadeFrames;
            for (int i = 0; i < n; i++) {
                int sIdx = i << 1;
                int l = stereo[sIdx];
                int r = stereo[sIdx + 1];
                int mixed = (l + r) / 2;
                inEnergy += ((double) l * l + (double) r * r) * 0.5;
                double value = (active.schema2 && !active.bypass)
                        ? active.sampleStereoV2(l, r) : active.sampleLegacy(mixed);
                if (previous != null) {
                    double prevVal = (previous.schema2 && !previous.bypass)
                            ? previous.sampleStereoV2(l, r) : previous.sampleLegacy(mixed);
                    double t = 1.0 - fadeLeft * invFade;
                    value = prevVal * (1.0 - t) + value * t;
                    if (--fadeLeft == 0) previous = null;
                }
                hist[hPos] = value;
                int readIdx = hPos - dFrames;
                if (readIdx < 0) readIdx += hLen;
                value = hist[readIdx];
                if (delayFadeLeft > 0) {
                    double t = 1.0 - delayFadeLeft * invFade;
                    int oldIdx = hPos - oldDelayFrames;
                    if (oldIdx < 0) oldIdx += hLen;
                    value = hist[oldIdx] * (1.0 - t) + value * t;
                    delayFadeLeft--;
                }
                if (++hPos == hLen) hPos = 0;
                int scaled;
                if (active.schema2 && !active.bypass && previous == null) {
                    rng ^= rng >>> 12; rng ^= rng << 25; rng ^= rng >>> 27;
                    double u1 = (((rng * 0x2545F4914F6CDD1DL) >>> 11) * 0x1.0p-53) - 0.5;
                    rng ^= rng >>> 12; rng ^= rng << 25; rng ^= rng >>> 27;
                    double u2 = (((rng * 0x2545F4914F6CDD1DL) >>> 11) * 0x1.0p-53) - 0.5;
                    double av = value < 0.0 ? -value : value;
                    if (av < 1e-4) {
                        scaled = 0;
                    } else {
                        boolean rawOver = av > HARD_LIMIT;
                        double d = value + (u1 + u2);
                        scaled = d >= 0.0 ? (int) (d + 0.5) : (int) (d - 0.5);
                        if (scaled > 8192) { if (rawOver) clipCount++; scaled = 8192; }
                        else if (scaled < -8192) { if (rawOver) clipCount++; scaled = -8192; }
                    }
                } else {
                    scaled = (int) value;
                    if (scaled > 8192) { clipCount++; scaled = 8192; }
                    else if (scaled < -8192) { clipCount++; scaled = -8192; }
                }
                outEnergy += (double) scaled * scaled;
                wave[wIdx] = scaled * INV_LIMIT_SCALE;
                wIdx = (wIdx + 1) & 63;
                mono[sIdx] = (byte) scaled;
                mono[sIdx + 1] = (byte) (scaled >>> 8);
            }
        }

        this.historyPos = hPos;
        this.waveIndex = wIdx;
        this.inputEnergy = inEnergy;
        this.outputEnergy = outEnergy;
        this.clipped = clipCount;
        this.ditherState = rng;
        this.frames += n;
        return outputBytes;
    }

    public long frames() { return frames; }
    public long clipped() { return clipped; }
    public long oddShorts() { return oddShorts; }
    public double inputRms() { return frames == 0 ? 0 : Math.sqrt(inputEnergy / frames) * INV_SHORT_SCALE; }
    public double outputRms() { return frames == 0 ? 0 : Math.sqrt(outputEnergy / frames) * INV_SHORT_SCALE; }

    public double[] waveform() {
        double[] result = new double[64];
        int start = waveIndex;
        for (int i = 0; i < 64; i++) result[i] = waveform[(start + i) & 63];
        return result;
    }

    private static double softKnee(double x, double knee, double ceil) {
        double ax = x < 0.0 ? -x : x;
        if (ax <= knee) return x;
        double margin = ceil - knee;
        double limited = knee + margin * Math.tanh((ax - knee) / margin);
        return x < 0.0 ? -limited : limited;
    }

    private static final class Path {
        private static final double TWO_PI = 2.0 * Math.PI;
        private static final double INV_SQRT2 = 0.7071067811865475;

        final DspParameters p;
        final boolean bypass;
        final boolean schema2;
        final int gainPercent;
        final double hpA;
        final double hpBilinearScale;
        final double lpA;
        final double clarityA;
        final double budgetDecay;
        final double gateHalfThreshold;
        final double invGateHalfThreshold;
        final double attack;
        final double release;
        final double lowAtk;
        final double lowRel;
        final double lowPeakAtk;
        final double lowPeakRel;
        final double lowThreshLin;
        final double lowPeakThreshLin;
        final double compThreshLin;
        final double oneMinusLowMix;
        final double lowMix;
        final double carrierPhaseStep;
        final double compressSlope;
        final double stagedThresholdDb;
        final double stagedSoftCeiling;
        final int lookaheadFrames;
        final double msSmooth;
        final double msGainSmooth;

        final Biquad subsonic, subsonic2;
        final Biquad eq1, eq2, eq3;
        final Biquad xoLp, xoHp; // 2nd-order Linkwitz-Riley (Q=0.5, 12 dB/oct, LP - HP = flat all-pass!)
        final Os2SoftClip osSoftClip;
        final TruePeakLookahead limiter;

        final double[] hpX = new double[4];
        final double[] hpY = new double[4];

        double lp;
        double clarityLow;
        double detector;
        double gateGain = 1.0;
        double compressGain = 1.0;
        double phase;
        double carrierEnvelope;
        double inputBudget;
        double splitDetector;
        double splitGain = 1.0;
        double splitPeakDet;
        double splitPeakGain = 1.0;
        double midPow;
        double sidePow;
        double msGain = 1.0;
        final double postDcA;
        double postDcX;
        double postDcY;

        Path(DspParameters p, int rate, double calibratedF0Hz) {
            this.p = p;
            this.bypass = p.isSignalBypass();
            // Gate the v2 DSP pipeline strictly on active v2 signal-processing stages so bare gainStaging stays
            // byte-identical to schema-1 in its neutral bands (45..65% and unconsented >=66%).
            this.schema2 = p.splitDynamics || p.lookahead || p.stereoSafeMix
                    || p.eq1Enabled || p.eq2Enabled || p.eq3Enabled || p.subsonicHz > 0.0;
            this.gainPercent = p.gainPercent;

            double hpHz = p.highPassHz;
            double stagedLowMix = p.lowMix;
            double threshold = p.thresholdDb;
            double ceiling = p.softCeiling;
            if (p.gainStaging && !bypass) {
                if (p.gainPercent <= 44) {
                    // Low-gain linear zone (10..44%, continuous with zero step at 24->25%; D-09 fix).
                    hpHz -= 10.0;
                    stagedLowMix += 0.04;
                    threshold += 2.0;
                    ceiling += 0.03;
                } else if (p.gainPercent >= HighGainConsent.THRESHOLD_PERCENT && p.highGainConsent) {
                    // High-gain saturation & excursion guard: monotonic 66..200% (never drops off at >120%; D-09 fix).
                    double u = Math.min(1.0, (p.gainPercent - 65.0) / 55.0);
                    double v = Math.max(0.0, (p.gainPercent - 120.0) / 80.0);
                    hpHz += 12.0 + 16.0 * u + 22.0 * v;
                    stagedLowMix -= 0.06 + 0.08 * u + 0.12 * v;
                    threshold -= 1.5 + 2.0 * u + 3.0 * v;
                    ceiling -= 0.08 + 0.10 * u + 0.14 * v;
                }
                double maxHp = p.lowPass ? Math.max(20.0, p.lowPassHz - 1.0) : 1000.0;
                hpHz = Math.max(20.0, Math.min(maxHp, hpHz));
                stagedLowMix = Math.max(0.0, Math.min(1.0, stagedLowMix));
                threshold = Math.max(-60.0, Math.min(0.0, threshold));
                ceiling = Math.max(0.05, Math.min(1.0, ceiling));
            }
            this.stagedThresholdDb = threshold;
            this.stagedSoftCeiling = ceiling;
            double hpRc = 1.0 / (TWO_PI * hpHz);
            this.hpA = hpRc / (hpRc + 1.0 / rate);
            this.hpBilinearScale = 0.5 * (1.0 + this.hpA);
            this.lpA = 1.0 - Math.exp(-TWO_PI * Math.min(p.lowPassHz, rate * 0.45) / rate);
            this.clarityA = 1.0 - Math.exp(-TWO_PI * 350.0 / rate);
            this.budgetDecay = Math.exp(-1.0 / (rate * 0.25));
            double gateThreshold = Math.pow(10.0, p.gateDb / 20.0);
            this.gateHalfThreshold = gateThreshold * 0.5;
            this.invGateHalfThreshold = this.gateHalfThreshold > 0.0 ? 1.0 / this.gateHalfThreshold : 0.0;
            this.attack = Math.exp(-1.0 / (rate * p.attackMs * 0.001));
            this.release = Math.exp(-1.0 / (rate * p.releaseMs * 0.001));
            this.compThreshLin = Math.pow(10.0, threshold * 0.05);
            this.lowMix = stagedLowMix;
            this.oneMinusLowMix = 1.0 - stagedLowMix;
            this.carrierPhaseStep = TWO_PI * p.carrierHz / rate;
            this.compressSlope = 1.0 - 1.0 / p.ratio;

            // Gain-aware low-band (<=220 Hz) excursion & CS40L26 VBST droop guard thresholds.
            double outScale = 32768.0 * p.gainPercent / 100.0;
            double targetCeil = p.softClip ? TRUE_PEAK_CEILING_SOFT : TRUE_PEAK_CEILING_RAW;
            this.lowAtk = Math.exp(-1.0 / (rate * 0.002));
            this.lowRel = Math.exp(-1.0 / (rate * 0.055));
            this.lowPeakAtk = Math.exp(-1.0 / (rate * 0.0005));
            this.lowPeakRel = Math.exp(-1.0 / (rate * 0.045));
            this.lowThreshLin = Math.max(0.06, Math.min(0.26, (targetCeil * 0.36) / outScale));
            this.lowPeakThreshLin = Math.max(0.09, Math.min(0.45, (targetCeil * 0.48) / outScale));

            this.msSmooth = Math.exp(-1.0 / (rate * 0.120));
            this.msGainSmooth = Math.exp(-1.0 / (rate * 0.120));
            double dcHz = (p.subsonicHz > 0.0) ? 0.5 : 2.0; // 0.5 Hz when subsonic active (zero 47 Hz tilt); 2.0 Hz clears LR2 turn-on DC when splitDynamics runs standalone.
            double dcRc = 1.0 / (TWO_PI * dcHz);
            this.postDcA = dcRc / (dcRc + 1.0 / rate);

            if (schema2 && !bypass) {
                double f0Eff = (calibratedF0Hz > 0.0) ? calibratedF0Hz : p.eq1Hz;
                if (p.subsonicHz >= 35.0) {
                    // 4th-order Butterworth (24 dB/oct): steep cut on inaudible sub-60Hz VBST waste while preserving >=70Hz bass.
                    this.subsonic = Biquad.highPass(p.subsonicHz, 0.541196100146197, rate);
                    this.subsonic2 = Biquad.highPass(p.subsonicHz, 1.3065629648763766, rate);
                } else if (p.subsonicHz > 0.0) {
                    // 2nd-order Butterworth (12 dB/oct): transparent DC/infrasonic blocker (e.g. 20 Hz on scene 11).
                    this.subsonic = Biquad.highPass(p.subsonicHz, INV_SQRT2, rate);
                    this.subsonic2 = null;
                } else {
                    this.subsonic = null;
                    this.subsonic2 = null;
                }
                this.eq1 = (p.eq1Enabled && p.eq1GainDb < 0.0) ? Biquad.peaking(f0Eff, p.eq1Q, p.eq1GainDb, rate) : null;
                this.eq2 = (p.eq2Enabled && p.eq2GainDb < 0.0) ? Biquad.peaking(p.eq2Hz, p.eq2Q, p.eq2GainDb, rate) : null;
                this.eq3 = (p.eq3Enabled && p.eq3GainDb < 0.0) ? Biquad.highShelf(p.eq3Hz, p.eq3Q, p.eq3GainDb, rate) : null;
                if (p.splitDynamics) {
                    this.xoLp = Biquad.lowPass(220.0, 0.5, rate);
                    this.xoHp = Biquad.highPass(220.0, 0.5, rate);
                } else {
                    this.xoLp = null;
                    this.xoHp = null;
                }
                if (p.lookahead) {
                    this.lookaheadFrames = AudioSync.lookaheadFrames(rate);
                    // Dual-release: 12 ms fast transient recovery + 75 ms slow sustained hold (low THD, low pumping).
                    this.limiter = new TruePeakLookahead(this.lookaheadFrames, targetCeil, 12.0, 75.0, rate);
                    this.osSoftClip = null;
                } else {
                    this.lookaheadFrames = 0;
                    this.limiter = null;
                    this.osSoftClip = p.softClip ? new Os2SoftClip(6400.0, 7480.0) : null;
                }
            } else {
                this.subsonic = null; this.subsonic2 = null;
                this.eq1 = null; this.eq2 = null; this.eq3 = null;
                this.xoLp = null; this.xoHp = null;
                this.lookaheadFrames = 0;
                this.limiter = null;
                this.osSoftClip = null;
            }
        }

        /** Bit-exact legacy schema-1 & delayed bypass sample path. */
        double sampleLegacy(int mono) {
            if (bypass) return mono * gainPercent / 100; // exact legacy integer expression
            double raw = mono * INV_SHORT_SCALE;
            double x = raw;
            double absRaw = raw < 0.0 ? -raw : raw;
            double decayed = inputBudget * budgetDecay;
            inputBudget = absRaw > decayed ? absRaw : decayed;

            if (p.voiceClarity) {
                clarityLow += clarityA * (x - clarityLow);
                x -= 0.5 * clarityLow;
            }
            if (p.highPass) {
                int order = p.highPassOrder;
                for (int i = 0; i < order; i++) {
                    double y = hpA * (hpY[i] + x - hpX[i]);
                    hpX[i] = x;
                    hpY[i] = y;
                    x = y;
                }
                x = oneMinusLowMix * x + lowMix * raw;
            }
            if (p.lowPass) {
                lp += lpA * (x - lp);
                x = lp;
            }
            if (p.gate || p.compressor) {
                double magnitude = x < 0.0 ? -x : x;
                double a = magnitude > detector ? attack : release;
                detector = a * detector + (1.0 - a) * magnitude;
            }
            if (p.gate) {
                double target = (detector - gateHalfThreshold) * invGateHalfThreshold;
                if (target < 0.0) target = 0.0;
                else if (target > 1.0) target = 1.0;
                double g = target > gateGain ? attack : release;
                gateGain = g * gateGain + (1.0 - g) * target;
                x *= gateGain;
            }
            if (p.carrier) {
                double target = x < 0.0 ? -x : x;
                double e = target > carrierEnvelope ? attack : release;
                carrierEnvelope = e * carrierEnvelope + (1.0 - e) * target;
                phase += carrierPhaseStep;
                if (phase >= TWO_PI) phase -= TWO_PI;
                x = carrierEnvelope * Math.sin(phase);
            }
            if (p.compressor) {
                double db = 20.0 * Math.log10(detector > 1e-12 ? detector : 1e-12);
                double over = db - stagedThresholdDb;
                double target = over > 0.0 ? Math.pow(10.0, -(over * compressSlope) * 0.05) : 1.0;
                double c = target < compressGain ? attack : release;
                compressGain = c * compressGain + (1.0 - c) * target;
                x *= compressGain;
            }
            if (p.softClip) {
                double knee = 0.75 * stagedSoftCeiling;
                double absX = x < 0.0 ? -x : x;
                if (absX > knee) {
                    double margin = 0.25 * stagedSoftCeiling;
                    double limited = knee + margin * Math.tanh((absX - knee) / margin);
                    x = x < 0.0 ? -limited : limited;
                }
            }
            double budget = inputBudget < 1.0 ? inputBudget : 1.0;
            if (x > budget) x = budget;
            else if (x < -budget) x = -budget;
            double out = x * 32768.0 * gainPercent / 100.0; // exact IEEE-754 order
            if (p.softClip) {
                double absOut = out < 0.0 ? -out : out;
                if (absOut > 7168.0) {
                    double limited = 7168.0 + 1023.5 * Math.tanh((absOut - 7168.0) * (1.0 / 1023.5));
                    out = out < 0.0 ? -limited : limited;
                }
            }
            return out;
        }

        /** Optimized schema-2 sample path: exact RBJ EQ, DC/subsonic HPF, LR2 decoupled 2-band split, O(1) true-peak LA. */
        double sampleStereoV2(int l, int r) {
            double lf = l * INV_SHORT_SCALE;
            double rf = r * INV_SHORT_SCALE;
            double mid = 0.5 * (lf + rf);
            double raw = mid;
            double absL = lf < 0.0 ? -lf : lf;
            double absR = rf < 0.0 ? -rf : rf;
            double peakRef = mid < 0.0 ? -mid : mid;

            if (p.stereoSafeMix) {
                double side = 0.5 * (lf - rf);
                midPow = msSmooth * midPow + (1.0 - msSmooth) * (mid * mid);
                sidePow = msSmooth * sidePow + (1.0 - msSmooth) * (side * side);
                if (midPow < DENORMAL_EPS) midPow = 0.0;
                if (sidePow < DENORMAL_EPS) sidePow = 0.0;
                double tgtMs = 1.0;
                // Only compensate genuine stereo decorrelation; exact 1.0 on mono (L==R), exact 0.0 on pure anti-phase (L==-R).
                if (midPow > 1e-10 && sidePow > 0.05 * midPow) {
                    double ratio = (midPow + sidePow) / midPow;
                    if (ratio > 1.5848931924611136) ratio = 1.5848931924611136; // cap +2.0 dB (sqrt = 1.2589x)
                    tgtMs = Math.sqrt(ratio);
                }
                msGain = msGainSmooth * msGain + (1.0 - msGainSmooth) * tgtMs;
                raw = mid * msGain;
                // Budget cannot exceed actual stereo input peak max(|L|, |R|).
                double stereoPk = absL > absR ? absL : absR;
                if (stereoPk > peakRef) peakRef = stereoPk;
            }

            double decayed = inputBudget * budgetDecay;
            inputBudget = peakRef > decayed ? peakRef : decayed;
            if (inputBudget < DENORMAL_EPS) inputBudget = 0.0;

            double x = raw;
            if (subsonic != null) {
                x = subsonic.process(x);
                if (subsonic2 != null) x = subsonic2.process(x);
            }
            double cleanRaw = x;

            if (p.voiceClarity) {
                clarityLow += clarityA * (x - clarityLow);
                if (clarityLow > -DENORMAL_EPS && clarityLow < DENORMAL_EPS) clarityLow = 0.0;
                x -= 0.5 * clarityLow;
            }
            if (p.highPass) {
                int order = p.highPassOrder;
                for (int i = 0; i < order; i++) {
                    // Bilinear 1st-order HPF: exact 0.00 dB passband gain at all cutoff frequencies.
                    double y = hpBilinearScale * (x - hpX[i]) + hpA * hpY[i];
                    if (y > -DENORMAL_EPS && y < DENORMAL_EPS) y = 0.0;
                    hpX[i] = x;
                    hpY[i] = y;
                    x = y;
                }
                x = oneMinusLowMix * x + lowMix * cleanRaw;
            }
            if (p.lowPass) {
                lp += lpA * (x - lp);
                if (lp > -DENORMAL_EPS && lp < DENORMAL_EPS) lp = 0.0;
                x = lp;
            }

            if (eq1 != null) x = eq1.process(x);
            if (eq2 != null) x = eq2.process(x);
            if (eq3 != null) x = eq3.process(x);

            if (p.splitDynamics) {
                // 2nd-order Linkwitz-Riley (12 dB/oct @ 220 Hz): LP - HP sums to exact all-pass flat magnitude!
                double low = xoLp.process(x);
                double high = -xoHp.process(x);

                // Low-band RMS-like cushion (2.6:1) + fast peak excursion / VBST droop guard (8:1) — linear-gate skip!
                double magL = low < 0.0 ? -low : low;
                double aL = magL > splitDetector ? lowAtk : lowRel;
                splitDetector = aL * splitDetector + (1.0 - aL) * magL;
                if (splitDetector < DENORMAL_EPS) splitDetector = 0.0;
                double tgtL = splitDetector > lowThreshLin
                        ? Math.pow(lowThreshLin / splitDetector, 0.6153846153846154) // 1 - 1/2.6
                        : 1.0;
                double cL = tgtL < splitGain ? lowAtk : lowRel;
                splitGain = cL * splitGain + (1.0 - cL) * tgtL;
                double lowCush = low * splitGain;

                double magLP = lowCush < 0.0 ? -lowCush : lowCush;
                double aLP = magLP > splitPeakDet ? lowPeakAtk : lowPeakRel;
                splitPeakDet = aLP * splitPeakDet + (1.0 - aLP) * magLP;
                if (splitPeakDet < DENORMAL_EPS) splitPeakDet = 0.0;
                double tgtLP = splitPeakDet > lowPeakThreshLin
                        ? Math.pow(lowPeakThreshLin / splitPeakDet, 0.875) // 1 - 1/8.0
                        : 1.0;
                double cLP = tgtLP < splitPeakGain ? lowPeakAtk : lowPeakRel;
                splitPeakGain = cLP * splitPeakGain + (1.0 - cLP) * tgtLP;
                low = lowCush * splitPeakGain;

                // Optional noise gate runs on wideband sum envelope; compressor detects HIGH band ONLY (zero kick pumping!).
                if (p.gate) {
                    double sumMag = low + high;
                    if (sumMag < 0.0) sumMag = -sumMag;
                    double target = (sumMag - gateHalfThreshold) * invGateHalfThreshold;
                    if (target < 0.0) target = 0.0;
                    else if (target > 1.0) target = 1.0;
                    double g = target > gateGain ? attack : release;
                    gateGain = g * gateGain + (1.0 - g) * target;
                    low *= gateGain;
                    high *= gateGain;
                }
                if (p.compressor) {
                    double magH = high < 0.0 ? -high : high;
                    double aH = magH > detector ? attack : release;
                    detector = aH * detector + (1.0 - aH) * magH;
                    if (detector < DENORMAL_EPS) detector = 0.0;
                    double tgtH = detector > compThreshLin
                            ? Math.pow(compThreshLin / detector, compressSlope)
                            : 1.0;
                    double cH = tgtH < compressGain ? attack : release;
                    compressGain = cH * compressGain + (1.0 - cH) * tgtH;
                    high *= compressGain;
                }
                x = low + high;
                if (p.carrier) {
                    double target = x < 0.0 ? -x : x;
                    double e = target > carrierEnvelope ? attack : release;
                    carrierEnvelope = e * carrierEnvelope + (1.0 - e) * target;
                    phase += carrierPhaseStep;
                    if (phase >= TWO_PI) phase -= TWO_PI;
                    x = carrierEnvelope * Math.sin(phase);
                }
            } else {
                if (p.gate || p.compressor) {
                    double magnitude = x < 0.0 ? -x : x;
                    double a = magnitude > detector ? attack : release;
                    detector = a * detector + (1.0 - a) * magnitude;
                    if (detector < DENORMAL_EPS) detector = 0.0;
                }
                if (p.gate) {
                    double target = (detector - gateHalfThreshold) * invGateHalfThreshold;
                    if (target < 0.0) target = 0.0;
                    else if (target > 1.0) target = 1.0;
                    double g = target > gateGain ? attack : release;
                    gateGain = g * gateGain + (1.0 - g) * target;
                    x *= gateGain;
                }
                if (p.carrier) {
                    double target = x < 0.0 ? -x : x;
                    double e = target > carrierEnvelope ? attack : release;
                    carrierEnvelope = e * carrierEnvelope + (1.0 - e) * target;
                    phase += carrierPhaseStep;
                    if (phase >= TWO_PI) phase -= TWO_PI;
                    x = carrierEnvelope * Math.sin(phase);
                }
                if (p.compressor) {
                    double target = detector > compThreshLin
                            ? Math.pow(compThreshLin / detector, compressSlope)
                            : 1.0;
                    double c = target < compressGain ? attack : release;
                    compressGain = c * compressGain + (1.0 - c) * target;
                    x *= compressGain;
                }
            }

            // Soft-shoulder single input/output energy budget (linear to 99.5% of budget -> zero linear-zone sine THD,
            // smooth tanh shoulder above 99.5% prevents hard-clip discontinuities on filter phase-dispersion overshoot).
            double budget = inputBudget < 1.0 ? inputBudget : 1.0;
            if (budget > 1e-12) {
                double ax = x < 0.0 ? -x : x;
                double bKnee = 0.995 * budget;
                if (ax > bKnee) {
                    x = softKnee(x, bKnee, budget);
                }
            } else {
                x = 0.0;
            }

            double out = x * 32768.0 * gainPercent / 100.0; // exact IEEE-754 order
            if (limiter != null) {
                // Single transparent gain-riding O(1) 4x Kaiser-sinc true-peak lookahead limiter (zero waveshaping THD/aliasing!).
                out = limiter.process(out);
            } else if (osSoftClip != null) {
                // Low-latency preset path (lookahead=false): single 2x halfband-FIR oversampled soft-knee.
                out = osSoftClip.process(out);
            }
            if (subsonic != null || p.splitDynamics) {
                // Ultra-low DC tracker removes residual DC from limiting asymmetric waveforms (0.5 Hz) or LR2 split turn-on (2.0 Hz).
                double dcy = postDcA * (postDcY + out - postDcX);
                if (dcy > -DENORMAL_EPS && dcy < DENORMAL_EPS) dcy = 0.0;
                postDcX = out;
                postDcY = dcy;
                out = dcy;
            }
            return out;
        }

        /** Exact RBJ Audio EQ Cookbook Direct Form II Transposed biquad in float64 with Nyquist & denormal safety. */
        private static final class Biquad {
            final double b0, b1, b2, a1, a2;
            double z1, z2;

            Biquad(double b0, double b1, double b2, double a1, double a2) {
                this.b0 = b0; this.b1 = b1; this.b2 = b2; this.a1 = a1; this.a2 = a2;
            }

            double process(double x) {
                double y = b0 * x + z1;
                double nz1 = b1 * x - a1 * y + z2;
                double nz2 = b2 * x - a2 * y;
                z1 = (nz1 > -DENORMAL_EPS && nz1 < DENORMAL_EPS) ? 0.0 : nz1;
                z2 = (nz2 > -DENORMAL_EPS && nz2 < DENORMAL_EPS) ? 0.0 : nz2;
                return y;
            }

            static Biquad peaking(double f, double q, double gainDb, int rate) {
                if (gainDb == 0.0 || f >= rate * 0.49) return null;
                double fc = Math.max(5.0, Math.min(f, rate * 0.45));
                double a = Math.pow(10.0, gainDb / 40.0);
                double w = TWO_PI * fc / rate;
                double s = Math.sin(w), c = Math.cos(w);
                double alpha = s / (2.0 * q);
                return normalize(1.0 + alpha * a, -2.0 * c, 1.0 - alpha * a,
                                 1.0 + alpha / a, -2.0 * c, 1.0 - alpha / a);
            }

            static Biquad highShelf(double f, double q, double gainDb, int rate) {
                if (gainDb == 0.0 || f >= rate * 0.49) return null;
                double fc = Math.max(5.0, Math.min(f, rate * 0.45));
                double a = Math.pow(10.0, gainDb / 40.0);
                double w = TWO_PI * fc / rate;
                double s = Math.sin(w), c = Math.cos(w);
                double alpha = s / (2.0 * q);
                double beta = 2.0 * Math.sqrt(a) * alpha;
                double ap = a * ((a + 1.0) + (a - 1.0) * c + beta);
                double bp = -2.0 * a * ((a - 1.0) + (a + 1.0) * c);
                double cp = a * ((a + 1.0) + (a - 1.0) * c - beta);
                double ad = (a + 1.0) - (a - 1.0) * c + beta;
                double bd = 2.0 * ((a - 1.0) - (a + 1.0) * c);
                double cd = (a + 1.0) - (a - 1.0) * c - beta;
                return normalize(ap, bp, cp, ad, bd, cd);
            }

            static Biquad highPass(double f, double q, int rate) {
                double fc = Math.max(5.0, Math.min(f, rate * 0.45));
                double w = TWO_PI * fc / rate;
                double s = Math.sin(w), c = Math.cos(w);
                double alpha = s / (2.0 * q);
                double onePlusC = 1.0 + c;
                return normalize(onePlusC * 0.5, -onePlusC, onePlusC * 0.5,
                                 1.0 + alpha, -2.0 * c, 1.0 - alpha);
            }

            static Biquad lowPass(double f, double q, int rate) {
                double fc = Math.max(5.0, Math.min(f, rate * 0.45));
                double w = TWO_PI * fc / rate;
                double s = Math.sin(w), c = Math.cos(w);
                double alpha = s / (2.0 * q);
                double oneMinusC = 1.0 - c;
                return normalize(oneMinusC * 0.5, oneMinusC, oneMinusC * 0.5,
                                 1.0 + alpha, -2.0 * c, 1.0 - alpha);
            }

            static Biquad normalize(double b0, double b1, double b2, double a0, double a1, double a2) {
                double inv = 1.0 / a0;
                return new Biquad(b0 * inv, b1 * inv, b2 * inv, a1 * inv, a2 * inv);
            }
        }

        /** Allocation-free 2x oversampled soft-knee using 11-tap halfband FIR (5-sample = 0.10 ms latency). */
        private static final class Os2SoftClip {
            final double[] up = new double[6];
            final double[] dn = new double[11];
            final double knee, ceil;

            Os2SoftClip(double knee, double ceil) {
                this.knee = knee;
                this.ceil = ceil;
            }

            double process(double x) {
                up[5] = up[4]; up[4] = up[3]; up[3] = up[2]; up[2] = up[1]; up[1] = up[0]; up[0] = x;
                double sEven = up[3];
                double sOdd = 2.0 * (HB1 * (up[2] + up[3]) + HB3 * (up[1] + up[4]) + HB5 * (up[0] + up[5]));
                double yEven = softKnee(sEven, knee, ceil);
                double yOdd = softKnee(sOdd, knee, ceil);
                dn[10] = dn[8]; dn[9] = dn[7]; dn[8] = dn[6]; dn[7] = dn[5]; dn[6] = dn[4];
                dn[5] = dn[3]; dn[4] = dn[2]; dn[3] = dn[1]; dn[2] = dn[0];
                dn[1] = yEven; dn[0] = yOdd;
                double out = 0.5 * dn[5] + HB1 * (dn[4] + dn[6]) + HB3 * (dn[2] + dn[8]) + HB5 * (dn[0] + dn[10]);
                // Post-decimation Gibbs safety clamp (keeps lookahead-off gaming scene well inside ±8191).
                if (out > 7780.0) out = 7780.0;
                else if (out < -7780.0) out = -7780.0;
                return out;
            }
        }

        /**
         * Allocation-free O(1) amortized sliding-window maximum deque + boxcar FIR smooth-attack +
         * 12-tap Kaiser-windowed sinc 4x polyphase true-peak lookahead limiter with dual-release envelope.
         * Exact group delay is {@code totalDelay} frames (e.g. 72 frames = 1.500 ms at 48 kHz).
         */
        private static final class TruePeakLookahead {
            final int delay;
            final int rampLen;
            final double invRampLen;
            final double ceil;
            final double skipThresh;
            final double relFast;
            final double relSlow;
            final double slowAtk;
            final double[] delayBuf;
            final double[] rampBuf;
            final double[] dqVal;
            final int[] dqIdx;
            final int dqMask;
            final double[] tap = new double[12];
            int dPos;
            int rPos;
            int dqHead;
            int dqTail;
            int sampleIdx;
            double rampSum;
            double fastGain = 1.0;
            double slowGain = 1.0;

            TruePeakLookahead(int totalDelay, double ceil, double relFastMs, double relSlowMs, int rate) {
                this.delay = totalDelay;
                // 12-tap sinc centered between tap[5] and tap[6] (6 samples behind current write).
                this.rampLen = Math.max(2, totalDelay - 6);
                this.invRampLen = 1.0 / this.rampLen;
                this.ceil = ceil;
                this.skipThresh = ceil * TP4_INV_L1 * 0.96; // strict conservative fast-skip bound
                this.relFast = Math.exp(-1.0 / (rate * relFastMs * 0.001));
                this.relSlow = Math.exp(-1.0 / (rate * relSlowMs * 0.001));
                this.slowAtk = 1.0 - Math.exp(-1.0 / (rate * 0.006)); // 6 ms integration for sustained drive
                this.delayBuf = new double[totalDelay];
                this.rampBuf = new double[this.rampLen];
                Arrays.fill(this.rampBuf, 1.0);
                this.rampSum = this.rampLen;
                int cap = 16;
                while (cap < totalDelay + 16) cap <<= 1;
                this.dqIdx = new int[cap];
                this.dqVal = new double[cap];
                this.dqMask = cap - 1;
            }

            double process(double x) {
                final double[] t = this.tap;
                t[0]=t[1]; t[1]=t[2]; t[2]=t[3]; t[3]=t[4]; t[4]=t[5]; t[5]=t[6];
                t[6]=t[7]; t[7]=t[8]; t[8]=t[9]; t[9]=t[10]; t[10]=t[11]; t[11]=x;

                double a5 = t[5] < 0.0 ? -t[5] : t[5];
                double a6 = t[6] < 0.0 ? -t[6] : t[6];
                double ax = x < 0.0 ? -x : x;
                double pk = a5 > a6 ? a5 : a6;
                // Check max neighborhood magnitude before skipping 12-tap polyphase evaluation.
                double envPk = pk > ax ? pk : ax;
                if (envPk > skipThresh) {
                    for (int p = 0; p < 3; p++) {
                        final double[] c = TP4_COEFFS[p];
                        double v = c[0]*t[0] + c[1]*t[1] + c[2]*t[2] + c[3]*t[3]
                                 + c[4]*t[4] + c[5]*t[5] + c[6]*t[6] + c[7]*t[7]
                                 + c[8]*t[8] + c[9]*t[9] + c[10]*t[10] + c[11]*t[11];
                        double av = v < 0.0 ? -v : v;
                        if (av > pk) pk = av;
                    }
                }
                if (ax > pk) pk = ax;

                // O(1) amortized monotonic decreasing deque covering [sampleIdx - rampLen .. sampleIdx].
                final int mask = this.dqMask;
                while (dqTail != dqHead) {
                    int last = (dqTail - 1) & mask;
                    if (dqVal[last] <= pk) dqTail = last;
                    else break;
                }
                int curIdx = this.sampleIdx;
                dqIdx[dqTail] = curIdx;
                dqVal[dqTail] = pk;
                dqTail = (dqTail + 1) & mask;
                // Expire entries older than delay frames so gain holds across both tap[5..6] & ramp arrival.
                int holdSpan = rampLen + 6;
                while (dqHead != dqTail) {
                    if ((curIdx - dqIdx[dqHead]) > holdSpan) dqHead = (dqHead + 1) & mask;
                    else break;
                }
                double winMax = dqVal[dqHead];
                double target = winMax > ceil ? ceil / winMax : 1.0;

                // Dual-release: instant attack into smoothed boxcar, fast recovery on isolated transients, slow hold on sustained tones.
                if (target < fastGain) fastGain = target;
                else fastGain = target + (fastGain - target) * relFast;
                if (target < slowGain) slowGain += (target - slowGain) * slowAtk;
                else slowGain = target + (slowGain - target) * relSlow;
                double env = fastGain < slowGain ? fastGain : slowGain;

                // Boxcar moving average of length rampLen converts step drop into linear click-free ramp!
                double old = rampBuf[rPos];
                rampBuf[rPos] = env;
                rampSum += env - old;
                if (++rPos == rampLen) {
                    rPos = 0;
                    // Periodic re-summation every rampLen frames prevents long-session IEEE-754 accumulation drift.
                    double acc = 0.0;
                    for (int k = 0; k < rampLen; k++) acc += rampBuf[k];
                    rampSum = acc;
                }
                double g = rampSum * invRampLen;
                if (g > 1.0) g = 1.0;

                double delayed = delayBuf[dPos];
                delayBuf[dPos] = x;
                if (++dPos == delay) dPos = 0;
                this.sampleIdx = curIdx + 1;
                double y = delayed * g;
                // Hard safety ceiling (unreachable for bandlimited inputs with exact holdSpan).
                if (y > ceil) y = ceil;
                else if (y < -ceil) y = -ceil;
                return y;
            }
        }
    }
}
