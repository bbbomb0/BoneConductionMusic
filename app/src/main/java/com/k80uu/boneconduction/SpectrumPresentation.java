package com.k80uu.boneconduction;

/** Slow-changing accessibility summary; do not announce individual visual frames. */
public final class SpectrumPresentation {
    private SpectrumPresentation(){}
    public static String describe(boolean running,boolean pcm,boolean active,RealtimeSpectrum.Frame frame,long now){
        if(!running&&!active)return "已停止";
        if(!pcm)return "当前输出路径未提供 PCM 数字频谱";
        if(!active||frame==null||!frame.fresh(now))return "等待音频数据";
        float low=0,mid=0,high=0;
        for(int i=0;i<SpectrumAnalyzer.BANDS;i++){
            // Band 8 starts at 234.375Hz; band 21 at 2156.25Hz.
            // Groups are exact partitions of the real FFT bands, not extra analysis.
            if(i<8)low=Math.max(low,frame.band(i));
            else if(i<21)mid=Math.max(mid,frame.band(i));
            else high=Math.max(high,frame.band(i));
        }
        if(Math.max(low,Math.max(mid,high))==0)return "数字静音";
        return "低频"+strength(low)+"，中频"+strength(mid)+"，高频"+strength(high);
    }
    private static String strength(float level){return level>.65f?"较强":level>.25f?"一般":"较弱";}
}
