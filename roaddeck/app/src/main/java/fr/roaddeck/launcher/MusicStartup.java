package fr.roaddeck.launcher;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.PowerManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.media.MediaBrowserService;
import android.view.KeyEvent;
import android.view.View;
import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One attempt per launch or real deep-sleep wake. Explicit taps start independent requests.
 * The player owns the queue. Never send global media keys, toggle or seek. */
final class MusicStartup {
    private static final long TIMEOUT=17500, WAKE_MS=20000;
    private static long sleepCounter(){return SystemClock.elapsedRealtime()-SystemClock.uptimeMillis();}
    private static final String MANUAL="Le lecteur n’a pas repris. Touchez sa pochette pour l’ouvrir.";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Set<MediaSession.Token> sent=new HashSet<>();
    private final Set<MediaSession.Token> initializing=new HashSet<>();
    private boolean started,manual,rebound,buttonTried,browserTried,warmRequested,opened,warmButton;
    private volatile boolean pending,confirmed;
    private long startedAt,deadline,nextTransport,openedAt,lastSleep;
    private boolean fromHome, missingAccess, triedWarmSession;
    private WeakReference<Activity> dashboard=new WeakReference<>(null);
    private int generation;
    private String target="",opening="";
    private volatile String status="";
    private WeakReference<Activity> caller=new WeakReference<>(null);
    private MusicController music;
    private MediaBrowser browser;
    private MediaController endpoint;
    private final Runnable tick=this::attempt;

    boolean waitingForPlayback(){return pending;}
    boolean playbackConfirmed(){return confirmed;}
    String status(){return status;}
    String openingPlayer(){return opening;}
    void acknowledgePlaying(String pkg) {
        // Also notice a short PLAYING -> PAUSED transition between two polling ticks.
        if(!pending || !target.equals(pkg))return;
        confirmed=true;
        finish("");
    }

    void start(MusicController controller) { start(controller,null); }
    void start(MusicController controller, Activity host) {
        if(host!=null)dashboard=new WeakReference<>(host);
        long asleep=sleepCounter();
        if(started && asleep-lastSleep<WAKE_MS)return;
        started=true;
        lastSleep=asleep;
        if(!controller.autoResumeEnabled())return;
        begin(controller,null);
    }
    void visible(MusicController controller,Activity host) {
        if(host==null || (host instanceof MainActivity && ((MainActivity)host).isPanelSettings()))return;
        dashboard=new WeakReference<>(host);
        if(!started)return;
        if(fromHome && opened && caller.get()==host && !opening.isEmpty()){
            // A deliberate Back while the player is starting cancels any delayed return.
            opening="";
            if(pending)cancel();
        }
        long slept=sleepCounter()-lastSleep;
        if(slept>=WAKE_MS){start(controller,host);return;}
        if(!pending && missingAccess && !confirmed && controller.authorized()
                && controller.autoResumeEnabled() && target.equals(controller.targetPackage()))begin(controller,null);
    }

    boolean request(MusicController controller,Activity host) {
        String pkg=controller.targetPackage();
        if(host==null||!controller.installed(pkg)||!controller.isMusicPlayer(pkg))return false;
        started=true;
        lastSleep=sleepCounter();
        begin(controller,host);
        return true;
    }

    private void begin(MusicController controller,Activity host) {
        cancel();
        generation++;
        manual=host!=null;
        caller=new WeakReference<>(host);
        music=controller;
        target=music.targetPackage();
        status="Reprise en cours…";
        pending=true;
        startedAt=SystemClock.uptimeMillis();
        deadline=startedAt+TIMEOUT;
        nextTransport=startedAt+(manual?0:600);
        rebound=buttonTried=browserTried=warmRequested=opened=warmButton=false;
        fromHome=missingAccess=triedWarmSession=false;
        sent.clear();initializing.clear();
        main.post(tick);
    }
    void cancel() {
        opening="";
        confirmed=missingAccess=false;
        finish("");
        caller.clear();
    }
    private void finish(String message) {
        pending=false;
        main.removeCallbacksAndMessages(null);
        MediaBrowser closing=browser;
        browser=null;
        if(closing!=null)try {closing.disconnect();} catch(RuntimeException ignored) {}
        endpoint=null;
        music=null;
        status=message;
        // An auto-launched player can become PLAYING before its own window is drawn.
        // Wait for the service to see that exact foreground package before restoring.
        if(!opening.isEmpty()){
            if(!fromHome)restorePanel(SystemClock.uptimeMillis()+2100);
            else if(confirmed)main.postDelayed(this::restoreHome,450);
            else opening="";
        }
    }

