package fr.roaddeck.launcher;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

/** Foreground dashboard only. Exact fixes and motion never leave this callback.
 * Only rounded road-data boxes go to the server. No location history or audio. */
final class SpeedMonitor implements LocationListener {
    private static final String API="https://overpass.private.coffee/api/interpreter";
    private static final ExecutorService NETWORK=Executors.newSingleThreadExecutor();
    private static final int TIMEOUT=2500;
    private final Activity host;
    private final LocationManager gps;
    private final AppCatalogue.Output out;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private final ArrayList<Area> areas=new ArrayList<>();
    private boolean running,loading,wasAbove;
    private int previousLimit;
    private long previousAt;
    private volatile int generation;
    private final Runnable stale=()->reset("En attente du GPS");

    SpeedMonitor(Activity host,AppCatalogue.Output out){
        this.host=host;
        this.out=out;
        gps=host.getSystemService(LocationManager.class);
        prefs=host.getSharedPreferences("roaddeck",Context.MODE_PRIVATE);
    }
    private boolean allowed(){
        return prefs.getBoolean("speedWarnings",false)
                && host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
    }
    void start(){
        if(running){if(!allowed())stop();return;}
        if(!allowed()||gps==null||host.isFinishing()||host.isDestroyed())return;
        try{
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER,900L,0f,this,Looper.getMainLooper());
            running=true;
            reset("En attente du GPS");
        }catch(RuntimeException refused){reset("GPS indisponible");}
    }
    void stop(){
        if(!running)return;
        running=false;
        generation++;
        loading=false;
        areas.clear();
        try{gps.removeUpdates(this);}catch(RuntimeException ignored){}
        reset("");
    }
    private void reset(String message){
        main.removeCallbacks(stale);
        wasAbove=false;previousLimit=0;previousAt=0;
        emit(false,0,0,message);
    }
    private void emit(boolean over,int limit,int speed,String status){
        try{
            out.send("speed",new JSONObject().put("over",over).put("limit",limit)
                    .put("speed",speed).put("status",status));
        }catch(org.json.JSONException ignored){}
    }
    @Override public void onProviderDisabled(String provider){if(running)reset("GPS désactivé");}
    @Override public void onProviderEnabled(String provider){}
    @Override public void onStatusChanged(String provider,int status,Bundle extras){
        if(running && status!=android.location.LocationProvider.AVAILABLE)reset("GPS indisponible");
    }
    @Override public void onLocationChanged(Location fix){
        if(!running)return;
        if(!allowed()||host.isFinishing()||host.isDestroyed()){stop();return;}
        if(host.getWindow().getDecorView().getWindowVisibility()!=android.view.View.VISIBLE){
            reset("");return;
        }
        long at=fix.getElapsedRealtimeNanos()/1000000,now=SystemClock.elapsedRealtime();
        if(!LocationManager.GPS_PROVIDER.equals(fix.getProvider())||fix.isFromMockProvider()
                ||!fix.hasSpeed()||!fix.hasAccuracy()||!fix.hasSpeedAccuracy()||!fix.hasBearing()
                ||!fix.hasBearingAccuracy()||!(fix.getSpeed()>=1.8f&&fix.getSpeed()<80f)
                ||!(Math.abs(fix.getLatitude())<79.9&&Math.abs(fix.getLongitude())<179.9)
                ||!RoadLimit.reliable(now-at,fix.getAccuracy(),fix.getSpeedAccuracyMetersPerSecond(),
                        fix.getBearingAccuracyDegrees())){
            reset("Mesure GPS insuffisante");return;
        }
        main.removeCallbacks(stale);
        main.postDelayed(stale,Math.max(1,TIMEOUT-(now-at)));
        double lat=fix.getLatitude(),lon=fix.getLongitude();
        Area nearest=null;
        double distance=Double.MAX_VALUE;
        for(int i=areas.size()-1;i>=0;i--){
            Area area=areas.get(i);
            if(now-area.created>900000){areas.remove(i);continue;}
            double d=area.offset(lat,lon);
            if(d<distance){nearest=area;distance=d;}
        }
        // Prefetch only near a box edge. Adjacent boxes overlap by about 2 km in France.
        if(distance>.72&&!loading)request(new Area(lat,lon));
        int limit=distance<.92?RoadLimit.match(nearest.roads,lat,lon,fix.getBearing(),fix.getAccuracy()):0;
        boolean above=RoadLimit.over(fix.getSpeed(),fix.getSpeedAccuracyMetersPerSecond(),limit);
        boolean over=above&&wasAbove&&limit==previousLimit&&at>previousAt&&at-previousAt<=TIMEOUT;
        wasAbove=above;previousLimit=limit;previousAt=at;
        emit(over,limit,Math.round(fix.getSpeed()*3.6f),limit>0?"Limite OSM":loading?"Lecture des routes…":"Limite inconnue");
    }

    private static final class Area {
        final double lat,lon;
        final ArrayList<RoadLimit.Way> roads=new ArrayList<>();
        long created;
        Area(double latitude,double longitude){
            lat=Math.rint(latitude*50)/50;
            lon=Math.rint(longitude*40)/40;
        }
        double offset(double latitude,double longitude){
            return Math.max(Math.abs(latitude-lat)/.018,Math.abs(longitude-lon)/.026);
        }
        String query(){
            String bbox=String.format(Locale.ROOT,"%.3f,%.3f,%.3f,%.3f",lat-.018,lon-.026,lat+.018,lon+.026);
            // Retain roads lacking maxspeed too. They rule out parallel or intersecting candidates.
            return "[out:json][timeout:10];way[highway~\"^(motorway|trunk|primary|secondary|tertiary|"
                +"motorway_link|trunk_link|primary_link|secondary_link|tertiary_link|unclassified|road|"
                +"residential|service|living_street|busway|track|construction)$\"]("+bbox+");out geom qt;";
        }
        void parse(JSONObject doc) throws Exception {
            if(doc.has("remark"))throw new IOException();
            long age=System.currentTimeMillis()-Instant.parse(doc.getJSONObject("osm3s")
                    .getString("timestamp_osm_base")).toEpochMilli();
            if(age < -600000 || age>86400000)throw new IOException();
            JSONArray rows=doc.getJSONArray("elements");
            int count=0;
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);
                JSONObject tags=row.getJSONObject("tags");
                HashMap<String,String> values=new HashMap<>();
                for(Iterator<String> it=tags.keys();it.hasNext();){
                    String k=it.next();values.put(k,tags.getString(k));
                }
                JSONArray points=row.getJSONArray("geometry");
                count+=points.length();
                if(count>40000||points.length()<2)throw new IOException();
                double[] coords=new double[points.length()*2];
                for(int j=0;j<points.length();j++){
                    JSONObject pt=points.getJSONObject(j);
                    coords[j*2]=pt.getDouble("lat");coords[j*2+1]=pt.getDouble("lon");
                    if(!(Math.abs(coords[j*2])<=90 && Math.abs(coords[j*2+1])<=180))throw new IOException();
                }
                roads.add(new RoadLimit.Way(coords,values));
            }
            created=SystemClock.elapsedRealtime();
        }
    }

    // Only the daily budget and throttle times survive an activity change. No box IDs.
    private void request(Area area){
        long now=System.currentTimeMillis(),day=now/86400000L;
        int n=prefs.getLong("osmDay",-1)==day?prefs.getInt("osmBudget",0):0;
        if(n>=144||prefs.getLong("osmNext",0)>now)return;
        prefs.edit().putLong("osmNext",now+30000).putLong("osmDay",day).putInt("osmBudget",n+1).apply();
        int version=generation;
        loading=true;
        NETWORK.execute(()->{
            if(version!=generation||!allowed())return;
            boolean ok=false;
            try{
                area.parse(fetch(area.query()));
                ok=true;
            }catch(Exception unavailable){
                prefs.edit().putLong("osmNext",System.currentTimeMillis()+300000).apply();
            }
            final boolean complete=ok;
            main.post(()->{
                if(!running||version!=generation)return;
                loading=false;
                if(complete && allowed()){
                    if(areas.size()>=3)areas.remove(0);
                    areas.add(area);
                }
            });
        });
    }

    private static JSONObject fetch(String query)throws Exception{
        HttpsURLConnection c=(HttpsURLConnection)new URL(API).openConnection();
        c.setConnectTimeout(6000);c.setReadTimeout(14000);c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);c.setRequestMethod("POST");c.setDoOutput(true);
        c.setRequestProperty("User-Agent","RoadDeck/0.5.7 (personal Android dashboard)");
        c.setRequestProperty("Content-Type","application/x-www-form-urlencoded; charset=UTF-8");
        byte[] body=("data="+Http.enc(query)).getBytes(StandardCharsets.UTF_8);
        c.setFixedLengthStreamingMode(body.length);
        try{
            try(OutputStream stream=c.getOutputStream()){stream.write(body);}
            if(c.getResponseCode()!=200)throw new IOException();
            try(InputStream input=c.getInputStream();ByteArrayOutputStream data=new ByteArrayOutputStream()){
                byte[] buffer=new byte[8192];
                for(int n;(n=input.read(buffer))!=-1;){
                    if(data.size()+n>3000000)throw new IOException();
                    data.write(buffer,0,n);
                }
                return new JSONObject(data.toString("UTF-8"));
            }
        }finally{c.disconnect();}
    }
}
