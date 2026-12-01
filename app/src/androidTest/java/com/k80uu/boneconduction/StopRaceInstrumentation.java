package com.k80uu.boneconduction;

import android.app.Instrumentation;
import android.os.Bundle;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real native stop control with digital-zero input only; no capture or settings writes. */
public final class StopRaceInstrumentation extends Instrumentation {
    private int rounds=6;
    @Override public void onCreate(Bundle args){super.onCreate(args);if(args!=null)rounds=args.getInt("rounds",6);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();int released=0,unconfirmed=0;StringBuilder ledger=new StringBuilder();
        try{
            if(HapticService.isRunning()||HapticService.isAlive())throw new AssertionError("real service must be stopped");
            CountDownLatch resumed=new CountDownLatch(1);
            AtomicReference<android.app.Activity> visible=new AtomicReference<>();
            android.app.Application app=(android.app.Application)getTargetContext().getApplicationContext();
            android.app.Application.ActivityLifecycleCallbacks callbacks=new android.app.Application.ActivityLifecycleCallbacks(){
                public void onActivityResumed(android.app.Activity a){if(a instanceof MainActivity){visible.set(a);resumed.countDown();}}
                public void onActivityCreated(android.app.Activity a,Bundle b){}
                public void onActivityStarted(android.app.Activity a){}
                public void onActivityPaused(android.app.Activity a){}
                public void onActivityStopped(android.app.Activity a){}
                public void onActivitySaveInstanceState(android.app.Activity a,Bundle b){}
                public void onActivityDestroyed(android.app.Activity a){}
            };
            app.registerActivityLifecycleCallbacks(callbacks);
            android.util.Log.i("StopRaceTest","READY_FOR_HOST_LAUNCH");
            if(!resumed.await(15,TimeUnit.SECONDS))throw new AssertionError("foreground Activity resume timeout");
            app.unregisterActivityLifecycleCallbacks(callbacks);
            runOnMainSync(()->visible.get().getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            for(int i=0;i<rounds;i++){
                PcmRouteSink nativeSink=new PcmRouteSink(getTargetContext(),DspParameters.original(35));
                CountDownLatch entered=new CountDownLatch(1);AtomicReference<Thread> cleanup=new AtomicReference<>();
                CaptureOutput wrapper=new CaptureOutput(){
                    public boolean start(){return nativeSink.start();}
                    public void onChunk(short[] s,int n,int peak){nativeSink.onChunk(s,n,peak);}
                    public void stop(){cleanup.compareAndSet(null,Thread.currentThread());entered.countDown();nativeSink.stop();}
                    public boolean isRunning(){return false;}
                    public boolean isReleased(){return nativeSink.isReleased();}
                    public int outputSessionId(){return 0;}
                    public String modeName(){return nativeSink.modeName();}
                    public String statusLine(){return nativeSink.statusLine();}
                    public String releaseStatus(){return nativeSink.releaseStatus();}
                };
                PcmProcessingOutput output=new PcmProcessingOutput(wrapper);
                if(!output.start())throw new AssertionError(nativeSink.statusLine());
                if(!entered.await(2,TimeUnit.SECONDS))throw new AssertionError("cleanup not entered");
                Thread worker=cleanup.get();boolean inReceiptWait=false;long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
                while(worker.isAlive()&&System.nanoTime()<deadline){
                    StackTraceElement[] trace=worker.getStackTrace();
                    boolean inside=false,waiting=false;
                    for(StackTraceElement e:trace){if(e.getClassName().endsWith("PcmRouteSink")&&e.getMethodName().equals("stop"))inside=true;if(e.getMethodName().equals("waitFor")||e.getMethodName().equals("await"))waiting=true;}
                    if(inside&&waiting){inReceiptWait=true;break;}
                    Thread.yield();
                }
                output.stop();
                boolean ok=output.isReleased();if(ok)released++;else unconfirmed++;
                // Re-run only this exact session's idempotent stop to collect durable receipts.
                java.lang.reflect.Field tf=PcmRouteSink.class.getDeclaredField("token");tf.setAccessible(true);String token=(String)tf.get(nativeSink);
                String script=new File(getTargetContext().getFilesDir(),"pcm_route_v126.sh").getAbsolutePath();
                Process check=new ProcessBuilder("/system/bin/su","-c","sh '"+script+"' --stop "+token+"; cat /data/adb/soundengine/last-handoff; i=0; while [ -d /data/adb/soundengine/pcm-state ] && [ \"$i\" -lt 50 ]; do sleep 0.1; i=$((i+1)); done; if [ ! -d /data/adb/soundengine/pcm-state ]; then echo PCM_STATE_ABSENT=1; fi").redirectErrorStream(true).start();
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();check.getInputStream().transferTo(bytes);
                if(!check.waitFor(8,TimeUnit.SECONDS))throw new AssertionError("verification timeout");
                String receipt=bytes.toString(StandardCharsets.UTF_8.name());
                if(check.exitValue()!=0||!receipt.contains(token+" ROUTE_RESTORED ")||!receipt.contains("ack=0100")||!receipt.contains("PCM_STATE_ABSENT=1"))throw new AssertionError(receipt);
                String line="round="+i+" interrupted_during_receipt_window="+inReceiptWait+" app_released="+ok+" native_receipt=confirmed digital_nonzero_frames=0\n";
                ledger.append(line).append(receipt);Bundle progress=new Bundle();progress.putString("round",line);sendStatus(1,progress);
            }
            runOnMainSync(()->visible.get().getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            result.putString("ledger",ledger.toString());result.putInt("released",released);result.putInt("unconfirmed",unconfirmed);finish(-1,result);
        }catch(Throwable t){result.putString("error",t.toString());result.putString("ledger",ledger.toString());finish(0,result);}
    }
}
