package fr.roaddeck.launcher;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/** Enumerates launchable Android activities on demand. Only local, exported launcher entries can be started. */
final class AppCatalogue {
    interface Output { void send(String type, Object payload); }
    private final AtomicInteger generation = new AtomicInteger();
    void cancel() { generation.incrementAndGet(); }

    void request(Context owner, ExecutorService executor, int request, Output output) {
        final Context context=owner.getApplicationContext();
        final int run=generation.incrementAndGet();
        executor.execute(()->{
            try {
                PackageManager pm=context.getPackageManager();
                ArrayList<Entry> entries=new ArrayList<>();
                Set<String> seen=new HashSet<>();
                for(ResolveInfo info:pm.queryIntentActivities(launcher(),0)){
                    ActivityInfo a=info.activityInfo;
                    if(!visible(context,a))continue;
                    String key=new ComponentName(a.packageName,a.name).flattenToString();
                    if(!seen.add(key))continue;
                    String name=a.packageName;
                    try { CharSequence label=info.loadLabel(pm);if(label!=null&&!label.toString().trim().isEmpty())name=label.toString().trim(); }
                    catch(RuntimeException ignored){}
                    entries.add(new Entry(info,key,name));
                }
                Collator collator=Collator.getInstance(Locale.getDefault());
                entries.sort((a,b)->collator.compare(a.name,b.name));
                int cursor=0;
                do {
                    boolean first=cursor==0;
                    JSONArray items=new JSONArray();
                    while(cursor<entries.size() && items.length()<8){
                        if(run!=generation.get() || Thread.currentThread().isInterrupted())return;
                        Entry e=entries.get(cursor++);
                        String artwork="";
                        try { artwork=icon(e.info.loadIcon(pm)); }
                        catch(RuntimeException ignored){}
                        if(artwork.isEmpty())try { artwork=icon(pm.getDefaultActivityIcon()); }catch(RuntimeException ignored){}
                        items.put(new JSONObject().put("package",e.info.activityInfo.packageName)
                                .put("component",e.key).put("name",e.name).put("icon",artwork));
                    }
                    if(run!=generation.get())return;
                    output.send("appDrawer",new JSONObject().put("request",request).put("items",items)
                            .put("reset",first).put("done",cursor>=entries.size()));
                } while(cursor<entries.size());
            } catch(Exception error){
                if(run==generation.get())try{
                    output.send("appDrawer",new JSONObject().put("request",request).put("reset",true)
                            .put("items",new JSONArray()).put("done",true).put("error","Liste indisponible. Réessayez."));
                }catch(Exception ignored){}
            }
        });
    }

    private static Intent launcher(){return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);}
    private static boolean visible(Context context,ActivityInfo a){
        return a!=null && a.exported && a.enabled && a.applicationInfo.enabled
                && !context.getPackageName().equals(a.packageName)
                && (a.permission==null || context.checkSelfPermission(a.permission)==PackageManager.PERMISSION_GRANTED);
    }
    private static String icon(Drawable drawable){
        if(drawable==null)return "";
        Bitmap bitmap=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888);
        try {
            Drawable d=drawable.mutate();
            int w=Math.max(1,d.getIntrinsicWidth()),h=Math.max(1,d.getIntrinsicHeight());
            float scale=96f/Math.max(w,h);
            int dx=(96-Math.round(w*scale))/2,dy=(96-Math.round(h*scale))/2;
            d.setBounds(dx,dy,96-dx,96-dy);
            d.draw(new Canvas(bitmap));
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,bytes))return "";
            return "data:image/png;base64,"+Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP);
        } finally { bitmap.recycle(); }
    }
    private static final class Entry {
        final ResolveInfo info;
        final String key,name;
        Entry(ResolveInfo i,String k,String n){info=i;key=k;name=n;}
    }

    static void launch(Activity host,String pkg,String selected) throws Exception {
        if(pkg==null || !pkg.matches("[A-Za-z0-9_.]{1,200}") || "com.waze".equals(pkg)
                || host.getPackageName().equals(pkg))throw new Exception("Choisissez une autre application.");
        PackageManager pm=host.getPackageManager();
        ComponentName match=null;
        Intent original=pm.getLaunchIntentForPackage(pkg);
        for(ResolveInfo info:pm.queryIntentActivities(launcher().setPackage(pkg),0)){
            ActivityInfo a=info.activityInfo;
            if(!visible(host,a) || !pkg.equals(a.packageName))continue;
            ComponentName name=new ComponentName(pkg,a.name);
            if(selected!=null&&!selected.isEmpty()){
                if(selected.equals(name.flattenToString())){match=name;break;}
            } else {
                if(match==null)match=name;
                if(original!=null && name.equals(original.getComponent())){match=name;break;}
            }
        }
        if(match==null)throw new Exception("Application indisponible. Vérifiez le lecteur dans Réglages → Musique.");
        // Start from the right-hand Activity, without PackageManager's NEW_TASK
        // or LAUNCH_ADJACENT: the adjacent pane is precisely the Waze map.
        Intent local=launcher().setComponent(match);
        if(!host.isInMultiWindowMode())local.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if(host.isInMultiWindowMode()){
            // Keep the caller as the explicit return destination. Do not copy
            // the launcher's NEW_TASK or request an adjacent task (the map).
            // No content is requested from or read out of the selected app.
            SplitScreenService.openingOnRight(host,local);
            host.startActivityForResult(local,7712);
        } else host.startActivity(local);
    }
}
