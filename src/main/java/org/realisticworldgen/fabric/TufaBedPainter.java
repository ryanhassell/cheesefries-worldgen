package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.riverform.RiverMath;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.riverform.TufaDamLaw;

/**
 * RIVER-TYPES-V2 RT-7 (T15, the tufa-dam river; Plitvice, Krka, Havasu): the painter family of the tufa beds, behind the dispatch of
 * {@link RiverBedPainters}. A TUFA reach lays a rim of {@code TRAVERTINE} across its bed every 6 to 20 blocks, one or two blocks deep
 * where {@link TufaDamLaw} says the rim stands (round-shouldered, bowed downstream in lobes, spacing and size drawn from the renewal
 * law of L4, never a constant period), and calcite flecks on the floor of the pool behind each rim. Every block is a pure function
 * of (reach, arc position, lateral position), so two chunks agree on a rim that crosses their border.
 *
 * <p>WHAT THIS PAINTER CANNOT DO. It is asked for blocks that already exist: a wet bed block that the terrain left solid. It can
 * recolour the top of the bed into a rim, but it cannot lift the bed or step the water, because the bed height and the river's
 * water plane are the sampler's ({@code RiverNetwork}, {@code PlanetModel}), which RT-7 does not own. The law already holds the
 * lift (the rim height over the upstream bed) and the pool level ({@link TufaDamLaw.Dams#poolLevel}); the card that wires them into the
 * sampler reads them from there. Moss and hanging vines on a rim need a block above the water, which no painter lays.
 */
final class TufaBedPainter {
    private TufaBedPainter() {}

    /** True: this family lays its own bed. */
    static final boolean INSTALLED = true;

    /** Share of the pool floor's top block laid as calcite (ESTIMATE, tuned on pictures). */
    static final double POOL_FLECK = .35;
    private static final int SALT_FLECK = 0x7F1;

    private static final RiverBedPainters.Painter PAINTER = TufaBedPainter::paint;

    /** The painter of a type of this family. */
    static RiverBedPainters.Painter of(RiverType type) {
        return type == RiverType.TUFA ? PAINTER : RiverBedPainters.LEGACY;
    }

    /** What a bed block of a tufa column is: the rim, a calcite fleck of a pool floor, or the legacy bed. */
    enum Lay {RIM, POOL_FLECK, LEGACY}

    /** The decision, pure: {@code rim} whole blocks of rim at the column, whether the column lies in a pool, the block's depth below
     *  the top of the column and a hash in [0, 1). */
    static Lay decide(int rim, boolean pool, int depth, double hash) {
        if (depth < rim) return Lay.RIM;
        if (pool && depth == 0 && hash < POOL_FLECK) return Lay.POOL_FLECK;
        return Lay.LEGACY;
    }

    /** What the law says at one column: whole blocks of rim and whether the column lies in a pool. */
    record Reading(int rim, boolean pool) {
        static final Reading NONE = new Reading(0, false);
    }

    /** The law's answer at the block column {@code (x, z)} of the reach {@code at}: nothing beyond the channel itself (its half width and
     *  one block), where the projection onto the reach is ambiguous at a bend. */
    static Reading read(PlanetModel model, RiverTypes.Where at, int x, int z) {
        TufaDamLaw.Dams dams = model.riverTypes().tufaDams(model, at.cell());
        if (dams.isEmpty()) return Reading.NONE;
        double s = at.t() * dams.length();
        double u = RiverTypes.lateral(model, at.cell(), at.t(), x, z);
        if (Math.abs(u) > model.rivers.width(at.cell(), at.t(), 0) + 1) return Reading.NONE;
        return new Reading(dams.rimBlocks(s, u), !Double.isNaN(dams.poolLevel(s)));
    }

    /** One column's answer, kept per thread so the five blocks of a column ask the law once. */
    private static final class Memo {
        RiverBedPainters.Column column;
        Reading reading = Reading.NONE;
    }

    private static final ThreadLocal<Memo> MEMO = ThreadLocal.withInitial(Memo::new);

    /** The decision for the block being laid ({@code c.depth} set): the column's reading is kept per thread. */
    static Lay lay(RiverBedPainters.Column c) {
        Memo m = MEMO.get();
        if (m.column != c) {
            m.column = c;
            var at = c.where();
            m.reading = at == null ? Reading.NONE : read(c.model, at, c.x, c.z);
        }
        return decide(m.reading.rim(), m.reading.pool(), c.depth, RiverMath.unit(c.model.seed, c.x, c.z, SALT_FLECK));
    }

    static BlockState paint(RiverBedPainters.Column c) {
        return switch (lay(c)) {
            case RIM -> WorldgenContent.TRAVERTINE.defaultBlockState();
            case POOL_FLECK -> Blocks.CALCITE.defaultBlockState();
            case LEGACY -> RiverBedPainters.legacy(c);
        };
    }
}
