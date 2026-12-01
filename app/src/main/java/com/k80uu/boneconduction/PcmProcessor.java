package com.k80uu.boneconduction;

/** Device-independent mono DSP. All times are milliseconds; sample-rate based, never block based. */
public final class PcmProcessor {
    private final int rate, fadeFrames;
    private Path active, previous;
    private int fadeLeft;
    private final double[] history;
    private int historyPos, delayFrames, oldDelayFrames, delayFadeLeft;
    private long frames, clipped, oddShorts;
    private double inputEnergy, outputEnergy;
    private final double[] waveform=new double[64];
    private int waveIndex;
    public PcmProcessor(int rate) {
        if(rate<8000||rate>192000) throw new IllegalArgumentException("rate");
        this.rate=rate; fadeFrames=Math.max(1,rate/200); // 5 ms candidate transition
        history=new double[(int)Math.round(rate*0.1)+1]; // retained even at 0ms; no hidden wait
    }
    public byte[] process(short[] stereo,int count,DspParameters p) {
        if(count<0||count>stereo.length) throw new IllegalArgumentException("count");
        if(active==null) {
            active=new Path(p,rate);
            delayFrames=AudioSync.addedDelayFrames(p.delayMs,rate);
        } else if(active.p!=p && !active.p.sameSignalPath(p)) {
            // Coalesce rapid UI changes until the current crossfade has completed.
            if(previous==null) {previous=active;active=new Path(p,rate);fadeLeft=fadeFrames;}
        }
        // Earlier sync is applied by CaptureEngine's smaller read quantum. DSP
        // never indexes future history and zero never inserts a baseline wait.
        int requestedDelay=AudioSync.addedDelayFrames(p.delayMs,rate);
        if(delayFadeLeft==0 && requestedDelay!=delayFrames) {
            oldDelayFrames=delayFrames;delayFrames=requestedDelay;delayFadeLeft=fadeFrames;
        }
        int n=count/2;
        oddShorts += count%2; // exact legacy per-call short-read semantics (discard trailing short)
        byte[] mono=new byte[n*2];
        for(int i=0;i<n;i++) {
            int l=stereo[i*2],r=stereo[i*2+1];
            int mixed=(l+r)/2; // Java truncation toward zero, including negative odd sums
            inputEnergy+=((double)l*l+(double)r*r)/2.0;
            double value=active.sample(mixed);
            if(previous!=null) {
                double t=1-(double)fadeLeft/fadeFrames;
                value=previous.sample(mixed)*(1-t)+value*t;
                if(--fadeLeft==0) previous=null;
            }
            history[historyPos]=value;
            value=history[(historyPos-delayFrames+history.length)%history.length];
            if(delayFadeLeft>0) {
                double t=1-(double)delayFadeLeft/fadeFrames;
                value=history[(historyPos-oldDelayFrames+history.length)%history.length]*(1-t)+value*t;
                delayFadeLeft--;
            }
            historyPos=(historyPos+1)%history.length;
            int scaled=(int)value;
            if(scaled>8192||scaled< -8192) clipped++;
            scaled=Math.max(-8192,Math.min(8192,scaled));
            outputEnergy+=(double)scaled*scaled; frames++;
            waveform[waveIndex]=scaled/8192.0;waveIndex=(waveIndex+1)%waveform.length;
            mono[i*2]=(byte)scaled;mono[i*2+1]=(byte)(scaled>>>8);
        }
        return mono;
    }
    public long frames(){return frames;}
    public long clipped(){return clipped;}
    public long oddShorts(){return oddShorts;}
    public double inputRms(){return frames==0?0:Math.sqrt(inputEnergy/frames)/32768.0;}
    public double outputRms(){return frames==0?0:Math.sqrt(outputEnergy/frames)/32768.0;}
    public double[] waveform(){double[] result=new double[64];for(int i=0;i<64;i++)result[i]=waveform[(waveIndex+i)%64];return result;}

    private static final class Path {
        final DspParameters p;
        final int rate;
        final double hpA,lpA,clarityA,gateThreshold,attack,release;
        final double[] hpX=new double[4],hpY=new double[4];
        double lp,clarityLow,detector,gateGain=1,compressGain=1,phase,carrierEnvelope,inputBudget;
        Path(DspParameters p,int rate) {
            this.p=p;this.rate=rate;
            double hpRc=1/(2*Math.PI*p.highPassHz);hpA=hpRc/(hpRc+1.0/rate);
            lpA=1-Math.exp(-2*Math.PI*Math.min(p.lowPassHz,rate*0.45)/rate);
            clarityA=1-Math.exp(-2*Math.PI*350/rate);
            gateThreshold=Math.pow(10,p.gateDb/20);
            attack=Math.exp(-1/(rate*p.attackMs/1000));release=Math.exp(-1/(rate*p.releaseMs/1000));
        }
        double sample(int mono) {
            if(p.isSignalBypass()) return mono*p.gainPercent/100; // exact old integer expression
            double raw=mono/32768.0,x=raw;
            inputBudget=Math.max(Math.abs(raw),inputBudget*Math.exp(-1.0/(rate*0.25)));
            // PR #2 low-shelf intent; unlike its old sink, stays inside the sole input/output budget.
            if(p.voiceClarity){clarityLow+=clarityA*(x-clarityLow);x-=0.5*clarityLow;}
            if(p.highPass) {
                for(int i=0;i<p.highPassOrder;i++){double y=hpA*(hpY[i]+x-hpX[i]);hpX[i]=x;hpY[i]=y;x=y;}
                x=(1-p.lowMix)*x+p.lowMix*raw;
            }
            if(p.lowPass){lp+=lpA*(x-lp);x=lp;}
            double magnitude=Math.abs(x);
            double a=magnitude>detector?attack:release;
            detector=a*detector+(1-a)*magnitude;
            if(p.gate){
                double target=Math.max(0,Math.min(1,(detector-gateThreshold*0.5)/(gateThreshold*0.5)));
                double g=target>gateGain?attack:release;
                gateGain=g*gateGain+(1-g)*target; x*=gateGain;
            }
            if(p.carrier){
                // Envelope comes after the gate: silence cannot regenerate an ungated carrier.
                double target=Math.abs(x);double e=target>carrierEnvelope?attack:release;
                carrierEnvelope=e*carrierEnvelope+(1-e)*target;
                phase+=2*Math.PI*p.carrierHz/rate;if(phase>=2*Math.PI)phase-=2*Math.PI;
                x=carrierEnvelope*Math.sin(phase);
            }
            if(p.compressor){
                double db=20*Math.log10(Math.max(1e-12,detector));
                double reduction=Math.max(0,db-p.thresholdDb)*(1-1/p.ratio);
                double target=Math.pow(10,-reduction/20);
                double c=target<compressGain?attack:release;
                compressGain=c*compressGain+(1-c)*target; x*=compressGain;
            }
            if(p.softClip)x=p.softCeiling*Math.tanh(x/p.softCeiling); // attenuation only; no makeup
            // Filters/carriers never create an independent amplification budget.
            // Cap by the decaying 250-ms peak of the averaged input, before the sole final gain.
            double budget=Math.min(1,inputBudget);
            x=Math.max(-budget,Math.min(budget,x));
            return x*32768*p.gainPercent/100; // only output gain, then caller's legacy hard limit
        }
    }
}
