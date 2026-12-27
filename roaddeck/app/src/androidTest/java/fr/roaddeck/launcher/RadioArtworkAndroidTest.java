package fr.roaddeck.launcher;

import static org.junit.Assert.*;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Color;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class RadioArtworkAndroidTest {
    @Test public void existingFavouriteUsesOnlyMatchingDirectoryLogo() throws Exception {
        JSONArray stations=new JSONArray()
                .put(new JSONObject().put("stationuuid","another").put("favicon","https://wrong.example/test.png"))
                .put(new JSONObject().put("stationuuid","ours").put("favicon","http://images.example/logo.png")
                        .put("homepage","https://radio.example/fr/"));
        assertEquals(java.util.Arrays.asList("https://images.example/logo.png","https://radio.example/favicon.ico"),
                RadioDirectory.logosFrom(stations,"ours"));
        assertTrue(RadioDirectory.logosFrom(stations,"missing").isEmpty());
        assertTrue(RadioArtwork.nrjLogo("Nrj Hits").contains("nrj-hits"));
        assertEquals("",RadioArtwork.nrjLogo("Other Hits"));
        for(String bad:new String[]{"file:///a","content://a","https://192.168.10.2/image.png","https://localhost/",
                "https://u:pw@host.example/image","https://device.local/image","https://host.example:8080/"})
            assertEquals("",RadioArtwork.icon(bad));
        assertNull(RadioArtwork.decode(new byte[]{1,2,3}));
        assertNull(RadioArtwork.decode(new byte[1600000]));
    }

    @Test public void stationLogoAlternatesWithTrackArtworkWithoutNetwork() throws Exception {
        Instrumentation inst=InstrumentationRegistry.getInstrumentation();
        File base=inst.getTargetContext().getCacheDir();
        String id="roaddeck-instrumentation-only";
        File file=new File(new File(base,"radio-logos"),Core.sha256(id)+".jpg");
        file.getParentFile().mkdirs();
        Files.write(file.toPath(),image(Color.RED));
        JSONObject station=new JSONObject().put("uuid",id).put("name","Fixture").put("url","https://stream.example/");
        LinkedBlockingQueue<RadioArtwork.Picture> visible=new LinkedBlockingQueue<>();
        RadioArtwork art=new RadioArtwork(base,p->{if(p!=null)visible.offer(p);});
        try {
            inst.runOnMainSync(()->art.station(station));
            RadioArtwork.Picture logo=visible.poll(5,TimeUnit.SECONDS);
            assertNotNull(logo);
            assertTrue(logo.data.startsWith("data:image/jpeg;base64,"));
            assertTrue(Color.red(logo.bitmap.getPixel(144,144))>235);
            byte[] blue=image(Color.BLUE);
            inst.runOnMainSync(()->art.song(blue,""));
            RadioArtwork.Picture cover=visible.poll(5,TimeUnit.SECONDS);
            assertNotNull(cover);
            assertNotEquals(logo.data,cover.data);
            assertTrue(Color.blue(cover.bitmap.getPixel(144,144))>235);
            inst.runOnMainSync(art::resetTrack);
            assertSame(logo,visible.poll(5,TimeUnit.SECONDS));
            // A late cover must not become the next station's cover.
            JSONObject second=new JSONObject().put("name","Station Two").put("url","https://two.example/");
            inst.runOnMainSync(()->{art.song(blue,"");art.station(second);});
            RadioArtwork.Picture badge=visible.poll(5,TimeUnit.SECONDS);
            assertNotNull(badge);
            assertNotEquals(logo.data,badge.data);
            assertNotEquals(cover.data,badge.data);
            assertNull(visible.poll(200,TimeUnit.MILLISECONDS));
        } finally {
            inst.runOnMainSync(art::close);
            file.delete();
        }
    }

    private static byte[] image(int color) {
        Bitmap bitmap=Bitmap.createBitmap(640,640,Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,bytes));
        bitmap.recycle();
        return bytes.toByteArray();
    }
}
