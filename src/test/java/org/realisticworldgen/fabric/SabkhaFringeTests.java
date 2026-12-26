package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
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

    @Test void wetSabkhaOwnsOnlyTheNaturalSiltSurface() {
        var m=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        var packed=Blocks.PACKED_MUD.defaultBlockState();
        for(int[] p:new int[][]{{-1090,63,4027},{-1080,62,4050}}) {
            int x=p[0],y=p[1],z=p[2];
            var s=m.column(x,z);
            assertEquals(y,s.top(63));
            assertEquals(Sabkhas.Floor.MUD,Sabkhas.of(m).ground(s,x,z).floor());
            assertTrue(GroundCover.tidalSilt(m,s,x,y,z,packed));
            assertFalse(GroundCover.tidalSilt(m,s,x,y-1,z,packed));
            assertFalse(GroundCover.tidalSilt(m,s,x,y+1,z,packed));
            assertFalse(GroundCover.tidalSilt(m,s,x,y,z,Blocks.CLAY.defaultBlockState()));
        }
        // The wet grade crosses the exact sea datum. A strict height cut left a
        // one-block-wide packed stripe in the middle of this uninterrupted mud band.
        for(int x=-1091;x<=-1089;x++) {
            var s=m.column(x,4028);
            assertEquals(63,s.top(63));
            assertEquals(Sediment.SILT,s.sediment());
            assertEquals(Sabkhas.Floor.MUD,Sabkhas.of(m).ground(s,x,4028).floor());
            if(x==-1090) {
                assertEquals(63,s.height());
                assertEquals(63,s.water());
                assertTrue(GroundCover.tidalSilt(m,s,x,63,4028,packed));
            }
        }
        var dry=m.column(-1105,3996);
        assertEquals(Sabkhas.Floor.PACKED,Sabkhas.of(m).floor(dry,-1105,3996));
        assertFalse(GroundCover.tidalSilt(m,dry,-1105,63,3996,packed));
        // Same grade and sea level, two blocks away, outside the direct claim.
        var other=m.column(-1088,4027);
        assertEquals(Sediment.SILT,other.sediment());
        assertEquals(63,other.water());
        assertFalse(GroundCover.tidalSilt(m,other,-1088,other.top(63),4027,packed));
    }

    @Test void dryGrassSeamRemainsButChannelAndWetlandRemainTheirs() {
        double dry=Double.NEGATIVE_INFINITY;
        assertTrue(GroundCover.sabkhaFringe(sample(dry,4,0)));
        assertFalse(GroundCover.sabkhaFringe(sample(dry,1.3,0)));
        assertFalse(GroundCover.sabkhaFringe(sample(dry,4,Wetlands.BIOME_BAR)));
        assertTrue(GroundCover.sabkhaFringe(sample(dry,Math.nextUp(1.3),Math.nextDown(Wetlands.BIOME_BAR))));
    }
}
