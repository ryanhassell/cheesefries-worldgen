package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.GaleSteppe;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import static org.junit.jupiter.api.Assertions.*;

class GaleSteppeRimTests {
    @Test void theSameRimInsideAChunkAndAcrossItsEdge() {
        for(int edge:new int[]{-3,0,2}) {
            var rim=new GaleSteppeBlocks.Rim(-16,0,(x,z)->x<edge);
            for(int x=-10;x<Math.min(0,edge);x++) for(int amount=1;amount<=6;amount++) {
                assertTrue(rim.inside(x+16,8));
                assertEquals(Math.min(amount,edge-x),rim.limit(x+16,8,amount));
            }
        }
    }

    @Test void noSeamOnOpenGroundAndEachColumnSampledOnlyOnce() {
        var reads=new HashSet<Integer>();
        var rim=new GaleSteppeBlocks.Rim(0,0,(x,z)-> {
            assertTrue(x>=-5&&x<=20&&z>=-5&&z<=20);
            assertTrue(reads.add(32*z+x));
            return true;
        });
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            assertTrue(rim.inside(x,z));
            assertEquals(6,rim.limit(x,z,6));
        }
        assertEquals(256+4*16*5+4*10,reads.size());
    }

    @Test void aSingleExcludedCornerSoftensBothAxesWithoutFlatteningTheCore() {
        var rim=new GaleSteppeBlocks.Rim(0,0,(x,z)->x!=7||z!=7);
        assertFalse(rim.inside(7,7));
        assertEquals(1,rim.limit(7,8,6));
        assertEquals(2,rim.limit(8,8,6));
        assertEquals(6,rim.limit(10,10,6));
    }

    @Test void oneQuartAboveAndBelowTheModelIsCheckedOnlyForTheShape() {
        GaleSteppeBlocks.Claim legacy=(x,z)->true;
        assertFalse(legacy.tapered());
        for(int offset=-5;offset<=5;offset++) {
            int excluded=100+offset;
            assertEquals(Math.abs(offset)>4,GaleSteppeBlocks.inBand(100,y->y!=excluded));
        }
    }

    @Test void aFlattenedSurfaceCannotSplitTheMaskAtAChunkBoundary() {
        // An excluded quart at x=1,z=8 is visible only at the built Y=100.
        // Either chunk may have model heights above or below the built surface.
        for(int offset=-4;offset<=4;offset++) {
            int model=100+offset;
            GaleSteppeBlocks.Claim shape=(x,z)->GaleSteppeBlocks.inBand(x<0?100:model,
                    y->x!=1||z!=8||y!=100);
            var left=new GaleSteppeBlocks.Rim(-16,0,shape);
            var right=new GaleSteppeBlocks.Rim(0,0,shape);
            assertEquals(2,left.limit(15,8,6));
            assertEquals(1,right.limit(0,8,6));
            // Even a locally owned column may touch the uncertain mask.
            assertEquals(1,right.limit(1,8,6));
            assertEquals(6,left.limit(10,8,6));
        }
    }

    @Test void floodedBlowoutColumnsKeepTheirBedAndWater() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var config=new PlanetConfig(32768,48,8,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        var model=new PlanetModel(99,config);
        // Two points on one blowout. Keep the heightmap floor fixed and vary only the block above.
        checkBlowout(model,8971,-8582,Blocks.SAND.defaultBlockState());
        checkBlowout(model,8940,-8578,Blocks.AIR.defaultBlockState());
    }

    private static void checkBlowout(PlanetModel model,int x,int z,BlockState dryTop) {
        int top=model.column(x,z).top(model.config.seaLevel());
        for(var cover:List.of(Blocks.AIR,Blocks.WATER,Blocks.SEAGRASS)) {
            var written=new HashMap<Integer,BlockState>();
            GaleSteppeBlocks.build(model,GaleSteppe.of(model),x&~15,z&~15,-58,319,
                    (bx,bz)->top,(bx,bz)->bx==x&&bz==z,new GaleSteppeBlocks.Store() {
                public BlockState get(int bx,int y,int bz) {
                    return written.getOrDefault(y,(y<=top?Blocks.STONE:y==top+1?cover:Blocks.AIR).defaultBlockState());
                }
                public void set(int bx,int y,int bz,BlockState state) {written.put(y,state);}
            });
            if(cover==Blocks.AIR) assertSame(dryTop,written.get(top));
            else assertTrue(written.isEmpty(),"submerged column "+x+","+z+" "+written);
        }
    }
}
