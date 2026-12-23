package org.realisticworldgen.fabric;

import java.util.Arrays;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GlacierSurfaceTests {
    private static final int TOP=120,BASE=90,DRY=Integer.MIN_VALUE;
    private static final GlacierSurface.Rim PLAIN=new GlacierSurface.Rim(true,true,0,DRY,false);
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // A single-column store catches any block access across a chunk boundary.
    private static final class Column implements GlacierSurface.Store {
        final BlockState[] blocks=new BlockState[TOP-BASE+3];
        final int x,z;
        Column(int x,int z) {
            this.x=x;this.z=z;
            Arrays.fill(blocks,Blocks.PACKED_ICE.defaultBlockState());
            for(int y=TOP-2;y<=TOP;y++) blocks[y-BASE]=Blocks.SNOW_BLOCK.defaultBlockState();
            blocks[TOP+1-BASE]=blocks[TOP+2-BASE]=Blocks.AIR.defaultBlockState();
        }
        public BlockState get(int x,int y,int z) {
            if(x!=this.x||z!=this.z) fail("Read from a neighbouring column");
            return blocks[y-BASE];
        }
        public void set(int x,int y,int z,BlockState state) {
            if(x!=this.x||z!=this.z||y<=BASE) fail("Write outside the supported ice");
            blocks[y-BASE]=state;
        }
        BlockState at(int y) {return get(x,y,z);}
        void apply(long seed,GlacierSurface.Rim rim) {GlacierSurface.dress(seed,x,TOP,z,BASE,rim,this);}
    }

    @Test void largeDriftsLeaveContiguousHardRoutesAndExposedHabitat() {
        int powder=0,blue=0,snow=0;
        for(int z=-96;z<96;z++) {
            int hardRun=0;
            for(int x=-96;x<96;x++) {
                var c=new Column(x,z);
                c.apply(846,PLAIN);
                if(c.at(TOP).is(Blocks.POWDER_SNOW)) {
                    powder++;
                    assertTrue(c.at(TOP-1).is(Blocks.SNOW_BLOCK));
                    assertTrue(c.at(TOP-2).is(Blocks.SNOW_BLOCK));
                    assertFalse(GlacierSurface.firmLane(846,x,z));
                } else if(c.at(TOP).is(Blocks.BLUE_ICE)) blue++;
                else if(c.at(TOP).is(Blocks.SNOW_BLOCK)) snow++;
                if(GlacierSurface.firmLane(846,x,z)&&GlacierSurface.firmLane(846,x,z+1)) hardRun++;
            }
            assertTrue(hardRun>=12);
        }
        int area=192*192;
        assertEquals(area,powder+blue+snow);
        assertTrue(powder>area*.25&&powder<area*.60,"powder "+powder);
        assertTrue(blue>area*.02&&blue<area*.25,"blue "+blue);
        assertTrue(snow>area*.30,"firm snow "+snow);
    }

    @Test void bridgesAndDeepHolesStayFirmOrOpen() {
        for(int x=-128;x<128;x++) {
            var c=new Column(x,16);
            c.set(x,TOP-1,16,Blocks.AIR.defaultBlockState());
            c.apply(17,PLAIN);
            assertFalse(c.at(TOP).is(Blocks.POWDER_SNOW));
            assertTrue(c.at(TOP-1).isAir());
            c.set(x,TOP,16,Blocks.AIR.defaultBlockState());
            c.apply(17,new GlacierSurface.Rim(false,true,14,DRY,false));
            assertTrue(c.at(TOP).isAir());
        }
    }

    @Test void colourFollowsDeepWallsButNeverCrossesAFluidOrDrillsThroughABridge() {
        int ribbons=0;
        for(int z=-256;z<256;z++) {
            var rim=new GlacierSurface.Rim(false,true,10,DRY,false);
            var c=new Column(-16,z);
            c.set(-16,TOP-7,z,Blocks.WATER.defaultBlockState());
            c.apply(37,rim);
            if(c.at(TOP-6).is(Blocks.BLUE_ICE)) ribbons++;
            assertTrue(c.at(TOP-7).is(Blocks.WATER));
            assertTrue(c.at(TOP-8).is(Blocks.PACKED_ICE));
            assertFalse(c.at(TOP).is(Blocks.POWDER_SNOW));
        }
        assertTrue(ribbons>150&&ribbons<512);
    }

    @Test void paleMossSitsOnRockBesideWaterAndNeverOnTheDryPlain() {
        for(int edge:new int[]{TOP-1,TOP-12}) {
            int caps=0;
            for(int x=-512;x<512;x++) {
                var c=new Column(x,-1);
                c.apply(19,new GlacierSurface.Rim(false,true,TOP-edge,edge,false));
                for(int y=edge;y<=TOP+2;y++) if(c.at(y).is(Blocks.PALE_MOSS_CARPET)) {
                    assertTrue(c.at(y-1).is(Blocks.ANDESITE)||c.at(y-1).is(Blocks.COBBLESTONE));
                    caps++;
                }
                assertFalse(c.at(TOP).is(Blocks.POWDER_SNOW));
            }
            assertTrue(caps>5&&caps<220,"moss "+caps);
        }
    }

    @Test void sideNichePreservesTwoSolidRoofBlocksAndNeverCutsAHiddenPool() {
        var alcove=new GlacierSurface.Rim(false,true,4,DRY,true);
        var c=new Column(0,-16);
        c.apply(42,alcove);
        assertTrue(c.at(TOP).isSolid()&&c.at(TOP-1).isSolid());
        assertTrue(c.at(TOP-2).isAir()&&c.at(TOP-3).isAir());
        assertTrue(c.at(TOP-4).is(Blocks.BLUE_ICE));
        var wet=new Column(0,-16);
        wet.set(0,TOP-3,-16,Blocks.WATER.defaultBlockState());
        var before=wet.blocks.clone();
        wet.apply(42,alcove);
        assertArrayEquals(before,wet.blocks);
    }
}
