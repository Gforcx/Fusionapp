package fr.roaddeck.launcher;

import static org.junit.Assert.*;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.webkit.WebView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.uiautomator.Configurator;
import androidx.test.uiautomator.UiDevice;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Late Android binding, not a simulated callback. The component remains enabled
 * while UiAutomation temporarily suppresses services on a disposable emulator.
 */
@RunWith(AndroidJUnit4.class)
public final class SplitServiceReconnectTest {
    private static final int RUN_SERVICES = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES;
    private Instrumentation instrumentation;
    private Context context;
    private UiAutomation automation;
    private long waitingMs;

    @Test public void delayedBindingStartsHomeAndRebindRestoresExistingPair() throws Exception {
        // Reuse the same testOnly/metadata checks and real first-use tutorial setup.
        new SplitScreenAndroid10Test().prepare();
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        assertTrue("Fixture harness enabled the component", grantStored());
        try {
            suppressBinding();
            Intent home = new Intent(context, MainActivity.class).setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            instrumentation.runOnMainSync(() -> context.startActivity(home));
            await("explicit HOME visible", 20000, () -> current(MainActivity.class) != null);
            MainActivity main = current(MainActivity.class);
            assertNotNull(main);
            assertTrue(main.getIntent().hasCategory(Intent.CATEGORY_HOME));
            long start = SystemClock.uptimeMillis();
            while (SystemClock.uptimeMillis() - start < 7000) {
                assertTrue("A real grant must survive the delay", grantStored());
                assertTrue("No automatic split before the Android binding", waiting());
                SystemClock.sleep(200);
            }
            await("usable two-pane cockpit, without a blocking curtain", 20000,
                    () -> visibleCockpit(main));
            waitingMs = SystemClock.uptimeMillis() - start;
            assertTrue(waitingMs > 6000);
            assertTrue(waiting());
            assertNull("Navigation cannot have launched during the delay", window("com.waze"));
            capture("service-waiting", -1);
            // No second HOME, focus change, user tap, JavaScript action or begin() call.
            connect();
            await("automatic split after late bind", 70000, this::readyPair);
            assertTrue("Animation release requires a stable pair",
                    state().optLong("lastStartupStableMs") >= 450);
            SidePanelActivity panel = current(SidePanelActivity.class);
            assertNotNull(panel);
            int task = taskId(panel);
            Rect navigation = window("com.waze");
            Rect right = window(context.getPackageName());
            assertPair(navigation, right);
            capture("service-connected", task);

            suppressBinding();
            assertTrue("Still authorized while the actual service is unbound", waiting());
            assertFalse("No stale masks after disconnect", state().optBoolean("barMaskVisible"));
            assertFalse("No stale frame after disconnect", state().optBoolean("frameVisible"));
            assertSame("Do not recreate the native panel on disconnect", panel, current(SidePanelActivity.class));
            connect();
            await("reattach to existing windows without opening an app", 20000, this::readyPair);
            assertSame("Reconnection must preserve the rendered activity", panel, current(SidePanelActivity.class));
            assertEquals(task, taskId(panel));
            Rect sameNavigation = window("com.waze");
            Rect sameRight = window(context.getPackageName());
            assertPair(sameNavigation, sameRight);
            assertEquals("Waze was not resized on rebind", navigation, sameNavigation);
            assertEquals("Right pane stays in place", right, sameRight);
            capture("service-reconnected", task);

            // Close via Android Back on our focused panel, exactly as with the car button.
            AtomicBoolean hasFocus = new AtomicBoolean();
            instrumentation.runOnMainSync(() -> hasFocus.set(panel.hasWindowFocus()));
            if (!hasFocus.get()) {
                // A native tap in the panel's non-interactive header gives it focus.
                assertTrue(UiDevice.getInstance(instrumentation).click(right.left + 35, right.top + 55));
                await("right pane focused", 5000, () -> {
                    instrumentation.runOnMainSync(() -> hasFocus.set(panel.hasWindowFocus()));
                    return hasFocus.get();
                });
            }
            assertTrue(UiDevice.getInstance(instrumentation).pressKeyCode(android.view.KeyEvent.KEYCODE_BACK));
            await("clean return to fullscreen fixture", 25000, () -> {
                if (!"IDLE".equals(state().optString("state"))) return false;
                Rect box = window("com.waze");
                return box != null && box.width() >= UiDevice.getInstance(instrumentation).getDisplayWidth() * .90;
            });
        } catch (AssertionError | RuntimeException error) {
            try { capture("service-reconnect-failure", -1); } catch (Exception ignored) { }
            throw error;
        } finally {
            configure(RUN_SERVICES);
        }
    }

    private void configure(int flags) {
        Configurator.getInstance().setUiAutomationFlags(flags);
        automation = instrumentation.getUiAutomation(flags);
        assertNotNull("UiAutomation connected", automation);
        AccessibilityServiceInfo info = automation.getServiceInfo();
        assertNotNull(info);
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        automation.setServiceInfo(info);
    }

    private void suppressBinding() {
        configure(0);
        await("Android unbound the enabled service", 15000, this::waiting);
    }

    private void connect() {
        configure(RUN_SERVICES);
        await("Android reconnected the original service", 20000, SplitScreenService::isConnected);
        assertTrue(grantStored());
    }

