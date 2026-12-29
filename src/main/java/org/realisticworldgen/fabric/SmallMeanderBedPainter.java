package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.CutoffPonds;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverMargins;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.riverform.RiverMath;
import org.realisticworldgen.planet.riverform.RiverType;

import java.util.Map;

/**
 * RIVER-TYPES-V2 RT-25c: the painter family of the small-stream meanders (MEANDERING and CONFINED_MEANDER stations), behind the dispatch of
 * {@link RiverBedPainters}, and the column reading ({@link #read}, called first by {@link RiverDecorPainters#read}) for what is not a wet bed block.
 *
 * <ul>
 * <li><b>Cut-off ponds and scars.</b> The loops RT-25a's L1 run abandoned ({@link CutoffPonds}): a young loop is a pond of mud at most 2 blocks
 *     deep with its uneven arms, an old one a swale of mud and grass at most 1 block deep. LOWERING only, off the live channel by 2 blocks,
 *     inside the valley floor.</li>
 * <li><b>Cut banks.</b> On the OUTER bank of a bend (the sign of the bend the sampler's own lateral gives, {@link RiverMargins#reach}) the first
 *     1 to 2.5 blocks beside the water are dirt, rooted dirt and coarse dirt, 2 or 3 blocks thick.</li>
 * <li><b>Point bars.</b> On the INNER bank sand and gravel in tongues that reach 1 to 4 blocks from the water, one block thick, on ground at most
 *     1.5 blocks over the river's plane; the wet bed beside the inner bank is sand and gravel too (the {@link #BAR_BED} painter).</li>
 * </ul>
 *
 * <p>Every answer is a pure function of (reach, arc position, lateral position, column), so two chunks agree across a border.
 */
final class SmallMeanderBedPainter {
    private SmallMeanderBedPainter() {}

    /** True: this family lays its own bed. */
    static final boolean INSTALLED = true;

    /** The cut bank reaches this far beside the water (1 to 2.5 blocks from the column hash) and is 2 or 3 blocks thick. */
    static final double CUT_OUT = 2.5;
    /** The bars reach this far beside the water, at most; and lie on ground at most this far over the river's plane. */
    static final double BAR_OUT = 4, BAR_RISE = 1.5;
    /** The bend (normalised, 0 to 1) from which a bank is a cut bank (outside) or a bar (inside). */
    static final double BEND_MIN = .22;
    private static final double SEARCH = 3.7;
    private static final int SALT = 0x25C1;

    private static final RiverBedPainters.Painter BAR_BED = SmallMeanderBedPainter::paintBed;

    /** The painter of a type of this family. */
    static RiverBedPainters.Painter of(RiverType type) {
        return type == RiverType.MEANDERING || type == RiverType.CONFINED_MEANDER ? BAR_BED : RiverBedPainters.LEGACY;
    }

    /** The wet bed of a meandering reach: sand and gravel against the inner bank where the point bar builds, else the legacy bed. */
    static BlockState paintBed(RiverBedPainters.Column c) {
        return pointBarBed(c) ? bar(c.model.seed, c.x, c.z) : RiverBedPainters.legacy(c);
    }

    static boolean pointBarBed(RiverBedPainters.Column c) {
        if (c.depth != 0 || !(c.sample.channelDistance() > .5)) return false;
        var reach = RiverMargins.reach(c.model, c.x, c.z);
        // A mapped bend can cross a lake at the same water level. Keep the lake's sediment there.
        return reach != null && -reach.bend() >= BEND_MIN
                && barPatch(c.model.seed, c.x, c.z) < Math.min(.9, -reach.bend() * 1.6)
                && !RiverTypes.standingWater(c.model, c.x, c.z, c.sample);
    }

    private static double barPatch(long seed, int x, int z) {
        return Noise.value(seed ^ 0x25B1L, x / 3.1, 0, z / 3.1) * .5 + .5;
    }

    /** A bar block: sand, with gravel where the second patch noise says the current was faster. */
    static BlockState bar(long seed, int x, int z) {
        return (Noise.value(seed ^ 0x25B2L, x / 4.3, 0, z / 4.3) * .5 + .5) > .56 ? Blocks.GRAVEL.defaultBlockState() : Blocks.SAND.defaultBlockState();
    }

    // ------------------------------------------------------------------------------------------------ the index

    /** True when the planet has a meandering station at all (built once). */
    private static boolean anyMeander(PlanetModel model) {
        return model.riverTypes().memo("smallmeander.any", () -> {
            var store = model.riverTypes();
            for (int slot = 0; slot < store.reachCount(); slot++) {
                for (int k = 0; k <= 16; k++) {
                    RiverType t = store.station(slot, k);
                    if (t == RiverType.MEANDERING || t == RiverType.CONFINED_MEANDER) return true;
                }
            }
            return false;
        });
    }

    // ------------------------------------------------------------------------------------------------ the reading

