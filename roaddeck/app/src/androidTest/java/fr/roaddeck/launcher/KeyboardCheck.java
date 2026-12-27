package fr.roaddeck.launcher;

import static org.junit.Assert.*;

import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Isolated API 29 emulator only, called after the parent test verifies the navigation fixture. */
final class KeyboardCheck {
    private static final String APP="fr.roaddeck.launcher", MAP="com.waze", IME=APP+"/.RoadKeysService";
    private static final String HARD="show_ime_with_hard_keyboard";
    private static final BySelector FIELD=By.pkg(MAP).clazz("android.widget.EditText");
    private static BySelector key(String name){return By.pkg(APP).desc(name);}

    static void verify(UiDevice device,UiAutomation automation,Rect navigation,File evidenceDirectory) throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        JSONObject state=SplitScreenService.snapshot(context);
        assertTrue("Waze-left pair established",state.optBoolean("active")&&!state.optBoolean("startupPending"));
        automation.setServiceInfo(automation.getServiceInfo());
        assertNotNull("Test map editor",device.wait(Until.findObject(FIELD),5000));
        assertFalse("Map editor must not autofocus",device.findObject(FIELD).isFocused());
        String previous=device.executeShellCommand("settings get secure default_input_method").trim();
        assertTrue("Must be able to restore original keyboard",previous.matches("[A-Za-z0-9._]+/[A-Za-z0-9._]+"));
        String show=device.executeShellCommand("settings get secure "+HARD).trim();
        assertTrue(show.matches("null|0|1"));
        boolean enabled=enabled(device);
        try {
            device.executeShellCommand("settings put secure "+HARD+" 1");
            if(!enabled)device.executeShellCommand("ime enable "+IME);
            assertTrue("Test IME enabled",enabled(device));
            device.executeShellCommand("ime set "+IME);
            assertEquals(IME,device.executeShellCommand("settings get secure default_input_method").trim());
            SystemClock.sleep(500);
            String size=find(device,By.pkg(MAP).textContains("px · fenêtre redimensionnée")).getText();
            open(device,automation,navigation);
            for(String letter:new String[]{"a","v","e","o"})tap(device,automation,key(letter),navigation,false);
            assertTrue("IME entered text in the independent map",device.wait(Until.hasObject(By.pkg(MAP).clazz("android.widget.EditText").text("aveo")),6000));
            assertEquals("No map content resize",size,find(device,By.pkg(MAP).textContains("px · fenêtre redimensionnée")).getText());
            assertMap(automation,navigation);
            assertTrue(device.takeScreenshot(new File(evidenceDirectory,"keyboard-right.png")));
            tap(device,automation,key("Rechercher"),navigation,false);
            assertTrue("Search action delivered",device.wait(Until.hasObject(By.pkg(MAP).clazz("android.widget.TextView").text("Recherche · aveo")),6000));
            dismissed(device,automation,navigation);
            open(device,automation,navigation);
            assertTrue("Android Back",device.pressKeyCode(KeyEvent.KEYCODE_BACK));
            dismissed(device,automation,navigation);
            assertTrue(device.takeScreenshot(new File(evidenceDirectory,"keyboard-return.png")));
            JSONObject proof=new JSONObject().put("fixture",true).put("realWaze",false)
                    .put("map",navigation.flattenToString()).put("mapContent",size)
                    .put("entered","aveo").put("searchAndBackDismissed",true);
            try(FileOutputStream file=new FileOutputStream(new File(evidenceDirectory,"keyboard-right.json"))){
                file.write(proof.toString(2).getBytes(StandardCharsets.UTF_8));
            }
        } catch(Exception|AssertionError failure){
            device.takeScreenshot(new File(evidenceDirectory,"keyboard-failed.png"));
            device.dumpWindowHierarchy(new File(evidenceDirectory,"keyboard-failed.xml"));
            throw failure;
        } finally {
            device.executeShellCommand("ime set "+previous);
            if(!enabled)device.executeShellCommand("ime disable "+IME);
            device.executeShellCommand("null".equals(show)?"settings delete secure "+HARD:"settings put secure "+HARD+" "+show);
            assertEquals(previous,device.executeShellCommand("settings get secure default_input_method").trim());
            assertEquals(enabled,enabled(device));
            assertEquals(show,device.executeShellCommand("settings get secure "+HARD).trim());
        }
    }

    private static boolean enabled(UiDevice device) throws Exception {
        ComponentName ime=ComponentName.unflattenFromString(IME);
        for(String row:device.executeShellCommand("ime list -s").split("\n"))
            if(ime.equals(ComponentName.unflattenFromString(row.trim())))return true;
        return false;
    }
    private static UiObject2 find(UiDevice device,BySelector selector){
        UiObject2 item=device.wait(Until.findObject(selector),6000);
        assertNotNull("Missing "+selector,item);
        return item;
    }
    private static void open(UiDevice d,UiAutomation automation,Rect map){
        tap(d,automation,FIELD,map,true);
        if(!d.wait(Until.hasObject(key("Rechercher")),4500))tap(d,automation,FIELD,map,true);
        find(d,key("Rechercher"));
        SystemClock.sleep(350);
        assertMap(automation,map);
    }
    private static void tap(UiDevice device,UiAutomation automation,BySelector selector,Rect map,boolean field){
        Rect button=find(device,selector).getVisibleBounds();
        assertFalse(button.isEmpty());
        if(field)assertTrue(map.contains(button));
        else assertTrue("Key must be right of map: "+selector+" "+button,button.left>=map.right-2);
        // API 29 caches can otherwise block the event thread on this process's IME.
        automation.setServiceInfo(automation.getServiceInfo());
        assertTrue(device.click(button.centerX(),button.centerY()));
    }
    private static void dismissed(UiDevice d,UiAutomation automation,Rect map){
        assertTrue("Keyboard hidden",d.wait(Until.gone(key("Rechercher")),6500));
        SystemClock.sleep(400);
        assertMap(automation,map);
        assertEquals("aveo",find(d,FIELD).getText());
    }
    private static void assertMap(UiAutomation automation,Rect expected){
        // The text cursor drag handle is also a TYPE_APPLICATION window owned
        // by the navigation fixture. Compare the largest window, as for the
        // other tests of the split geometry. Keep exact equality.
        Rect best=null;
        for(AccessibilityWindowInfo window:automation.getWindows()){
            AccessibilityNodeInfo root=null;
            try {
                if(window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION)continue;
                root=window.getRoot();
                if(root==null || !MAP.equals(String.valueOf(root.getPackageName())))continue;
                Rect bounds=new Rect();window.getBoundsInScreen(bounds);
                if(!bounds.isEmpty()&&(best==null||bounds.width()*bounds.height()>best.width()*best.height()))
                    best=bounds;
            } finally {if(root!=null)root.recycle();window.recycle();}
        }
        assertNotNull("Missing navigation window",best);
        assertEquals("Map window unchanged",expected,best);
    }
}
