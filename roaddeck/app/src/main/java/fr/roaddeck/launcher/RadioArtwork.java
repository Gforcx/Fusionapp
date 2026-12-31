package fr.roaddeck.launcher;

import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.json.JSONObject;

/** One station logo and one current track image. No music, search terms or stream URLs are sent for identification. */
final class RadioArtwork implements AutoCloseable {
    private static final int SIZE=288, MAX_BYTES=1536*1024;
    private static final long WEEK=TimeUnit.DAYS.toMillis(7);
    private final File cache;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Consumer<Picture> display;
    private final RadioDirectory directory=new RadioDirectory();
    private final ThreadPoolExecutor io=new ThreadPoolExecutor(2,2,15,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4),new ThreadPoolExecutor.DiscardOldestPolicy());
    private volatile long channel,track;
    private String previousLink="";
    private Picture logo,cover;
    private Future<?> logoJob,coverJob;

    RadioArtwork(File cacheDir,Consumer<Picture> display) {
        cache=new File(cacheDir,"radio-logos");
        this.display=display;
        io.allowCoreThreadTimeOut(true);
    }
    static final class Picture {
        final Bitmap bitmap;
        final String data;
        Picture(Bitmap bitmap,byte[] jpg){
            this.bitmap=bitmap;
            data="data:image/jpeg;base64,"+Base64.encodeToString(jpg,Base64.NO_WRAP);
        }
    }

    /** Only website hosts and the standard TLS port. Upgrade old plain HTTP logo links. */
    static String icon(String raw) {
        if(raw==null||raw.length()>2048)return "";
        try {
            String address=raw.trim().replaceFirst("(?i)^http://","https://");
            URI uri=URI.create(address);
            String host=uri.getHost();
            if(!"https".equalsIgnoreCase(uri.getScheme()) || host==null || uri.getRawUserInfo()!=null
                    || (uri.getPort()!=-1 && uri.getPort()!=443) || uri.getRawFragment()!=null
                    || !host.matches("(?i)[a-z0-9.-]+[.][a-z]{2,63}") || host.toLowerCase(Locale.ROOT).endsWith(".local"))return "";
            return uri.toASCIIString();
        }catch(Exception e){return "";}
    }

    static byte[] read(String url,boolean json) throws IOException {
        final long end=android.os.SystemClock.elapsedRealtime()+6500;
        for(int i=0;i<3;i++) {
            String safe=icon(url);
            if(safe.isEmpty() || Thread.currentThread().isInterrupted())throw new IOException();
            URL target=new URL(safe);
            for(InetAddress ip:InetAddress.getAllByName(target.getHost())) {
                if(ip.isSiteLocalAddress() || ip.isLinkLocalAddress() || ip.isLoopbackAddress()
                        || ip.isAnyLocalAddress() || ip.isMulticastAddress()
                        || (ip instanceof Inet6Address && (ip.getAddress()[0]&0xfe)==0xfc))throw new IOException();
            }
            HttpURLConnection c=(HttpURLConnection)target.openConnection();
            try {
                c.setUseCaches(false);
                c.setConnectTimeout(2500);c.setReadTimeout(2500);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent","RoadDeck/0.5.7 (Android radio artwork)");
                c.setRequestProperty("Accept",json?"application/json":"image/*");
                int code=c.getResponseCode();
                if(!json && (code==301||code==302||code==303||code==307||code==308)){
                    String location=c.getHeaderField("Location");
                    if(location==null)throw new IOException();
                    url=new URL(target,location).toString();continue;
                }
                int limit=json?96*1024:MAX_BYTES;
                String type=String.valueOf(c.getContentType()).toLowerCase(Locale.ROOT);
                if(code!=200 || c.getContentLengthLong()>limit ||
                        !(json?type.startsWith("application/json"):type.startsWith("image/")))throw new IOException();
                try(InputStream input=c.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                    byte[] buf=new byte[8192];
                    for(int n;(n=input.read(buf))!=-1;) {
                        if(n==0||out.size()+n>limit||Thread.currentThread().isInterrupted()
                                ||android.os.SystemClock.elapsedRealtime()>end)throw new IOException();
                        out.write(buf,0,n);
                    }
                    return out.toByteArray();
                }
            }finally{c.disconnect();}
        }
        throw new IOException();
    }

    // Work on a small square. Transparent or wide station logos receive a neutral matte.
    static Picture decode(byte[] raw) {
        if(raw==null || raw.length==0 || raw.length>MAX_BYTES)return null;
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(raw,0,raw.length,opts);
        int largest=Math.max(opts.outWidth,opts.outHeight);
        if(opts.outWidth<1||opts.outHeight<1||largest>8192||(long)opts.outWidth*opts.outHeight>36000000L)return null;
        opts.inJustDecodeBounds=false;
        opts.inSampleSize=1;
        while(largest/opts.inSampleSize>SIZE*2)opts.inSampleSize*=2;
        Bitmap source=BitmapFactory.decodeByteArray(raw,0,raw.length,opts);
        if(source==null)return null;
        try {
            Bitmap square=Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(square);
            canvas.drawColor(0xffe6e7ee);
            float scale=(float)SIZE/Math.max(source.getWidth(),source.getHeight());
            float x=(SIZE-source.getWidth()*scale)/2f,y=(SIZE-source.getHeight()*scale)/2f;
            canvas.drawBitmap(source,null,new RectF(x,y,SIZE-x,SIZE-y),new Paint(Paint.FILTER_BITMAP_FLAG));
            return encode(square);
        }finally{source.recycle();}
    }
    private static Picture encode(Bitmap bitmap) {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        if(!bitmap.compress(Bitmap.CompressFormat.JPEG,85,bytes))return null;
        return new Picture(bitmap,bytes.toByteArray());
    }
    /** Distinct offline badge until a broadcaster supplies its own picture. */
    private static Picture badge(String name) {
        Bitmap image=Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(image);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        float hue=185+Math.floorMod(name.hashCode(),140);
        p.setShader(new LinearGradient(0,0,SIZE,SIZE,
                Color.HSVToColor(new float[]{hue,.77f,.89f}),0xff160f35,Shader.TileMode.CLAMP));
        canvas.drawRect(0,0,SIZE,SIZE,p);
        p.setShader(null);p.setColor(Color.WHITE);
        int[] heights={14,32,20,45,24,52,29,39,14,30,11};
        for(int i=-5;i<=5;i++){
            int h=heights[i+5];
            float x=SIZE/2f+i*16;
            canvas.drawRoundRect(x-4,109-h,x+4,109+h,4,4,p);
        }
        p.setTypeface(Typeface.DEFAULT_BOLD);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(34);
        String label=name.trim().toUpperCase(Locale.ROOT);
        if(label.length()>18)label=label.substring(0,17)+"…";
        if(p.measureText(label)>250)p.setTextSize(34f*250/p.measureText(label));
        canvas.drawText(label,SIZE/2f,218,p);
        return encode(image);
    }

    /** NRJ's own web-radio tiles. Useful for manual stations and old favourites without a directory icon. */
    static String nrjLogo(String name){
        String base="https://players.nrjaudio.fm/live-metadata/player/img/player-files/nrj/logos/640x640/";
        String channel=name.trim().toLowerCase(Locale.ROOT).replaceAll("[ -]+"," ");
        if(channel.equals("nrj hits"))return base+"nrj-hits-1400x1400(1).jpg";
        if(channel.equals("nrj")||channel.equals("nrj france"))return base+"NRJ_logo_Premium_1400x1400px_bgblanc.png";
        return "";
    }
    void station(JSONObject info) {
        final long id=++channel;
        if(logoJob!=null)logoJob.cancel(true);
        logo=null;
        resetTrack();
        final String uuid=info.optString("uuid"),name=info.optString("name","Radio"),
                address=info.optString("url"),direct=icon(info.optString("favicon"));
        logoJob=io.submit(()->{
            File path=new File(cache,Core.sha256(uuid.isEmpty()?address:uuid)+".jpg");
            Picture stored=null;
            if(path.isFile() && path.length()<=MAX_BYTES)try {
                stored=decode(java.nio.file.Files.readAllBytes(path.toPath()));
            }catch(Exception ignored){}
            updateLogo(id,stored!=null?stored:badge(name));
            if(id!=channel || (stored!=null && System.currentTimeMillis()-path.lastModified()<WEEK))return;
            Set<String> tried=new HashSet<>();
            if(loadLogo(id,direct,tried,path) || loadLogo(id,nrjLogo(name),tried,path))return;
            if(id!=channel)return;
            for(String link:directory.logos(uuid))if(loadLogo(id,link,tried,path))return;
        });
    }
    private void updateLogo(long id,Picture picture) {
        main.post(()->{if(channel==id){logo=picture;if(cover==null)display.accept(logo);}});
    }
    private boolean loadLogo(long id,String url,Set<String> tried,File path) {
        if(channel!=id)return true;
        if(url.isEmpty()||!tried.add(url))return false;
        Picture picture;
        try {picture=decode(read(url,false));}catch(Exception ignored){return false;}
        if(picture==null)return false;
        updateLogo(id,picture);
        if(id==channel)try {
            if(cache.isDirectory()||cache.mkdirs()) {
                try(FileOutputStream file=new FileOutputStream(path)){
                    picture.bitmap.compress(Bitmap.CompressFormat.JPEG,85,file);
                }
                File[] entries=cache.listFiles();
                if(entries!=null && entries.length>32){
                    Arrays.sort(entries,Comparator.comparingLong(File::lastModified));
                    for(int i=0;i<entries.length-32;i++)entries[i].delete();
                }
            }
        }catch(Exception ignored){}
        return true;
    }
    void resetTrack() {
        track++;
        if(coverJob!=null)coverJob.cancel(true);
        previousLink="";
        if(cover!=null){cover=null;display.accept(logo);}
    }
    // Called with this metadata packet only. A cumulative Media3 snapshot may still hold the previous song.
    void song(byte[] raw,String source) {
        String link=icon(source);
        if(raw!=null && (raw.length==0 || raw.length>MAX_BYTES))raw=null;
        if(raw==null && (link.isEmpty() || link.equals(previousLink)))return;
        previousLink=link;
        long id=++track;
        if(coverJob!=null)coverJob.cancel(true);
        final byte[] bytes=raw;
        coverJob=io.submit(()->{
            try {
                Picture result=decode(bytes);
                if(result==null&&!link.isEmpty()&&track==id)result=decode(read(link,false));
                final Picture ready=result;
                if(ready!=null)main.post(()->{if(track==id){cover=ready;display.accept(cover);}});
            }catch(Exception ignored){}
        });
    }
    @Override public void close() {
        channel++;track++;io.shutdownNow();main.removeCallbacksAndMessages(null);
        logo=cover=null;
    }
}
