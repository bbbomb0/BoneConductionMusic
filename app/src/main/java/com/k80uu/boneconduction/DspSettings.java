package com.k80uu.boneconduction;

import java.io.StringReader;
import java.util.Properties;

/** Additive v1/v2 payload. Legacy gain/route/theme keys remain untouched and authoritative. */
public final class DspSettings {
    private DspSettings() {}
    public static int gain(Object saved) {
        return saved instanceof Integer ? Math.max(10,Math.min(200,(Integer)saved)) : 35;
    }
    public static String encode(DspParameters p) {
        StringBuilder out=new StringBuilder();
        out.append("schema=").append(p.schemaVersion).append("\nmode=").append(p.mode).append("\nhp=").append(p.highPass).append("\nhpHz=").append(p.highPassHz).append("\norder=").append(p.highPassOrder)
                .append("\nlp=").append(p.lowPass).append("\nlpHz=").append(p.lowPassHz).append("\nlowMix=").append(p.lowMix).append("\ngate=").append(p.gate).append("\ngateDb=").append(p.gateDb)
                .append("\ncompressor=").append(p.compressor).append("\nthresholdDb=").append(p.thresholdDb).append("\nratio=").append(p.ratio).append("\nattackMs=").append(p.attackMs)
                .append("\nreleaseMs=").append(p.releaseMs).append("\nsoftClip=").append(p.softClip).append("\nsoftCeiling=").append(p.softCeiling)
                .append("\ncarrier=").append(p.carrier).append("\ncarrierHz=").append(p.carrierHz).append("\ndelayMs=").append(p.delayMs).append("\nvoiceClarity=").append(p.voiceClarity).append('\n');
        if (p.schemaVersion >= 2) {
            // Never persist highGainConsent=true across sessions (D-05: consent is volatile per-session).
            out.append("gainStaging=").append(p.gainStaging).append("\nhighGainConsent=false")
                    .append("\nsplitDynamics=").append(p.splitDynamics).append("\nlookahead=").append(p.lookahead)
                    .append("\neq1Enabled=").append(p.eq1Enabled).append("\neq1Hz=").append(p.eq1Hz).append("\neq1Q=").append(p.eq1Q).append("\neq1GainDb=").append(p.eq1GainDb)
                    .append("\neq2Enabled=").append(p.eq2Enabled).append("\neq2Hz=").append(p.eq2Hz).append("\neq2Q=").append(p.eq2Q).append("\neq2GainDb=").append(p.eq2GainDb)
                    .append("\neq3Enabled=").append(p.eq3Enabled).append("\neq3Hz=").append(p.eq3Hz).append("\neq3Q=").append(p.eq3Q).append("\neq3GainDb=").append(p.eq3GainDb).append('\n');
            if (p.subsonicHz > 0.0) out.append("subsonicHz=").append(p.subsonicHz).append('\n');
            if (p.stereoSafeMix) out.append("stereoSafeMix=true\n");
        }
        return out.toString();
    }
    public static DspParameters decode(String payload,int savedGain) {
        if(payload==null||payload.length()>4096) return DspParameters.original(savedGain);
        try {
            Properties v=new Properties();v.load(new StringReader(payload));
            String schema=required(v,"schema");
            if(!"1".equals(schema) && !"2".equals(schema)) throw new IllegalArgumentException("schema");
            DspParameters.Mode mode=DspParameters.Mode.valueOf(required(v,"mode"));
            // Persisted experimental modes cannot bypass the product hardware gate.
            if(mode==DspParameters.Mode.TACTILE&&!ParameterStore.TACTILE_UI_ENABLED) return DspParameters.original(savedGain);
            DspParameters.Builder b=new DspParameters.Builder().gain(savedGain).mode(mode)
                    .voiceClarity(v.getProperty("voiceClarity")==null?false:bool(v,"voiceClarity"))
                    .highPass(bool(v,"hp"),number(v,"hpHz"),Integer.parseInt(required(v,"order")))
                    .lowPass(bool(v,"lp"),number(v,"lpHz")).lowMix(number(v,"lowMix"))
                    .gate(bool(v,"gate"),number(v,"gateDb"))
                    .compressor(bool(v,"compressor"),number(v,"thresholdDb"),number(v,"ratio"),number(v,"attackMs"),number(v,"releaseMs"))
                    .softClip(bool(v,"softClip"),number(v,"softCeiling"))
                    .carrier(bool(v,"carrier"),number(v,"carrierHz")).delay(number(v,"delayMs"));
            if ("2".equals(schema)) {
                // Validate highGainConsent syntax when present, then bind strictly to the active in-process consent (D-05).
                optionalBool(v, "highGainConsent", false);
                boolean liveConsent = savedGain >= HighGainConsent.THRESHOLD_PERCENT
                        && HighGainConsent.isGainAllowed(savedGain);
                b.schema2().gainStaging(optionalBool(v,"gainStaging",false)).highGainConsent(liveConsent)
                        .splitDynamics(optionalBool(v,"splitDynamics",false)).lookahead(optionalBool(v,"lookahead",false))
                        .stereoSafeMix(optionalBool(v,"stereoSafeMix",false))
                        .subsonicHz(optionalNumber(v,"subsonicHz",0.0))
                        .eq1(optionalBool(v,"eq1Enabled",false),optionalNumber(v,"eq1Hz",DspParameters.DEFAULT_RESONANT_HZ),optionalNumber(v,"eq1Q",2.5),optionalNumber(v,"eq1GainDb",0))
                        .eq2(optionalBool(v,"eq2Enabled",false),optionalNumber(v,"eq2Hz",280),optionalNumber(v,"eq2Q",1.2),optionalNumber(v,"eq2GainDb",0))
                        .eq3(optionalBool(v,"eq3Enabled",false),optionalNumber(v,"eq3Hz",7500),optionalNumber(v,"eq3Q",.707),optionalNumber(v,"eq3GainDb",0));
            }
            return b.build();
        } catch(Exception invalid){return DspParameters.original(savedGain);}
    }
    private static String required(Properties v,String k){String s=v.getProperty(k);if(s==null)throw new IllegalArgumentException(k);return s;}
    private static double number(Properties v,String k){return Double.parseDouble(required(v,k));}
    private static boolean bool(Properties v,String k){String s=required(v,k);if(!s.equals("true")&&!s.equals("false"))throw new IllegalArgumentException(k);return Boolean.parseBoolean(s);}
    private static boolean optionalBool(Properties v,String k,boolean d){return v.getProperty(k)==null?d:bool(v,k);}
    private static double optionalNumber(Properties v,String k,double d){return v.getProperty(k)==null?d:number(v,k);}
}
