package fr.roaddeck.launcher;

import java.util.List;
import java.util.Map;

/** Pure, conservative map matching. Zero always means no usable posted limit. */
final class RoadLimit {
    private RoadLimit(){}
    static final class Way {
        final double[] points; // lat,lon pairs in OSM order
        final int forward,backward;
        Way(double[] coordinates,Map<String,String> tags){
            points=coordinates;
            forward=limit(tags,true);
            backward=limit(tags,false);
        }
    }

    static int limit(Map<String,String> tags,boolean forward){
        if(!tags.containsKey("highway")||tags.containsKey("junction")||tags.containsKey("construction")
                || "yes".equals(tags.get("area")) || "signals".equals(tags.get("source:maxspeed")))return 0;
        String kind=tags.get("highway");
        if("construction".equals(kind)||"busway".equals(kind)||"proposed".equals(kind))return 0;
        for(String key:new String[]{"access","vehicle","motor_vehicle","motorcar"}){
            String rule=tags.get(key);
            if(rule!=null&&!("yes".equals(rule)||"designated".equals(rule)||"permissive".equals(rule)))return 0;
            if(tags.containsKey(key+":conditional"))return 0;
        }
        for(String k:tags.keySet()){
            if(k.startsWith("oneway:"))return 0;
            // Do not infer a posted value from national defaults, signs, vehicle,
            // weather, variable, time-of-day, or per-lane restrictions.
            if(k.startsWith("maxspeed:") && !k.equals("maxspeed:forward") && !k.equals("maxspeed:backward")
                    && !k.equals("maxspeed:type"))return 0;
        }
        String type=tags.get("maxspeed:type");
        if(type!=null&&(type.contains("signal")||type.contains("variable")||type.contains("dynamic")))return 0;
        String flow=tags.get("oneway");
        if(flow==null)flow="motorway".equals(tags.get("highway"))?"yes":"no";
        switch(flow){
            case "yes":case "true":case "1":if(!forward)return 0;break;
            case "-1":if(forward)return 0;break;
            case "no":case "false":case "0":break;
            default:return 0;
        }
        String raw=tags.get(forward?"maxspeed:forward":"maxspeed:backward");
        if(raw==null)raw=tags.get("maxspeed");
        if(raw==null)return 0;
        raw=raw.trim();
        if(raw.endsWith(" km/h"))raw=raw.substring(0,raw.length()-5).trim();
        if(raw.isEmpty()||raw.length()>3)return 0;
        int n=0;
        for(int i=0;i<raw.length();i++){
            int digit=raw.charAt(i)-'0';
            if(digit<0||digit>9)return 0;
            n=10*n+digit;
        }
        return n>=5&&n<=160?n:0;
    }

    static boolean reliable(long ageMs,double positionError,double speedError,double headingError){
        return ageMs>=0 && ageMs<=2500 && positionError>0 && positionError<=12
                && speedError>=0 && speedError<=1.4 && headingError>=0 && headingError<=20;
    }
    static boolean over(double metresPerSecond,double error,int limit){
        return limit>0 && error>=0 && error<=1.4 && metresPerSecond<80
                && Math.round(metresPerSecond*3.6)>limit && (metresPerSecond-error)*3.6>limit;
    }

    static int match(List<Way> ways,double lat,double lon,double heading,double accuracy){
        if(!(accuracy>0&&accuracy<=12&&heading>=0&&heading<360&&Math.abs(lat)<80&&Math.abs(lon)<180))return 0;
        double scale=111200*Math.cos(Math.toRadians(lat)),angle=Math.toRadians(heading);
        double east=Math.sin(angle),north=Math.cos(angle);
        double threshold=Math.max(6,accuracy+2),conflict=Math.max(12,accuracy*1.65);
        double closest=Double.POSITIVE_INFINITY;
        Way found=null;
        int index=-1,value=0;
        boolean travelForward=false;
        for(Way way:ways){
            double[] p=way.points;
            for(int i=2;i<p.length;i+=2){
                double ax=(p[i-1]-lon)*scale,ay=(p[i-2]-lat)*111200;
                double bx=(p[i+1]-lon)*scale,by=(p[i]-lat)*111200;
                if(Math.min(ax,bx)>conflict||Math.max(ax,bx)<-conflict||
                        Math.min(ay,by)>conflict||Math.max(ay,by)<-conflict)continue;
                double dx=bx-ax,dy=by-ay,d2=dx*dx+dy*dy;
                if(d2<.01)continue;
                double t=Math.min(1,Math.max(0,-(ax*dx+ay*dy)/d2));
                double x=ax+t*dx,y=ay+t*dy,d=x*x+y*y;
                if(d>conflict*conflict)continue;
                // Unmapped roads and crossings are competing hypotheses too.
                if(found!=null&&(found!=way||i-index!=2))return 0;
                double dot=(dx*east+dy*north)/Math.sqrt(d2);
                if(Math.abs(dot)<.89 || (found!=null && travelForward!=(dot>0)))return 0;
                travelForward=dot>0;
                int candidate=dot>0?way.forward:way.backward;
                if(candidate==0 || (value!=0 && value!=candidate))return 0;
                if((i==2 && t==0) || (i==p.length-2 && t==1))return 0;
                if(d<closest)closest=d;
                found=way;index=i;value=candidate;
            }
        }
        return closest<=threshold*threshold?value:0;
    }
}
