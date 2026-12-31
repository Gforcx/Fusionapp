package fr.roaddeck.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.UserManager;
import android.provider.Settings;
import org.json.JSONObject;

/** Status is read from Android at each check. Local history only explains a
 * transition, it can never grant access or stand in for the system state. */
public final class BootSupport extends BroadcastReceiver {
    static boolean unlocked(Context context){
        UserManager users=context.getSystemService(UserManager.class);
        return users!=null && users.isUserUnlocked();
    }
    private static SharedPreferences memory(Context c){
        return c.getSharedPreferences("roaddeck-start",Context.MODE_PRIVATE);
    }
    @Override public void onReceive(Context context,Intent intent) {
        String action=intent==null?null:intent.getAction();
        if(!(Intent.ACTION_BOOT_COMPLETED.equals(action)||Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)))return;
        if(!unlocked(context))return;
        // Never start an activity, start playback or re-enable a disabled service.
        // Notification listeners have an explicit, permission-checked rebind API.
        MusicController controller=new MusicController(context,new Config(context));
        boolean split=SplitScreenService.isConnected()||SplitScreenService.accessibilityEnabled(context);
        boolean music=controller.authorized();
        memory(context).edit().putBoolean("startSplit",split).putBoolean("startMusic",music)
                .putBoolean("update",Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))
                .putLong("observed",System.currentTimeMillis()).apply();
        if(music)controller.reconnectIfGranted();
    }
    static void seen(Context c,boolean split,boolean music) {
        SharedPreferences p=memory(c);
        boolean newSplit=split&&!p.getBoolean("split",false),newMusic=music&&!p.getBoolean("music",false);
        if(newSplit||newMusic){
            SharedPreferences.Editor e=p.edit();
            if(newSplit)e.putBoolean("split",true);
            if(newMusic)e.putBoolean("music",true);
            e.apply();
        }
    }
    static boolean wasGranted(Context context){
        return memory(context).getBoolean("split",false);
    }
    static boolean unrestricted(Context c){
        try {
            PowerManager power=c.getSystemService(PowerManager.class);
            return power!=null&&power.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch(RuntimeException ignored){return false;}
    }
    static boolean restricted(Context c){
        try {
            ActivityManager am=c.getSystemService(ActivityManager.class);
            return Build.VERSION.SDK_INT>=28&&am!=null&&am.isBackgroundRestricted();
        }catch(RuntimeException ignored){return false;}
    }
    static boolean home(Context c){
        try{
            ResolveInfo info=c.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME),android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            return info!=null&&info.activityInfo!=null&&c.getPackageName().equals(info.activityInfo.packageName);
        }catch(RuntimeException ignored){return false;}
    }
    static JSONObject status(Context c,MusicController music){
        JSONObject out=new JSONObject();
        boolean split=SplitScreenService.isConnected(),enabled=split||SplitScreenService.accessibilityEnabled(c);
        boolean listening=MediaAccessService.connected,media=music.authorized();
        seen(c,enabled,media);
        SharedPreferences p=memory(c);
        try{
            out.put("split",enabled).put("connected",split).put("music",media).put("listening",listening)
                .put("hadSplit",p.getBoolean("split",false)).put("hadMusic",p.getBoolean("music",false))
                .put("home",home(c)).put("unrestricted",unrestricted(c)).put("restricted",restricted(c));
            if(p.contains("observed"))out.put("observed",p.getLong("observed",0)).put("update",p.getBoolean("update",false))
                    .put("startSplit",p.getBoolean("startSplit",false)).put("startMusic",p.getBoolean("startMusic",false));
        }catch(org.json.JSONException ignored){}
        return out;
    }
    static boolean openPowerSettings(Activity activity) {
        Uri pkg=Uri.fromParts("package",activity.getPackageName(),null);
        // Only called from a deliberate press in Settings. Android supplies the confirmation.
        if(!unrestricted(activity)&&!restricted(activity)){
            try{activity.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,pkg));return true;}
            catch(RuntimeException absent){}
            try{activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));return true;}
            catch(RuntimeException absent){}
        }
        try{activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,pkg));return true;}
        catch(RuntimeException absent){return false;}
    }
}
