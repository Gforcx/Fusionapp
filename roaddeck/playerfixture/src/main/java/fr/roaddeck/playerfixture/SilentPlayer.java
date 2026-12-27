package fr.roaddeck.playerfixture;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.view.KeyEvent;

/** Test-only, silent Android MediaSession. No audio files, networking or permissions. */
public final class SilentPlayer extends BroadcastReceiver {
    private static MediaSession session;
    private static int plays;
    private static boolean uriOnly,buffering,initializePaused;
    private static final String PREFIX="fr.roaddeck.playerfixture.";
    @Override public void onReceive(Context context,Intent intent) {
        String action=intent.getAction();
        if((PREFIX+"LIBRARY").equals(action)){SilentLibrary.available=true;return;}
        if((PREFIX+"RESET").equals(action))SilentLibrary.available=false;
        if((PREFIX+"RESET").equals(action)) {
            if(session!=null)session.release();
            session=null;plays=0;buffering=initializePaused=false;return;
        }
        if((PREFIX+"INITIALIZE_PAUSED").equals(action)) {
            initializePaused=true;return;
        }
        boolean play=Intent.ACTION_MEDIA_BUTTON.equals(action);
        if(play) {
            KeyEvent key=intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
            if(key==null || key.getKeyCode()!=KeyEvent.KEYCODE_MEDIA_PLAY || key.getAction()!=KeyEvent.ACTION_DOWN)return;
        }else if(!(PREFIX+"PLAYING").equals(action) && !(PREFIX+"PAUSED").equals(action) && !(PREFIX+"BUFFERING").equals(action))return;
        if(session==null) {
            uriOnly=play;
            session=new MediaSession(context.getApplicationContext(),"RoadDeckSilentFixture");
            session.setCallback(new MediaSession.Callback(){
                @Override public void onPlay(){plays++;update(true);}
                @Override public void onPause(){update(false);}
            });
            session.setActive(true);
        }
        buffering=(PREFIX+"BUFFERING").equals(action);
        if(play && initializePaused){
            // A cold player can accept a media button but only expose an idle queue.
            initializePaused=false;update(false);return;
        }
        if(play)plays++;
        update(play || (PREFIX+"PLAYING").equals(action));
    }
    private static void update(boolean playing) {
        MediaMetadata.Builder metadata=new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE,"Lecture "+plays)
                .putLong(MediaMetadata.METADATA_KEY_DURATION,165000L);
        if(uriOnly) metadata.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI,FixtureCover.URI);
        else metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,FixtureCover.create(480));
        session.setMetadata(metadata.build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE)
                .setState(buffering?PlaybackState.STATE_BUFFERING:playing?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED,32100L,playing?1f:0f).build());
    }
}
