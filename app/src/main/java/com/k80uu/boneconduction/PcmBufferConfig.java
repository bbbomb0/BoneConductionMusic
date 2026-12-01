package com.k80uu.boneconduction;

/** Native output only. Capture block, DSP, gain and system volume are independent. */
public final class PcmBufferConfig {
    public static final int DEFAULT_INDEX=2;
    public final int index,periodFrames,periodCount;
    private PcmBufferConfig(int index){
        this.index=index;periodFrames=new int[]{128,256,512}[index/3];periodCount=index%3+2;
    }
    public static PcmBufferConfig at(int index){
        if(index<0||index>=9)throw new IllegalArgumentException("buffer index");
        return new PcmBufferConfig(index);
    }
    static PcmBufferConfig stored(Object value){
        return at(value instanceof Integer&&(Integer)value>=0&&(Integer)value<9?(Integer)value:DEFAULT_INDEX);
    }
    static PcmBufferConfig exact(int frames,int count){
        for(int i=0;i<9;i++){PcmBufferConfig c=at(i);if(c.periodFrames==frames&&c.periodCount==count)return c;}
        throw new IllegalArgumentException("unsupported native buffer");
    }
    public String label(){return periodFrames+"×"+periodCount;}
    public String choice(){return label()+(index==DEFAULT_INDEX?"（默认）":"");}
}
