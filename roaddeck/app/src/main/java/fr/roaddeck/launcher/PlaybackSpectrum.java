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

/** One optional output-mix effect shared by the visible top strip and artwork.
 * No AudioRecord, microphone input, persistence or network. */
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

    interface Listener {void onBeat(float level);}
    private static Capture shared;
    private static int users;
    private final Capture source;
    private final Listener listener;
    private boolean closed;

    PlaybackSpectrum(Context context){this(context,null);}
    PlaybackSpectrum(Context context,Listener listener) {
        this.listener=listener;
        synchronized(PlaybackSpectrum.class){
            if(shared==null)shared=new Capture(context);
            source=shared;
            users++;
            if(listener!=null)source.listener=listener;
        }
    }
    boolean latest(float[] out){return !closed && source.latest(out);}
    void close(){
        synchronized(PlaybackSpectrum.class){
            if(closed)return;
            closed=true;
            if(source.listener==listener)source.listener=null;
            if(--users==0){source.close();shared=null;}
        }
    }

    /** Detect positive bass transients, not the sustained volume or the DC bin.
     * Each output frame takes a few scalar operations per low-frequency bin. */
    static final class BassPulse {
        private float average,previous;
        private long sampleAt=-1,beatAt=-200;
        void reset(){sampleAt=-1;}
        float sample(byte[] fft,int sampleRate,long now) {
            if(fft==null || fft.length<4 || sampleRate<8000 || sampleRate>384000)return 0;
            int first=Math.max(1,(32*fft.length+sampleRate-1)/sampleRate);
            int last=Math.min(fft.length/2-1,190*fft.length/sampleRate);
            if(last<first)return 0;
            float power=0;
            for(int i=first;i<=last;i++){
                int re=fft[2*i],im=fft[2*i+1];
                power+=re*re+im*im;
            }
            float bass=(float)Math.sqrt(power);
            long dt=now-sampleAt;
            if(sampleAt<0 || dt<0 || dt>400){
                average=previous=bass;
                sampleAt=now;
                return 0;
            }
            float rise=bass-previous,base=average;
            average+=(bass-average)*dt/(420f+dt);
            sampleAt=now;
            previous=bass;
            if(now-beatAt<200 || rise<Math.max(2.5f,.22f*base) || bass<1.28f*base+2f)return 0;
            beatAt=now;
            return Math.min(1f,rise/(9f+1.25f*base));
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
    private static final class Capture {
        private final Context app;
        private final float[] data=new float[BANDS], scratch=new float[BANDS];
        private long measuredAt;
        // A single serial executor also orders release-before-reopen on fast activity swaps.
        private static final ScheduledThreadPoolExecutor lane=new ScheduledThreadPoolExecutor(1,r->new Thread(r,"RoadDeckBands"));
        static {
            lane.setKeepAliveTime(3,TimeUnit.SECONDS);
            lane.allowCoreThreadTimeOut(true);
            lane.setRemoveOnCancelPolicy(true);
        }
        private final BassPulse pulse=new BassPulse();
        private volatile Listener listener;
        private java.util.concurrent.ScheduledFuture<?> task;
        private Visualizer fx;
        private byte[] bins;
        private int rate;
        private long checkAt;
        private volatile boolean closed;

        Capture(Context context) {
            app=context.getApplicationContext();
            schedule(0);
        }
        private synchronized void schedule(long delay){
            if(!closed)task=lane.schedule(this::capture,delay,TimeUnit.MILLISECONDS);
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
                    Listener sink=listener;
                    if(sink!=null){
                        float level=pulse.sample(bins,rate,now);
                        if(level>0 && !closed && listener==sink && playing() && enabled(app))sink.onBeat(level);
                    }
                }else{release();delay=2800;}
            }catch(RuntimeException|LinkageError unsupported){
                release();delay=8000;
            }finally{
                schedule(delay);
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
            pulse.reset();
            synchronized(data){measuredAt=0;Arrays.fill(data,0);}
        }
        synchronized void close(){
            closed=true;
            listener=null;
            if(task!=null)task.cancel(false);
            lane.execute(this::release);
        }
    }
}
