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
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.GlacialLakes;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.Shores;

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

    @Test void volcanicSedimentReceivesFlourAcrossTheWholeLakeBed() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        int x=-5578,z=3568;
        var s=model.column(x,z);
        assertTrue(GlacialLakes.of(model).water(s,x,z));
        assertEquals(68,s.top(63));
        assertEquals(76,s.water());
        assertEquals(Sediment.VOLCANIC,Shores.sediment(model,x,z,s));
        // Both entries of sediment/volcanic are natural bed material at this lake.
        assertTrue(GlacialLakeBlocks.settlesOnBed(Blocks.TUFF.defaultBlockState()));
        assertTrue(GlacialLakeBlocks.settlesOnBed(Blocks.BASALT.defaultBlockState()));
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

    private static Glaciers.At tongue(double surface) {
        return new Glaciers.At(null,Glaciers.Part.ICE,surface,70,0,0,0,8,0,false,false,0,false,Double.NaN,null);
    }

    @Test void buriedBankRedirectsWithoutRelaxingRadiusOrZoom() {
        var mask=new PlanetSites.LakeClaim((x,y,z)->true,
                (x,z)->x==-4864&&z==3648?tongue(85):null);
        var q=new PlanetSites.Query(model,0,0,PlanetSites.wholePlanet(model),1,Long.MAX_VALUE,mask);
        var hit=kind.search().find(q).hits().getFirst().site();
        assertTrue(hit.x()!=-4864||hit.z()!=3648);
        assertTrue(q.matches(hit.x(),hit.y(),hit.z()));
        assertTrue(kind.search().find(new PlanetSites.Query(model,-4863.5,3648.5,0,1,Long.MAX_VALUE,mask)).hits().isEmpty());
        assertFalse(new PlanetSites.LakeClaim((x,y,z)->false,(x,z)->null).atBlock(-4864,77,3648));
    }

    @Test void waterOnlyClaimNeverReturnsAShaftEvenWithOpenSky() {
        var lakes=GlacialLakes.of(model);
        var waterOnly=new PlanetSites.Claim() {
            public boolean at(int x,int y,int z) {return true;}
            public boolean atBlock(int x,int y,int z) {return lakes.water(model.column(x,z),x,z);}
        };
        for(var claim:List.of(waterOnly,new PlanetSites.LakeClaim(waterOnly,(x,z)->null))) {
            var q=new PlanetSites.Query(model,0,0,PlanetSites.wholePlanet(model),1,Long.MAX_VALUE,claim);
            assertTrue(kind.search().find(q).hits().isEmpty());
        }
    }

    @Test void buriedAndIsolatedBanksFailWithinProbeBudget() {
        var count=new java.util.concurrent.atomic.AtomicInteger();
        var ice=new PlanetSites.LakeClaim(null,(x,z)->{
            count.incrementAndGet();
            return x==-4864&&z==3648?null:tongue(999);
        });
        var q=new PlanetSites.Query(model,-4863.5,3648.5,0,1,Long.MAX_VALUE,ice);
        assertTrue(kind.search().find(q).hits().isEmpty());
        assertTrue(count.get()>0);
        assertTrue(count.get()<=256+3*4*5,"bounded retries per lake");
        int before=count.get();
        var expired=new PlanetSites.Query(model,0,0,PlanetSites.wholePlanet(model),1,Long.MIN_VALUE,ice);
        assertFalse(kind.search().find(expired).complete());
        assertEquals(before,count.get());
    }

    @Test void clearPhysicalBankKeepsAnUnnamedLake() {
        var mask=new PlanetSites.LakeClaim(null,(x,z)->null);
        var q=new PlanetSites.Query(model,-4863.5,3648.5,16,1,Long.MAX_VALUE,mask);
        var hit=kind.search().find(q).hits().getFirst();
        assertEquals(0,hit.distance());
        assertFalse(hit.site().note().contains("silt"));
    }
}
