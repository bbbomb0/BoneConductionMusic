package com.k80uu.boneconduction;

/** Host-testable spectrum of S16/32768 digital samples, never a motor measurement. */
public final class SpectrumAnalyzer {
    public static final int RATE=48000, SIZE=2048, BANDS=32;
    public static final float FLOOR_DB=-78f, CEILING_DB=-12f;
    // Unique contiguous bin ranges. At the low end one bin is the available resolution;
    // do not paint several nominal log bands with the same bin or fabricate empty bands.
    private final int[] edges=new int[BANDS+1];
    private final double[] window=new double[SIZE], real=new double[SIZE], imag=new double[SIZE];
    private final double[] cos=new double[SIZE/2], sin=new double[SIZE/2];
    private final int[] reversed=new int[SIZE];
    private final double windowSum;

    public SpectrumAnalyzer(){
        int first=2, end=683; // bin centers 46.875 .. 15984.375 Hz; DC/Nyquist excluded
        edges[0]=first;edges[BANDS]=end;
        for(int i=1;i<BANDS;i++)edges[i]=Math.min(end-(BANDS-i),Math.max(edges[i-1]+1,
                (int)Math.round(first*Math.pow((double)end/first,(double)i/BANDS))));
        double sum=0;
        for(int i=0;i<SIZE;i++){
            window[i]=0.5-0.5*Math.cos(2*Math.PI*i/(SIZE-1));sum+=window[i];
            reversed[i]=Integer.reverse(i) >>> (32-11);
        }
        windowSum=sum;
        for(int i=0;i<SIZE/2;i++){cos[i]=Math.cos(-2*Math.PI*i/SIZE);sin[i]=Math.sin(-2*Math.PI*i/SIZE);}
    }
    public double lowerHz(int band){return edges[band]*(double)RATE/SIZE;}
    public double upperHz(int band){return edges[band+1]*(double)RATE/SIZE;}
    public int bandForHz(double hz){
        int bin=(int)Math.round(hz*SIZE/RATE);
        for(int i=0;i<BANDS;i++)if(bin>=edges[i]&&bin<edges[i+1])return i;
        return -1;
    }
    public static float displayLevel(double amplitude){
        if(!Double.isFinite(amplitude)||amplitude<=0)return 0;
        double db=20*Math.log10(amplitude);
        return (float)Math.max(0,Math.min(1,(db-FLOOR_DB)/(CEILING_DB-FLOOR_DB)));
    }
    /** Input is normalized signed mono; caller owns this reusable worker-only buffer. */
    public void analyze(double[] samples,float[] levels){
        if(samples.length!=SIZE||levels.length!=BANDS)throw new IllegalArgumentException("FFT dimensions");
        double mean=0;for(double v:samples)mean+=v;mean/=SIZE;
        for(int i=0;i<SIZE;i++){real[reversed[i]]=(samples[i]-mean)*window[i];imag[i]=0;}
        for(int length=2;length<=SIZE;length*=2){
            int half=length/2, step=SIZE/length;
            for(int start=0;start<SIZE;start+=length)for(int j=0;j<half;j++){
                int a=start+j,b=a+half,k=j*step;
                double r=real[b]*cos[k]-imag[b]*sin[k], im=real[b]*sin[k]+imag[b]*cos[k];
                real[b]=real[a]-r;imag[b]=imag[a]-im;real[a]+=r;imag[a]+=im;
            }
        }
        for(int band=0;band<BANDS;band++){
            double peak=0;
            for(int k=edges[band];k<edges[band+1];k++)peak=Math.max(peak,Math.hypot(real[k],imag[k]));
            // Max avoids diluting narrow musical partials in wider upper bands. Hann
            // coherent gain correction gives peak amplitude, with no automatic gain.
            levels[band]=displayLevel(2*peak/windowSum);
        }
    }
}
