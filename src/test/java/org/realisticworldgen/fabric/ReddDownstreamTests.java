package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReddDownstreamTests {
    private static final int X=13,Y=70,Z=-15;

    @Test void bendCrossesTheEastRayOnlyAtThreeAndLeavesRoomForEggs() {
        var down=Redds.downstream(Y,X,Z,p->true,p->{
            int x=p.getX()-X,z=p.getZ()-Z;
            // Higher tread to the west. The step east turns south before radius four.
            if(x==-2&&z==0)return p.getY()<=Y+1;
            if(x==3&&z==0||x>=3&&z==1)return p.getY()<=Y-1;
            return z==0&&x<3&&p.getY()<=Y;
        });
        assertArrayEquals(new int[]{1,0},down);
        var pit=new BlockPos(X,Y-2,Z);
        assertEquals(pit.east(),Redds.layMound(pit,down,0,1,p->p.equals(pit.east())?p:null,p->true));
    }

    @Test void evenTheLastOriginalHitWinsBeforeANearerOddStep() {
        var down=Redds.downstream(Y,X,Z,p->true,p->{
            int x=p.getX()-X,z=p.getZ()-Z;
            if(x==0&&z==-3)fail("fallback visited before original search finished");
            return p.getY()<=Y-(x==7&&z==-7?1:0);
        });
        assertArrayEquals(new int[]{1,0},down);
    }

    @Test void oddStepsStayInRangeAndUnavailableColumnsAreNeverRead() {
        for(int r:new int[]{3,5,7,9}) {
            var down=Redds.downstream(Y,X,Z,p->p.getX()<16,p->{
                if(p.getX()>=16)fail("read in missing east chunk");
                return p.getY()<=Y-(p.getX()==X&&p.getZ()==Z-r?1:0);
            });
            assertArrayEquals(new int[]{0,-1},down);
        }
        assertNull(Redds.downstream(Y,X,Z,p->true,p->p.getY()<=Y));
        assertNull(Redds.downstream(Y,X,Z,p->true,p->p.getY()<=Y-(p.getX()==X+11?1:0)));
        assertNull(Redds.downstream(Y,X,Z,p->true,p->false));
    }

    @Test void aBendMustKeepBothThePitAndItsFirstMoundInMovingWater() {
        // The river drops one block, turns south, then continues east off the ray.
        // The pit and the first mound see the same drop at opposite distance parity.
        for(int drop=3;drop<=Redds.FLOW_REACH;drop++) {
            int step=X+drop;
            java.util.function.Predicate<BlockPos> water=p->{
                int x=p.getX(),z=p.getZ(),y=p.getY();
                if(z==Z&&x<step) return y==Y||y==Y-1;
                return y==Y-1&&(x==step&&z==Z||x>=step&&z==Z+1);
            };
            assertArrayEquals(new int[]{1,0},Redds.downstream(Y,X,Z,p->true,water));
            assertTrue(Redds.moving(Y,X,Z,p->true,water),"pit at distance "+drop);
            assertTrue(Redds.moving(Y,X+1,Z,p->true,water),"first mound at distance "+(drop-1));
        }
    }

    @Test void oddRisersStillNeedLoadedWaterWithinReach() {
        assertFalse(Redds.moving(Y,X,Z,p->p.getX()<16,p->{
            assertTrue(p.getX()<16,"unloaded east bank");
            return p.getY()<=Y;
        }));
        assertFalse(Redds.moving(Y,X,Z,p->true,p->p.getY()<=Y-(p.getX()==X+11?1:0)));
        assertFalse(Redds.moving(Y,X,Z,p->true,p->false));
        java.util.function.Predicate<BlockPos> inlet=p->p.getY()<=Y+(p.getX()==X&&p.getZ()==Z-3?1:0);
        assertTrue(Redds.moving(Y,X,Z,p->true,inlet));
        assertNull(Redds.downstream(Y,X,Z,p->true,inlet));
    }
}
