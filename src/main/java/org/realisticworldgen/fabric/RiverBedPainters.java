package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.Lithology;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverRapidBeds;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.Sands;
import org.realisticworldgen.planet.Sediment;

import java.util.function.Supplier;

/**
 * RIVER-TYPES-V2 RT-4 (section 4, W2-A1): the river bed painter dispatch. The surface pass asks {@link #paint} for the block of every
 * wet river-bed column; the answer comes from one painter per type FAMILY, the legacy painter being the default and the only one that
 * lays blocks until a later card installs its own. A family is one file ({@code GorgeBedPainters},
 * {@code TufaBedPainter}, {@code RiverDecorPainters}, {@code RareValleyPainters}, {@code SmallMeanderBedPainter},
 * {@code MultiThreadPainter}); the card that owns a family edits that file and never this one, so no two cards share a hunk.
 *
 * <p>The dispatch resolves a column's type (the governing reach, then {@link RiverTypes}) only once some family has installed a
 * painter, so with every family still a stub a world generates exactly as it did and pays nothing for the lookup.
 */
public final class RiverBedPainters {
    private RiverBedPainters() {}

    /** The painter families, one per file; {@link #LEGACY} is every type no family claims. */
    public enum Family {LEGACY, GORGE, TUFA, DECOR, RARE, SMALL_MEANDER, MULTI_THREAD}

    /** One painter: the block of one bed block of a column, or the legacy answer ({@link #legacy}). */
    @FunctionalInterface
    public interface Painter {
        BlockState paint(Column column);
    }

    /**
     * Everything a painter reads about one column, plus the two caches the surface pass shares between its branches
     * ({@link #laidClass}, {@link #sandLaid}). Built once per column, the first time a wet bed block is laid; {@link #y} and
     * {@link #depth} are set for each block.
     */
    public static final class Column {
        public final PlanetModel model;
        final WorldgenMaterials materials;
        public final PlanetModel.Sample sample;
        public final int x, z, sea;
        final Lithology.Profile profile;
        final Geology.Province province;
        final boolean rockStrata;
        final Deposits.MarbleColumn marble;
        final Lithology.Unit gravelSource;
        final boolean gravelExpanded;
        public final RiverRapidBeds.Cover rapid;
        private final Supplier<Sands> sands;
        /** The sediment class the column lays, found on its first block; shared with the bank branch of the surface pass. */
        Sediment laidClass;
        /** The column shore sand, found when first needed; shared with the other sand branches of the surface pass. */
        BlockState sandLaid;
        /** The block being laid: its Y and its depth below the top of the column. */
        public int y, depth;
        private RiverTypes.Where where;
        private boolean resolved;

        Column(PlanetModel model, WorldgenMaterials materials, PlanetModel.Sample sample, int x, int z, int sea, Lithology.Profile profile,
               Geology.Province province, boolean rockStrata, Deposits.MarbleColumn marble, Lithology.Unit gravelSource,
               boolean gravelExpanded, RiverRapidBeds.Cover rapid, Supplier<Sands> sands) {
            this.model = model;
            this.materials = materials;
            this.sample = sample;
            this.x = x;
            this.z = z;
            this.sea = sea;
            this.profile = profile;
            this.province = province;
            this.rockStrata = rockStrata;
            this.marble = marble;
            this.gravelSource = gravelSource;
            this.gravelExpanded = gravelExpanded;
            this.rapid = rapid;
            this.sands = sands;
        }

        Sands sands() {
            return sands.get();
        }

        /** The governing reach and parameter of the column, or null when it is not a river column (a lake, the sea, a shore). */
        public RiverTypes.Where where() {
            if (!resolved) {
                resolved = true;
                where = sample.channelDistance() < 1 && Double.isFinite(sample.riverWater()) ? RiverTypes.where(model, x, z) : null;
            }
            return where;
        }

        /** The river type of the column, or null (not a river column, or the reach is not typed). */
        public RiverType type() {
            var at = where();
            return at == null ? null : model.riverTypes().at(at.cell(), at.t());
        }
    }

    /** The legacy bed: exactly the answer the surface pass gave before the dispatch existed. */
    public static final Painter LEGACY = LegacyBedPainter::paint;

    /** The legacy answer for a column; a family painter that does not lay its own block returns this. */
    public static BlockState legacy(Column column) {
        return LegacyBedPainter.paint(column);
    }

    /** The family that paints a type, decided once here for every type (W2-A1). */
    public static Family familyOf(RiverType type) {
        return switch (type) {
            case GORGE, CASCADE, STEP_POOL, FALL_STAIRS -> Family.GORGE;
            case TUFA -> Family.TUFA;
            case SAND_BED, SPRING_CREEK, GEOTHERMAL, FROZEN -> Family.DECOR;
            case HANGING_FALLS, UNDERFIT, LAVA_FLOW, NATURAL_BRIDGE -> Family.RARE;
            case MEANDERING, CONFINED_MEANDER -> Family.SMALL_MEANDER;
            case WANDERING, BRAIDED, ANASTOMOSING -> Family.MULTI_THREAD;
            default -> Family.LEGACY;
        };
    }

    /** The painter of a type: its family painter, which is {@link #LEGACY} until that family card lands. */
    public static Painter of(RiverType type) {
        return switch (familyOf(type)) {
            case GORGE -> GorgeBedPainters.of(type);
            case TUFA -> TufaBedPainter.of(type);
            case DECOR -> RiverDecorPainters.of(type);
            case RARE -> RareValleyPainters.of(type);
            case SMALL_MEANDER -> SmallMeanderBedPainter.of(type);
            case MULTI_THREAD -> MultiThreadPainter.of(type);
            case LEGACY -> LEGACY;
        };
    }

    /** True once any family file has installed a painter of its own (the INSTALLED flag of each family file). */
    static boolean anyInstalled() {
        return GorgeBedPainters.INSTALLED || TufaBedPainter.INSTALLED || RiverDecorPainters.INSTALLED
                || RareValleyPainters.INSTALLED || SmallMeanderBedPainter.INSTALLED || MultiThreadPainter.INSTALLED;
    }

    private static final boolean DISPATCH = anyInstalled();

    /** The block of one wet bed block of the column ({@code column.y} and {@code column.depth} set): the family painter of the
     *  type of the column, else the legacy bed. */
    public static BlockState paint(Column column) {
        if (DISPATCH) {
            RiverType type = column.type();
            if (type != null) return of(type).paint(column);
        }
        return LegacyBedPainter.paint(column);
    }
}
