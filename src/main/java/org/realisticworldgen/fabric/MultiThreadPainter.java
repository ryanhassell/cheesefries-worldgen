package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.riverform.RiverMath;
import org.realisticworldgen.planet.riverform.RiverType;

/**
 * RIVER-TYPES-V2 RT-25b: the painter family of the multi-thread rivers (ANASTOMOSING, WANDERING; braided keeps the RT-19 bars), behind
 * the dispatch of {@link RiverBedPainters}. The wet bed of the family is the legacy bed (the type's own bed class: mud for the
 * anabranches, gravel for the wandering river); what this family adds is read from the sampler column ({@link #read}, called first by
 * {@link RiverDecorPainters#read}) for the ground that is not a wet bed block (a chute loop's dry bed is NOT read: it keeps the ground the
 * terrain model made, RD-Z1):
 *
 * <ul>
 * <li><b>Islands</b> of an ANASTOMOSING station: the ground the L2 island process lifted above the arms. Its rim is wet marsh (mud,
 *     packed mud, clay), then coarse dirt and podzol, and grass on the crown, two blocks deep. The reading is from how far the sampled
 *     height stands over the river plane ({@code height - water}), so the marsh fringe and the crown follow the relief of the island.</li>
 * <li><b>Mid bars</b> of a WANDERING station: gravel, coarse dirt and a little sand on the lifted ground of the wandering field.</li>
 * </ul>
 *
 * <p>Every answer is a pure function of (reach, arc position, lateral position, column), so two chunks agree across a border.
 */
final class MultiThreadPainter {
    private MultiThreadPainter() {}

    /** True: this family lays its own ground. */
    static final boolean INSTALLED = true;

    /** The ground over the river plane, blocks, under which an island column is marsh and from which it is dry crown. */
    static final double MARSH_UNDER = .35, BANK_UNDER = .62;
    private static final int SALT = 0x25B1;

    /** The painter of a type of this family: the wet bed is the legacy bed. */
    static RiverBedPainters.Painter of(RiverType type) {
        return RiverBedPainters.LEGACY;
    }

    // ------------------------------------------------------------------------------------------------ the reading

    /** True when the planet has an ANASTOMOSING or WANDERING station at all (built once). */
    static boolean anyMulti(PlanetModel model) {
        return model.riverTypes().memo("multithread.any", () -> {
            var store = model.riverTypes();
            for (int slot = 0; slot < store.reachCount(); slot++) {
                for (int k = 0; k <= 16; k++) {
                    RiverType t = store.station(slot, k);
                    if (t == RiverType.ANASTOMOSING || t == RiverType.WANDERING) return true;
                }
            }
            return false;
        });
    }

    /** The reading of a sampler column for this family, or null when it has nothing to say (the common case: one memo lookup). */
    static RiverDecorPainters.Reading read(PlanetModel model, PlanetModel.Sample s, int x, int z) {
        if (!anyMulti(model)) return null;
        // a lifted bar or island inside the channel envelope: dry top over a finite water plane
        if (s.channelDistance() >= 1 || s.height() < s.water() || !Double.isFinite(s.riverWater())) return null;
        var at = RiverTypes.whereEnvelope(model, x, z); // the reach and t the sampler lifted from, not the legacy owner
        if (at == null) return null;
        RiverType type = model.riverTypes().at(at.cell(), at.t());
        double over = s.height() - s.water();
        if (type == RiverType.ANASTOMOSING) return new RiverDecorPainters.Reading(s, RiverDecorPainters.Kind.ISLAND, 2, over, false);
        if (type == RiverType.WANDERING) return new RiverDecorPainters.Reading(s, RiverDecorPainters.Kind.MIDBAR, 1, over, false);
        return null;
    }

    // ------------------------------------------------------------------------------------------------ the growth on an island

    /** What grows on the ground of an island column, above its top block (laid by {@link RiverMarginDecoration} on the finished chunk). */
    enum Growth {NONE, REED, SHRUB, TREE, CANOPY}

    /** Chance per column of a tree trunk on a crown, of a shrub on bank and crown, of a reed on the wet rim. */
    static final double TREE_P = .018, SHRUB_P = .07, REED_P = .16;

    /** True when a tree stands (its trunk) at the column; a pure hash, so a neighbour column can tell whether its canopy reaches it. */
    static boolean treeSite(long seed, int x, int z) {
        return RiverMath.unit(seed, x * 31L + 7, z, SALT + 11) < TREE_P;
    }

    /** The growth of a column of an ISLAND by its height over the water ({@code over}, as {@link #island}); {@code treeBeside} is whether one
     *  of the four neighbouring columns is a tree site. The same column answers the same in every chunk. */
    static Growth growth(long seed, RiverDecorPainters.Kind kind, double over, int x, int z, boolean treeBeside) {
        if (kind != RiverDecorPainters.Kind.ISLAND) return Growth.NONE;
        if (over < MARSH_UNDER) return RiverMath.unit(seed, x * 31L + 3, z, SALT + 12) < REED_P ? Growth.REED : Growth.NONE;
        if (over >= BANK_UNDER && treeSite(seed, x, z)) return Growth.TREE;
        if (treeBeside) return Growth.CANOPY;
        return RiverMath.unit(seed, x * 31L + 5, z, SALT + 13) < SHRUB_P ? Growth.SHRUB : Growth.NONE;
    }

    /** The blocks of a growth from the block above the ground upward ({@code null}: leave what is there). A reed is two blocks tall. */
    static BlockState[] stack(Growth g) {
        var leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true);
        var log = Blocks.OAK_LOG.defaultBlockState();
        return switch (g) {
            case TREE -> new BlockState[] {log, log, log, leaves, leaves};
            case CANOPY -> new BlockState[] {null, null, leaves};
            case SHRUB -> new BlockState[] {leaves};
            case REED -> new BlockState[] {
                    WorldgenContent.BULRUSH.state(BulrushBlock.part(0, 2), false), WorldgenContent.BULRUSH.state(BulrushBlock.part(1, 2), false)};
            case NONE -> new BlockState[0];
        };
    }

    // ------------------------------------------------------------------------------------------------ blocks

    /** The block of a kind of this family at depth {@code depth} below the top of the column, or null to leave the ground. */
    static BlockState lay(RiverDecorPainters.Kind kind, long seed, int x, int y, int z, int depth, double aux) {
        double h = RiverMath.unit(seed, x * 31L + y, z, SALT + depth);
        return switch (kind) {
            case ISLAND -> island(h, depth, aux);
            case MIDBAR -> h < .62 ? Blocks.GRAVEL.defaultBlockState() : h < .86 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.SAND.defaultBlockState();
            default -> null;
        };
    }

    /** An island column by its height over the water: marsh at the rim, bank dirt, then the vegetated crown. */
    static BlockState island(double h, int depth, double over) {
        if (depth > 0) return over < MARSH_UNDER ? (h < .4 ? Blocks.CLAY.defaultBlockState() : Blocks.MUD.defaultBlockState()) : Blocks.DIRT.defaultBlockState();
        if (over < MARSH_UNDER) return h < .3 ? Blocks.PACKED_MUD.defaultBlockState() : Blocks.MUD.defaultBlockState();
        if (over < BANK_UNDER) return h < .5 ? Blocks.COARSE_DIRT.defaultBlockState() : h < .75 ? Blocks.PODZOL.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
        return h < .12 ? Blocks.PODZOL.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
    }
}
