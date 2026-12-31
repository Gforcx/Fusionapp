package fr.roaddeck.launcher;

import android.app.*;
import android.content.*;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.*;
import androidx.media3.common.*;
import androidx.media3.datasource.*;
import androidx.media3.exoplayer.*;
import androidx.media3.extractor.metadata.icy.IcyInfo;
import org.json.*;

/** Radio continues natively while Waze or a music app has focus. */
public final class RadioService extends Service {
    static RadioService instance;
    private static final RadioStandby standby=new RadioStandby();
    private ExoPlayer player;
    private Player.Listener events;
    private RadioStandby.Spec source;

    static boolean playbackRequested(){return instance!=null&&instance.player!=null;}
    static void dashboard(Context owner,boolean visible){standby.visible(owner,visible);}
    static void refreshDashboard(Context owner){standby.refresh(owner);}
    static JSONObject dashboardSnapshot(Context owner)throws JSONException{
        RadioService current=instance;
        return current!=null?current.snapshot():standby.snapshot(new Config(owner).lastStation());
    }
    static void stopRadio(Context context){
        standby.stop();
        if(instance!=null)instance.discard();
        context.stopService(new Intent(context,RadioService.class));
    }

    private ExoPlayer detach(){
        ExoPlayer old=player;
        player=null;
        if(old!=null&&events!=null)old.removeListener(events);
        events=null;
        return old;
    }
    private void discard(){
        wanted=false;generation++;
        handler.removeCallbacksAndMessages(null);
        ExoPlayer old=detach();
        if(old!=null)old.release();
    }
    private void inactive(){
        if(session!=null)session.setActive(false);
        long ticket=generation;
        handler.postDelayed(()->{if(!wanted&&generation==ticket)stopSelf();},12000L);
    }
    private void stopRadio(){
        standby.stop();discard();stopSelf();
    }
    private MediaSession session;
    private Config config;
    private RadioArtwork artwork;
    private RadioArtwork.Picture picture;
    private JSONObject station=new JSONObject();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private String status="Arrêtée",track="";
    private boolean wanted;
    private int initialBuffer=15,retries;
    private long generation;
    private static final int NOTIFICATION_ID=42;
    static final String CHANNEL="roaddeck-radio";

