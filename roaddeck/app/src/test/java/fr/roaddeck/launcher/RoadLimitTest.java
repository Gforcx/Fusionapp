package fr.roaddeck.launcher;

import java.util.Arrays;
import java.util.HashMap;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic geometry only. Zero means no speed warning should be presented. */
public final class RoadLimitTest {
    private static HashMap<String,String> tags(String... pairs){
        HashMap<String,String> t=new HashMap<>();
        t.put("highway","primary");
        for(int i=0;i<pairs.length;i+=2)t.put(pairs[i],pairs[i+1]);
        return t;
    }
    private static RoadLimit.Way road(double lon,String... pairs){
        return new RoadLimit.Way(new double[]{-.001,lon,0,lon,.001,lon},tags(pairs));
    }
    private static int match(double heading,RoadLimit.Way... roads){
        return RoadLimit.match(Arrays.asList(roads),0,0,heading,4);
    }
    @Test public void onlyExplicitMetricLimits(){
        assertEquals(80,RoadLimit.limit(tags("maxspeed","80 km/h"),true));
        for(String invalid:new String[]{"FR:urban","none","signals","30 mph","0","30;50","50|60","300","walk"})
            assertEquals(0,RoadLimit.limit(tags("maxspeed",invalid),true));
        for(String key:new String[]{"maxspeed:conditional","maxspeed:variable","maxspeed:forward:conditional",
                "maxspeed:lanes","oneway:conditional","maxspeed:wet"})
            assertEquals(0,RoadLimit.limit(tags("maxspeed","50",key,"yes"),true));
        assertEquals(0,match(0,road(0)));
        assertEquals(0,match(0,road(0,"maxspeed","50","junction","roundabout")));
    }
    @Test public void closedOrRestrictedRoadsCannotTrigger(){
        for(String kind:new String[]{"construction","busway","proposed"})
            assertEquals(0,match(0,road(0,"highway",kind,"maxspeed","30")));
        for(String key:new String[]{"access","motor_vehicle","motorcar","vehicle"})
            assertEquals(0,match(0,road(0,key,"no","maxspeed","30")));
        assertEquals(0,match(0,road(0,"maxspeed","50"),road(.00004,"maxspeed","30","access","no")));
    }
    @Test public void followsWayDirectionAndOneWayRules(){
        RoadLimit.Way w=road(0,"maxspeed","80","maxspeed:forward","50","maxspeed:backward","70");
        assertEquals(50,match(355,w));
        assertEquals(70,match(170,w));
        assertEquals(0,match(90,w));
        assertEquals(0,match(180,road(0,"maxspeed","90","oneway","yes")));
        assertEquals(0,match(0,road(0,"maxspeed","90","oneway","-1")));
        assertEquals(90,match(180,road(0,"maxspeed","90","oneway","-1")));
        assertEquals(0,match(180,road(0,"maxspeed","110","highway","motorway")));
    }
    @Test public void rejectsCrossingsDistanceAndParallelRoads(){
        RoadLimit.Way route=road(0,"maxspeed","80");
        assertEquals(80,match(0,route));
        assertEquals(0,match(0,road(.00015,"maxspeed","50")));
        assertEquals(0,match(0,route,road(.00007,"maxspeed","50")));
        assertEquals(0,match(0,route,road(.00007)));
        assertEquals(0,match(0,road(.00007),route));
        assertEquals(0,match(0,route,new RoadLimit.Way(new double[]{0,-.001,0,.001},tags("maxspeed","70"))));
        assertEquals(0,match(0,new RoadLimit.Way(new double[]{-.001,0,0,0,-.001,.00001},tags("maxspeed","30"))));
        assertEquals(0,RoadLimit.match(Arrays.asList(route),0,0,0,18));
    }
    @Test public void rejectsStaleAndUncertainFixes(){
        assertTrue(RoadLimit.reliable(750,5,.3,9));
        assertFalse(RoadLimit.reliable(2550,5,.3,9));
        assertFalse(RoadLimit.reliable(-1,5,.3,9));
        assertFalse(RoadLimit.reliable(20,15,.3,9));
        assertFalse(RoadLimit.reliable(20,5,1.8,9));
        assertFalse(RoadLimit.reliable(20,5,.3,21));
        assertFalse(RoadLimit.reliable(20,5,Double.NaN,9));
        assertTrue(RoadLimit.over(15,.5,50));
        assertFalse(RoadLimit.over(14,.5,50));
        assertFalse(RoadLimit.over(18,.3,0));
    }
}
