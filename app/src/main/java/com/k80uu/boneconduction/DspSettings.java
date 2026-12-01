package com.k80uu.boneconduction;

import java.io.StringReader;
import java.util.Properties;

/** Additive v1 payload. Legacy gain/route/theme keys remain untouched and authoritative. */
public final class DspSettings {
    private DspSettings() {}
    public static int gain(Object saved) {
        return saved instanceof Integer ? Math.max(10,Math.min(200,(Integer)saved)) : 35;
    }
    public static String encode(DspParameters p) {
        return "schema=1\nmode="+p.mode+"\nhp="+p.highPass+"\nhpHz="+p.highPassHz+"\norder="+p.highPassOrder
                +"\nlp="+p.lowPass+"\nlpHz="+p.lowPassHz+"\nlowMix="+p.lowMix+"\ngate="+p.gate+"\ngateDb="+p.gateDb
                +"\ncompressor="+p.compressor+"\nthresholdDb="+p.thresholdDb+"\nratio="+p.ratio+"\nattackMs="+p.attackMs
                +"\nreleaseMs="+p.releaseMs+"\nsoftClip="+p.softClip+"\nsoftCeiling="+p.softCeiling
                +"\ncarrier="+p.carrier+"\ncarrierHz="+p.carrierHz+"\ndelayMs="+p.delayMs+"\nvoiceClarity="+p.voiceClarity+"\n";
    }
    public static DspParameters decode(String payload,int savedGain) {
        if(payload==null||payload.length()>4096) return DspParameters.original(savedGain);
        try {
            Properties v=new Properties();v.load(new StringReader(payload));
            if(!"1".equals(v.getProperty("schema"))) throw new IllegalArgumentException("schema");
            DspParameters.Mode mode=DspParameters.Mode.valueOf(required(v,"mode"));
            // Persisted experimental modes cannot bypass the product hardware gate.
            if(mode==DspParameters.Mode.TACTILE&&!ParameterStore.TACTILE_UI_ENABLED) return DspParameters.original(savedGain);
            return new DspParameters.Builder().gain(savedGain).mode(mode)
                    .voiceClarity(v.getProperty("voiceClarity")==null?false:bool(v,"voiceClarity"))
                    .highPass(bool(v,"hp"),number(v,"hpHz"),Integer.parseInt(required(v,"order")))
                    .lowPass(bool(v,"lp"),number(v,"lpHz")).lowMix(number(v,"lowMix"))
                    .gate(bool(v,"gate"),number(v,"gateDb"))
                    .compressor(bool(v,"compressor"),number(v,"thresholdDb"),number(v,"ratio"),number(v,"attackMs"),number(v,"releaseMs"))
                    .softClip(bool(v,"softClip"),number(v,"softCeiling"))
                    .carrier(bool(v,"carrier"),number(v,"carrierHz")).delay(number(v,"delayMs")).build();
        } catch(Exception invalid){return DspParameters.original(savedGain);}
    }
    private static String required(Properties v,String k){String s=v.getProperty(k);if(s==null)throw new IllegalArgumentException(k);return s;}
    private static double number(Properties v,String k){return Double.parseDouble(required(v,k));}
    private static boolean bool(Properties v,String k){String s=required(v,k);if(!s.equals("true")&&!s.equals("false"))throw new IllegalArgumentException(k);return Boolean.parseBoolean(s);}
}
