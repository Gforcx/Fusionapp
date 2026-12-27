package fr.roaddeck.launcher;

import android.content.Context;
import android.content.pm.ProviderInfo;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.net.Uri;
import android.os.CancellationSignal;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One in-memory image per dashboard. No network, disk cache, or notification access. */
final class MusicArtwork {
    private static final int LIMIT=3*1024*1024, SIZE=512;
    private static final ThreadPoolExecutor WORKERS=new ThreadPoolExecutor(2,2,20,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4));
    private static final ScheduledThreadPoolExecutor TIMER=new ScheduledThreadPoolExecutor(1);
    static {
        WORKERS.allowCoreThreadTimeOut(true);
        TIMER.setRemoveOnCancelPolicy(true);
        TIMER.setKeepAliveTime(15,TimeUnit.SECONDS);
        TIMER.allowCoreThreadTimeOut(true);
    }
    private long revision;
    private String[] key;
    private String art="";
    private CancellationSignal pending;
    synchronized void clear(){
        if(key==null)return;
        revision++;key=null;art="";
        // ContentProvider operations and cancellation can both involve Binder.
        CancellationSignal old=pending;pending=null;
        if(old!=null)TIMER.execute(old::cancel);
    }
    synchronized String get(Context context,String pkg,MediaMetadata metadata) {
        if(metadata==null){clear();return "";}
        Bitmap bitmap=metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if(bitmap==null)bitmap=metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if(bitmap==null)bitmap=metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        String[] uris={metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI),
                metadata.getString(MediaMetadata.METADATA_KEY_ART_URI),
                metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)};
        String[] next={pkg,metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
                metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                metadata.getString(MediaMetadata.METADATA_KEY_ALBUM),
                metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                Long.toString(metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)),
                uris[0],uris[1],uris[2],bitmap==null?"":bitmap.getWidth()+"x"+bitmap.getHeight()};
        if(Arrays.equals(key,next))return art;
        clear();key=next;
        if(bitmap==null && uris[0]==null && uris[1]==null && uris[2]==null)return "";
        final long ticket=++revision;
        final Bitmap source=bitmap;
        final CancellationSignal signal=new CancellationSignal();
        pending=signal;
        try {
            WORKERS.execute(()->{
                String data="";
                try {
                    if(source!=null && !source.isRecycled())data=encode(source);
                    if(data.isEmpty())for(String uri:uris) {
                        if(uri==null || uri.isEmpty() || signal.isCanceled())continue;
                        try {
                            Bitmap loaded=load(context,pkg,uri,signal);
                            if(loaded!=null)try {data=encode(loaded);}finally{loaded.recycle();}
                        } catch(Exception ignored){}
                        if(!data.isEmpty())break;
                    }
                }catch(RuntimeException ignored){}
                synchronized(this) {
                    if(ticket==revision){art=data;pending=null;}
                }
            });
        }catch(RejectedExecutionException ignored){clear();}
        return "";
    }
    private static Bitmap load(Context context,String pkg,String uriText,CancellationSignal signal) throws Exception {
        if(uriText.length()>4096)return null;
        Uri uri=Uri.parse(uriText);
        String authority=uri.getAuthority();
        if(!"content".equals(uri.getScheme()) || authority==null || authority.contains("@"))return null;
        if(!"media".equals(authority)) {
            ProviderInfo provider=context.getPackageManager().resolveContentProvider(authority,0);
            if(provider==null || !pkg.equals(provider.packageName))return null;
        }
        byte[] raw;
        java.util.concurrent.ScheduledFuture<?> timeout=TIMER.schedule(signal::cancel,4,TimeUnit.SECONDS);
        try(AssetFileDescriptor file=context.getContentResolver().openAssetFileDescriptor(uri,"r",signal)){
            if(file==null || file.getLength()>LIMIT)return null;
            try(InputStream input=file.createInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] chunk=new byte[16384];
                for(int n;(n=input.read(chunk))!=-1;) {
                    if(signal.isCanceled() || n==0 || bytes.size()+n>LIMIT)return null;
                    bytes.write(chunk,0,n);
                }
                raw=bytes.toByteArray();
            }
        }finally{timeout.cancel(false);}
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(raw,0,raw.length,opts);
        int largest=Math.max(opts.outWidth,opts.outHeight);
        if(opts.outHeight<=0 || opts.outWidth<=0 || largest>8192 || (long)opts.outWidth*opts.outHeight>36000000L)return null;
        opts.inJustDecodeBounds=false;opts.inSampleSize=1;
        while(largest/opts.inSampleSize>SIZE*2)opts.inSampleSize*=2;
        return BitmapFactory.decodeByteArray(raw,0,raw.length,opts);
    }
    private static String encode(Bitmap image) {
        double factor=Math.min(1.0,(double)SIZE/Math.max(image.getWidth(),image.getHeight()));
        Bitmap small=Bitmap.createScaledBitmap(image,Math.max(1,(int)Math.round(image.getWidth()*factor)),
                Math.max(1,(int)Math.round(image.getHeight()*factor)),true);
        try(ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            if(!small.compress(Bitmap.CompressFormat.JPEG,82,out))return "";
            return "data:image/jpeg;base64,"+android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP);
        } catch(java.io.IOException ignored){return "";}
        finally { if(small!=image)small.recycle(); }
    }
}
