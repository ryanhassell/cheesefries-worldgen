package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverRapidBeds;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.RockFamily;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.Shores;
import org.realisticworldgen.planet.Wetlands;
import org.realisticworldgen.planet.riverform.ChannelLayer;
import org.realisticworldgen.planet.riverform.RiverFeatures;

/**
 * The default wet-bed painter: a rapid exposes the rock it cannot move
 * and leaves coarse gravel and cobble around it; every other bed takes the sediment class the transport and shore models assigned.
 * The BOULDER answer belongs to the existing model relief; this painter does not invent a solid obstacle.
 */
final class LegacyBedPainter {
    private LegacyBedPainter() {}

    static Sediment sediment(RiverBedPainters.Column c) {
        if (c.rapid.present()) return Sediment.GRAVEL;
        var s = c.sample;
        var model = c.model;
        if (!(s.channelDistance() < 1)) return Shores.sediment(model, c.x, c.z, s);

        // A reach can cross a coarse cell border halfway through a pool. Use the
        // painter dispatch's cached owner for its bedload, retaining the old
        // fallback at tide level, beneath standing water and off mapped reaches.
        int cell = model.grid.cellAt(c.x, c.z);
        if (s.riverWater() > c.sea && Double.isFinite(s.water())) {
            var owner = c.where();
            if (owner != null && owner.cell() != cell && !RiverTypes.standingWater(model, c.x, c.z, s))
                cell = owner.cell();
        }
        return model.rivers.bedSediment(cell, s.sediment());
    }

    // The surface pass has already selected a bare, dry bank. Its sediment
    // follows the same reach as the wet bed across coarse map cell boundaries.
    static Sediment bankSediment(PlanetModel model, int x, int z, PlanetModel.Sample s) {
        int cell = model.grid.cellAt(x, z);
        if (s.channelDistance() >= 1 && s.wetland() < Wetlands.BIOME_BAR && s.sediment() != Sediment.ORGANIC) {
            long owner = model.channelOwner(x, z);
            // Rill keys identify a head, not a reach. Leave their original material alone.
            if (owner != ChannelLayer.NO_OWNER && !RiverFeatures.isRill(owner)) cell = ChannelLayer.reachOf(owner);
        }
        return model.rivers.bedSediment(cell, s.sediment());
    }

    static BlockState paint(RiverBedPainters.Column c) {
        var s = c.sample;
        var model = c.model;
        int y = c.y;
        BlockState laid;
        if (c.rapid.kind() == RiverRapidBeds.Kind.BOULDER) {
            laid = c.materials.lithology(c.profile.at(y), c.province, c.rockStrata && RockFamily.expandedBed(c.profile, y), c.marble, model.seed, c.x, y, c.z);
        } else if (c.depth == 0 && c.rapid.kind() == RiverRapidBeds.Kind.COBBLE) {
            laid = Blocks.COBBLESTONE.defaultBlockState();
        } else {
            // Braided/coarse channels and every rapid use the transported source rock's gravel; quiet beds keep
            // the sediment class assigned by the transport and shore models.
            if (c.laidClass == null) c.laidClass = sediment(c);
            laid = c.materials.sediment(c.laidClass, c.gravelSource, c.province, c.gravelExpanded, model.seed, c.x, y, c.z);
        }
        // R228. Where the palette lays plain sand on the sea's shore and bed, the sand is the one its grains
        // came from. Decided once per column, and only for sand: the grade stays the surf's (R167).
        if (laid.is(Blocks.SAND)) {
            if (c.sandLaid == null) c.sandLaid = WorldgenContent.sand(GroundCover.sand(c.sands(), c.sea, c.x, c.z, s)).defaultBlockState();
            laid = c.sandLaid;
        }
        return laid;
    }
}
