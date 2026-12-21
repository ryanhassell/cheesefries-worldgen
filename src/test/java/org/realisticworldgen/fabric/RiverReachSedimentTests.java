package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverRapidBeds;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.Shores;
import org.realisticworldgen.planet.Wetlands;

import static org.junit.jupiter.api.Assertions.*;

class RiverReachSedimentTests {
    private static final PlanetModel PLANET = new PlanetModel(-8017371772679740918L,
            new PlanetConfig(4096, 32, 12, .7, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));

    private static RiverBedPainters.Column bed(int x, int z, PlanetModel.Sample sample, RiverRapidBeds.Cover rapid) {
        return new RiverBedPainters.Column(PLANET, null, sample, x, z, 63, null, null, false, null, null, false, rapid, null);
    }

    @Test void coarseReachCarriesItsGravelAcrossTheCellEdge() {
        assertReach(-1508, -375, 388, Sediment.VOLCANIC, Sediment.GRAVEL);
    }

    @Test void quietReachDoesNotInheritAnotherChannelsGravel() {
        assertReach(795, 1150, 821, Sediment.GRAVEL, Sediment.SAND);
    }

    private static void assertReach(int x, int z, int owner, Sediment local, Sediment expected) {
        var s = PLANET.column(x, z);
        var c = bed(x, z, s, RiverRapidBeds.at(PLANET, x, z, s));
        assertFalse(c.rapid.present());
        assertTrue(s.water() > 63 && s.top(63) < s.water());
        assertEquals(owner, c.where().cell());
        assertEquals(local, PLANET.rivers.bedSediment(PLANET.grid.cellAt(x, z), s.sediment()));
        assertEquals(expected, LegacyBedPainter.sediment(c));
    }

    @Test void exposedTuffBankKeepsItsGravelAcrossTheChunkAndCellEdge() {
        // The surface pass strips both steep shoulders to BEDROCK before laying the bank.
        for (int x : new int[]{-1665, -1664}) {
            int z = -358;
            var s = PLANET.column(x, z);
            assertEquals(x == -1665 ? 418 : 419, PLANET.grid.cellAt(x, z));
            assertEquals(419, PLANET.channelOwner(x, z));
            assertFalse(Double.isFinite(s.water()));
            assertTrue(s.channelDistance() >= 1 && s.channelDistance() < 2.5);
            assertEquals(87, s.top(63));
            assertEquals(86, (int) Math.floor(s.riverWater()));
            assertEquals(x == -1665 ? Sediment.VOLCANIC : Sediment.GRAVEL,
                    PLANET.rivers.bedSediment(PLANET.grid.cellAt(x, z), s.sediment()));
            assertEquals(Sediment.GRAVEL, LegacyBedPainter.bankSediment(PLANET, x, z, s));
        }
    }

    @Test void leaveWetlandMarginsAndDryChannelInteriorsAlone() {
        // Just west of the seam only the neighbouring coarse reach would supply gravel.
        for (var s : new PlanetModel.Sample[]{
                bank(1.1, Sediment.SAND, Wetlands.BIOME_BAR),
                bank(1.1, Sediment.ORGANIC, 0),
                bank(.9, Sediment.SAND, 0)}) {
            assertEquals(s.sediment(), LegacyBedPainter.bankSediment(PLANET, -1665, -358, s));
        }
    }

    private static PlanetModel.Sample bank(double distance, Sediment material, double wetland) {
        return new PlanetModel.Sample(87, Double.NEGATIVE_INFINITY, .6, .4, 0, 0, 0, 0, 0, 0,
                material, 0, 0, distance, 86, Double.NaN, 0, 0, 0, 0, wetland);
    }

    @Test void keepTidesStandingWaterUnmappedColumnsAndRapidOverrides() {
        int x = -1508, z = -375;
        assertEquals(Sediment.VOLCANIC, LegacyBedPainter.sediment(bed(x, z, water(63, 63, .5), RiverRapidBeds.Cover.NONE)));
        assertEquals(Sediment.VOLCANIC, LegacyBedPainter.sediment(bed(x, z, water(98, 92, .5), RiverRapidBeds.Cover.NONE)));
        assertEquals(Sediment.VOLCANIC, LegacyBedPainter.sediment(bed(x, z, water(92, Double.NaN, .5), RiverRapidBeds.Cover.NONE)));
        var edge = water(63, 63, 1);
        assertEquals(Shores.sediment(PLANET, x, z, edge), LegacyBedPainter.sediment(bed(x, z, edge, RiverRapidBeds.Cover.NONE)));
        var rapid = new RiverRapidBeds.Cover(RiverRapidBeds.Kind.GRAVEL, 821, .5, .5, 1, 0);
        assertEquals(Sediment.GRAVEL, LegacyBedPainter.sediment(bed(795, 1150, PLANET.column(795, 1150), rapid)));
    }

    private static PlanetModel.Sample water(double water, double river, double distance) {
        return new PlanetModel.Sample(water - 3, water, .6, .1, .8, 0, 0, 0, 0, 0,
                Sediment.VOLCANIC, 0, 0, distance, river, Double.NaN, 0, 0, 0, 0, 0);
    }
}
