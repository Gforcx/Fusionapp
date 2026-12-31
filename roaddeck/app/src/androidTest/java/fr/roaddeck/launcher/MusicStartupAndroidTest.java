package fr.roaddeck.launcher;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.Base64;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.Until;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** A separate, silent player app exercises real Android session and media-button transports. */
@RunWith(AndroidJUnit4.class)
public final class MusicStartupAndroidTest {
    private static final String PLAYER="fr.roaddeck.playerfixture";
    private static final String LISTENER="fr.roaddeck.launcher/fr.roaddeck.launcher.MediaAccessService";
    private Instrumentation instrumentation;
    private UiDevice device;
    private Context context;
    private Config config;
    private MusicController music;
    private MusicStartup startup;
    private SharedPreferences prefs,history;
    private String previousSettings,previousLast,previousChoice;
    private boolean hadAccess,prepared;
    private int user;

    @Before public void prepare() throws Exception {
        instrumentation=InstrumentationRegistry.getInstrumentation();
        context=instrumentation.getTargetContext();
        device=UiDevice.getInstance(instrumentation);
        ApplicationInfo app=context.getPackageManager().getApplicationInfo(PLAYER,PackageManager.GET_META_DATA);
        assertTrue("Use the test-only music fixture",(app.flags&ApplicationInfo.FLAG_TEST_ONLY)!=0
                && app.metaData!=null && app.metaData.getBoolean("roaddeck.player_fixture"));
        user=Integer.parseInt(device.executeShellCommand("am get-current-user").trim());
        prefs=context.getSharedPreferences("roaddeck",Context.MODE_PRIVATE);
        history=context.getSharedPreferences("roaddeck-media",Context.MODE_PRIVATE);
        previousSettings=prefs.getString("settings",null);
        previousLast=history.getString("lastPlaying",null);
        previousChoice=history.getString("choiceAtPlay",null);
        config=new Config(context);music=new MusicController(context,config);
        hadAccess=music.authorized();prepared=true;
        history.edit().remove("lastPlaying").remove("choiceAtPlay").commit();
        config.save(new JSONObject().put("musicPackage","com.spotify.music")
                .put("musicName","Spotify").put("musicAutoResume",true));
        device.executeShellCommand("am force-stop --user "+user+" "+PLAYER);
        if(!hadAccess)device.executeShellCommand("cmd notification allow_listener "+LISTENER+" "+user);
        await("notification listener",()->music.authorized() && MediaAccessService.connected);
        String result=device.executeShellCommand("am start -W --user "+user+" -n "+PLAYER+"/.PlayerActivity");
        assertTrue("Fixture did not start: "+result,result.contains("Status: ok"));
        fixture("RESET");
        await("fixture has no session",()->music.sessions().stream().noneMatch(c->PLAYER.equals(c.getPackageName())));
        startup=new MusicStartup();
    }
    @After public void restore() throws Exception {
        if(!prepared)return;
        if(startup!=null)instrumentation.runOnMainSync(startup::cancel);
        device.executeShellCommand("am force-stop --user "+user+" "+PLAYER);
        if(!hadAccess)device.executeShellCommand("cmd notification disallow_listener "+LISTENER+" "+user);
        instrumentation.runOnMainSync(()->{
            prefs.edit().putString("settings",previousSettings).commit();
            history.edit().putString("lastPlaying",previousLast).putString("choiceAtPlay",previousChoice).commit();
        });
        if(!hadAccess)await("notification access restored",()->!music.authorized());
    }
    @Test public void actualPlayingPackageSurvivesControllerRecreationAndResumesOnce() throws Exception {
        fixture("PLAYING");
        await("real playback remembered",()->PLAYER.equals(music.targetPackage())
                && music.snapshot().optBoolean("playing"));
        fixture("PAUSED");
        await("real transport paused",()->!music.snapshot().optBoolean("playing")
                && music.snapshot().optBoolean("active"));
        MusicController fresh=new MusicController(context,new Config(context));
        assertEquals(PLAYER,fresh.targetPackage());
        assertFalse("Navigation cannot be remembered as a music player",fresh.isMusicPlayer("com.waze"));
        instrumentation.runOnMainSync(()->startup.start(fresh));
        await("PLAY sent to the paused MediaSession",()->isPlayingOnce(fresh.snapshot()));
        await("transport acknowledged STATE_PLAYING",()->!startup.waitingForPlayback()&&startup.playbackConfirmed());
        JSONObject playing=fresh.snapshot();
        assertTrue("Resume preserves the fixture timeline",playing.getLong("position")>=32100);
        assertCover(playing);
        fixture("PAUSED");
        await("manual pause",()->!fresh.snapshot().optBoolean("playing"));
        instrumentation.runOnMainSync(()->startup.start(fresh));
        SystemClock.sleep(900);
        JSONObject paused=fresh.snapshot();
        assertFalse("Another HOME entry must not undo a manual pause",paused.getBoolean("playing"));
        assertEquals("Lecture 1",paused.getString("title"));
        assertCover(paused);
        evidence("music-session.json",paused,"session-play-once-and-pause");
    }
    @Test public void bufferingDoesNotReportPlayingOrTriggerAnotherPlay() throws Exception {
        config.save(new JSONObject().put("musicPackage",PLAYER).put("musicName","Lecteur de test"));
        fixture("BUFFERING");
        await("a buffering media session",()->music.snapshot().optBoolean("active"));
        instrumentation.runOnMainSync(()->startup.start(music));
        SystemClock.sleep(900);
        assertTrue("Start must still be waiting for playback",startup.waitingForPlayback());
        assertFalse("Buffering is not playing",startup.playbackConfirmed());
        assertEquals("Lecture 0",music.snapshot().optString("title"));
        fixture("PLAYING");
        await("actual STATE_PLAYING releases the wait",()->!startup.waitingForPlayback()&&startup.playbackConfirmed());
        assertEquals("Already buffering: must not send redundant PLAY","Lecture 0",music.snapshot().optString("title"));
    }
    @Test public void absentSessionUsesOnlyPlayerSpecificPlayReceiver() throws Exception {
        config.save(new JSONObject().put("musicPackage",PLAYER).put("musicName","Lecteur de test"));
        assertEquals(PLAYER,music.targetPackage());
        assertFalse(music.snapshot().getBoolean("active"));
        instrumentation.runOnMainSync(()->startup.start(music));
        await("explicit cold PLAY reached the test-only receiver",()->isPlayingOnce(music.snapshot()));
        await("cold start acknowledged STATE_PLAYING",()->!startup.waitingForPlayback()&&startup.playbackConfirmed());
        JSONObject result=music.snapshot();
        assertCover(result);
        assertEquals("Cold artwork was scaled from an authorized 720px URI",512,coverWidth(result));
        assertEquals(PLAYER,device.getCurrentPackageName());
        evidence("music-cold.json",result,"explicit-media-play-no-session");
    }
    @Test public void coldReceiverMayPublishOnlyAPausedSession() throws Exception {
        config.save(new JSONObject().put("musicPackage",PLAYER).put("musicName","Lecteur de test"));
        assertTrue(music.authorized());
        assertFalse("Initially no session",music.snapshot().getBoolean("active"));
        assertFalse("No misleading permission prompt",music.unavailableMessage().contains("notifications"));
        fixture("INITIALIZE_PAUSED");
        instrumentation.runOnMainSync(()->startup.start(music));
        await("receiver initialized a paused queue then its session received PLAY",()->
                startup.playbackConfirmed() && !startup.waitingForPlayback() && isPlayingOnce(music.snapshot()));
        SystemClock.sleep(900);
        JSONObject result=music.snapshot();
        assertTrue("Exactly one transport PLAY despite polling",isPlayingOnce(result));
        evidence("music-cold-paused.json",result,"cold-receiver-then-paused-queue");
    }
    @Test public void visibleHomeOpensPlayerWithoutSplitAndRecoversLateListener() throws Exception {
        // Only this test process changes notification access in the isolated
        // emulator. The installed launcher never grants itself permissions.
        config.save(new JSONObject().put("musicPackage",PLAYER).put("musicName","Lecteur de test")
                .put("splitAutoStart",false).put("radioPreload",false));
        Intent launch=new Intent(context,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("skipWazeAuto",true);
        MainActivity home=(MainActivity)instrumentation.startActivitySync(launch);
        try {
            // The first immersive activity on the test-only emulator can show
            // Android's fullscreen tutorial, unrelated to our media permissions.
            if(device.wait(Until.hasObject(By.res("android","immersive_cling_title")),3600)){
                UiObject2 ok=device.findObject(By.res("android","ok").clazz("android.widget.Button"));
                assertNotNull(ok);
                ok.click();
            }
            await("launcher owns the foreground",()->home.hasWindowFocus()&&!home.isInMultiWindowMode());
            device.executeShellCommand("cmd notification disallow_listener "+LISTENER+" "+user);
            await("listener unavailable during cold start",()->!music.authorized()&&!MediaAccessService.connected);
            instrumentation.runOnMainSync(()->startup.start(music,home));
            await("selected player activity opened outside split",()->PLAYER.equals(device.getCurrentPackageName())
                    && !home.hasWindowFocus());
            assertFalse("A launcher request is not confirmation of playback",startup.playbackConfirmed());
            assertFalse("The app did not enable the permission on its own",music.authorized());
            device.executeShellCommand("cmd notification allow_listener "+LISTENER+" "+user);
            await("service recovered the playing session",()->startup.playbackConfirmed()
                    && !startup.waitingForPlayback() && music.snapshot().optBoolean("playing"));
            await("launcher regained focus after playback",()->home.hasWindowFocus()
                    && context.getPackageName().equals(device.getCurrentPackageName()));
            await("cover from real media session",()->!music.snapshot().optString("art").isEmpty());
            JSONObject result=music.snapshot();
            assertTrue(result.getBoolean("playing"));
            assertCover(result);
            evidence("music-home-fallback.json",result,"launcher-player-activity-without-split-late-listener");
        } finally {
            if(hadAccess&&!music.authorized())
                device.executeShellCommand("cmd notification allow_listener "+LISTENER+" "+user);
            instrumentation.runOnMainSync(()->{startup.cancel();home.finish();});
        }
    }

    @Test public void sourcePlayIsIdempotentWhenAlreadyPlaying() throws Exception {
        config.save(new JSONObject().put("musicPackage",PLAYER).put("musicName","Lecteur de test"));
        fixture("PLAYING");
        await("fixture playing",()->music.snapshot().optBoolean("playing"));
        String before=music.snapshot().getString("title");
        assertTrue(music.control("play",0));
        SystemClock.sleep(500);
        assertEquals("No toggle and no extra PLAY on a source switch",before,music.snapshot().getString("title"));
        assertTrue(music.snapshot().getBoolean("playing"));
        fixture("PAUSED");
        await("paused before return",()->!music.snapshot().optBoolean("playing"));
        assertTrue(music.control("play",0));
        await("resume once",()->isPlayingOnce(music.snapshot()));
    }

    private void fixture(String action) throws Exception {
        String result=device.executeShellCommand("am broadcast --user "+user+" -n "+PLAYER
                +"/.SilentPlayer -a "+PLAYER+"."+action);
        assertTrue("Fixture broadcast failed: "+result,result.contains("Broadcast completed"));
    }
    private boolean isPlayingOnce(JSONObject j) {
        return PLAYER.equals(j.optString("package")) && j.optBoolean("playing")
                && "Lecture 1".equals(j.optString("title")) && !j.optString("art").isEmpty();
    }
    private int coverWidth(JSONObject snapshot) throws Exception {
        String d=snapshot.getString("art");
        byte[] raw=Base64.decode(d.substring(d.indexOf(',')+1),Base64.DEFAULT);
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(raw,0,raw.length,opts);return opts.outWidth;
    }
    private void assertCover(JSONObject snapshot) throws Exception {
        String d=snapshot.getString("art");
        assertTrue("Artwork is delivered as an image",d.startsWith("data:image/jpeg;base64,"));
        byte[] raw=Base64.decode(d.substring(d.indexOf(',')+1),Base64.DEFAULT);
        Bitmap artwork=BitmapFactory.decodeByteArray(raw,0,raw.length);
        assertNotNull(artwork);
        assertTrue(artwork.getWidth()>=100 && artwork.getWidth()<=512);
        assertTrue("Artwork retains different colors",artwork.getPixel(20,20)!=artwork.getPixel(artwork.getWidth()*2/3,artwork.getHeight()*2/3));
        artwork.recycle();
    }
    private void evidence(String file,JSONObject snapshot,String scenario) throws Exception {
        JSONObject proof=new JSONObject().put("scenario",scenario).put("fixture",true)
                .put("realStreamingPlayer",false).put("package",snapshot.getString("package"))
                .put("title",snapshot.getString("title")).put("position",snapshot.getLong("position"))
                .put("playing",snapshot.getBoolean("playing")).put("coverDecoded",true);
        try(FileOutputStream output=new FileOutputStream(new File(context.getExternalFilesDir(null),file))){
            output.write(proof.toString(2).getBytes(StandardCharsets.UTF_8));
        }
    }
    private interface Probe { boolean ready() throws Exception; }
    private void await(String name,Probe condition) throws Exception {
        long end=SystemClock.uptimeMillis()+18000;
        while(SystemClock.uptimeMillis()<end) {
            if(condition.ready())return;
            SystemClock.sleep(100);
        }
        fail("Timeout waiting for "+name+"; authorized="+music.authorized()
                +", listener="+MediaAccessService.connected+", target="+music.targetPackage()
                +", status="+(startup==null?"":startup.status()));
    }
}
