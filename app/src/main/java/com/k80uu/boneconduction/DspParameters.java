package com.k80uu.boneconduction;

/** One immutable audio-block transaction; no firmware or hardware-source fields. */
public final class DspParameters {
    /** Live calibrated Redmi K80 Ultra AAC 0916C / CS40L26A default F0 (f0_stored=0x00208000 Q10.14). */
    public static final double DEFAULT_RESONANT_HZ = 130.0;
    public static final double MIN_EQ1_HZ = 80.0, MAX_EQ1_HZ = 250.0;

    public enum Mode { ORIGINAL, TACTILE }
    public final Mode mode;
    public final int gainPercent, highPassOrder;
    public final boolean voiceClarity, highPass, lowPass, gate, compressor, softClip, carrier;
    public final double highPassHz, lowPassHz, lowMix, gateDb, softCeiling;
    public final double thresholdDb, ratio, attackMs, releaseMs, carrierHz, delayMs;
    /** Additive schema-2 controls. They are inert when disabled, preserving schema-1 output. */
    public final int schemaVersion;
    public final boolean gainStaging, highGainConsent, splitDynamics, lookahead, stereoSafeMix;
    public final boolean eq1Enabled, eq2Enabled, eq3Enabled;
    public final double eq1Hz, eq1Q, eq1GainDb, eq2Hz, eq2Q, eq2GainDb, eq3Hz, eq3Q, eq3GainDb;
    /** Optional Butterworth subsonic + DC blocker cutoff BEFORE lowMix (0=off, 15..34.9 Hz=2nd-ord, 35..120 Hz=4th-ord). */
    public final double subsonicHz;

    private DspParameters(Builder b) {
        mode = java.util.Objects.requireNonNull(b.mode);
        gainPercent = b.gainPercent;
        if (gainPercent < 10 || gainPercent > 200) throw new IllegalArgumentException("gain 10..200");
        highPassOrder = b.highPassOrder;
        if (highPassOrder < 1 || highPassOrder > 4) throw new IllegalArgumentException("order 1..4");
        highPass=b.highPass; lowPass=b.lowPass; gate=b.gate; compressor=b.compressor;
        softClip=b.softClip; carrier=b.carrier; voiceClarity=b.voiceClarity;
        highPassHz=range(b.highPassHz,20,1000); lowPassHz=range(b.lowPassHz,80,20000);
        lowMix=range(b.lowMix,0,1); gateDb=range(b.gateDb,-90,-20);
        softCeiling=range(b.softCeiling,0.05,1); thresholdDb=range(b.thresholdDb,-60,0);
        ratio=range(b.ratio,1,20); attackMs=range(b.attackMs,0.1,200);
        releaseMs=range(b.releaseMs,5,2000); carrierHz=range(b.carrierHz,80,350);
        delayMs=range(b.delayMs,AudioSync.MIN_MS,AudioSync.MAX_MS);

        gainStaging = b.gainStaging;
        // High-gain staging consent cannot be carried on safe (<66%) gain configurations (D-05 guard).
        highGainConsent = b.highGainConsent && gainPercent >= HighGainConsent.THRESHOLD_PERCENT;
        splitDynamics = b.splitDynamics;
        lookahead = b.lookahead;
        stereoSafeMix = b.stereoSafeMix;
        eq1Enabled = b.eq1Enabled; eq2Enabled = b.eq2Enabled; eq3Enabled = b.eq3Enabled;
        eq1Hz = range(b.eq1Hz, MIN_EQ1_HZ, MAX_EQ1_HZ);
        eq2Hz = range(b.eq2Hz, 180, 600);
        eq3Hz = range(b.eq3Hz, 3500, 14000);
        eq1Q = range(b.eq1Q, 0.1, 20); eq2Q = range(b.eq2Q, 0.1, 20); eq3Q = range(b.eq3Q, 0.1, 20);
        eq1GainDb = attenuation(b.eq1GainDb); eq2GainDb = attenuation(b.eq2GainDb); eq3GainDb = attenuation(b.eq3GainDb);
        subsonicHz = subsonicRange(b.subsonicHz);
        boolean hasV2 = gainStaging || highGainConsent || splitDynamics || lookahead
                || stereoSafeMix || eq1Enabled || eq2Enabled || eq3Enabled || subsonicHz > 0.0;
        schemaVersion = hasV2 ? 2 : 1;
        if (carrier && mode != Mode.TACTILE) throw new IllegalArgumentException("carrier requires tactile mode");
        if (highPass && lowPass && highPassHz >= lowPassHz) throw new IllegalArgumentException("HP must be below LP");
    }

