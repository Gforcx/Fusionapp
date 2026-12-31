package fr.roaddeck.launcher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;
import java.util.Locale;
import java.util.WeakHashMap;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Main thread only. A prepared, paused player for the last selected station.
 * No foreground service, audio focus, wake lock or active session while warming.
 * During a live-stream refresh, keep the previous buffer until the replacement
 * is ready, so a press in the middle of rotation still has a ready player.
 */
final class RadioStandby {
    private static final AudioAttributes MEDIA = new AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final WeakHashMap<Context,Boolean> owners=new WeakHashMap<>();
    private final Runnable leave=()->{if(owners.isEmpty())clear();};
    private final Runnable tick=this::pump;
    private static final long GRACE=18000L;
    private Context app;
    private Spec spec;
    private Slot hot,loading;
    private boolean stopped;
    private long next;
    private int failures;

    static final class Spec {
        final String url;
        final boolean hls;
        final int seconds;
        Spec(JSONObject station,int preference) {
            url=Core.streamUrl(station.optString("url"));
            hls=station.optBoolean("hls")||url.toLowerCase(Locale.ROOT).contains(".m3u8");
            seconds=Core.bufferDurations(preference,hls)[2]/1000;
        }
        boolean same(Spec other){
            return other!=null&&url.equals(other.url)&&seconds==other.seconds&&hls==other.hls;
        }
        long renewAfter(){return hls?14000L:Math.max(30000L,seconds*1100L);}
        long expiresAfter(){return hls?40000L:renewAfter()+seconds*1500L+20000L;}
    }

    private final class Slot implements Player.Listener {
        final ExoPlayer player;
        final long created=SystemClock.elapsedRealtime();
        Slot(ExoPlayer source){player=source;player.addListener(this);}
        // STATE_READY only means decoding could start. It can arrive before
        // the requested reserve is visible, especially on a cold paused player.
        boolean ready(){
            return spec!=null && player.getPlaybackState()==Player.STATE_READY
                    && !player.getPlayWhenReady() && bufferedMs(player)>=spec.seconds*1000L;
        }
        @Override public void onPlayerError(PlaybackException error){checkSoon();}
        @Override public void onPlaybackStateChanged(int state){checkSoon();}
        void checkSoon(){if(this==hot||this==loading)schedule(0);}
        ExoPlayer detach(){player.removeListener(this);return player;}
        void discard(){detach().release();}
    }

    void visible(Context owner,boolean show){
        if(show)owners.put(owner,true);
        else owners.remove(owner);
        if(owners.isEmpty()){
            ui.removeCallbacks(tick);
            ui.removeCallbacks(leave);
            ui.postDelayed(leave,GRACE); // Home → Waze → side panel handoff
        }else refresh(owner);
    }
    void refresh(Context context){
        app=context.getApplicationContext();
        Config cfg=new Config(app);
        if(!cfg.bool("radioPreload",true)||stopped){clear();return;}
        if(owners.isEmpty())return;
        ui.removeCallbacks(leave);
        if(RadioService.playbackRequested()){clear();return;}
        Spec desired;
        try{desired=new Spec(cfg.lastStation(),cfg.integer("radioBuffer",15));}
        catch(IllegalArgumentException missing){clear();return;}
        if(!desired.same(spec)){
            clear();spec=desired;
        }
        schedule(0);
    }
    void stop(){stopped=true;clear();}
    private void clear(){
        ui.removeCallbacks(tick);
        if(hot!=null)hot.discard();
        if(loading!=null)loading.discard();
        hot=loading=null;spec=null;next=0;failures=0;
    }
    private void schedule(long ms){
        ui.removeCallbacks(tick);
        if(!owners.isEmpty()&&spec!=null)ui.postDelayed(tick,ms);
    }
    private void failed(long now){
        if(loading!=null)loading.discard();
        loading=null;failures=Math.min(5,failures+1);
        next=now+Math.min(180000L,7500L<<failures);
    }
    private boolean broken(Slot s){
        return s.player.getPlayerError()!=null||s.player.getPlaybackState()==Player.STATE_ENDED;
    }
    private void pump(){
        if(owners.isEmpty()||spec==null)return;
        long now=SystemClock.elapsedRealtime();
        if(RadioService.playbackRequested()||stopped){clear();return;}
        if(hot!=null&&(broken(hot)||now-hot.created>spec.expiresAfter())){
            hot.discard();hot=null;
        }
        if(loading!=null){
            if(broken(loading)||now-loading.created>spec.seconds*1500L+22500L){
                failed(now);
            }else if(loading.ready()){
                if(hot!=null)hot.discard();
                hot=loading;loading=null;failures=0;
                next=Math.max(now+7000L,hot.created+spec.renewAfter());
            }
        }
        if(loading==null&&now>=next){
            try{
                loading=new Slot(build(app,spec));
                loading.player.prepare();
            }catch(RuntimeException refused){failed(now);}
        }
        schedule(loading!=null?2000:Math.min(5000,Math.max(250,next-now)));
    }

