package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class PlanetSelectionRebindTests {
    @Test void savedSourceKeepsItsSelectionButUsesOnlyTheBoundPlanetsTerrain() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registries=VanillaRegistries.createWorldLookup();
        var json=registries.createSerializationContext(JsonOps.INSTANCE);
        var nbt=registries.createSerializationContext(NbtOps.INSTANCE);
        var codec=PlanetBiomeSource.CODEC.codec();
        // Older presets named these slots before any corresponding claim was enabled.
        var old=JsonParser.parseString("""
                {"preset":"minecraft:overworld","heather_moor":"minecraft:the_end",
                 "malpais":"minecraft:end_barrens","bubble_lakes":"minecraft:end_midlands"}
                """);
        var saved=codec.encodeStart(nbt,codec.parse(json,old).getOrThrow()).getOrThrow();
        var reused=codec.parse(nbt,saved).getOrThrow();
        var config=new PlanetConfig(4096,32,8,.55,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
        var a=new PlanetModel(847,config);
        var b=new PlanetModel(848,config);
        var first=reused.unboundCopy();
        var second=reused.unboundCopy();
        first.bind(a);
        second.bind(b);

        // One plains village candidate and one beach on A. Both claims disappear on B.
        for(int z:new int[]{-124,-160}) {
            int x=-240,ay=(int)(a.column(x*4,z*4).height()/4),by=(int)(b.column(x*4,z*4).height()/4);
            var onA=first.getNoiseBiome(x,ay,z,null);
            var onB=second.getNoiseBiome(x,by,z,null);
            assertTrue(onA.is(z==-124?Biomes.PLAINS:Biomes.BEACH));
            assertNotSame(onA,onB);
            reused.bind(a);
            assertSame(onA,reused.getNoiseBiome(x,ay,z,null));
            reused.bind(b);
            assertSame(onB,reused.getNoiseBiome(x,by,z,null));
            reused.bind(a);
            assertSame(onA,reused.getNoiseBiome(x,ay,z,null));
        }
        assertEquals(old,codec.encodeStart(json,reused.unboundCopy()).getOrThrow());
        assertEquals(saved,codec.encodeStart(nbt,reused).getOrThrow());

        // A different saved climate list need not include vanilla shore, marsh or river.
        var onlyDesert=JsonParser.parseString("""
                {"biomes":[{"biome":"minecraft:desert","parameters":{"temperature":0,"humidity":0,
                 "continentalness":0,"erosion":0,"weirdness":0,"depth":0,"offset":0}}]}
                """);
        var locked=codec.parse(json,onlyDesert).getOrThrow();
        var list=codec.encodeStart(nbt,locked).getOrThrow();
        var copy=codec.parse(nbt,list).getOrThrow().unboundCopy();
        assertEquals(1,copy.possibleBiomes().size());
        for(var planet:new PlanetModel[]{a,b,a}) {
            copy.bind(planet);
            assertTrue(copy.getNoiseBiome(-240,17,-124,null).is(Biomes.DESERT));
            assertTrue(copy.getNoiseBiome(-240,15,-160,null).is(Biomes.DESERT));
        }
        assertEquals(list,codec.encodeStart(nbt,copy).getOrThrow());
    }
}