    private static double range(double v,double lo,double hi) {
        if (!Double.isFinite(v)||v<lo||v>hi) throw new IllegalArgumentException("parameter range "+lo+".."+hi);
        return v;
    }
    private static double subsonicRange(double v) {
        if (!Double.isFinite(v) || (v != 0.0 && (v < 15.0 || v > 120.0))) {
            throw new IllegalArgumentException("subsonicHz 0 or 15..120");
        }
        return v;
    }
    private static double attenuation(double v) {
        if (!Double.isFinite(v) || v > 0.0 || v < -24.0) throw new IllegalArgumentException("attenuation -24..0 dB");
        return v;
    }

    /** Decodes a CS40L26 Q10.14 f0_stored word (e.g. 0x00208000 -> 130.0 Hz); falls back to DEFAULT_RESONANT_HZ. */
    public static double parseCs40l26F0StoredHz(long rawQ10_14) {
        if (rawQ10_14 <= 0L) return DEFAULT_RESONANT_HZ;
        double hz = rawQ10_14 / 16384.0;
        if (!Double.isFinite(hz) || hz < MIN_EQ1_HZ || hz > MAX_EQ1_HZ) return DEFAULT_RESONANT_HZ;
        return hz;
    }

    /** Decodes a hex f0_stored string from sysfs/pcm_route.sh (e.g. "00208000" or "0x00208000"). */
    public static double parseCs40l26F0StoredHex(String hex) {
        if (hex == null) return DEFAULT_RESONANT_HZ;
        String s = hex.trim();
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        if (s.isEmpty() || s.length() > 12) return DEFAULT_RESONANT_HZ;
        try {
            return parseCs40l26F0StoredHz(Long.parseLong(s, 16));
        } catch (NumberFormatException ignored) {
            return DEFAULT_RESONANT_HZ;
        }
    }

    public boolean isBypass() {
        return isSignalBypass() && delayMs<=0;
    }
    boolean isSignalBypass() {
        // NOTE: lookahead alone on ORIGINAL stays bypass per PcmProcessorTest contract;
        // explicit EQ, splitDynamics, or subsonic DC blocker activates processing.
        return mode==Mode.ORIGINAL && !voiceClarity&&!highPass&&!lowPass&&!gate&&!compressor&&!softClip&&!carrier
                && !eq1Enabled && !eq2Enabled && !eq3Enabled && !splitDynamics && subsonicHz == 0.0 && !stereoSafeMix;
    }
    /** Delay changes select a history tap; they must not reset filters or envelopes. */
    boolean sameSignalPath(DspParameters p) {
        return mode==p.mode && gainPercent==p.gainPercent && voiceClarity==p.voiceClarity
                && highPass==p.highPass && highPassHz==p.highPassHz && highPassOrder==p.highPassOrder
                && lowPass==p.lowPass && lowPassHz==p.lowPassHz && lowMix==p.lowMix
                && gate==p.gate && gateDb==p.gateDb && compressor==p.compressor
                && thresholdDb==p.thresholdDb && ratio==p.ratio && attackMs==p.attackMs && releaseMs==p.releaseMs
                && softClip==p.softClip && softCeiling==p.softCeiling && carrier==p.carrier && carrierHz==p.carrierHz
                && schemaVersion==p.schemaVersion && gainStaging==p.gainStaging && highGainConsent==p.highGainConsent
                && splitDynamics==p.splitDynamics && lookahead==p.lookahead && stereoSafeMix==p.stereoSafeMix
                && eq1Enabled==p.eq1Enabled && eq2Enabled==p.eq2Enabled && eq3Enabled==p.eq3Enabled
                && eq1Hz==p.eq1Hz && eq1Q==p.eq1Q && eq1GainDb==p.eq1GainDb
                && eq2Hz==p.eq2Hz && eq2Q==p.eq2Q && eq2GainDb==p.eq2GainDb
                && eq3Hz==p.eq3Hz && eq3Q==p.eq3Q && eq3GainDb==p.eq3GainDb
                && subsonicHz==p.subsonicHz;
    }
    public Builder buildUpon() { return new Builder(this); }
    public static DspParameters original(int gain) { return new Builder().gain(gain).build(); }