    /** Transfer the same player, including decoder and queued network bytes. */
    ExoPlayer take(Spec requested){
        stopped=false;
        ExoPlayer selected=null;
        if(requested.same(spec)){
            long now=SystemClock.elapsedRealtime();
            Slot chosen=hot;
            if(loading!=null&&(loading.ready()||hot==null||broken(hot)))chosen=loading;
            if(chosen!=null&&!broken(chosen)&&now-chosen.created<=spec.expiresAfter()){
                selected=chosen.detach();
                if(chosen==hot)hot=null;else loading=null;
            }
        }
        clear();
        return selected;
    }

    /** Return a playing stream to the dashboard when the driver selects music. */
    void park(Context context,Spec source,ExoPlayer radio){
        app=context.getApplicationContext();
        clear();
        if(stopped||source==null||owners.isEmpty()||!new Config(app).bool("radioPreload",true)){
            radio.release();return;
        }
        radio.setVolume(0);
        radio.pause();
        radio.setAudioAttributes(MEDIA,false);
        radio.setWakeMode(C.WAKE_MODE_NONE);
        radio.setHandleAudioBecomingNoisy(false);
        spec=source;
        loading=new Slot(radio);
        schedule(0);
    }
    static long bufferedMs(ExoPlayer player){
        // A single radio item, no ad periods or playlists. A paused decoder
        // can report the buffered end before totalBufferedDuration updates.
        long end=player.getBufferedPosition(),position=player.getCurrentPosition();
        long ahead=end!=C.TIME_UNSET&&position>=0&&end>position?end-position:0L;
        return Math.max(ahead,player.getTotalBufferedDuration());
    }
    JSONObject snapshot(JSONObject state)throws JSONException{
        Slot slot=hot!=null?hot:loading;
        int buffer=slot==null?0:(int)(bufferedMs(slot.player)/1000);
        boolean prepared=slot!=null&&slot.ready();
        return state.put("playing",false).put("wanted",false).put("loading",false)
                .put("preloading",slot!=null&&!prepared).put("preloaded",prepared)
                .put("initialBuffer",spec==null?state.optInt("initialBuffer",15):spec.seconds)
                .put("buffered",buffer).put("track","")
                .put("status",prepared?"Prête à écouter":slot!=null?"Préchargement en silence":
                        failures>0?"Préchargement en attente":state.optString("status","Arrêtée"));
    }

    static void active(ExoPlayer player){
        player.setAudioAttributes(MEDIA,true);
        player.setHandleAudioBecomingNoisy(true);
        player.setWakeMode(C.WAKE_MODE_NETWORK);
        player.setVolume(1f);
    }

    static ExoPlayer build(Context context,Spec spec){
        int initial=spec.seconds*1000;
        // Bound both the duration and Media3's byte target, even on a mislabelled feed.
        DefaultLoadControl load=new DefaultLoadControl.Builder()
            .setBufferDurationsMs(initial+8000,initial+20000,initial,Math.min(initial,10000))
            .setTargetBufferBytes(6*1024*1024).setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(0,false).build();
        DefaultHttpDataSource.Factory http=new DefaultHttpDataSource.Factory()
            .setUserAgent("RoadDeck/0.5.7").setConnectTimeoutMs(10000).setReadTimeoutMs(10000)
            .setAllowCrossProtocolRedirects(true);
        DefaultMediaSourceFactory sources=new DefaultMediaSourceFactory(new DefaultDataSource.Factory(context,http))
            .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(3) {
                @Override public long getRetryDelayMsFor(LoadErrorHandlingPolicy.LoadErrorInfo info) {
                    if(info.exception instanceof HttpDataSource.InvalidResponseCodeException) {
                        int code=((HttpDataSource.InvalidResponseCodeException)info.exception).responseCode;
                        if(code>=400 && code<500 && code!=408 && code!=429)return C.TIME_UNSET;
                    }
                    if(super.getRetryDelayMsFor(info)==C.TIME_UNSET)return C.TIME_UNSET;
                    return Core.retryDelay(info.errorCount);
                }
            });
        ExoPlayer player=new ExoPlayer.Builder(context.getApplicationContext())
                .setLoadControl(load).setMediaSourceFactory(sources).build();
        try{
            player.setAudioAttributes(MEDIA,false);
            player.setVolume(0);
            player.setPlayWhenReady(false);
            MediaItem.Builder item=new MediaItem.Builder().setUri(spec.url);
            if(spec.hls)item.setMimeType(MimeTypes.APPLICATION_M3U8).setLiveConfiguration(
                new MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(initial+5000L).build());
            player.setMediaItem(item.build());
            return player;
        }catch(RuntimeException e){player.release();throw e;}
    }
}
