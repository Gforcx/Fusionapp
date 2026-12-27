package fr.roaddeck.launcher;

import android.app.Activity;
import android.app.SearchManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.media.MediaBrowserService;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.session.MediaControllerCompat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Scoped to a foreground music picker. Only the selected player's exported service
 * can supply playable identifiers. The WebView sees transient handles, never a
 * session token, account, playlist URI or content-provider address.
 */
@SuppressWarnings("deprecation")
final class PlayerLibrary {
    private final Activity host;
    private final MusicController music;
    private final AppCatalogue.Output out;
    private final Handler main=new Handler(Looper.getMainLooper());
    private static final class Entry {
        final String id;
        final boolean browsable,playable;
        Entry(MediaBrowserCompat.MediaItem item){
            id=item.getMediaId();browsable=item.isBrowsable();playable=item.isPlayable();
        }
    }
    private final Map<String,Entry> entries=new LinkedHashMap<String,Entry>(128,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,PlayerLibrary.Entry> eldest){return size()>2048;}
    };
    // Keep an explicit breadcrumb stack; paging large provider responses cannot
    // evict a parent used by the Back button. Never retain entire media objects.
    private final LinkedHashMap<String,Entry> parents=new LinkedHashMap<>();
    private final ArrayList<ComponentName> providers=new ArrayList<>();
    private MediaBrowserCompat browser;
    private String pkg="",app="",action="",query="",folder;
    private long nextHandle,connection,generation;
    private int request;
    private boolean pending;

    PlayerLibrary(Activity host,MusicController music,AppCatalogue.Output out) {
        this.host=host;this.music=music;this.out=out;
    }

    private void unsubscribe(){
        main.removeCallbacksAndMessages(null);
        String old=folder;folder=null;
        if(browser!=null && old!=null)try{browser.unsubscribe(old);}catch(RuntimeException ignored){}
    }
    private void disconnect(){
        connection++;
        MediaBrowserCompat old=browser;browser=null;
        if(old!=null)try{old.disconnect();}catch(RuntimeException ignored){}
    }
    void close(){
        generation++;pending=false;
        unsubscribe();disconnect();
        providers.clear();entries.clear();parents.clear();pkg=app=query=action="";
    }
    private boolean current(){
        return pending && !host.isFinishing() && !host.isDestroyed() && pkg.equals(music.targetPackage());
    }
    private void done(JSONArray items,String message,boolean opened,boolean playRequested){
        if(!pending)return;
        pending=false;unsubscribe();
        try {
            out.send("mediaLibrary",new JSONObject().put("request",request).put("app",app)
                    .put("items",items).put("message",message)
                    .put("opened",opened).put("playRequested",playRequested));
        }catch(JSONException ignored){}
    }
    private void message(String text){done(new JSONArray(),text,false,false);}

    /** All commands and service callbacks run on the activity's main looper. */
    void handle(JSONObject cmd){
        String op=cmd.optString("action");
        if("cancel".equals(op)||"close".equals(op)){close();return;}
        String selected=music.targetPackage();
        if(!selected.equals(pkg))close();
        pending=false;unsubscribe();
        final long ticket=++generation;
        pkg=selected;action=op;request=cmd.optInt("request");pending=true;
        query=cmd.optString("query").trim();
        if(host.isFinishing()||host.isDestroyed()){close();return;}
        if(!music.installed(pkg)||!music.isMusicPlayer(pkg)){
            message("Choisissez un lecteur installé dans l’onglet Musique.");return;
        }
        try {
            PackageManager pm=host.getPackageManager();
            app=label(pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)),80);
            if(app.isEmpty())app=pkg;
            if("open".equals(action)){open();return;}
            if("search".equals(action)){
                if(query.isEmpty()){message("Saisissez un artiste, un titre ou une playlist.");return;}
                if(query.length()>160){message("La recherche est limitée à 160 caractères.");return;}
            } else if("children".equals(action)||"play".equals(action)){
                String id=cmd.optString("id");
                Entry entry=parents.get(id);
                if(entry==null)entry=entries.get(id);
                if(entry==null||browser==null||!browser.isConnected()){
                    message("Rouvrez la bibliothèque du lecteur pour actualiser la liste.");return;
                }
                if("play".equals(action)){
                    if(!entry.playable){message("Cet élément ne peut pas être lu directement.");return;}
                    play(entry);return;
                }
                if(!entry.browsable){message("Ce dossier n’est pas accessible.");return;}
                if(parents.containsKey(id)){
                    boolean after=false;
                    for(java.util.Iterator<String> it=parents.keySet().iterator();it.hasNext();){
                        String handle=it.next();
                        if(after)it.remove();
                        else if(handle.equals(id))after=true;
                    }
                } else {
                    if(parents.size()>=256){message("Rouvrez la bibliothèque à la racine.");return;}
                    parents.put(id,entry);
                }
                subscribe(ticket,entry.id);return;
            } else if(!"root".equals(action)){message("Commande indisponible.");return;}

            if("root".equals(action))parents.clear();
            if(browser!=null && browser.isConnected()){load(ticket);return;}
            disconnect();providers.clear();entries.clear();parents.clear();
            Intent find=new Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(pkg);
            for(ResolveInfo info:pm.queryIntentServices(find,0)){
                ServiceInfo service=info.serviceInfo;
                if(service==null||!service.exported||!service.enabled||!pkg.equals(service.packageName)
                        ||(service.permission!=null&&host.checkSelfPermission(service.permission)!=PackageManager.PERMISSION_GRANTED))continue;
                providers.add(new ComponentName(pkg,service.name));
                if(providers.size()>=2)break;
            }
            connect(ticket);
        }catch(Exception e){unavailable();}
    }

    private void connect(long ticket){
        if(ticket!=generation||!pending)return;
        if(!current()){message("Le lecteur a changé. Rouvrez sa bibliothèque.");return;}
        disconnect();
        if(providers.isEmpty()){unavailable();return;}
        long attempt=connection;
        main.removeCallbacksAndMessages(null);
        main.postDelayed(()->{if(connection==attempt)connect(ticket);},3000);
        try {
            browser=new MediaBrowserCompat(host,providers.remove(0),new MediaBrowserCompat.ConnectionCallback(){
                @Override public void onConnected(){
                    if(attempt!=connection||ticket!=generation||!current())return;
                    main.removeCallbacksAndMessages(null);
                    load(ticket);
                }
                @Override public void onConnectionFailed(){
                    if(attempt==connection)connect(ticket);
                }
                @Override public void onConnectionSuspended(){
                    if(attempt!=connection)return;
                    disconnect();entries.clear();parents.clear();
                    if(pending)unavailable();
                }
            },null);
            browser.connect();
        }catch(RuntimeException e){connect(ticket);}
    }

    private void load(long ticket){
        try {
            if("search".equals(action)){
                watch(ticket);
                browser.search(query,null,new MediaBrowserCompat.SearchCallback(){
                    @Override public void onSearchResult(String q,Bundle extras,List<MediaBrowserCompat.MediaItem> items){
                        results(ticket,items);
                    }
                    @Override public void onError(String q,Bundle extras){
                        if(ticket==generation)unavailable();
                    }
                });
            } else subscribe(ticket,browser.getRoot());
        }catch(RuntimeException e){unavailable();}
    }
    private void watch(long ticket){
        main.postDelayed(()->{if(ticket==generation)unavailable();},5000);
    }
    private void subscribe(long ticket,String id){
        folder=id;
        watch(ticket);
        browser.subscribe(id,new MediaBrowserCompat.SubscriptionCallback(){
            @Override public void onChildrenLoaded(String parent,List<MediaBrowserCompat.MediaItem> items){
                results(ticket,items);
            }
            @Override public void onError(String parent){if(ticket==generation)unavailable();}
        });
    }

    private void results(long ticket,List<MediaBrowserCompat.MediaItem> items){
        if(ticket!=generation||!pending)return;
        if(!current()){message("Le lecteur a changé. Rouvrez sa bibliothèque.");return;}
        if(items==null){unavailable();return;}
        JSONArray rows=new JSONArray();
        boolean overflow=false;
        for(MediaBrowserCompat.MediaItem item:items){
            if(item==null||(!item.isBrowsable()&&!item.isPlayable()))continue;
            if(rows.length()>=250){overflow=true;break;}
            try {
                Entry entry=new Entry(item);
                if(entry.id==null||entry.id.isEmpty()||entry.id.length()>4096)continue;
                MediaDescriptionCompat d=item.getDescription();
                String title=label(d.getTitle(),180),sub=label(d.getSubtitle(),140);
                if(title.isEmpty())title=label(d.getDescription(),180);
                if(title.isEmpty())continue;
                String handle="m"+(++nextHandle);
                entries.put(handle,entry);
                rows.put(new JSONObject().put("id",handle).put("name",title).put("subtitle",sub)
                        .put("playable",entry.playable).put("browsable",entry.browsable));
            }catch(RuntimeException|JSONException ignored){}
        }
        String text=overflow?"250 premiers éléments. Ouvrez "+app+" pour voir la suite.":"";
        if(rows.length()==0){
            if("search".equals(action))text="Aucun résultat partagé. Essayez la recherche dans "+app+".";
            else text="Aucun élément partagé. Retrouvez vos playlists et suggestions dans "+app+".";
        }
        done(rows,text,false,false);
    }

    private static String label(CharSequence t,int limit){
        if(t==null)return "";
        String flat=t.toString().trim();
        if(flat.length()>limit)flat=flat.substring(0,limit);
        return flat.replaceAll("[\\p{Cntrl}\\u2028\\u2029]"," ");
    }

    private void unavailable(){
        if(!pending)return;
        if("search".equals(action))message("Recherche non partagée. Ouvrez "+app+" pour continuer.");
        else message("Retrouvez vos playlists et recommandations directement dans "+app+".");
    }
    private void play(Entry entry){
        try {
            MediaControllerCompat controller=new MediaControllerCompat(host,browser.getSessionToken());
            if(!pkg.equals(controller.getPackageName())){unavailable();return;}
            MusicController.cancelStartupResume();
            if(RadioService.instance!=null)RadioService.instance.pause();
            controller.getTransportControls().playFromMediaId(entry.id,null);
            done(new JSONArray(),"",false,true);
        }catch(Exception e){message("Lecture indisponible ici. Ouvrez "+app+".");}
    }

    /** Explicit hand-off only. No MEDIA_PLAY_FROM_SEARCH or browser fallback to an unrelated app. */
    private void open(){
        if(!current()){message("Le lecteur a changé. Rouvrez sa bibliothèque.");return;}
        MusicController.cancelStartupResume();
        if(query.length()>160){message("La recherche est limitée à 160 caractères.");return;}
        if(!query.isEmpty()){
            if(("com.spotify.music".equals(pkg)||"com.spotify.lite".equals(pkg))
                    && !query.equals(".")&&!query.equals("..")){
                Uri link=new Uri.Builder().scheme("https").authority("open.spotify.com")
                        .appendPath("search").appendPath(query).build();
                if(launch(new Intent(Intent.ACTION_VIEW,link).addCategory(Intent.CATEGORY_BROWSABLE))){
                    done(new JSONArray(),"",true,false);return;
                }
            }
            if(launch(new Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY,query))){
                done(new JSONArray(),"",true,false);return;
            }
        }
        try {
            AppCatalogue.launch(host,pkg,null);
            done(new JSONArray(),query.isEmpty()?"":"Saisissez la recherche dans "+app+".",true,false);
        }catch(Exception e){message("Impossible d’ouvrir ce lecteur.");}
    }
    private boolean launch(Intent intent){
        if(!current())return false;
        intent.setPackage(pkg);
        try {
            for(ResolveInfo info:host.getPackageManager().queryIntentActivities(intent,0)){
                ActivityInfo a=info.activityInfo;
                if(a==null||!a.exported||!a.enabled||!pkg.equals(a.packageName)
                        ||(a.permission!=null&&host.checkSelfPermission(a.permission)!=PackageManager.PERMISSION_GRANTED))continue;
                intent.setComponent(new ComponentName(pkg,a.name));
                if(host.isInMultiWindowMode()){
                    SplitScreenService.openingOnRight(host,intent);
                    host.startActivityForResult(intent,7712);
                } else host.startActivity(intent);
                return true;
            }
        }catch(RuntimeException ignored){}
        return false;
    }
}
