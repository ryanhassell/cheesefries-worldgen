package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sabkhas;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.Wetlands;

import static org.junit.jupiter.api.Assertions.*;

class SabkhaFringeTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static PlanetModel.Sample sample(double water,double channel,double wetland) {
        return new PlanetModel.Sample(Double.isFinite(water)?62:64,water,.6,.1,.8,0,0,0,0,0,
                Sediment.SAND,0,0,channel,Double.NEGATIVE_INFINITY,Double.NaN,0,0,0,0,wetland);
    }

    @Test void zoomCanCrossTheWaterlineButCannotClaimTheBed() {
        // Synthetic straight shore at the reported chunk edge. Two vanilla keys stand in
        // for the dry flat and the adjacent water so the fixture needs no custom registry.
        var owner=new HolderOwner<Biome>() {};
        var flat=Holder.Reference.createStandAlone(owner,Biomes.DESERT);
        var river=Holder.Reference.createStandAlone(owner,Biomes.RIVER);
        var zoom=new BiomeManager((x,y,z)->x*4+2<17584?flat:river,
                BiomeManager.obfuscateSeed(-8017371772679740918L));
        assertSame(river,zoom.getNoiseBiome(17584>>2,62>>2,10480>>2));
        assertSame(flat,zoom.getBiome(17584,62,10480));
        var channel=sample(63,.7,0);
        assertFalse(Sabkhas.band(channel,63));
        assertFalse(GroundCover.sabkhaFringe(channel));
        assertFalse(GroundCover.sabkhaFringe(sample(65,4,0)));
        // Within the tidal band, only the full rule can establish sea connectivity.
        var shallow=sample(63,4,0);
        assertTrue(Sabkhas.band(shallow,63));
        assertFalse(GroundCover.sabkhaFringe(shallow));
    }

    @Test void dryGrassSeamRemainsButChannelAndWetlandRemainTheirs() {
        double dry=Double.NEGATIVE_INFINITY;
        assertTrue(GroundCover.sabkhaFringe(sample(dry,4,0)));
        assertFalse(GroundCover.sabkhaFringe(sample(dry,1.3,0)));
        assertFalse(GroundCover.sabkhaFringe(sample(dry,4,Wetlands.BIOME_BAR)));
        assertTrue(GroundCover.sabkhaFringe(sample(dry,Math.nextUp(1.3),Math.nextDown(Wetlands.BIOME_BAR))));
    }
}
