package fr.roaddeck.launcher;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.audiofx.Visualizer;
import android.os.SystemClock;
import java.util.Arrays;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Only the visible RoadDeck strip may request frequency bins. No AudioRecord,
 * microphone input, persistence or network. The optional effect follows the output mix. */
final class PlaybackSpectrum {
    static final int BANDS=40;
    private static final String PREFERENCE="outputSpectrum";
    private static volatile long playingUntil;
    static void report(boolean playing){
        playingUntil=playing?SystemClock.elapsedRealtime()+2700:0;
    }
    static boolean playing(){return SystemClock.elapsedRealtime()<playingUntil;}
    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
    }
    static boolean enabled(Context c) {
        return granted(c)&&c.getSharedPreferences("roaddeck",0).getBoolean(PREFERENCE,false);
    }
    static void enable(Context c, boolean yes){
        c.getSharedPreferences("roaddeck",0).edit().putBoolean(PREFERENCE,yes).apply();
    }

    private final Context app;
    private final float[] data=new float[BANDS], scratch=new float[BANDS];
    private long measuredAt;
    private final ScheduledThreadPoolExecutor lane=new ScheduledThreadPoolExecutor(1,r->new Thread(r,"RoadDeckBands"));
    private Visualizer fx;
    private byte[] bins;
    private int rate;
    private long checkAt;
    private volatile boolean closed;

    PlaybackSpectrum(Context context) {
        app=context.getApplicationContext();
        lane.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        lane.execute(this::capture);
    }
    private void capture(){
        if(closed)return;
        long delay=45;
        try{
            long now=SystemClock.elapsedRealtime();
            if(fx==null||now>=checkAt||!playing()){
                checkAt=now+450;
                AudioManager audio=app.getSystemService(AudioManager.class);
                if(!playing()||!enabled(app)||audio==null||audio.getMode()!=AudioManager.MODE_NORMAL){
                    release();delay=500;return;
                }
            }
            if(fx==null){
                int[] range=Visualizer.getCaptureSizeRange();
                fx=new Visualizer(0);
                if(fx.getEnabled())throw new IllegalStateException("Output effect busy");
                int size=Math.min(1024,range[1]);
                if(size<range[0]||size<128||fx.setCaptureSize(size)!=Visualizer.SUCCESS)
                    throw new IllegalStateException("Invalid capture size");
                bins=new byte[size];
                if(fx.setEnabled(true)!=Visualizer.SUCCESS)throw new IllegalStateException("Output effect unavailable");
                rate=fx.getSamplingRate()/1000;
            }
            if(fx.getFft(bins)==Visualizer.SUCCESS){
                bands(bins,rate,scratch);
                synchronized(data){System.arraycopy(scratch,0,data,0,BANDS);measuredAt=now;}
            }else{release();delay=2800;}
        }catch(RuntimeException|LinkageError unsupported){
            release();delay=8000;
        }finally{
            if(!closed)try{lane.schedule(this::capture,delay,TimeUnit.MILLISECONDS);}
            catch(java.util.concurrent.RejectedExecutionException ignored){}
        }
    }
    // Real/imaginary pairs. Ignore DC and Nyquist. More bins toward high frequencies.
    static void bands(byte[] fft,int sampleRate,float[] out){
        int count=fft.length/2;
        double high=Math.min(count-1, sampleRate>0?14000d*fft.length/sampleRate:count*.68);
        double curve=Math.log(1+high/12);
        for(int i=0;i<out.length;i++){
            int first=Math.max(1,(int)(12*Math.expm1(curve*i/out.length)));
            int end=Math.min(count,Math.max(first+1,(int)(12*Math.expm1(curve*(i+1)/out.length))));
            double peak=0;
            for(int k=first;k<end;k++){
                int re=fft[2*k],im=fft[2*k+1];
                peak=Math.max(peak,re*re+im*im);
            }
            out[i]=(float)Math.min(1,Math.log1p(Math.sqrt(peak)*1.6)/4.3);
        }
    }
    boolean latest(float[] out){
        synchronized(data){
            if(measuredAt==0||SystemClock.elapsedRealtime()-measuredAt>450)return false;
            System.arraycopy(data,0,out,0,BANDS);return true;
        }
    }
    private void release(){
        if(fx!=null){
            try{fx.release();}catch(RuntimeException|LinkageError ignored){}
            fx=null;
        }
        if(bins!=null){Arrays.fill(bins,(byte)0);bins=null;}
        synchronized(data){measuredAt=0;Arrays.fill(data,0);}
    }
    void close(){
        if(closed)return;
        closed=true;lane.execute(this::release);lane.shutdown();
    }
}
