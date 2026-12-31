package fr.roaddeck.launcher;

import android.content.ComponentName;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Watches media-session playback transitions only. No notification contents are accessed. */
public final class MediaAccessService extends NotificationListenerService {
    static volatile boolean connected;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Map<MediaSession.Token,Watch> watched=new HashMap<>();
    private final MediaSessionManager.OnActiveSessionsChangedListener changed=this::refresh;
    private MediaSessionManager manager;
    private MusicController music;

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        detach();
        music=new MusicController(this,new Config(this));
        registerMediaSessions(0);
    }
    private void registerMediaSessions(int attempt) {
        try {
            manager=getSystemService(MediaSessionManager.class);
            manager.addOnActiveSessionsChangedListener(changed,new ComponentName(this,MediaAccessService.class),main);
            connected=true;
            refresh(music.sessions());
        }catch(RuntimeException unavailable){
            // During boot the notification listener can connect before the media
            // service is ready. Retry just that registration, never a permission.
            detach();
            if(attempt<3 && music.authorized())
                main.postDelayed(()->registerMediaSessions(attempt+1),750L<<attempt);
        }
    }
    private void refresh(List<MediaController> sessions) {
        if(!connected || sessions==null)return;
        Set<MediaSession.Token> active=new HashSet<>();
        // Android provides the highest-priority controller first. Observe that one last
        // when multiple players are already running on initial listener connection.
        for(int i=sessions.size()-1;i>=0;i--) {
            MediaController c=sessions.get(i);
            if(!music.isMusicPlayer(c.getPackageName()))continue;
            MediaSession.Token token=c.getSessionToken();
            active.add(token);
            if(watched.containsKey(token))continue;
            Watch watch=new Watch(c);
            watched.put(token,watch);
            try {
                c.registerCallback(watch,main);
                watch.onPlaybackStateChanged(c.getPlaybackState());
            }catch(RuntimeException ignored){drop(token);}
        }
        for(MediaSession.Token token:new ArrayList<>(watched.keySet()))if(!active.contains(token))drop(token);
    }
    private final class Watch extends MediaController.Callback {
        final MediaController controller;
        boolean playing;
        Watch(MediaController controller){this.controller=controller;}
        @Override public void onPlaybackStateChanged(PlaybackState state) {
            if(!connected || watched.get(controller.getSessionToken())!=this)return;
            boolean now=state!=null && state.getState()==PlaybackState.STATE_PLAYING;
            if(now && !playing){
                music.rememberPlaying(controller.getPackageName());
                MusicController.reportPlaying(controller.getPackageName());
            }
            playing=now;
        }
        @Override public void onSessionDestroyed() {
            if(watched.get(controller.getSessionToken())==this)drop(controller.getSessionToken());
        }
    }
    private void drop(MediaSession.Token token) {
        Watch watch=watched.remove(token);
        if(watch!=null)try{watch.controller.unregisterCallback(watch);}catch(RuntimeException ignored){}
    }
    private void detach() {
        main.removeCallbacksAndMessages(null);
        connected=false;
        if(manager!=null)try{manager.removeOnActiveSessionsChangedListener(changed);}catch(RuntimeException ignored){}
        manager=null;
        for(MediaSession.Token token:new ArrayList<>(watched.keySet()))drop(token);
    }
    @Override public void onListenerDisconnected() {
        detach();
        super.onListenerDisconnected();
        if(music!=null)music.reconnectIfGranted();
    }
    @Override public void onDestroy() {detach();super.onDestroy();}
}
