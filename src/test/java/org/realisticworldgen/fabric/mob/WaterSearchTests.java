package org.realisticworldgen.fabric.mob;

import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaterSearchTests {
    private static final BlockPos EDGE=new BlockPos(15,63,8);
    private static final Spots.Env BANK=new Spots.Env() {
        public boolean loaded(BlockPos p) {return p.getX()<16;}
        public double topY(BlockPos p) {throw new AssertionError();}
        public boolean openAt(double x,double y,double z) {throw new AssertionError();}
    };

    private static BlockPos pick(Spots.Env env,Predicate<BlockPos> wet,Spots.Claims claims,int seed) {
        return MobBehaviour.waterSpot(env,p->{
            assertTrue(env.loaded(p),"Read past the bank");
            return wet.test(p);
        },claims,new UUID(0,seed),EDGE,3,2,1,RandomSource.create(seed),1);
    }

    @Test void scoringDoesNotReadAcrossMissingEastEdge() {
        var water=(Predicate<BlockPos>)(p->p.getX()==15&&p.getY()==63);
        assertNotNull(pick(BANK,water,null,1));
        assertNotNull(pick(BANK,water,new Spots.Claims(),2));
    }

    @Test void unknownNeighbourDoesNotEarnAShoreBonus() {
        var full=new Spots.Env() {
            public double topY(BlockPos p) {throw new AssertionError();}
            public boolean openAt(double x,double y,double z) {throw new AssertionError();}
        };
        // The search ends at x=15. Only scoring can reach the next chunk.
        var from=EDGE.west();
        boolean dryMatters=false;
        for(int seed=0;seed<128;seed++) {
            var open=MobBehaviour.waterSpot(full,p->true,null,null,from,1,0,0,RandomSource.create(seed),0);
            var edge=MobBehaviour.waterSpot(BANK,p->p.getX()<16,null,null,from,1,0,0,RandomSource.create(seed),0);
            var dry=MobBehaviour.waterSpot(full,p->p.getX()<16,null,null,from,1,0,0,RandomSource.create(seed),0);
            assertEquals(open,edge);
            dryMatters|=!open.equals(dry);
        }
        assertTrue(dryMatters,"Known shore should still affect the choice");
    }

    @Test void deepWaterStillHasOneClaimableSurface() {
        var claims=new Spots.Claims();
        Predicate<BlockPos> water=p->p.getX()==15&&p.getZ()==8&&p.getY()<=63;
        assertEquals(EDGE,pick(BANK,water,claims,1));
        assertEquals(EDGE,pick(BANK,water,claims,2));
        assertNull(pick(BANK,water,claims,3));
    }

    @Test void waterBeyondTheBoundaryIsNotAChoice() {
        assertNull(pick(BANK,p->p.getX()>=16,null,1));
    }
}
