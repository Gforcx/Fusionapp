package fr.roaddeck.playerfixture;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Test-only original artwork, no external resources or user data. */
public final class FixtureCover extends ContentProvider {
    static final String URI="content://fr.roaddeck.playerfixture.art/cover";
    static Bitmap create(int edge){
        Bitmap image=Bitmap.createBitmap(edge,edge,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(image);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new LinearGradient(0,0,edge,edge,0xff245ad1,0xffff6c91,Shader.TileMode.CLAMP));
        canvas.drawRect(0,0,edge,edge,paint);
        paint.setShader(null);paint.setColor(0xffffdc80);
        canvas.drawCircle(edge*.68f,edge*.36f,edge*.18f,paint);
        paint.setColor(0xff221740);canvas.drawCircle(edge*.3f,edge*1.22f,edge*.54f,paint);
        return image;
    }
    @Override public boolean onCreate(){return true;}
    @Override public String getType(Uri uri){return URI.equals(uri.toString())?"image/png":null;}
    @Override public synchronized ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if(!"r".equals(mode) || !URI.equals(uri.toString()))throw new FileNotFoundException();
        File file=new File(getContext().getCacheDir(),"cover.png");
        if(!file.exists()) {
            Bitmap image=create(720);
            try(FileOutputStream output=new FileOutputStream(file)) {
                if(!image.compress(Bitmap.CompressFormat.PNG,100,output))throw new FileNotFoundException();
            }catch(IOException error){throw new FileNotFoundException(error.getMessage());}
            finally{image.recycle();}
        }
        return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){return null;}
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String where,String[] args){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String where,String[] args){throw new UnsupportedOperationException();}
}