    /** Production scene catalog (12 entries plus explicit A/B bypass), defaulting to K80U calibrated F0 = 130.0 Hz. */
    public static DspParameters scenePreset(int index, int gain) {
        return scenePreset(index, gain, DEFAULT_RESONANT_HZ);
    }

    /** Production scene catalog calibrated to a specific actuator resonant frequency (clamped 80..250 Hz). */
    public static DspParameters scenePreset(int index, int gain, double resonantHz) {
        double f0 = Double.isFinite(resonantHz)
                ? Math.max(MIN_EQ1_HZ, Math.min(MAX_EQ1_HZ, resonantHz))
                : DEFAULT_RESONANT_HZ;
        Builder b = new Builder().gain(gain);
        switch (index) {
            case 0:
            case 12:
                break; // Exact ORIGINAL bypass (schema=1, byte-identical to legacy-v125.bin)
            case 1:
                // 0916C 均衡参考方案: crisp elastic >=70Hz bass, 24dB/oct 58Hz VBST-safe subsonic, clear mids, transparent true-peak LA.
                b.highPass(true, 110, 1).lowMix(0.25).compressor(true, -7.5, 1.8, 4.0, 80).softClip(true, 0.92)
                        .schema2().subsonicHz(58.0).eq1(true, f0, 2.5, -5.0).eq2(true, 280, 1.2, -2.0)
                        .splitDynamics(true).lookahead(true);
                break;
            case 2:
                // 原声现场 · Hotel California Live: tighter F0 damping + 60Hz 24dB/oct subsonic + 275Hz cleanup + 9.5kHz air shelf.
                b.highPass(true, 120, 1).lowMix(0.22).compressor(true, -7.5, 1.65, 4.5, 95).softClip(true, 0.92)
                        .schema2().subsonicHz(60.0).eq1(true, f0, 2.8, -5.5).eq2(true, 275, 1.3, -2.5)
                        .eq3(true, 9500, 0.707, -1.2).splitDynamics(true).lookahead(true);
                break;
            case 3:
                // 0916C 澎湃低频 (EDM/说唱): deeper 42Hz subsonic + fuller lowMix while protecting 130Hz & VBST peaks.
                b.highPass(true, 68, 1).lowMix(0.36).compressor(true, -6.5, 2.2, 2.5, 55).softClip(true, 0.88)
                        .schema2().subsonicHz(42.0).eq1(true, f0, 2.4, -3.5).eq2(true, 310, 1.1, -2.0)
                        .splitDynamics(true).lookahead(true);
                break;
            case 4:
                // 人声清澈 (播客/清唱)
                b.voiceClarity(true).highPass(true, 155, 2).lowMix(0.10).lowPass(true, 6500).gate(true, -62)
                        .compressor(true, -14.0, 2.6, 3.0, 90).softClip(true, 0.88)
                        .schema2().subsonicHz(75.0).eq1(true, f0, 2.2, -6.0).eq2(true, 260, 1.0, -4.0)
                        .eq3(true, 6000, 0.707, -4.5).lookahead(true);
                break;
            case 5:
                // ACG / 流行清亮
                b.highPass(true, 130, 1).lowMix(0.22).lowPass(true, 8500).compressor(true, -8.5, 2.1, 2.5, 60)
                        .softClip(true, 0.88).schema2().subsonicHz(58.0).eq1(true, f0, 2.6, -4.8)
                        .eq2(true, 300, 1.2, -2.5).eq3(true, 7800, 0.707, -2.5).splitDynamics(true).lookahead(true);
                break;
            case 6:
                // 摇滚 / 金属瞬态
                b.highPass(true, 100, 1).lowMix(0.26).lowPass(true, 7500).compressor(true, -7.0, 2.3, 2.0, 50)
                        .softClip(true, 0.88).schema2().subsonicHz(52.0).eq1(true, f0, 2.8, -4.5)
                        .eq2(true, 340, 1.2, -3.0).eq3(true, 7000, 0.707, -3.5).splitDynamics(true).lookahead(true);
                break;
            case 7:
                // 古典 / 交响大动态
                b.highPass(true, 85, 1).lowMix(0.34).compressor(true, -11.0, 1.6, 8.0, 140).softClip(true, 0.94)
                        .schema2().subsonicHz(42.0).eq1(true, f0, 3.0, -3.8).splitDynamics(true).lookahead(true)
                        .stereoSafeMix(true);
                break;
            case 8:
                // 影音大片 · 对白 + LFE
                b.highPass(true, 75, 1).lowMix(0.34).lowPass(true, 9000).gate(true, -68)
                        .compressor(true, -10.5, 2.4, 3.0, 85).softClip(true, 0.88)
                        .schema2().subsonicHz(45.0).eq1(true, f0, 2.5, -4.2).eq2(true, 270, 1.2, -2.5)
                        .eq3(true, 8500, 0.707, -2.0).splitDynamics(true).lookahead(true);
                break;
            case 9:
                // 游戏极速瞬态: split=false, lookahead=false (matches JSON spec, D-13a; 2x OS soft-knee 0.10ms latency)
                b.highPass(true, 90, 1).lowMix(0.30).gate(true, -58).compressor(true, -8.0, 2.4, 1.5, 40)
                        .softClip(true, 0.88).schema2().subsonicHz(52.0).eq1(true, f0, 2.6, -4.2);
                break;
            case 10:
                // 深夜轻听: eq1Q=2.5, eq2Q=1.1 (matches JSON spec, D-13b)
                b.highPass(true, 145, 2).lowMix(0.14).gate(true, -66).compressor(true, -14.0, 2.2, 3.0, 80)
                        .softClip(true, 0.90).schema2().subsonicHz(72.0).eq1(true, f0, 2.5, -6.0)
                        .eq2(true, 280, 1.1, -3.0).eq3(true, 7200, 0.707, -2.0).splitDynamics(true).lookahead(true);
                break;
            case 11:
                // 纯净原曲防削波: zero tonal EQ, 20Hz DC blocker removes raw source DC, transparent true-peak LA.
                b.softClip(true, 0.94).schema2().subsonicHz(20.0).lookahead(true);
                break;
            default:
                throw new IllegalArgumentException("preset");
        }
        return b.build();
    }