    @Override public void onCreate() {
        super.onCreate();instance=this;config=new Config(this);
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL,"Lecture radio",NotificationManager.IMPORTANCE_LOW));
        artwork=new RadioArtwork(getCacheDir(),image->{picture=image;updateNotification();});
        session=new MediaSession(this,"RoadDeckRadio");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay(){resume();}
            @Override public void onPause(){pause();}
            @Override public void onStop(){stopRadio();}
        });
        session.setSessionActivity(PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).putExtra("skipWazeAuto",true),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        startForeground(NOTIFICATION_ID,notification());
        if(intent!=null) {
            String action=intent.getAction();
            if("stop".equals(action)){stopRadio();return START_NOT_STICKY;}
            if("pause".equals(action)){pause();return START_NOT_STICKY;}
            if("toggle".equals(action)){if(player!=null && player.getPlayWhenReady())pause();else resume();return START_NOT_STICKY;}
            if("play".equals(action))try {
                String json=intent.getStringExtra("station");
                JSONObject next=json==null?config.lastStation():new JSONObject(json);
                play(next);
            }catch(Exception e){failed();}
        }
        return START_NOT_STICKY;
    }
    private void play(JSONObject next) throws Exception {
        String url=Core.streamUrl(next.optString("url"));
        station=new JSONObject().put("name",next.optString("name","Radio Internet"))
            .put("url",url).put("favicon",RadioArtwork.icon(next.optString("favicon")))
            .put("uuid",next.optString("uuid")).put("hls",next.optBoolean("hls")||url.toLowerCase(java.util.Locale.ROOT).contains(".m3u8"));
        RadioStandby.Spec nextSource=new RadioStandby.Spec(station,config.integer("radioBuffer",15));
        config.lastStation(station);
        discard();wanted=true;retries=0;track="";
        source=nextSource;initialBuffer=source.seconds;
        picture=null;
        artwork.station(station);
        player=standby.take(source);
        if(player==null)player=RadioStandby.build(this,source);
        RadioStandby.active(player);
        final ExoPlayer current=player;
        events=new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if(player!=current)return;
                if(state==Player.STATE_BUFFERING)status="Préchargement";
                else if(state==Player.STATE_READY){status=player.getPlayWhenReady()?"En lecture":"En pause";retries=0;}
                else if(state==Player.STATE_ENDED){status="Flux terminé";wanted=false;inactive();}
                updateNotification();
            }
            @Override public void onIsPlayingChanged(boolean playing){if(player!=current)return;if(playing)status="En lecture";updateNotification();}
            @Override public void onPlayWhenReadyChanged(boolean ready,int reason) {
                if(player!=current)return;
                if(!ready&&wanted){
                    // Wait for this listener dispatch to finish before transferring the player.
                    long ticket=generation;
                    handler.post(()->{if(generation==ticket&&player==current&&wanted&&!current.getPlayWhenReady())pause();});
                }
                updateNotification();
            }
            // Static file art (e.g. the initial ID3 header) may be published before timed packets.
            private boolean timedTrack;
            @Override public void onMediaMetadataChanged(androidx.media3.common.MediaMetadata metadata) {
                if(player!=current || timedTrack)return;
                artwork.song(metadata.artworkData,metadata.artworkUri==null?"":metadata.artworkUri.toString());
            }
            @Override public void onMetadata(Metadata metadata) {
                if(player!=current)return;
                // Parse fresh ICY/ID3/FLAC entries, not the cumulative previous song's metadata.
                androidx.media3.common.MediaMetadata.Builder fields=new androidx.media3.common.MediaMetadata.Builder();
                String link="";
                for(int i=0;i<metadata.length();i++) {
                    Metadata.Entry item=metadata.get(i);
                    try {item.populateMediaMetadata(fields);}catch(RuntimeException ignored){}
                    if(item instanceof IcyInfo) {
                        IcyInfo info=(IcyInfo)item;
                        if(info.title!=null)fields.setTitle(info.title);
                        String candidate=RadioArtwork.icon(info.url);
                        if(!candidate.isEmpty() && java.net.URI.create(candidate).getPath()
                                .matches("(?i).*\\.(png|jpe?g|webp)$"))link=candidate;
                    }
                }
                androidx.media3.common.MediaMetadata packet=fields.build();
                if(packet.title!=null) {
                    timedTrack=true;
                    String title=packet.title.toString().trim();
                    if(packet.artist!=null && packet.artist.length()>0)title=packet.artist+" · "+title;
                    if(!track.equals(title)) {
                        track=title;
                        artwork.resetTrack();
                        updateNotification();
                    }
                }
                artwork.song(packet.artworkData,packet.artworkUri==null?link:packet.artworkUri.toString());
            }
            @Override public void onPlayerError(PlaybackException error) {
                if(player!=current)return;
                Throwable cause=error;
                while(cause!=null) {
                    if(cause instanceof HttpDataSource.InvalidResponseCodeException) {
                        int code=((HttpDataSource.InvalidResponseCodeException)cause).responseCode;
                        if(code>=400&&code<500&&code!=408&&code!=429){wanted=false;status="Flux indisponible : HTTP "+code;inactive();updateNotification();return;}
                    }
                    cause=cause.getCause();
                }
                if(wanted && error.errorCode>=2000 && error.errorCode<2100) {
                    status="Reconnexion";long ticket=generation;retries++;
                    handler.postDelayed(()->{if(wanted&&generation==ticket&&player!=null){player.prepare();player.play();}},Math.min(30000,2000L*Math.min(retries,15)));
                } else {wanted=false;status="Erreur audio : "+error.getErrorCodeName();inactive();}
                updateNotification();
            }
        };
        player.addListener(events);
        // Loaded metadata may pre-date attaching the service listener.
        androidx.media3.common.MediaMetadata meta=player.getMediaMetadata();
        if(meta.title!=null)track=meta.title.toString().trim();
        events.onMediaMetadataChanged(meta);
        status="Préchargement";
        session.setActive(true);
        // Never setMediaItem/prepare again on an in-flight or ready buffer.
        if(player.getPlaybackState()==Player.STATE_IDLE)player.prepare();
        player.play();
        updateNotification();
    }
    private void failed(){
        discard();status="Radio indisponible";inactive();updateNotification();
    }
    void pause() {
        wanted=false;generation++;
        handler.removeCallbacksAndMessages(null);
        ExoPlayer old=detach();
        if(old!=null)standby.park(this,source,old);
        track="";status="En pause";
        inactive();updateNotification();
    }
    void resume() {
        if(wanted&&player!=null)return;
        try{play(config.lastStation());}catch(Exception e){failed();}
    }
    JSONObject snapshot() throws JSONException {
        JSONObject j=new JSONObject(station.toString()).put("status",status).put("track",track)
            .put("playing",player!=null&&player.isPlaying()).put("loading",player!=null&&player.getPlayWhenReady()&&player.getPlaybackState()==Player.STATE_BUFFERING)
            .put("wanted",wanted).put("initialBuffer",initialBuffer).put("buffered",player==null?0:Math.max(0,player.getTotalBufferedDuration()/1000));
        j.put("art",picture==null?"":picture.data);
        return player==null?standby.snapshot(j):j;
    }
    private PendingIntent command(String action,int id) {
        return PendingIntent.getService(this,id,new Intent(this,RadioService.class).setAction(action),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private Notification notification() {
        boolean playing=player!=null&&player.getPlayWhenReady();
        Notification.Builder b=new Notification.Builder(this,CHANNEL)
            .setSmallIcon(R.drawable.ic_music).setContentTitle(station.optString("name","Radio RoadDeck"))
            .setContentText(track.isEmpty()?status:track).setOnlyAlertOnce(true).setShowWhen(false)
            .setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).putExtra("skipWazeAuto",true),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_play,playing?"Pause":"Lecture",command("toggle",1)).build())
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"Arrêter",command("stop",2)).build())
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0,1));
        if(picture!=null)b.setLargeIcon(picture.bitmap);
        return b.build();
    }
    private void updateNotification() {
        if(session==null)return;
        boolean playing=player!=null&&player.isPlaying();
        int state=playing?PlaybackState.STATE_PLAYING:player!=null&&player.getPlaybackState()==Player.STATE_BUFFERING?PlaybackState.STATE_BUFFERING:PlaybackState.STATE_PAUSED;
        session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_STOP).setState(state,0,playing?1:0).build());
        MediaMetadata.Builder metadata=new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,track.isEmpty()?station.optString("name","Radio"):track)
            .putString(MediaMetadata.METADATA_KEY_ARTIST,station.optString("name"));
        if(picture!=null)metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,picture.bitmap);
        session.setMetadata(metadata.build());
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID,notification());
    }
    @Override public void onDestroy() {
        discard();
        if(session!=null){session.release();session=null;}
        artwork.close();picture=null;
        instance=null;stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