    private static boolean unlocked(Activity host){
        KeyguardManager keyguard=host.getSystemService(KeyguardManager.class);
        PowerManager power=host.getSystemService(PowerManager.class);
        AudioManager audio=host.getSystemService(AudioManager.class);
        return (keyguard==null || !keyguard.isKeyguardLocked()) && power!=null && power.isInteractive()
                && (audio==null || audio.getMode()==AudioManager.MODE_NORMAL);
    }
    private void restoreHome(){
        // Only a player explicitly opened by this launch may trigger an automatic
        // return. No watchdog over the user's apps; one attempt, shortly after PLAY.
        try {
            Activity host=caller.get();
            if(!confirmed || opening.isEmpty() || !fromHome || !opening.equals(target)
                    || !(host instanceof MainActivity) || host.isDestroyed() || host.isFinishing()
                    || host.isInMultiWindowMode() || host.hasWindowFocus()
                    || SystemClock.uptimeMillis()-openedAt>8000 || !unlocked(host))return;
            if(!new Config(host).bool("musicAutoResume",true))return;
            host.startActivity(new Intent(host,MainActivity.class).setAction(Intent.ACTION_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION|Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }catch(RuntimeException refused){/* Android owns foreground launch permission. */}
        finally{opening="";}
    }
    private void restorePanel(long until) {
        if(opening.isEmpty())return;
        try {
            if(SplitScreenService.mayReturnFromPlayer(opening)){
                Activity panel=caller.get();
                if(panel!=null && !panel.isDestroyed() && !panel.isFinishing()){
                    panel.startActivity(new Intent(panel,SidePanelActivity.class).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_NO_ANIMATION));
                    opening="";
                    return;
                }
            }
        } catch(RuntimeException ignored){}
        if(SystemClock.uptimeMillis()<until)main.postDelayed(()->restorePanel(until),170);
        else opening="";
    }

    /** Called only by the split coordinator with a measured Waze-left pair,
     * a visible curtain and a rendered right panel. Never cache permission to launch. */
    void offerPanel(Activity panel) {
        if(!pending || manual || !warmRequested || opened || !(panel instanceof SidePanelActivity)
                || !panel.isInMultiWindowMode())return;
        caller=new WeakReference<>(panel);
        openPlayer(panel);
    }
    /** An unavailable split service must not prevent opening the selected player.
     * Use only our focused, full-screen launcher. Never interrupt a settings screen,
     * a lock screen, or the coordinator's work to dock Waze on the left. */
    private void tryHome(long now) {
        Activity host=dashboard.get();
        if(!(host instanceof MainActivity) || ((MainActivity)host).isPanelSettings()
                || host.isInMultiWindowMode() || !host.hasWindowFocus()
                || now-startedAt<1450 || !unlocked(host))return;
        org.json.JSONObject split=SplitScreenService.snapshot(host);
        if(split.optBoolean("requested")||split.optBoolean("startupPending")||split.optBoolean("active"))return;
        if(split.optBoolean("waitingForService") && now-startedAt<12300
                && new Config(host).bool("splitAutoStart",true) && music.installed("com.waze"))return;
        caller=new WeakReference<>(host);
        openPlayer(host);
    }
    private void openPlayer(Activity panel) {
        if(panel==null || panel.isDestroyed() || panel.isFinishing() || panel.getWindow()==null
                || panel.getWindow().getDecorView().getWindowVisibility()!=View.VISIBLE
                || (manual && !panel.hasWindowFocus()))return;
        try {
            if(!target.equals(music.targetPackage())){cancel();return;}
            if(!manual) {
                if(!music.autoResumeEnabled()){cancel();return;}
                fromHome=panel instanceof MainActivity;
                opening=target;
            }
            warmRequested=false;
            opened=true;
            openedAt=SystemClock.uptimeMillis();
            deadline=openedAt+7400;
            // Do not race a permission dialog or a new incoming call.
            if(!manual && !unlocked(panel)){cancel();return;}
            AppCatalogue.launch(panel,target,null);
        } catch(Exception ignored) {opening="";finish(MANUAL);}
    }

    private void attempt() {
        if(!pending)return;
        warmRequested=false;
        try {
            long now=SystemClock.uptimeMillis();
            if(!manual && !music.autoResumeEnabled()){cancel();return;}
            if(!music.isMusicPlayer(target) || !music.installed(target)) {
                finish("Choisissez un lecteur installé dans l’onglet Musique.");return;
            }
            if(!manual && !target.equals(music.targetPackage())){finish("");return;}
            // Notification access permits listing active sessions. A selected
            // player's exported PLAY receiver, browser and launcher do not require it.
            boolean authorized=music.authorized();
            missingAccess=!manual&&!authorized;
            if(!rebound && !MediaAccessService.connected && authorized) {
                rebound=true;
                music.reconnectIfGranted();
            }
            List<MediaController> sessions=music.sessions();
            MediaController active=MusicController.preferred(sessions,target);
            if(active==null)active=endpoint;
            PlaybackState state=active==null?null:active.getPlaybackState();
            int value=state==null?PlaybackState.STATE_NONE:state.getState();
            if(value==PlaybackState.STATE_PLAYING){
                confirmed=true;
                music.rememberPlaying(target);
                finish("");return;
            }
            if(now>=deadline){
                // On slower head units the pair can take longer than playback.
                // Keep one bounded opportunity to offer the right pane once ready.
                if(manual || opened || now-startedAt>=55000){finish(MANUAL);return;}
                org.json.JSONObject split=SplitScreenService.snapshot(music.context);
                if(!split.optBoolean("requested") && !(split.optBoolean("startupPending")
                        && !split.optBoolean("panelReady"))){finish(MANUAL);return;}
                deadline=now+1500;
            }
            if(value==PlaybackState.STATE_BUFFERING || value==PlaybackState.STATE_CONNECTING
                    || value==PlaybackState.STATE_FAST_FORWARDING || value==PlaybackState.STATE_REWINDING)return;
            if(RadioService.instance!=null && RadioService.instance.snapshot().optBoolean("wanted"))return;
            AudioManager audio=music.context.getSystemService(AudioManager.class);
            if(audio!=null && audio.getMode()!=AudioManager.MODE_NORMAL)return;
            if(!manual) {
                for(MediaController c:sessions) {
                    if(target.equals(c.getPackageName()))continue;
                    PlaybackState p=c.getPlaybackState();
                    if(p!=null && p.getState()==PlaybackState.STATE_PLAYING && music.isMusicPlayer(c.getPackageName())){
                        music.rememberPlaying(c.getPackageName());finish("");return;
                    }
                }
                // A boot chime or navigation prompt must only delay, never consume, the attempt.
                if(audio!=null && audio.isMusicActive()){
                    // Always respect unidentifiable audio without session access.
                    // On car stereos the active-mix flag can otherwise stay set
                    // indefinitely, even after the startup chime has stopped.
                    if(!authorized || now-startedAt<3200)return;
                    for(MediaController c:sessions){
                        PlaybackState other=c.getPlaybackState();
                        if(other!=null&&other.getState()==PlaybackState.STATE_PLAYING)return;
                    }
                }
            }
            if(active!=null && value!=PlaybackState.STATE_ERROR) {
                // setActive() may arrive a tick before the receiver sets the state.
                if(value==PlaybackState.STATE_NONE && initializing.add(active.getSessionToken()))return;
                long actions=state==null?0:state.getActions();
                if(actions==0 || (actions&(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PLAY_PAUSE))!=0) {
                    // A receiver often only creates a *paused* session. Send PLAY
                    // once to each newly published session and wait for confirmation.
                    boolean first=sent.add(active.getSessionToken());
                    // Retry once if the app opened with the same paused session.
                    // Queue restoration can lag behind publication of its token.
                    boolean retry=!first && opened && !triedWarmSession && now-openedAt>=1700
                            && now>=nextTransport && value==PlaybackState.STATE_PAUSED;
                    if(first || retry) {
                        if(opened)triedWarmSession=true;
                        active.getTransportControls().play();
                        nextTransport=now+2000;
                    }
                }
            }
            // The session may exist before its queue is ready.
            if(now<nextTransport)return;
            if(!buttonTried) {
                buttonTried=true;
                if(sendButton()){nextTransport=now+1500;return;}
            }
            if(!browserTried){
                browserTried=true;
                if(connect()){nextTransport=now+2100;return;}
            }
            if(!opened){
                if(manual)openPlayer(caller.get());
                else {warmRequested=true;tryHome(now);}
            }else if(!warmButton && now-openedAt>=1200 && active==null){
                // Some players ignore their receiver before their process has started.
                warmButton=true;
                sendButton();
            }
        } catch(Exception ignored) {
            // A stale Binder or a restarting media service can disappear during boot.
            if(SystemClock.uptimeMillis()>=deadline)finish(MANUAL);
        } finally {
            if(pending)main.postDelayed(tick,230);
        }
    }

    private boolean available(Context context,ComponentInfo info,String permission) {
        return info!=null && info.exported && info.enabled && target.equals(info.packageName)
                && (permission==null || context.checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED);
    }
    private boolean sendButton() {
        Context context=music.context;
        Intent button=new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(target);
        for(ResolveInfo info:context.getPackageManager().queryBroadcastReceivers(button,0)) {
            if(!available(context,info.activityInfo,info.activityInfo==null?null:info.activityInfo.permission))continue;
            button.setComponent(new ComponentName(target,info.activityInfo.name));
            long time=SystemClock.uptimeMillis();
            for(int action:new int[]{KeyEvent.ACTION_DOWN,KeyEvent.ACTION_UP}) {
                button.putExtra(Intent.EXTRA_KEY_EVENT,new KeyEvent(time,time,action,KeyEvent.KEYCODE_MEDIA_PLAY,0));
                context.sendBroadcast(button);
            }
            return true;
        }
        return false;
    }
    private boolean connect() {
        Context context=music.context;
        Intent browse=new Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(target);
        for(ResolveInfo info:context.getPackageManager().queryIntentServices(browse,0)) {
            if(!available(context,info.serviceInfo,info.serviceInfo==null?null:info.serviceInfo.permission))continue;
            ComponentName name=new ComponentName(target,info.serviceInfo.name);
            final int request=generation;
            browser=new MediaBrowser(context,name,new MediaBrowser.ConnectionCallback(){
                @Override public void onConnected(){
                    if(!pending || browser==null || request!=generation)return;
                    try {
                        MediaController linked=new MediaController(context,browser.getSessionToken());
                        if(target.equals(linked.getPackageName()))endpoint=linked;
                    }catch(RuntimeException ignored){}
                }
                @Override public void onConnectionFailed(){
                    if(pending && request==generation)nextTransport=SystemClock.uptimeMillis();
                }
                @Override public void onConnectionSuspended(){
                    if(pending && request==generation){endpoint=null;nextTransport=SystemClock.uptimeMillis();}
                }
            },null);
            browser.connect();
            return true;
        }
        return false;
    }
}
