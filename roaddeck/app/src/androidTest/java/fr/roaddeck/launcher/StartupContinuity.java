package fr.roaddeck.launcher;

import static org.junit.Assert.assertTrue;

import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded, uncompressed compositor sampling on the isolated API 29 fixture only. */
final class StartupContinuity {
    private final UiAutomation automation;
    private final Supplier<JSONObject> snapshot;
    private final long start = SystemClock.uptimeMillis();
    private final JSONArray records = new JSONArray();
    private long next;
    private int checked, attempts;
    StartupContinuity(UiAutomation automation, Supplier<JSONObject> snapshot) {
        this.automation = automation;
        this.snapshot = snapshot;
    }
    void sample(JSONObject before) {
        long now = SystemClock.uptimeMillis();
        if (now < next || attempts >= 36 || !before.optBoolean("startupVisible")) return;
        next = now + 280;
        attempts++;
        Bitmap shot = automation.takeScreenshot();
        if (shot == null) return;
        try {
            // An image acquired while the final frame was removed may validly
            // show the dashboard. Never classify that as a mid-setup gap.
            JSONObject after = snapshot.get();
            if (!after.optBoolean("startupVisible")) return;
            if (shot.getConfig() == Bitmap.Config.HARDWARE) {
                Bitmap software = shot.copy(Bitmap.Config.ARGB_8888, false);
                shot.recycle();
                shot = software;
            }
            if (shot == null) return;
            int width = shot.getWidth(), height = shot.getHeight(), gold = 0, dark = 0;
            // Sample inside the display, clear of native edge gesture bands.
            for (int y = height / 7; y < height / 2; y += 6)
                for (int x = width / 3; x < 2 * width / 3; x += 6) {
                    int c = shot.getPixel(x, y);
                    if (Color.red(c) > 160 && Color.green(c) > 75 &&
                            Color.red(c) > Color.blue(c) + 100) gold++;
                }
            for (int y = height / 6; y < 5 * height / 6; y += 13)
                for (int x : new int[]{width / 12, 11 * width / 12}) {
                    int c = shot.getPixel(x, y);
                    if (Color.red(c) < 40 && Color.green(c) < 50 && Color.blue(c) < 75) dark++;
                }
            checked++;
            String evidence = (now - start) + "ms " + before.optString("state") + " → "
                    + after.optString("state") + ", gold=" + gold + ", dark=" + dark;
            records.put(evidence);
            assertTrue("The Aveo emblem and both side masks must stay on the physical display. " + evidence,
                    gold > 25 && dark >= height / 14);
        } finally {
            if (shot != null) shot.recycle();
        }
    }
    void verify(File directory) throws Exception {
        JSONObject out = new JSONObject().put("attempts", attempts).put("verified", checked)
                .put("samples", records).put("realWazeTested", false);
        try (FileOutputStream stream = new FileOutputStream(new File(directory, "startup-continuity.json"))) {
            stream.write(out.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        assertTrue("Capture more than one live preparation frame. " + out, checked >= 2);
    }
}
