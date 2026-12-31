package fr.roaddeck.launcher;

import android.graphics.Point;
import android.view.View;
import android.view.WindowInsets;
import org.json.JSONArray;
import org.json.JSONObject;

/** Android can place a split task inside the system bars or extend the task
 * behind them. Reserve only the physical part overlapping the host on each edge. */
final class PanelInsets {
    private PanelInsets(){}
    static int overlap(int top, int height, int bandBottom){
        return Math.max(0,Math.min(height/3,bandBottom-top));
    }
    static void reserve(View host,JSONObject state){
        if(host==null||!host.isLaidOut()||host.getHeight()==0||host.getWidth()==0)return;
        int[] origin=new int[2];
        host.getLocationOnScreen(origin);
        int w=host.getWidth(),h=host.getHeight();
        Point screen=new Point();
        if(host.getDisplay()!=null)host.getDisplay().getRealSize(screen);
        if(screen.x<=0||screen.y<=0)return;
        WindowInsets insets=host.getRootWindowInsets();
        int t=0,b=0,l=0,r=0;
        if(insets!=null){
            t=insets.getStableInsetTop();b=insets.getStableInsetBottom();
            l=insets.getStableInsetLeft();r=insets.getStableInsetRight();
        }
        JSONObject stable=state.optJSONObject("barStableInsets");
        if(stable!=null){
            t=Math.max(t,stable.optInt("top"));b=Math.max(b,stable.optInt("bottom"));
            l=Math.max(l,stable.optInt("left"));r=Math.max(r,stable.optInt("right"));
        }
        JSONArray bounds=state.optJSONArray("barMaskBounds");
        if(bounds!=null)for(int i=0;i<bounds.length();i++){
            JSONObject rect=bounds.optJSONObject(i);
            if(rect==null)continue;
            int x=rect.optInt("left"),y=rect.optInt("top"),right=rect.optInt("right"),bottom=rect.optInt("bottom");
            if(right>origin[0]&&x<origin[0]+w&&bottom-y<h/3){
                if(y==0)t=Math.max(t,bottom);
                if(bottom==screen.y)b=Math.max(b,screen.y-y);
            }
            if(bottom>origin[1]&&y<origin[1]+h&&right-x<w/3){
                if(x==0)l=Math.max(l,right);
                if(right==screen.x)r=Math.max(r,screen.x-x);
            }
        }
        int top=overlap(origin[1],h,t),bottom=overlap(screen.y-origin[1]-h,h,b);
        int left=overlap(origin[0],w,l),right=overlap(screen.x-origin[0]-w,w,r);
        if(top!=host.getPaddingTop()||bottom!=host.getPaddingBottom()
                ||left!=host.getPaddingLeft()||right!=host.getPaddingRight())
            host.setPadding(left,top,right,bottom);
    }
}
