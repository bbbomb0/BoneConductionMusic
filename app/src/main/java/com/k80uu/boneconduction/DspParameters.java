package com.k80uu.boneconduction;

/** One immutable audio-block transaction; no firmware or hardware-source fields. */
public final class DspParameters {
    public enum Mode { ORIGINAL, TACTILE }
    public final Mode mode;
    public final int gainPercent, highPassOrder;
    public final boolean voiceClarity, highPass, lowPass, gate, compressor, softClip, carrier;
    public final double highPassHz, lowPassHz, lowMix, gateDb, softCeiling;
    public final double thresholdDb, ratio, attackMs, releaseMs, carrierHz, delayMs;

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
        if (carrier && mode != Mode.TACTILE) throw new IllegalArgumentException("carrier requires tactile mode");
        if (highPass && lowPass && highPassHz >= lowPassHz) throw new IllegalArgumentException("HP must be below LP");
    }
    private static double range(double v,double lo,double hi) {
        if (!Double.isFinite(v)||v<lo||v>hi) throw new IllegalArgumentException("parameter range "+lo+".."+hi);
        return v;
    }
    public boolean isBypass() {
        return isSignalBypass() && delayMs<=0;
    }
    boolean isSignalBypass() {
        return mode==Mode.ORIGINAL && !voiceClarity&&!highPass&&!lowPass&&!gate&&!compressor&&!softClip&&!carrier;
    }
    /** Delay changes select a history tap; they must not reset filters or envelopes. */
    boolean sameSignalPath(DspParameters p) {
        return mode==p.mode && gainPercent==p.gainPercent && voiceClarity==p.voiceClarity
                && highPass==p.highPass && highPassHz==p.highPassHz && highPassOrder==p.highPassOrder
                && lowPass==p.lowPass && lowPassHz==p.lowPassHz && lowMix==p.lowMix
                && gate==p.gate && gateDb==p.gateDb && compressor==p.compressor
                && thresholdDb==p.thresholdDb && ratio==p.ratio && attackMs==p.attackMs && releaseMs==p.releaseMs
                && softClip==p.softClip && softCeiling==p.softCeiling && carrier==p.carrier && carrierHz==p.carrierHz;
    }
    public Builder buildUpon() { return new Builder(this); }
    public static DspParameters original(int gain) { return new Builder().gain(gain).build(); }
    /** Presets replace every processing field. Gain always comes from the caller's output policy. */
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
        public Builder() {}
        Builder(DspParameters p) {
            mode=p.mode; gainPercent=p.gainPercent;highPassOrder=p.highPassOrder;
            voiceClarity=p.voiceClarity;highPass=p.highPass;lowPass=p.lowPass;gate=p.gate;compressor=p.compressor;
            softClip=p.softClip;carrier=p.carrier;highPassHz=p.highPassHz;lowPassHz=p.lowPassHz;
            lowMix=p.lowMix;gateDb=p.gateDb;softCeiling=p.softCeiling;thresholdDb=p.thresholdDb;
            ratio=p.ratio;attackMs=p.attackMs;releaseMs=p.releaseMs;carrierHz=p.carrierHz;delayMs=p.delayMs;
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
        public DspParameters build(){return new DspParameters(this);}
    }
}
