package org.realisticworldgen.fabric;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AtlasWaterTests {
    private static final int SEA=63;
    private static PalettedContainerFactory factory;

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry=new MappedRegistry<>(Registries.BIOME,Lifecycle.stable());
        registry.register(Biomes.PLAINS,new Biome.BiomeBuilder().temperature(-.5f).downfall(.6f)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build())
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY).build(),
                RegistrationInfo.BUILT_IN);
        registry.freeze();
        factory=PalettedContainerFactory.create(registry);
    }

    private static ProtoChunk sheet(int y,boolean covered) {
        var chunk=new ProtoChunk(new ChunkPos(0,0),UpgradeData.EMPTY,LevelHeightAccessor.create(48,32),factory,null);
        for(int z=2;z<16;z+=4) for(int x=2;x<16;x+=4) {
            var pos=new BlockPos(x,y,z);
            chunk.setBlockState(pos.below(),Blocks.WATER.defaultBlockState(),0);
            chunk.setBlockState(pos,Blocks.BRITTLE_ICE.defaultBlockState(),0);
            // Two votes suffice for a lake in a non-channel chunk.
            if(covered&&z==2&&x<=6) chunk.setBlockState(pos.above(),Blocks.SNOW.defaultBlockState(),0);
        }
        Heightmap.primeHeightmaps(chunk,ChunkStatus.FINAL_HEIGHTMAPS);
        return chunk;
    }

    @Test void snowCannotPromoteSeaIceToAnInlandLake() {
        for(int y:new int[]{SEA,SEA+1}) for(boolean covered:new boolean[]{false,true}) {
            var chunk=sheet(y,covered);
            int inland=0;
            for(int z=2;z<16;z+=4) for(int x=2;x<16;x+=4) {
                int top=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z);
                assertEquals(covered&&z==2&&x<=6?y+1:y,top);
                var pos=new BlockPos(x,top,z);
                var state=chunk.getBlockState(pos);
                assertTrue(AtlasWater.isFrozen(chunk,pos,state),"still frozen on the shore mask");
                if(AtlasWater.isFrozenAbove(chunk,pos,state,SEA)) inland++;
            }
            assertEquals(y==SEA?0:16,inland,"ice y="+y+", snow="+covered);
        }
    }

    @Test void theSeasonalSourceKeepsItsShallowShoreVoteUntilThaw() {
        var chunk=sheet(SEA+1,true);
        var p=new BlockPos(2,SEA+1,2);
        chunk.setBlockState(p.below(),Blocks.STONE.defaultBlockState(),0);
        var thin=new WinterIce(WinterIce.column(p),p.getY(),WinterIce.Stage.FREEZING,0);
        var hard=thin.advance(WinterIce.FREEZE,-3,false);
        var soft=hard.advance(hard.since()+1,1,false);
        var weak=soft.advance(soft.since()+WinterIce.SOFTEN,1,false);
        var cover=p.above();
        var snow=chunk.getBlockState(cover);
        for(var stage:List.of(thin,hard,soft,weak)) {
            var owned=List.of(stage);
            var ice=(stage.stage().solid()?Blocks.ICE:Blocks.BRITTLE_ICE).defaultBlockState();
            chunk.setBlockState(p,ice,0);
            assertNotNull(SeasonalIceService.surfaceReport(owned,cover,true,chunk::getBlockState));
            assertTrue(AtlasWater.isFrozenAbove(chunk,p,ice,Integer.MIN_VALUE,owned));
            assertTrue(AtlasWater.isFrozenAbove(chunk,cover,snow,SEA,owned));
            assertFalse(AtlasWater.isFrozenAbove(chunk,cover,snow,p.getY(),owned));
            assertFalse(AtlasWater.isFrozenAbove(chunk,cover,snow,SEA,List.of()));
        }
        assertNull(weak.advance(weak.since()+WinterIce.MELT,1,false));
        chunk.setBlockState(cover,Blocks.AIR.defaultBlockState(),0);
        chunk.setBlockState(p,Blocks.WATER.defaultBlockState(),0);
        assertTrue(SeasonalIceService.surfaceReport(List.of(),p,true,chunk::getBlockState).startsWith("Open water"));
        assertFalse(AtlasWater.isFrozenAbove(chunk,p,chunk.getBlockState(p),SEA,List.of(weak)));
    }

    @Test void noShallowIceVoteForDifferentColumnHeightOrBlock() {
        var chunk=sheet(SEA+1,false);
        var p=new BlockPos(2,SEA+1,2);
        chunk.setBlockState(p.below(),Blocks.STONE.defaultBlockState(),0);
        var brittle=Blocks.BRITTLE_ICE.defaultBlockState();
        for(var other:List.of(p.east(),p.below())) {
            var record=new WinterIce(WinterIce.column(other),other.getY(),WinterIce.Stage.FREEZING,0);
            assertFalse(AtlasWater.isFrozenAbove(chunk,p,brittle,SEA,List.of(record)));
        }
        var owned=List.of(new WinterIce(WinterIce.column(p),p.getY(),WinterIce.Stage.FREEZING,0));
        for(var other:List.of(Blocks.ICE,Blocks.FROSTED_ICE,Blocks.PACKED_ICE,Blocks.BLUE_ICE))
            assertFalse(AtlasWater.isFrozenAbove(chunk,p,other.defaultBlockState(),SEA,owned));
    }

    @Test void aDryShelfDoesNotBecomeAnInlandWaterVote() {
        var chunk=sheet(SEA+1,false);
        var pos=new BlockPos(2,SEA+1,2);
        for(var ice:new net.minecraft.world.level.block.Block[]{Blocks.BLUE_ICE,Blocks.PACKED_ICE,Blocks.SNOW_BLOCK})
            assertFalse(AtlasWater.isFrozenAbove(chunk,pos,ice.defaultBlockState(),SEA));
        chunk.setBlockState(pos.below(),Blocks.STONE.defaultBlockState(),0);
        assertFalse(AtlasWater.isFrozenAbove(chunk,pos,chunk.getBlockState(pos),SEA));
    }
}
