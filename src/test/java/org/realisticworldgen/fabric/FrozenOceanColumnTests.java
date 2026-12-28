package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FrozenOceanColumnTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class Column extends FrozenOceanColumn {
        final int sea;
        final BlockState[] states=new BlockState[6];
        int writes;

        Column(int sea,int top) {
            super(sea,top);
            this.sea=sea;
            for(int i=0;i<states.length;i++) states[i]=(i<=3?Blocks.WATER:Blocks.AIR).defaultBlockState();
        }
        @Override public BlockState getBlock(int y) {return states[y-sea+3];}
        @Override void place(int y,BlockState state) {
            states[y-sea+3]=state;
            writes++;
        }
        void berg() {
            setBlock(sea+1,Blocks.PACKED_ICE.defaultBlockState());
            assertSame(Blocks.WATER.defaultBlockState(),getBlock(sea));
            setBlock(sea-1,Blocks.PACKED_ICE.defaultBlockState());
        }
    }

    @Test void joinsTheTwoFreshFacesAtTheConfiguredWaterlineOnly() {
        for(int sea:new int[]{32,63,96}) {
            var c=new Column(sea,sea);
            c.berg();
            assertEquals(3,c.writes);
            for(int y=sea-1;y<=sea+1;y++) assertTrue(c.getBlock(y).is(Blocks.PACKED_ICE));
            assertTrue(c.getBlock(sea+2).isAir());
            assertTrue(c.getBlock(sea-2).is(Blocks.WATER));
            assertTrue(c.getBlock(sea-3).is(Blocks.WATER));
        }
    }

    @Test void keepsForeshoreRaisedPondsAndKeelHoles() {
        for(int top:new int[]{62,64}) {
            var c=new Column(63,top);
            c.berg();
            assertEquals(2,c.writes);
        }
        for(int y:new int[]{60,61}) {
            var c=new Column(63,63);
            c.states[y-60]=Blocks.GRAVEL.defaultBlockState();
            c.berg();
            assertEquals(2,c.writes);
            assertTrue(c.getBlock(y).is(Blocks.GRAVEL));
        }
        for(int y=60;y<=63;y++) {
            var flow=new Column(63,63);
            flow.states[y-60]=Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,8);
            flow.setBlock(64,Blocks.PACKED_ICE.defaultBlockState());
            flow.setBlock(62,Blocks.PACKED_ICE.defaultBlockState());
            assertEquals(2,flow.writes);
        }
        var hole=new Column(63,63);
        hole.setBlock(64,Blocks.PACKED_ICE.defaultBlockState());
        hole.setBlock(61,Blocks.PACKED_ICE.defaultBlockState());
        assertEquals(2,hole.writes);
        assertTrue(hole.getBlock(63).is(Blocks.WATER));
    }

    @Test void noJoinWithExistingIceOrNonSourceSurface() {
        var old=new Column(63,63);
        old.states[4]=Blocks.PACKED_ICE.defaultBlockState();
        old.setBlock(62,Blocks.PACKED_ICE.defaultBlockState());
        assertEquals(1,old.writes);
        for(var original:new BlockState[]{Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,1),
                Blocks.ICE.defaultBlockState(),Blocks.AIR.defaultBlockState(),Blocks.STONE.defaultBlockState()}) {
            var c=new Column(63,63);
            c.states[3]=original;
            c.setBlock(64,Blocks.PACKED_ICE.defaultBlockState());
            c.setBlock(62,Blocks.PACKED_ICE.defaultBlockState());
            assertEquals(2,c.writes);
            assertSame(original,c.getBlock(63));
        }
    }

    @Test void small847BergHasNoWaterBetweenTheFreshKeelAndCap() {
        // Paired Small 847, X255 Z-6467. The floor is gravel at 42 and water
        // reaches 63. Raise only the floor for the shallow controls.
        var registries=VanillaRegistries.createWorldLookup();
        var settings=registries.lookupOrThrow(Registries.NOISE_SETTINGS)
                .getOrThrow(NoiseGeneratorSettings.OVERWORLD).value();
        var random=RandomState.createForTesting(registries.lookupOrThrow(Registries.NOISE),847L,settings);
        var ocean=registries.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.FROZEN_OCEAN).value();
        for(int floor:new int[]{42,59,60,61,62}) {
            var blocks=new BlockState[96];
            for(int y=0;y<blocks.length;y++) blocks[y]=(y<=floor?Blocks.GRAVEL:y<=63?Blocks.WATER:Blocks.AIR).defaultBlockState();
            var column=new FrozenOceanColumn(63,63) {
                @Override public BlockState getBlock(int y) {return blocks[y];}
                @Override void place(int y,BlockState state) {blocks[y]=state;}
            };
            random.materialSystem().surfaceExtensions().extendFrozenOcean(42,ocean,column,255,-6467,64);
            assertTrue(blocks[floor].is(Blocks.GRAVEL));
            assertTrue(blocks[63].is(floor<=59?Blocks.PACKED_ICE:Blocks.WATER),"floor "+floor);
            for(int y=Math.max(52,floor+1);y<=66;y++) {
                if(y!=63) assertTrue(blocks[y].is(Blocks.PACKED_ICE),"Y "+y);
            }
            assertTrue(blocks[67].isAir());
            if(floor==42) assertTrue(blocks[51].is(Blocks.WATER));
        }
    }
}
