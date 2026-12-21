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
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.SubBiomes;
import org.realisticworldgen.planet.Wetlands;

import static org.junit.jupiter.api.Assertions.*;

class SaltFlatFringeTests {
    static final double DRY=Double.NEGATIVE_INFINITY;
    static final long SEED=-8017371772679740918L;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static PlanetModel.Sample sample(double h,double water,double channel,double wetland,Sediment sediment) {
        return new PlanetModel.Sample(h,water,.56,.299,0,0,0,0,0,0,sediment,0,0,channel,
                DRY,Double.NaN,0,0,0,0,wetland);
    }

    @Test void saltQuartCannotStripExposedMarshSoil() {
        // Synthetic boundary. A vanilla dry key stands in for the pan without mod registration.
        var owner=new HolderOwner<Biome>() {};
        var pan=Holder.Reference.createStandAlone(owner,Biomes.DESERT);
        var swamp=Holder.Reference.createStandAlone(owner,Biomes.SWAMP);
        var zoom=new BiomeManager((x,y,z)->x*4+2<17584?pan:swamp,BiomeManager.obfuscateSeed(SEED));
        double strength=Wetlands.strength(63,63.05,0,0,.83,.299,.56,.3,6,0);
        assertTrue(strength>=Wetlands.BIOME_BAR&&strength<Wetlands.MATERIAL_BAR);
        var margin=sample(63.05,DRY,6,strength,Sediment.SILT);
        int y=margin.top(63);
        assertSame(swamp,zoom.getNoiseBiome(17584>>2,y>>2,10511>>2));
        assertSame(pan,zoom.getBiome(17584,y,10511));
        assertFalse(SubBiomes.saltFlat(margin,63));
        assertFalse(GroundCover.saltFlatCrust(margin,false,true));
    }

    @Test void keepRealPanAndDrySeamButNeverExtendIntoChannelOrWater() {
        var pan=sample(64.4,DRY,6,0,Sediment.EVAPORITE);
        assertTrue(GroundCover.saltFlatCrust(pan,SubBiomes.saltFlat(pan,63),false));
        var fringe=sample(64.4,DRY,6,0,Sediment.SAND);
        assertTrue(GroundCover.saltFlatCrust(fringe,false,true));
        assertFalse(GroundCover.saltFlatCrust(fringe,false,false));
        assertFalse(GroundCover.saltFlatCrust(sample(63.05,DRY,1.3,0,Sediment.SAND),false,true));
        assertFalse(GroundCover.saltFlatCrust(sample(62,63,6,0,Sediment.SAND),false,true));
    }
}