    /** The reading of a sampler column for this family, or null when it has nothing to say (the common case, which costs one hash lookup). */
    static RiverDecorPainters.Reading read(PlanetModel model, PlanetModel.Sample s, int x, int z) {
        var pond = CutoffPonds.of(model).at(x, z);
        if (pond != null && !Double.isFinite(s.water())) {
            if (dryChuteBed(pond, s, x, z)) return null; // RD-Z1: the dry bed of a chute loop is left to the terrain model, no scar
            var hollow = pondReading(pond, s, x, z);
            if (hollow != null) return hollow;
        }
        double cd = s.channelDistance();
        if (cd < 1 || cd >= SEARCH || Double.isFinite(s.water()) || !Double.isFinite(s.riverWater()) || s.height() > s.riverWater() + 3 || !anyMeander(model)) return null;
        var reach = RiverMargins.reach(model, x, z);
        if (reach == null || reach.fall()) return null;
        RiverType type = model.riverTypes().at(reach.from(), reach.t());
        if (type != RiverType.MEANDERING && type != RiverType.CONFINED_MEANDER) return null;
        double bend = reach.bend();
        double edge = (cd - 1) * model.rivers.width(reach.from(), reach.t(), 0);
        double sArc = reach.t() * model.rivers.reachLength(reach.from());
        double h = RiverMath.unit(model.seed, x, z, SALT);
        if (bend >= BEND_MIN) {
            // the cut bank: a face of dirt that stands over the water; its width wanders along the arc
            double wander = .55 + .45 * (Noise.value(model.seed ^ 0x25B3L, sArc / 9.0, 0, 0) * .5 + .5);
            double reachOut = (1 + (CUT_OUT - 1) * Math.min(1, bend * 1.4)) * wander;
            if (edge <= reachOut) return new RiverDecorPainters.Reading(s, RiverDecorPainters.Kind.CUTBANK, h < .5 ? 2 : 3, 0, false);
        } else if (-bend >= BEND_MIN && s.height() <= s.riverWater() + BAR_RISE) {
            // the point bar: tongues of sand and gravel on the inside, longer where the bend is tighter
            double tongue = 1 + (BAR_OUT - 1) * Math.min(1, -bend * 1.4) * (.35 + .65 * (Noise.value(model.seed ^ 0x25B4L, sArc / 6.0, 0, edge / 3.0) * .5 + .5));
            if (edge <= tongue) return new RiverDecorPainters.Reading(s, RiverDecorPainters.Kind.POINTBAR, edge < 1.2 ? 2 : 1, 0, false);
        }
        return null;
    }

    /** True for a hollowed, dry column of a CHUTE loop (RD-Z1): the only column the chute rule silences. A column of the loop's box that the pond
     *  builder did not hollow is not a chute bed and keeps the cut bank and point bar readings of the live channel beside it. */
    static boolean dryChuteBed(CutoffPonds.Pond pond, PlanetModel.Sample s, int x, int z) {
        if (!pond.loop.chute()) return false;
        double floor = pond.floor(x, z);
        return !Double.isNaN(floor) && floor < s.height() && Double.isNaN(pond.water(x, z));
    }

    /** The pond, scar or (RD-Z1) nothing of one hollowed column of a loop's pond record: a wet column is the POND, a dry column of a neck cutoff the
     *  SCAR, and the dry column of a CHUTE loop is not read at all (a chute loop's dry bed is not laid; its wet pools stay). */
    static RiverDecorPainters.Reading pondReading(CutoffPonds.Pond pond, PlanetModel.Sample s, int x, int z) {
        double floor = pond.floor(x, z);
        if (Double.isNaN(floor) || floor >= s.height()) return null;
        double water = pond.water(x, z);
        boolean wet = !Double.isNaN(water);
        if (!wet && pond.loop.chute()) return null;
        var kind = wet ? RiverDecorPainters.Kind.POND : RiverDecorPainters.Kind.SCAR;
        var raised = withHeightWater(s, floor, wet ? water : s.water());
        return new RiverDecorPainters.Reading(raised, kind, wet ? 2 : 1, wet ? 0 : (pond.isPond() ? 1 : 0), true);
    }

    // ------------------------------------------------------------------------------------------------ blocks

    /** The block of a kind of this family at depth {@code depth} below the top of the column, or null to leave the ground. */
    static BlockState lay(RiverDecorPainters.Kind kind, long seed, int x, int y, int z, int depth, double aux) {
        double h = RiverMath.unit(seed, x * 31L + y, z, SALT + 1 + depth);
        return switch (kind) {
            case POND -> depth == 0 ? Blocks.MUD.defaultBlockState() : (h < .3 ? Blocks.CLAY.defaultBlockState() : Blocks.MUD.defaultBlockState());
            case SCAR -> depth == 0 && h < (aux > .5 ? .62 : .38) ? Blocks.MUD.defaultBlockState() : null;
            case CUTBANK -> depth == 0 ? (h < .3 ? Blocks.ROOTED_DIRT.defaultBlockState() : h < .5 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.DIRT.defaultBlockState())
                    : (h < .15 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.DIRT.defaultBlockState());
            case POINTBAR -> bar(seed, x, z);
            default -> null;
        };
    }

    private static PlanetModel.Sample withHeightWater(PlanetModel.Sample s, double height, double water) {
        return new PlanetModel.Sample(height, water, s.temperature(), s.moisture(), s.continental(), s.age(), s.uplift(), s.flow(),
                s.basin(), s.plate(), s.sediment(), s.currentX(), s.currentZ(), s.channelDistance(), s.riverWater(), s.fallingWater(), s.spray(), s.rapid(),
                s.upwelling(), s.productivity(), s.wetland(), s.sand());
    }
}
