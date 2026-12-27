package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class MudVolcanoLocatorTests {
    @Test void nearRejectsTheForestFringeButKeepsTheSameFieldsDryLanding() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var model=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        var kind=PlanetSites.kind("mud_volcanoes");
        var owner=new HolderOwner<Biome>() {};
        var forest=Holder.Reference.createStandAlone(owner,Biomes.FOREST);
        var mud=Holder.Reference.createStandAlone(owner,
                ResourceKey.create(Registries.BIOME,Identifier.parse(kind.biome())));
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),forest))));
        var source=new PlanetBiomeSource(climate,List.of(),Map.of(PlanetBiomeSource.Named.MUD_VOLCANOES,mud));
        source.bind(model);
        var zoom=new BiomeManager(source.createResolver(null),BiomeManager.obfuscateSeed(model.seed));

        // A real field at the edge of a 16-block search. Its dry apron passes both
        // the physical test and the raw biome quart, but the player stands in forest.
        var edge=new PlanetSites.Query(model,1708.5,3709.5,16,3,Long.MAX_VALUE);
        assertTrue(model.mudVolcanoes().claims(1719,110,3712));
        assertSame(mud,zoom.getNoiseBiome(1719>>2,110>>2,3712>>2));
        assertSame(forest,zoom.getBiome(1719,110,3712));
        var checked=edge.checking(kind,source);
        assertFalse(checked.matches(1719,110,3712));
        for(var hit:kind.search().find(checked).hits()) {
            var site=hit.site();
            assertSame(mud,zoom.getBiome(site.x(),site.y(),site.z()));
        }

        var nearby=new PlanetSites.Query(model,1716.5,3709.5,16,3,Long.MAX_VALUE);
        var site=kind.search().find(nearby.checking(kind,source)).hits().getFirst().site();
        assertSame(model.mudVolcanoes().field(1719,3712),model.mudVolcanoes().field(site.x(),site.z()));
        assertSame(mud,zoom.getBiome(site.x(),site.y(),site.z()));
        assertFalse(Double.isFinite(model.column(site.x(),site.z()).water()));
    }
}