    private boolean grantStored() {
        String list = Settings.Secure.getString(context.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        ComponentName wanted = new ComponentName(context, SplitScreenService.class);
        if (list != null) for (String item : list.split(":"))
            if (wanted.equals(ComponentName.unflattenFromString(item))) return true;
        return false;
    }

    private JSONObject state() { return SplitScreenService.snapshot(context); }

    private boolean waiting() {
        JSONObject s = state();
        return grantStored() && s.optBoolean("accessibilityGranted") && s.optBoolean("waitingForService")
                && !s.optBoolean("serviceConnected") && !s.optBoolean("requested")
                && !s.optBoolean("startupPending") && !s.optBoolean("active");
    }

    private boolean readyPair() {
        JSONObject s = state();
        assertNotEquals("Split failed: " + s, "FAILED", s.optString("state"));
        return s.optBoolean("active") && s.optBoolean("panelReady") && s.optBoolean("frameVisible")
                && s.optBoolean("barMaskVisible") && !s.optBoolean("startupPending")
                && !s.optBoolean("requested") && !s.optBoolean("waitingForService");
    }

    private int taskId(Activity activity) {
        int[] id = {-1};
        instrumentation.runOnMainSync(() -> id[0] = activity.getTaskId());
        return id[0];
    }

    private <T extends Activity> T current(Class<T> type) {
        AtomicReference<T> found = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            for (Stage stage : new Stage[]{Stage.RESUMED, Stage.STARTED, Stage.PAUSED}) {
                for (Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage)) {
                    if (a.getClass() == type && !a.isFinishing() && !a.isDestroyed()) found.set(type.cast(a));
                }
                if (found.get() != null) break;
            }
        });
        return found.get();
    }

    private <T extends View> T find(View root, Class<T> type) {
        if (type.isInstance(root) && root.isShown()) return type.cast(root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                T child = find(group.getChildAt(i), type);
                if (child != null) return child;
            }
        }
        return null;
    }

    private boolean visibleCockpit(MainActivity activity) {
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean valid = new AtomicBoolean();
        activity.runOnUiThread(() -> {
            View decor = activity.getWindow().getDecorView();
            WebView web = find(decor, WebView.class);
            if (!activity.hasWindowFocus() || web == null || find(decor, StartupLoadingView.class) != null) {
                done.countDown();
                return;
            }
            String probe = "(function(){var f=document.getElementById('cockpitPanel'),"
                    + "n=document.getElementById('launchWaze');if(!f||!n||!f.contentDocument)return false;"
                    + "var p=f.getBoundingClientRect(), l=n.getBoundingClientRect();"
                    + "var b=f.contentDocument.getElementById('settings');if(!b)return false;"
                    + "var r=b.getBoundingClientRect(), h=f.contentDocument.elementFromPoint("
                    + "r.left+r.width/2,r.top+r.height/2);"
                    + "return p.left>innerWidth*.3&&p.width>innerWidth*.3&&l.width>0&&l.right<=p.left"
                    + "&&r.width>0&&!!h&&b.contains(h)&&document.elementFromPoint("
                    + "p.left+r.left+r.width/2,p.top+r.top+r.height/2)===f;})()";
            web.evaluateJavascript(probe, result -> {valid.set("true".equals(result));done.countDown();});
        });
        try { return done.await(2, TimeUnit.SECONDS) && valid.get(); }
        catch (InterruptedException error) { Thread.currentThread().interrupt();throw new AssertionError(error); }
    }

    private Rect window(String packageName) {
        Rect result = null;
        for (AccessibilityWindowInfo w : automation.getWindows()) {
            AccessibilityNodeInfo root = null;
            try {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                root = w.getRoot();
                if (root == null || !packageName.contentEquals(String.valueOf(root.getPackageName()))) continue;
                Rect bounds = new Rect();w.getBoundsInScreen(bounds);
                if (!bounds.isEmpty() && (result == null || result.width() < bounds.width())) result = bounds;
            } finally {
                if (root != null) root.recycle();
                w.recycle();
            }
        }
        return result;
    }

    private void assertPair(Rect navigation, Rect panel) {
        assertNotNull(navigation);
        assertNotNull(panel);
        int width = UiDevice.getInstance(instrumentation).getDisplayWidth();
        assertTrue(navigation.centerX() < panel.centerX() && navigation.right <= panel.left + 2);
        assertTrue(navigation.width() < width * .85 && navigation.width() > width * .15 && panel.width() > width * .15);
    }

    private void capture(String name, int task) throws Exception {
        File dir = context.getExternalFilesDir(null);
        assertNotNull(dir);
        assertTrue(dir.isDirectory() || dir.mkdirs());
        JSONObject record = state().put("fixture", true).put("realWazeTested", false)
                .put("explicitHomeIntent", true).put("physicalBootTested", false)
                .put("storedGrant", grantStored()).put("delayedBindingMs", waitingMs).put("panelTaskId", task);
        try (FileOutputStream stream = new FileOutputStream(new File(dir, name + ".json"))) {
            stream.write(record.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        Bitmap image = automation.takeScreenshot();
        assertNotNull(image);
        try (FileOutputStream stream = new FileOutputStream(new File(dir, name + ".png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } finally {image.recycle();}
    }

    private void await(String stage, long timeoutMs, BooleanSupplier condition) {
        long end = SystemClock.uptimeMillis() + timeoutMs;
        do {
            if (condition.getAsBoolean()) return;
            SystemClock.sleep(120);
        } while (SystemClock.uptimeMillis() < end);
        fail(stage + " timed out: " + state());
    }
}
