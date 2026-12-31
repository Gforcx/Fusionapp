package fr.roaddeck.launcher;

import android.app.Activity;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.media.MediaMetadata;
import android.media.session.*;
import android.os.SystemClock;
import java.util.List;
import java.util.Collections;
import java.util.Set;
import org.json.*;

final class MusicController {
    private static final MusicStartup STARTUP = new MusicStartup();
    private static final Set<String> KNOWN_PLAYERS = Core.set("com.spotify.music", "deezer.android.app",
            "com.google.android.apps.youtube.music", "com.amazon.mp3", "com.apple.android.music",
            "com.aspiro.tidal", "com.qobuz.music", "com.soundcloud.android", "com.maxmpz.audioplayer",
            "org.videolan.vlc", "com.google.android.music", "com.sec.android.app.music",
            "com.spotify.lite", "com.bandcamp.android", "com.pandora.android", "com.aimp.player",
            "com.miui.player", "com.huawei.music", "com.sonyericsson.music", "com.android.music",
            "in.krosbits.musicolet", "com.foobar2000.foobar2000", "com.tunein.player", "au.com.shiftyjelly.pocketcasts");
    final Context context;
    private final SharedPreferences history;
    private final Config config;
    private final MusicArtwork artwork=new MusicArtwork();
    MusicController(Context c, Config cfg) {
        context=c.getApplicationContext(); config=cfg;
        history=context.getSharedPreferences("roaddeck-media",Context.MODE_PRIVATE);
    }
    void resumeOnStartup() { STARTUP.start(this); }
    void resumeOnStartup(Activity host) { STARTUP.start(this,host); }
    void onDashboardVisible(Activity host) {
        reconnectIfGranted();
        STARTUP.visible(this,host);
    }
    static boolean knownPlayer(String pkg) {return pkg!=null && KNOWN_PLAYERS.contains(pkg);}
    static void offerStartupPanel(Activity panel) {STARTUP.offerPanel(panel);}
    static String openingPlayer() {return STARTUP.openingPlayer();}
    static void reportPlaying(String pkg) {STARTUP.acknowledgePlaying(pkg);}
    boolean requestPlay(Activity caller) {return STARTUP.request(this,caller);}
    String unavailableMessage() {
        String pkg=targetPackage();
        if(!installed(pkg))return "Choisissez un lecteur installé dans l’onglet Musique.";
        if(!authorized())return "Autorisez l’accès aux notifications dans Réglages → Musique.";
        return "Aucune lecture disponible dans "+label(pkg)+". Touchez la pochette pour ouvrir le lecteur.";
    }
    static boolean startupPending(){return STARTUP.waitingForPlayback();}
    static boolean startupPlaying(){return STARTUP.playbackConfirmed();}
    static void cancelStartupResume() { STARTUP.cancel(); }
    boolean autoResumeEnabled() { return config.bool("musicAutoResume",true); }
    String configuredPackage() { return config.string("musicPackage","com.spotify.music"); }
    void onPlayerChosen() {
        cancelStartupResume();
        history.edit().remove("lastPlaying").remove("choiceAtPlay").apply();
    }
    String targetPackage() {
        String fallback=configuredPackage();
        String last=history.getString("lastPlaying","");
        if(last.isEmpty() || !fallback.equals(history.getString("choiceAtPlay","")))return fallback;
        return installed(last)&&isMusicPlayer(last)?last:fallback;
    }
    boolean installed(String pkg) {
        try {
            return context.getPackageManager().getApplicationInfo(pkg,0).enabled;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {return false;}
    }
    boolean isMusicPlayer(String pkg) {
        if(pkg==null || pkg.isEmpty() || context.getPackageName().equals(pkg) || "com.waze".equals(pkg))return false;
        if(pkg.equals(configuredPackage()) || knownPlayer(pkg))return true;
        try {
            return context.getPackageManager().getApplicationInfo(pkg,0).category==ApplicationInfo.CATEGORY_AUDIO;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {return false;}
    }
    void rememberPlaying(String pkg) {
        if(!isMusicPlayer(pkg))return;
        String choice=configuredPackage();
        if(pkg.equals(history.getString("lastPlaying","")) && choice.equals(history.getString("choiceAtPlay","")))return;
        // Never persist track names, metadata, notifications, or position. The player owns its queue.
        history.edit().putString("lastPlaying",pkg).putString("choiceAtPlay",choice).apply();
    }
    private String label(String pkg) {
        if(pkg.equals(configuredPackage()))return config.string("musicName","Spotify");
        try {
            PackageManager pm=context.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString();
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {return pkg;}
    }
    boolean authorized() {
        // On some head units the component is stored in short form and the
        // manager is still connecting during boot. Compare actual components.
        if(MediaAccessService.connected)return true;
        ComponentName service=new ComponentName(context, MediaAccessService.class);
        try {
            android.app.NotificationManager nm=context.getSystemService(android.app.NotificationManager.class);
            if (android.os.Build.VERSION.SDK_INT>=27 && nm!=null && nm.isNotificationListenerAccessGranted(service))return true;
        }catch(RuntimeException ignored){}
        try {
            String enabled=android.provider.Settings.Secure.getString(context.getContentResolver(),"enabled_notification_listeners");
            if(enabled!=null)for(String value:enabled.split(":"))
                if(service.equals(ComponentName.unflattenFromString(value)))return true;
        }catch(RuntimeException ignored){}
        return false;
    }
    private static long nextRebind;
    void reconnectIfGranted() {
        if(MediaAccessService.connected || !authorized())return;
        long now=SystemClock.uptimeMillis();
        if(now<nextRebind)return;
        nextRebind=now+3500;
        try {
            android.service.notification.NotificationListenerService.requestRebind(
                    new ComponentName(context,MediaAccessService.class));
        }catch(RuntimeException ignored){}
    }
    List<MediaController> sessions() {
        if(!authorized())return Collections.emptyList();
        try {
            MediaSessionManager manager=context.getSystemService(MediaSessionManager.class);
            return manager.getActiveSessions(new ComponentName(context,MediaAccessService.class));
        } catch(RuntimeException ignored) { return Collections.emptyList(); }
    }
    private MediaController selected(String pkg) {
        if(!isMusicPlayer(pkg))return null;
        return preferred(sessions(),pkg);
    }
    static MediaController preferred(List<MediaController> sessions,String pkg) {
        MediaController first=null;
        for(MediaController c:sessions) {
            if(!pkg.equals(c.getPackageName()))continue;
            PlaybackState state=c.getPlaybackState();
            if(state!=null && state.getState()==PlaybackState.STATE_PLAYING)return c;
            if(first==null)first=c;
        }
        return first;
    }
    JSONObject snapshot() throws JSONException {
        String pkg=targetPackage();
        JSONObject j=new JSONObject().put("authorized",authorized()).put("app",label(pkg))
            .put("package",pkg).put("resumeStatus",STARTUP.status());
        MediaController c=selected(pkg);
        if(c==null){artwork.clear();return j.put("active",false).put("playing",false);}
        j.put("active",true);
        MediaMetadata m=c.getMetadata(); PlaybackState p=c.getPlaybackState();
        long duration=m==null?0:m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        long position=p==null?0:Math.max(0,p.getPosition());
        boolean playing=p!=null && p.getState()==PlaybackState.STATE_PLAYING;
        if(playing && p.getLastPositionUpdateTime()>0)
            position += (long)((SystemClock.elapsedRealtime()-p.getLastPositionUpdateTime())*p.getPlaybackSpeed());
        if(duration>0)position=Math.min(position,duration);
        long actions=p==null?0:p.getActions();
        if(playing)j.put("resumeStatus","");
        j.put("playing",playing).put("position",position).put("duration",duration)
            .put("seekable",(actions & PlaybackState.ACTION_SEEK_TO)!=0)
            .put("canNext",(actions & PlaybackState.ACTION_SKIP_TO_NEXT)!=0)
            .put("canPrevious",(actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS)!=0)
            .put("title",m==null?"Lecture en cours":value(m,MediaMetadata.METADATA_KEY_TITLE,"Lecture en cours"))
            .put("artist",m==null?"":value(m,MediaMetadata.METADATA_KEY_ARTIST,""));
        return j.put("art",artwork.get(context,pkg,m));
    }
    private String value(MediaMetadata m,String key,String fallback) {
        String s=m.getString(key);return s==null||s.isEmpty()?fallback:s;
    }
    boolean control(String action,long position) throws Exception {
        cancelStartupResume();
        MediaController c=selected(targetPackage());if(c==null)return false;
        MediaController.TransportControls t=c.getTransportControls();
        PlaybackState p=c.getPlaybackState(); long actions=p==null?0:p.getActions();
        switch(action) {
            case "play":
                if(p!=null && (p.getState()==PlaybackState.STATE_PLAYING
                        || p.getState()==PlaybackState.STATE_BUFFERING
                        || p.getState()==PlaybackState.STATE_CONNECTING))return true;
                t.play();break;
            case "toggle": if(p!=null && p.getState()==PlaybackState.STATE_PLAYING)t.pause();else t.play();break;
            case "pause": t.pause();break;
            case "next": if((actions&PlaybackState.ACTION_SKIP_TO_NEXT)==0)throw new Exception("Suivant non proposé par cette application");t.skipToNext();break;
            case "previous": if((actions&PlaybackState.ACTION_SKIP_TO_PREVIOUS)==0)throw new Exception("Précédent non proposé par cette application");t.skipToPrevious();break;
            case "seek": if((actions&PlaybackState.ACTION_SEEK_TO)==0)throw new Exception("Déplacement non proposé par cette application");t.seekTo(Math.max(0,position));break;
            default: throw new IllegalArgumentException("Commande musicale inconnue");
        }
        return true;
    }
}
