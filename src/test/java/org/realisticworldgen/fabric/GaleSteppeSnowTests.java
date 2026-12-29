package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.GaleSteppe;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.GaleSteppeSnow.*;
import static org.realisticworldgen.fabric.SurfaceSnowProjectionService.*;

class GaleSteppeSnowTests {
    // Small 847, measured from the archived model. The crest and lee straddle x=-3328.
    private static final GaleSteppe.Blowout SITE=new GaleSteppe.Blowout(-3343.9903582354036,4324.238672189877,
            .4088973239514124,28.13107154399119,16.209386918058133,2.33590412133623,4.782360915409908,
            -1849018576457076383L,.38576227289934745);

    @Test void realCrescentAndShelterFollowTheWindAcrossTheChunkLine() {
        var sites=List.of(SITE);
        assertEquals(CREST,classify(sites,-3335,4328));
        assertEquals(LEE,classify(sites,-3327,4325));
        assertEquals(OPEN,classify(sites,-3344,4321));
        assertEquals(OPEN,classify(sites,-3362,4322));
        assertEquals(OPEN,classify(List.of(),-3335,4328));
        assertEquals(OPEN,classify(sites,0,0));
        var flakes=new WeatherSample();flakes.snowIntensity=.6f;
        int ridge=3,lee=3;
        for(int visit=1;visit<=6;visit++) {
            ridge=projectionTarget(ridge,CREST.target(3,ridge,7,false),false,true,()->flakes);
            lee=projectionTarget(lee,LEE.target(3,lee,7,false),false,true,()->flakes);
            assertEquals(Math.max(0,3-visit),ridge);
            assertEquals(4,lee);
        }
        assertEquals(3,projectionTarget(lee,LEE.target(0,lee,7,false),false,false,()->fail()));
    }

    @Test void tallSandCapRequiresTheActualStackAndCannotExtendTheLeeIntoAnotherBiome() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Small 847. The top of this five-block pile is above the biome, its interior is steppe.
        var top=new BlockPos(-3332,126,4332);
        assertEquals(CREST,classify(List.of(SITE),top.getX(),top.getZ()));
        var ground=new BlockGetter() {
            int sand=3;
            public int getMinY(){return -64;}
            public int getHeight(){return 384;}
            public BlockEntity getBlockEntity(BlockPos p){throw new AssertionError();}
            public FluidState getFluidState(BlockPos p){throw new AssertionError();}
            public BlockState getBlockState(BlockPos p){
                assertEquals(top.getX(),p.getX());
                assertEquals(top.getZ(),p.getZ());
                return (top.getY()-p.getY()<sand?Blocks.SAND:Blocks.STONE).defaultBlockState();
            }
        };
        assertEquals(CREST,CREST.supported(ground,top,false));
        assertEquals(OPEN,LEE.supported(ground,top,false));
        ground.sand=2;
        assertEquals(OPEN,CREST.supported(ground,top,false));
        ground.sand=0;
        assertEquals(OPEN,CREST.supported(ground,top,true));
        assertEquals(OPEN,LEE.supported(ground,top,true));
    }

    @Test void cacheIsBoundedOrderIndependentAndScopedToItsPlanet() {
        int[] calls={0};
        var a=new Relief((x0,z0,x1,z1)->{
            calls[0]++;
            assertTrue(x1-x0<=1&&z1-z0<=1);
            return x0<=-5&&x1>=-5&&z0<=6&&z1>=6?List.of(SITE):List.of();
        });
        var b=new Relief((x0,z0,x1,z1)->List.of());
        for(int i=0;i<8;i++){
            assertEquals(LEE,a.at(-3327,4325));
            assertEquals(CREST,a.at(-3335,4328));
            assertEquals(OPEN,b.at(-3327,4325));
        }
        assertEquals(2,calls[0]);
        for(int i=0;i<64;i++)assertEquals(OPEN,a.at(i*16,0));
        assertEquals(CREST,a.at(-3335,4328));
        assertEquals(LEE,a.at(-3327,4325));
        assertEquals(68,calls[0]);
    }

    @Test void noSnowFromNothingNoNewClearOrPreSendGrowthAndNoOrdinaryChange() {
        for(int old=0;old<=8;old++)for(int n=0;n<=7;n++)for(boolean first:new boolean[]{true,false}) {
            assertEquals(n,OPEN.target(n,old,7,first));
            for(var shape:values()) {
                int target=shape.target(n,old,7,first);
                assertTrue(target>=0&&target<=7);
                if(n==0)assertEquals(0,target);
                int dry=projectionTarget(old,target,first,false,()->fail());
                assertTrue(dry<=old&&dry>=old-1);
                int recent=projectionTarget(old,target,first,true,()->null);
                int baseline=projectionTarget(old,n,first,true,()->null);
                assertTrue(recent<=Math.max(old,baseline));
                if(shape==CREST)assertTrue(recent<=old);
            }
        }
    }

    @Test void powderStillNeedsAFormingStormAndLocalFlakes() {
        var snow=new WeatherSample();snow.snowIntensity=.8f;
        int max=PowderSnowStormPolicy.MAX_TOTAL_LAYERS;
        assertEquals(0,CREST.target(12,0,max,false));
        assertEquals(9,CREST.target(12,10,max,false));
        assertEquals(2,CREST.target(2,10,max,false));
        assertEquals(max,LEE.target(max,max,max,false));
        int extra=LEE.target(9,9,max,false);
        assertEquals(9,localPowderTarget(9,extra,false,()->fail()));
        assertEquals(9,localPowderTarget(9,extra,true,()->null));
        assertEquals(10,localPowderTarget(9,extra,true,()->snow));
        assertEquals(0,localPowderTarget(9,LEE.target(0,9,max,false),false,()->fail()));
    }
}
