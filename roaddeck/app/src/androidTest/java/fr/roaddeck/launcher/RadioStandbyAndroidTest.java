package fr.roaddeck.launcher;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Local generated PCM silence. No public station, streaming account or recording. */
@RunWith(AndroidJUnit4.class)
public final class RadioStandbyAndroidTest {
    private final Instrumentation inst=InstrumentationRegistry.getInstrumentation();
    private <T> T ui(Callable<T> action)throws Exception{
        FutureTask<T> task=new FutureTask<>(action);
        inst.runOnMainSync(task);
        return task.get();
    }
    private static void serve(ServerSocket server,AtomicInteger count){
        while(!server.isClosed())try(Socket client=server.accept()){
            client.setSoTimeout(2000);
            BufferedReader reader=new BufferedReader(new InputStreamReader(client.getInputStream(),StandardCharsets.US_ASCII));
            String line;
            while((line=reader.readLine())!=null&&!line.isEmpty()){}
            count.incrementAndGet();
            // 42 s of mono 16-bit silence, standard RIFF/WAVE PCM headers.
            int bytes=42*16000;
            ByteBuffer wav=ByteBuffer.allocate(bytes+44).order(ByteOrder.LITTLE_ENDIAN);
            wav.putInt(0x46464952).putInt(bytes+36).putInt(0x45564157).putInt(0x20746d66);
            wav.putInt(16).putShort((short)1).putShort((short)1).putInt(8000).putInt(16000);
            wav.putShort((short)2).putShort((short)16).putInt(0x61746164).putInt(bytes);
            OutputStream output=client.getOutputStream();
            output.write(("HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nContent-Length: "+wav.capacity()
                    +"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            output.write(wav.array());output.flush();
        }catch(java.io.IOException closed){if(server.isClosed())return;}
    }
    @Test public void actualPreparedPlayerRemainsSilentAndSurvivesBothTransitions()throws Exception{
        Context context=inst.getTargetContext();
        SharedPreferences prefs=context.getSharedPreferences("roaddeck",Context.MODE_PRIVATE);
        String originalSettings=prefs.getString("settings",null),originalStation=prefs.getString("station",null);
        RadioStandby warm=ui(RadioStandby::new);
        AtomicReference<ExoPlayer> borrowed=new AtomicReference<>();
        AtomicInteger requests=new AtomicInteger();
        try(ServerSocket server=new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"))){
            Thread feed=new Thread(()->serve(server,requests),"silence-loopback");
            feed.setDaemon(true);feed.start();
            JSONObject station=new JSONObject().put("name","Test local")
                    .put("url","http://127.0.0.1:"+server.getLocalPort()+"/silence.wav");
            RadioStandby.Spec spec=new RadioStandby.Spec(station,15);
            prefs.edit().putString("settings",new JSONObject().put("radioPreload",true).put("radioBuffer",15).toString())
                .putString("station",station.toString()).commit();
            ui(()->{warm.visible(context,true);return null;});
            long end=SystemClock.elapsedRealtime()+18000;
            JSONObject state;
            do{
                SystemClock.sleep(120);
                state=ui(()->warm.snapshot(new JSONObject()));
            }while(!state.optBoolean("preloaded")&&SystemClock.elapsedRealtime()<end);
            assertTrue(state.toString(),state.optBoolean("preloaded"));
            assertFalse(state.optBoolean("wanted"));
            assertFalse(state.optBoolean("playing"));
            assertEquals(15,state.optInt("initialBuffer"));
            assertTrue("15 seconds buffered: "+state,state.optInt("buffered")>=15);
            android.util.Log.i("RadioStandbyTest","Silent reserve "+state);
            assertTrue("loopback server reached",requests.get()>=1);
            final int previous=requests.get();
            ui(()->{
                ExoPlayer first=warm.take(spec);
                borrowed.set(first);
                assertNotNull(first);
                assertEquals(Player.STATE_READY,first.getPlaybackState());
                assertTrue("Real buffer at handoff",first.getTotalBufferedDuration()>=14000L ||
                        first.getBufferedPosition()-first.getCurrentPosition()>=14000L);
                assertEquals(0f,first.getVolume(),0f);
                assertFalse(first.isPlaying());
                assertFalse(first.getPlayWhenReady());
                RadioStandby.active(first);
                assertEquals(1f,first.getVolume(),0f);
                first.play();
                assertEquals(Player.STATE_READY,first.getPlaybackState());
                assertTrue(first.getPlayWhenReady());
                warm.park(context,spec,first);
                borrowed.set(null);
                assertFalse(first.getPlayWhenReady());
                assertEquals(0f,first.getVolume(),0f);
                ExoPlayer second=warm.take(spec);
                borrowed.set(second);
                assertSame(first,second);
                assertEquals(Player.STATE_READY,second.getPlaybackState());
                warm.park(context,spec,second);
                borrowed.set(null);
                return null;
            });
            assertEquals("No stream restart on promotion",previous,requests.get());
            prefs.edit().putString("settings",new JSONObject().put("radioPreload",false).toString()).commit();
            ui(()->{warm.refresh(context);assertNull(warm.take(spec));return null;});
        }finally{
            ui(()->{
                warm.stop();
                ExoPlayer p=borrowed.getAndSet(null);if(p!=null)p.release();
                return null;
            });
            prefs.edit().putString("station",originalStation).putString("settings",originalSettings).commit();
        }
    }
}
