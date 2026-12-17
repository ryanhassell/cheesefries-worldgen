package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.RiverRapidBeds;
import org.realisticworldgen.planet.RockFamily;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.Shores;

/**
 * The wet-bed painter the surface pass used before the RT-4 dispatch, moved here UNCHANGED: a rapid exposes the rock it cannot move
 * and leaves coarse gravel and cobble around it; every other bed takes the sediment class the transport and shore models assigned.
 * The BOULDER answer belongs to the existing model relief; this painter does not invent a solid obstacle.
 */
final class LegacyBedPainter {
    private LegacyBedPainter() {}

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
            if (c.laidClass == null) c.laidClass = c.rapid.present() ? Sediment.GRAVEL
                    : s.channelDistance() < 1 ? model.rivers.bedSediment(model.grid.cellAt(c.x, c.z), s.sediment())
                    : Shores.sediment(model, c.x, c.z, s);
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
