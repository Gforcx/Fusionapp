package fr.roaddeck.playerfixture;

import android.os.Bundle;
import androidx.media.MediaBrowserServiceCompat;
import android.support.v4.media.MediaBrowserCompat.MediaItem;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.session.MediaSessionCompat;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Only installed in a dedicated emulator. Nothing here opens or plays any audio. */
@SuppressWarnings("deprecation")
public final class SilentLibrary extends MediaBrowserServiceCompat {
    private MediaSessionCompat media;
    static boolean available;
    @Override public void onCreate(){
        super.onCreate();
        media=new MediaSessionCompat(this,"SilentFixtureLibrary");
        setSessionToken(media.getSessionToken());
    }
    @Override public BrowserRoot onGetRoot(String client,int uid,Bundle hints){
        return available&&"fr.roaddeck.launcher".equals(client)?new BrowserRoot("fixture-root",null):null;
    }
    private MediaItem row(String id,String title,String sub,boolean folder){
        return new MediaItem(new MediaDescriptionCompat.Builder().setMediaId(id).setTitle(title)
                .setSubtitle(sub).build(),folder?MediaItem.FLAG_BROWSABLE:MediaItem.FLAG_PLAYABLE);
    }
    @Override public void onLoadChildren(String parent,Result<List<MediaItem>> response){
        if("fixture-root".equals(parent)){
            response.sendResult(Arrays.asList(row("mix","Mes playlists","Bibliothèque de test",true),
                    row("mix-auto","Sélection du jour","Recommandations de test",true)));
        }else response.sendResult(Collections.singletonList(row("song","Trajet du matin","Titre de test",false)));
    }
    @Override public void onSearch(String query,Bundle extras,Result<List<MediaItem>> result){
        result.sendResult(Collections.singletonList(row("result","Résultat pour "+query,"Recherche de test",false)));
    }
    @Override public void onDestroy(){media.release();super.onDestroy();}
}