    /** Replaces every DSP field with scenePreset(index) while preserving caller's gain, delay, gainStaging, and valid consent. */
    public static DspParameters scenePresetPreservingPrefs(int index, DspParameters current) {
        DspParameters base = scenePreset(index, current.gainPercent);
        if (index == 0 || index == 12) {
            return base.buildUpon().delay(current.delayMs).build();
        }
        boolean keepConsent = current.gainPercent >= HighGainConsent.THRESHOLD_PERCENT && current.highGainConsent;
        return base.buildUpon()
                .delay(current.delayMs)
                .gainStaging(current.gainStaging)
                .highGainConsent(keepConsent)
                .build();
    }

    /** Legacy four-preset API retained byte-for-byte for existing callers and tests. */
    public static DspParameters preset(int index,int gain) {
        Builder b=new Builder().gain(gain);
        if(index==1) b.highPass(true,120,1).lowMix(0.15);
        else if(index==2) b.compressor(true,-18,3,10,180);
        else if(index==3) b.mode(Mode.TACTILE).highPass(true,60,2).lowPass(true,300)
                .gate(true,-65).compressor(true,-18,4,5,150);
        else if(index!=0) throw new IllegalArgumentException("preset");
        return b.build();
    }

    public static final class Builder {
        private Mode mode=Mode.ORIGINAL;
        private int gainPercent=35,highPassOrder=1;
        private boolean voiceClarity,highPass,lowPass,gate,compressor,softClip,carrier;
        private double highPassHz=120,lowPassHz=350,lowMix=0,gateDb=-65,softCeiling=0.8;
        private double thresholdDb=-18,ratio=3,attackMs=10,releaseMs=180,carrierHz=170,delayMs=0;
        private int schemaVersion=1;
        private boolean gainStaging, highGainConsent, splitDynamics, lookahead, stereoSafeMix;
        private boolean eq1Enabled, eq2Enabled, eq3Enabled;
        private double eq1Hz=DEFAULT_RESONANT_HZ,eq1Q=2.5,eq1GainDb=0;
        private double eq2Hz=280,eq2Q=1.2,eq2GainDb=0,eq3Hz=7500,eq3Q=.707,eq3GainDb=0;
        private double subsonicHz=0.0;

