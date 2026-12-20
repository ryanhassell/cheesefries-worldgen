package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.MagmaChambers;
import org.realisticworldgen.planet.Volcanoes;

import static org.junit.jupiter.api.Assertions.*;

class MagmaChamberProtectionTests {
    private static MagmaChambers chambers;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        chambers=chamber();
    }

    static MagmaChambers chamber() {
        var edifice=new Volcanoes.Edifice(1,Volcanoes.Kind.STRATO,Volcanoes.Setting.ARC,0,8,8,140,88,72,1,1,0,12,6,160,0,.62,.98,.02,false,0,0,1,847L);
        var plan=MagmaChambers.plan((x,z)->155,847L,0,edifice,new MagmaChambers.Site(8,8,8,8),null);
        if(plan.body()==null)throw new AssertionError(plan.reason());
        return MagmaChambers.ofBodies(List.of(plan.body()));
    }

    // The corner column crosses a double seal, the pool and chamber air in four consecutive blocks.
    private static final class Slice implements MagmaChamberBlocks.Store {
        final int y;
        BlockState cell;
        int writes;

        Slice(int y,BlockState cell) {
            this.y=y;
            this.cell=cell;
        }

        @Override public BlockState get(int x,int y,int z) {
            assertTrue(x>=0&&x<16&&z>=0&&z<16&&y==this.y);
            return x==0&&z==0?cell:Blocks.BEDROCK.defaultBlockState();
        }

        @Override public void set(int x,int y,int z,BlockState state) {
            assertTrue(x==0&&z==0&&y==this.y);
            cell=state;
            writes++;
        }

        void apply(boolean repair) {
            int old=writes;
            if(repair) {
                int n=MagmaChamberBlocks.settle(chambers,0,0,y,y,MagmaChamberBlocks.NONE,this);
                assertEquals(writes-old,n);
            } else {
                var n=MagmaChamberBlocks.carve(chambers,0,0,y,y,MagmaChamberBlocks.NONE,this);
                assertEquals(writes-old,n.air()+n.lava()+n.skin());
            }
        }
    }

    @Test void unopenedLootAndWaterloggedBlockEntitiesSurviveBothPasses() {
        for(boolean repair:List.of(true,false)) for(int y=-1;y<=2;y++) {
            for(var state:List.of(Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true),
                    Blocks.OAK_SIGN.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true),
                    Blocks.SUSPICIOUS_GRAVEL.defaultBlockState(),Blocks.BARREL.defaultBlockState(),
                    Blocks.SPAWNER.defaultBlockState(),Blocks.BARRIER.defaultBlockState())) {
                var slice=new Slice(y,state);
                slice.apply(repair);
                slice.apply(true);
                assertSame(state,slice.cell,"y="+y+" repair="+repair);
                assertEquals(0,slice.writes);
            }
        }
    }

    @Test void ordinaryWaterIsStillRepairedAndRepeatIsIdle() {
        var expected=List.of(Blocks.BASALT,Blocks.MAGMA_BLOCK,Blocks.LAVA,Blocks.AIR);
        for(boolean repair:List.of(true,false)) for(int y=-1;y<=2;y++) {
            var slice=new Slice(y,Blocks.WATER.defaultBlockState());
            slice.apply(repair);
            assertTrue(slice.cell.is(expected.get(y+1)),"y="+y+" repair="+repair);
            slice.apply(true);
            assertEquals(1,slice.writes);
        }
    }
}
