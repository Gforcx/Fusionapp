package fr.roaddeck.launcher;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.NetworkCapabilities;
import android.view.View;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Synthetic samples for the visual scale only. Live network readings are never overwritten. */
@RunWith(AndroidJUnit4.class)
public final class NetworkSignalRenderingTest {
    private static final int BACKGROUND = 0xff0c1020;

    @Test public void measurementsDistinguishMissingWeakAndUnvalidatedSignals() {
        for (int missing : new int[]{NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED, -127, 0, 100}) {
            NetworkSignal s = NetworkSignal.wifi(missing, true);
            assertEquals(NetworkSignal.UNKNOWN, s.level);
            assertFalse(s.label.contains("dBm"));
        }
        NetworkSignal good = NetworkSignal.wifi(-54, true);
        assertTrue(good.level > NetworkSignal.wifi(-86, true).level);
        assertTrue(good.label.contains("54 dBm"));
        NetworkSignal limited = NetworkSignal.wifi(-54, false);
        assertEquals("Signal strength is distinct from Internet validation", good.level, limited.level);
        assertFalse(limited.validated);
        assertTrue(limited.label.contains("Internet non confirmé"));
        assertEquals(0, NetworkSignal.mobile(0, true).level);
        assertEquals(75, NetworkSignal.mobile(3, true).level);
        assertEquals(100, NetworkSignal.mobile(4, true).level);
        assertEquals(NetworkSignal.UNKNOWN, NetworkSignal.mobile(5, true).level);
        assertEquals(NetworkSignal.UNKNOWN, NetworkSignal.mobile(-1, true).level);
        assertEquals(NetworkSignal.UNKNOWN, NetworkSignal.offline().level);
        assertEquals("Hors ligne", NetworkSignal.offline().label);
        assertNotEquals(NetworkSignal.offline().type, NetworkSignal.unavailable().type);
    }

    @Test public void fullWidthGaugeIsPassiveOpaqueAndClearsAfterNetworkLoss() throws Throwable {
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Context context = test.getTargetContext();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        test.runOnMainSync(() -> {
            try {
                NetworkSignal[] samples = {NetworkSignal.wifi(-59, true), NetworkSignal.mobile(3, true),
                        NetworkSignal.mobile(1, true), NetworkSignal.offline(),
                        NetworkSignal.wifi(-127, true), NetworkSignal.wifi(-73, false)};
                float d = context.getResources().getDisplayMetrics().density;
                int width = Math.round(960 * d), height = Math.round(24 * d);
                NetworkSignalView view = new NetworkSignalView(context);
                view.setBackgroundColor(BACKGROUND);
                view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                view.layout(0, 0, width, height);
                assertFalse("The visual adds no touch listener", view.isClickable());
                assertFalse("The signal must not take keyboard focus", view.isFocusable());
                Bitmap output = Bitmap.createBitmap(width, height * samples.length, Bitmap.Config.ARGB_8888);
                try {
                    Canvas canvas = new Canvas(output);
                    for (int i = 0; i < samples.length; i++) {
                        NetworkSignal sample = samples[i];
                        view.show(sample);
                        canvas.save();
                        canvas.translate(0, i * height);
                        canvas.clipRect(0, 0, width, height);
                        view.draw(canvas);
                        canvas.restore();
                        int label = 0, track = 0, filled = 0;
                        int yTrack = height - Math.round(3 * d);
                        for (int y = 0; y < height; y++) {
                            for (int x = 0; x < width; x++) {
                                int pixel = output.getPixel(x, i * height + y);
                                if (Color.alpha(pixel) != 255) fail("Transparent pixel in top mask");
                                if (y < height - 6 * d && pixel != BACKGROUND) {
                                    label++;
                                    assertTrue("Header outside its safe center",
                                            Math.abs(x - width / 2) <= 140 * d);
                                }
                                if (y == yTrack) {
                                    if (pixel != BACKGROUND) track++;
                                    if (Color.red(pixel) > 90 || Color.green(pixel) > 100) filled++;
                                }
                            }
                        }
                        assertTrue("The network label must be visible", label > 30);
                        assertTrue("The track runs across the entire strip", track >= width * .97);
                        if (sample.level < 0) assertEquals("No invented level", 0, filled);
                        else assertEquals("Measured fill fraction", sample.level / 100f,
                                filled / (float) track, .02f);
                    }
                    File dir = context.getExternalFilesDir(null);
                    assertNotNull(dir);
                    assertTrue(dir.isDirectory() || dir.mkdirs());
                    try (FileOutputStream stream = new FileOutputStream(new File(dir, "bitmap-signal-strips.png"))) {
                        assertTrue(output.compress(Bitmap.CompressFormat.PNG, 100, stream));
                    }
                } finally { output.recycle(); }
            } catch (Throwable problem) { failure.set(problem); }
        });
        if (failure.get() != null) throw failure.get();
    }
}
