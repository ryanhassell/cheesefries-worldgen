package org.realisticworldgen.fabric;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Glaciers;

import static org.junit.jupiter.api.Assertions.*;

class GlacierReachTests {
    private static Glaciers.Tongue tongue(int x,int z,boolean tidewater) {
        return new Glaciers.Tongue(0,-1,-1,0,x,z,1,1,new int[]{0},7,x,z,x,z,tidewater,null);
    }

    @Test void aTidewaterGlacierNeverExcludesAnOverlappingValleyGlacier() {
        var sea=tongue(0,0,true);
        var inland=tongue(0,0,false);
        assertFalse(GlacierReach.possible((x,z,x1,z1)->List.of(),0,0,t->true));
        assertFalse(GlacierReach.possible((x,z,x1,z1)->List.of(sea),0,0,t->true));
        assertTrue(GlacierReach.possible((x,z,x1,z1)->List.of(sea,inland),0,0,t->true));
        assertTrue(GlacierReach.possible((x,z,x1,z1)->List.of(inland,sea),0,0,t->true));
    }

    @Test void aSnoutWithoutAnAblationWindowCannotStartTheGlobalInventory() {
        // Medium 847, tongue 223 above chunk (-1163,1443). Valid ice and a cave, no moulin.
        assertFalse(GlacierReach.hasMoulinWindow(134,135));
        assertFalse(GlacierReach.hasMoulinWindow(128,135));
        assertTrue(GlacierReach.hasMoulinWindow(127,135));
        var shortTail=tongue(0,0,false);
        var possible=tongue(1,0,false);
        java.util.function.Predicate<Glaciers.Tongue> eligible=t->
                GlacierReach.hasMoulinWindow(t==shortTail?134:127,135);
        assertFalse(GlacierReach.possible((a,b,c,d)->List.of(shortTail),0,0,eligible));
        assertTrue(GlacierReach.possible((a,b,c,d)->List.of(shortTail,possible),0,0,eligible));
        assertTrue(GlacierReach.possible((a,b,c,d)->List.of(possible,shortTail),0,0,eligible));
    }

    @Test void includesBothEndsOfTheChunkAndItsRepairMargin() {
        for(int origin:new int[]{-256,-16,0,2304}) {
            for(int dx:new int[]{-17,-16,-1,0,15,16,31,32}) for(int dz:new int[]{-17,-16,0,15,31,32}) {
                var g=tongue(origin+dx,origin+dz,false);
                assertEquals(dx>=-16&&dx<=31&&dz>=-16&&dz<=31,
                        GlacierReach.possible((x,z,x1,z1)->g.minX()>=x&&g.maxX()<=x1&&g.minZ()>=z&&g.maxZ()<=z1
                                ?List.of(g):List.of(),origin,origin,t->true));
            }
        }
    }
}