        public Builder() {}
        Builder(DspParameters p) {
            mode=p.mode; gainPercent=p.gainPercent;highPassOrder=p.highPassOrder;
            voiceClarity=p.voiceClarity;highPass=p.highPass;lowPass=p.lowPass;gate=p.gate;compressor=p.compressor;
            softClip=p.softClip;carrier=p.carrier;highPassHz=p.highPassHz;lowPassHz=p.lowPassHz;
            lowMix=p.lowMix;gateDb=p.gateDb;softCeiling=p.softCeiling;thresholdDb=p.thresholdDb;
            ratio=p.ratio;attackMs=p.attackMs;releaseMs=p.releaseMs;carrierHz=p.carrierHz;delayMs=p.delayMs;
            schemaVersion=p.schemaVersion; gainStaging=p.gainStaging; highGainConsent=p.highGainConsent;
            splitDynamics=p.splitDynamics; lookahead=p.lookahead; stereoSafeMix=p.stereoSafeMix;
            eq1Enabled=p.eq1Enabled; eq2Enabled=p.eq2Enabled; eq3Enabled=p.eq3Enabled;
            eq1Hz=p.eq1Hz;eq1Q=p.eq1Q;eq1GainDb=p.eq1GainDb;eq2Hz=p.eq2Hz;eq2Q=p.eq2Q;eq2GainDb=p.eq2GainDb;
            eq3Hz=p.eq3Hz;eq3Q=p.eq3Q;eq3GainDb=p.eq3GainDb; subsonicHz=p.subsonicHz;
        }
        public Builder mode(Mode v){mode=v;return this;}
        public Builder gain(int v){gainPercent=v;return this;}
        public Builder voiceClarity(boolean v){voiceClarity=v;return this;}
        public Builder highPass(boolean on,double hz,int order){highPass=on;highPassHz=hz;highPassOrder=order;return this;}
        public Builder lowPass(boolean on,double hz){lowPass=on;lowPassHz=hz;return this;}
        public Builder lowMix(double v){lowMix=v;return this;}
        public Builder gate(boolean on,double db){gate=on;gateDb=db;return this;}
        public Builder compressor(boolean on,double db,double r,double a,double release){compressor=on;thresholdDb=db;ratio=r;attackMs=a;releaseMs=release;return this;}
        public Builder softClip(boolean on,double ceiling){softClip=on;softCeiling=ceiling;return this;}
        public Builder carrier(boolean on,double hz){carrier=on;carrierHz=hz;return this;}
        public Builder delay(double ms){delayMs=ms;return this;}
        public Builder schema2(){schemaVersion=2;return this;}
        public Builder gainStaging(boolean v){gainStaging=v;return this;}
        public Builder highGainConsent(boolean v){highGainConsent=v;return this;}
        public Builder splitDynamics(boolean v){splitDynamics=v;return this;}
        public Builder lookahead(boolean v){lookahead=v;return this;}
        public Builder stereoSafeMix(boolean v){stereoSafeMix=v;return this;}
        public Builder subsonicHz(double hz){subsonicHz=hz;return this;}
        public Builder eq1(boolean on,double hz,double q,double gainDb){eq1Enabled=on;eq1Hz=hz;eq1Q=q;eq1GainDb=gainDb;return this;}
        public Builder eq2(boolean on,double hz,double q,double gainDb){eq2Enabled=on;eq2Hz=hz;eq2Q=q;eq2GainDb=gainDb;return this;}
        public Builder eq3(boolean on,double hz,double q,double gainDb){eq3Enabled=on;eq3Hz=hz;eq3Q=q;eq3GainDb=gainDb;return this;}
        public DspParameters build(){return new DspParameters(this);}
    }
}
