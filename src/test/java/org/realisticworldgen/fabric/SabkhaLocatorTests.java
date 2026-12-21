package org.realisticworldgen.fabric;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class SabkhaLocatorTests {
    private static final long SEED=-8017371772679740918L;
    private static final Identifier ID=Identifier.parse("realistic_worldgen:sabkha");
    private static final HolderOwner<Biome> OWNER=new HolderOwner<>() {};
    private static final Holder<Biome> FLAT=Holder.Reference.createStandAlone(OWNER,ResourceKey.create(Registries.BIOME,ID));
    private static final Holder<Biome> OTHER=Holder.Reference.createStandAlone(OWNER,
            ResourceKey.create(Registries.BIOME,Identifier.parse("minecraft:desert")));

    private static PlanetModel model(PlanetConfig.Topology topology) {
        return new PlanetModel(SEED,new PlanetConfig(4096,32,12,.7,1,.45,63,topology,true));
    }

    @Test void nearbyLandingNeedsBothItsOwnQuartAndTheDisplayedBiome() {
        // Two measured lattice points. The selected neighbouring quart lies outside the flat.
        var m=model(PlanetConfig.Topology.BOUNDED);
        var q=new PlanetSites.Query(m,17328.5,10192.5,16,3,Long.MAX_VALUE);
        NoiseBiomeResolver edge=(x,y,z)->(x==4331&&y==15&&z==2547)||(x==4299&&y==16&&z==2571)?OTHER:FLAT;
        var claim=q.sabkhaClaim(edge,ID);
        for(int[] p:new int[][]{{17328,65,10192},{17200,65,10288}}) {
            assertTrue(claim.at(p[0]>>2,p[1]>>2,p[2]>>2));
            assertFalse(claim.atBlock(p[0],p[1],p[2]));
        }
        assertTrue(claim.atBlock(17344,64,10176));
        assertTrue(claim.atBlock(17216,65,10304));
        assertFalse(q.sabkhaClaim((x,y,z)->OTHER,ID).atBlock(17344,64,10176));
        var expired=new PlanetSites.Query(m,0,0,16,1,Long.MIN_VALUE);
        assertFalse(expired.sabkhaClaim((x,y,z)->fail("expired lookup"),ID).atBlock(0,64,0));
    }

    @Test void wrappedZoomUsesTheCoordinatesThatTheCommandPrints() {
        var m=model(PlanetConfig.Topology.WRAPPED);
        var q=new PlanetSites.Query(m,4096.5,-.5,16,3,Long.MAX_VALUE);
        NoiseBiomeResolver source=(x,y,z)->x<512?FLAT:OTHER;
        assertTrue(new BiomeManager(source,BiomeManager.obfuscateSeed(SEED)).getBiome(0,65,-1).is(ID));
        assertFalse(q.sabkhaClaim(source,ID).atBlock(0,65,-1));
    }
}
