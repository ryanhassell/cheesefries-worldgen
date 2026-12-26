package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.GlacialLakes;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GlacialLakeLocatorTests {
    private final PlanetModel model=new PlanetModel(46,
            new PlanetConfig(16384,64,16,.5,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
    private final PlanetSites.Kind kind=PlanetSites.kind("glacial_flour_lakes");

    @Test void absentNamedBiomeKeepsThePhysicalLakeWithoutPromisingSilt() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Holder<Biome> base=Holder.Reference.createStandAlone(new HolderOwner<Biome>() {},
                ResourceKey.create(Registries.BIOME,Identifier.parse("minecraft:plains")));
        var climate=MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(
                List.of(Pair.of(Climate.parameters(0,0,0,0,0,0,0),base))));
        var source=new PlanetBiomeSource(climate,List.of());
        source.bind(model);
        assertFalse(source.hasGlacialFlourLakes());
        var q=new PlanetSites.Query(model,0,0,PlanetSites.wholePlanet(model),1,Long.MAX_VALUE);
        var site=kind.search().find(q.checking(kind,source)).hits().getFirst().site();
        assertEquals(-4864,site.x());
        assertEquals(3648,site.z());
        assertFalse(site.note().contains("silt"));
    }

    @Test void nearAtTheBankDoesNotRequireTheLakeCentreInRange() {
        var lakes=GlacialLakes.of(model);
        var lake=lakes.lakes().getFirst();
        assertTrue(Math.hypot(lake.x()+4863.5,lake.z()-3648.5)>550);
        assertEquals(lake.id(),lakes.bankLake(model.column(-4864,3648),-4864,3648));
        var q=new PlanetSites.Query(model,-4863.5,3648.5,16,1,Long.MAX_VALUE);
        var hit=kind.search().find(q).hits().getFirst();
        assertEquals(0,hit.distance());
        assertEquals(77,hit.site().y());
    }

    @Test void rejectedBankTriesAnotherLandingOnTheSameLake() {
        var lakes=GlacialLakes.of(model);
        double radius=PlanetSites.wholePlanet(model);
        var q=new PlanetSites.Query(model,0,0,radius,1,Long.MAX_VALUE,new PlanetSites.Claim() {
            public boolean at(int x,int y,int z) {return true;}
            @Override public boolean atBlock(int x,int y,int z) {return x!=-4864||z!=3648;}
        });
        var site=kind.search().find(q).hits().getFirst().site();
        assertTrue(q.matches(site.x(),site.y(),site.z()));
        assertEquals(lakes.lakes().getFirst().id(),lakes.claimant(model.column(site.x(),site.z()),site.x(),site.z()));
        var denied=new PlanetSites.Query(model,0,0,radius,1,Long.MAX_VALUE,(x,y,z)->false);
        assertTrue(kind.search().find(denied).hits().isEmpty());
    }
}
