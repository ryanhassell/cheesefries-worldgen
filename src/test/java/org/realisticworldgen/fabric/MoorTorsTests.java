package org.realisticworldgen.fabric;

import com.mojang.serialization.Lifecycle;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Lithology;
import static org.junit.jupiter.api.Assertions.*;

class MoorTorsTests {
    private static PalettedContainerFactory factory;
    private static Holder<Biome> moor,plains;
    private static final LandBoulderBlocks.Palette ROCK=(unit,seed,x,y,z)->Blocks.GRANITE.defaultBlockState();

    private static Biome biome() {
        return new Biome.BiomeBuilder().temperature(.3f).downfall(.7f)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0).build())
                .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY).build();
    }

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry=new MappedRegistry<>(Registries.BIOME,Lifecycle.stable());
        plains=registry.register(Biomes.PLAINS,biome(),RegistrationInfo.BUILT_IN);
        moor=registry.register(ResourceKey.create(Registries.BIOME,MoorTors.MOOR),biome(),RegistrationInfo.BUILT_IN);
        registry.freeze();
        factory=PalettedContainerFactory.create(registry);
    }

    private static ProtoChunk plot(int cx,Holder<Biome> biome) {
        var c=new ProtoChunk(new ChunkPos(cx,0),UpgradeData.EMPTY,LevelHeightAccessor.create(96,48),factory,null);
        c.fillBiomes((x,y,z)->biome);
        c.setPersistedStatus(ChunkStatus.BIOMES);
        for(int x=cx*16;x<cx*16+16;x++) for(int y=118;y<=120;y++)
            c.setBlockState(new BlockPos(x,y,5),Blocks.STONE.defaultBlockState(),0);
        Heights.top(c,Heightmap.Types.WORLD_SURFACE_WG,0,5);
        return c;
    }

    private static MoorTors.Site site() {
        return new MoorTors.Site(new MoorTors.Crest(-1,120,5,0),new MoorTors.Run(1,0,30),
                Lithology.Unit.GRANITE,List.of(new MoorTors.Column(-1,5,120,127,false),
                new MoorTors.Column(0,5,120,125,false),new MoorTors.Column(12,5,120,121,true)));
    }

    @Test void weatherReadsBothSidesOfJointWithoutChangingTheInput() {
        var raw=new java.util.LinkedHashMap<Long,MoorTors.Column>();
        for(int x=-2;x<=0;x++) for(int z=4;z<=6;z++)
            raw.put(BlockPos.asLong(x,0,z),new MoorTors.Column(x,z,120,128,false));
        var loose=new MoorTors.Column(1,5,118,120,true);
        raw.put(BlockPos.asLong(1,0,5),loose);
        var worn=MoorTors.weather(raw);
        assertEquals(raw.size(),worn.size());
        assertTrue(worn.contains(loose));
        for(var c:worn) {
            var before=raw.get(BlockPos.asLong(c.x(),0,c.z()));
            assertEquals(before.ground(),c.ground());
            assertTrue(c.top()>c.ground()&&c.top()<=before.top());
            if(c.x()==-1&&c.z()==5) assertEquals(128,c.top());
            if(c.x()==0&&c.z()==6) assertTrue(c.top()<128);
        }
        assertEquals(128,raw.get(BlockPos.asLong(0,0,6)).top());
    }

    @Test void noWrappedWritesAtNegativeSeam() {
        var left=plot(-1,moor);
        var right=plot(0,moor);
        MoorTors.lay(site(),right,ROCK,7);
        MoorTors.lay(site(),left,ROCK,7);
        for(int x=-16;x<16;x++) for(int y=121;y<=128;y++) {
            var s=(x<0?left:right).getBlockState(new BlockPos(x,y,5));
            int high=x==-1?127:x==0?125:x==12?121:120;
            assertTrue(y<=high?s.is(Blocks.GRANITE):s.isAir());
        }
    }

    @Test void refusesWholeColumnOnCoverMissingSeatOrWrongBiome() {
        for(var block:List.of(Blocks.FERN,Blocks.WATER,Blocks.OAK_PLANKS,Blocks.SNOW,Blocks.AIR)) {
            var c=plot(0,moor);
            var occupied=new BlockPos(0,block==Blocks.AIR?119:121,5);
            c.setBlockState(occupied,block.defaultBlockState(),0);
            MoorTors.lay(site(),c,ROCK,7);
            assertTrue(c.getBlockState(occupied).is(block));
            for(int y=121;y<=125;y++)assertFalse(c.getBlockState(new BlockPos(0,y,5)).is(Blocks.GRANITE));
            assertTrue(c.getBlockState(new BlockPos(12,121,5)).is(Blocks.GRANITE));
        }
        var wrong=plot(0,plains);
        MoorTors.lay(site(),wrong,ROCK,7);
        assertTrue(wrong.getBlockState(new BlockPos(0,121,5)).isAir());
    }
}
