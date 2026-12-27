package fr.roaddeck.launcher;

import android.view.View;
import android.view.WindowInsets;
import org.json.JSONArray;
import org.json.JSONObject;

/** The panel and the system overlay use different coordinate spaces. Apply just
 * the missing physical inset, keeping the same geometry when bars are revealed. */
final class PanelInsets {
    private PanelInsets(){}
    static int overlap(int top, int height, int bandBottom){
        return Math.max(0,Math.min(height/3,bandBottom-top));
    }
    static void reserve(View host,JSONObject state){
        if(host==null||!host.isLaidOut()||host.getHeight()==0)return;
        int[] origin=new int[2];
        host.getLocationOnScreen(origin);
        WindowInsets insets=host.getRootWindowInsets();
        int bottom=insets==null?0:insets.getStableInsetTop();
        JSONObject stable=state.optJSONObject("barStableInsets");
        if(stable!=null)bottom=Math.max(bottom,stable.optInt("top"));
        JSONArray bounds=state.optJSONArray("barMaskBounds");
        if(bounds!=null)for(int i=0;i<bounds.length();i++){
            JSONObject rect=bounds.optJSONObject(i);
            if(rect!=null&&rect.optInt("top")==0&&rect.optInt("bottom")<host.getHeight()/3
                    &&rect.optInt("right")>origin[0]&&rect.optInt("left")<origin[0]+host.getWidth())
                bottom=Math.max(bottom,rect.optInt("bottom"));
        }
        int safe=overlap(origin[1],host.getHeight(),bottom);
        if(safe!=host.getPaddingTop())
            host.setPadding(host.getPaddingLeft(),safe,host.getPaddingRight(),host.getPaddingBottom());
    }
}
