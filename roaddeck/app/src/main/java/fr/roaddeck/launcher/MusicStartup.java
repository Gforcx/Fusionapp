package fr.roaddeck.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.media.MediaBrowserService;
import android.view.KeyEvent;
import java.util.List;

/** One instance per launcher process. No Activity, global media keys or UI launch. */
final class MusicStartup {
    private final Handler main=new Handler(Looper.getMainLooper());
    private boolean started;
    private volatile boolean pending, confirmed;
    private long confirmUntil;
    private MediaController endpoint;
    boolean waitingForPlayback(){return pending;}
    boolean playbackConfirmed(){return confirmed;}
    private MusicController music;
    private MediaBrowser browser;
    private long waitUntil;
    private String target="", status="";
    private static final String MANUAL="Ouvrez le lecteur pour reprendre la musique.";
    String status(){return status;}

    void start(MusicController controller) {
        if(started)return;
        started=true;
        if(!controller.autoResumeEnabled())return;
        music=controller;
        pending=true;
        waitUntil=SystemClock.uptimeMillis()+3000;
        main.post(this::attempt);
    }
    void cancel() { confirmed=false;finish(""); }
    private void finish(String message) {
        pending=false;
        main.removeCallbacksAndMessages(null);
        if(browser!=null) {
            try {browser.disconnect();} catch(RuntimeException ignored) {}
            browser=null;
        }
        endpoint=null;
        music=null;
        status=message;
    }

    private boolean busy(List<MediaController> sessions) {
        if(!music.autoResumeEnabled() || !music.authorized())return true;
        if(RadioService.instance!=null)try {
            if(RadioService.instance.snapshot().optBoolean("wanted"))return true;
        }catch(Exception ignored){return true;}
        for(MediaController c:sessions) {
            PlaybackState state=c.getPlaybackState();
            if(state==null)continue;
            int value=state.getState();
            if(value==PlaybackState.STATE_PLAYING) {
                confirmed=true;
                music.rememberPlaying(c.getPackageName());
                return true;
            }
            if(value==PlaybackState.STATE_BUFFERING || value==PlaybackState.STATE_CONNECTING
                    || value==PlaybackState.STATE_FAST_FORWARDING || value==PlaybackState.STATE_REWINDING)return true;
        }
        AudioManager audio=music.context.getSystemService(AudioManager.class);
        return audio!=null && (audio.isMusicActive() || audio.getMode()!=AudioManager.MODE_NORMAL);
    }
    private void attempt() {
        if(!pending)return;
        try {
            if(!music.authorized()) {finish("Autorisez les commandes dans Réglages → Musique.");return;}
            List<MediaController> sessions=music.sessions();
            target=music.targetPackage();
            if(busy(sessions)){
                if(!confirmed)for(MediaController c:sessions){
                    if(!target.equals(c.getPackageName()))continue;
                    PlaybackState state=c.getPlaybackState();
                    if(state!=null&&(state.getState()==PlaybackState.STATE_BUFFERING||state.getState()==PlaybackState.STATE_CONNECTING)){
                        observePlayback(c);return;
                    }
                }
                finish("");return;
            }
            if(!music.isMusicPlayer(target) || !music.installed(target)) {
                finish("Choisissez un lecteur installé dans Réglages → Musique.");return;
            }
            for(MediaController c:sessions) {
                if(target.equals(c.getPackageName())) {play(c);return;}
            }
            if(SystemClock.uptimeMillis()<waitUntil) {
                main.postDelayed(this::attempt,450);
                return;
            }
            // One explicit PLAY only. No play/pause toggle and no broadcast to unrelated players.
            Context context=music.context;
            PackageManager pm=context.getPackageManager();
            Intent button=new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(target);
            for(ResolveInfo info:pm.queryBroadcastReceivers(button,0)) {
                if(!available(context,info.activityInfo,info.activityInfo==null?null:info.activityInfo.permission))continue;
                button.setComponent(new ComponentName(target,info.activityInfo.name));
                button.putExtra(Intent.EXTRA_KEY_EVENT,new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_PLAY));
                context.sendBroadcast(button);
                observePlayback(null);
                return;
            }
            Intent browse=new Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(target);
            for(ResolveInfo info:pm.queryIntentServices(browse,0)) {
                if(!available(context,info.serviceInfo,info.serviceInfo==null?null:info.serviceInfo.permission))continue;
                connect(context,new ComponentName(target,info.serviceInfo.name));
                return;
            }
            finish(MANUAL);
        } catch(RuntimeException ignored) {finish(MANUAL);}
    }
    private boolean available(Context context,ComponentInfo info,String permission) {
        return info!=null && info.exported && info.enabled && target.equals(info.packageName)
                && (permission==null || context.checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED);
    }
    private void connect(Context context,ComponentName endpoint) {
        browser=new MediaBrowser(context,endpoint,new MediaBrowser.ConnectionCallback(){
            @Override public void onConnected(){
                if(!pending || browser==null)return;
                try {
                    if(!target.equals(music.targetPackage()) || busy(music.sessions())){finish("");return;}
                    play(new MediaController(context,browser.getSessionToken()));
                }catch(RuntimeException ignored){finish(MANUAL);}
            }
            @Override public void onConnectionFailed(){if(pending)finish(MANUAL);}
            @Override public void onConnectionSuspended(){if(pending)finish(MANUAL);}
        },null);
        main.postDelayed(()->finish(MANUAL),3500);
        browser.connect();
    }
    private void play(MediaController controller) {
        if(!pending || !target.equals(controller.getPackageName())){finish(MANUAL);return;}
        PlaybackState state=controller.getPlaybackState();
        if(state!=null){
            int value=state.getState();
            if(value==PlaybackState.STATE_PLAYING || value==PlaybackState.STATE_BUFFERING
                    || value==PlaybackState.STATE_CONNECTING){finish("");return;}
            long actions=state.getActions();
            if(actions!=0 && (actions&(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PLAY_PAUSE))==0){
                finish(MANUAL);return;
            }
        }
        // play() delegates position and queue to the target, never seeks or skips a track.
        controller.getTransportControls().play();
        observePlayback(controller);
    }
    private void observePlayback(MediaController controller) {
        // A successful IPC alone says nothing about audible playback.
        main.removeCallbacksAndMessages(null);
        endpoint=controller;
        status="Reprise en cours…";
        confirmUntil=SystemClock.uptimeMillis()+12000;
        main.postDelayed(this::confirmPlayback,180);
    }
    private void confirmPlayback(){
        if(!pending)return;
        try {
            if(!music.autoResumeEnabled()||!music.authorized()||!target.equals(music.targetPackage())){finish("");return;}
            for(MediaController c:music.sessions())if(target.equals(c.getPackageName())){endpoint=c;break;}
            PlaybackState state=endpoint==null?null:endpoint.getPlaybackState();
            if(state!=null&&state.getState()==PlaybackState.STATE_PLAYING){
                confirmed=true;
                music.rememberPlaying(target);
                finish("");
                return;
            }
            if(SystemClock.uptimeMillis()>=confirmUntil || (state!=null&&state.getState()==PlaybackState.STATE_ERROR)){
                finish(MANUAL);
                return;
            }
            main.postDelayed(this::confirmPlayback,300);
        } catch(RuntimeException ignored){finish(MANUAL);}
    }
}
