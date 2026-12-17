package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.MountainBeds;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RockFamily;
import org.realisticworldgen.planet.riverform.MountainBedLaw;
import org.realisticworldgen.planet.riverform.MountainBedLaw.Lay;
import org.realisticworldgen.planet.riverform.RiverType;

/**
 * RIVER-TYPES-V2 RT-5 (T1 gorge, T2 cascade, T3 step-pool): the painter family of the mountain beds, behind the dispatch of
 * {@link RiverBedPainters}.
 *
 * <ul>
 *   <li>GORGE lays the province's rock (the wall stone, {@code lithology}) instead of the transported sediment, and potholes cut into it:
 *       where {@link MountainBedLaw.Potholes} says the bed is cut {@code n} blocks, the top {@code n} bed blocks are water. The generator
 *       asks {@link #cutDepth} for the layer count, so a pothole deeper than the sediment layer is still reached.</li>
 *   <li>STEP_POOL lays a row of rock (boulders) along each step line of {@link MountainBedLaw.StepLines}: the line follows the crest the law
 *       drew, so it curves, and spans the wetted width; two blocks deep where the water falls over it.</li>
 *   <li>CASCADE shows rock between its boulders on a share of its top blocks ({@link MountainBedLaw#CASCADE_ROCK}); its boulders are
 *       {@code RiverBoulderLayout}'s, laid at twice the density.</li>
 * </ul>
 *
 * <p>WHAT THIS PAINTER CANNOT DO (as RT-7's): it paints and cuts blocks inside the sampler's bed, it does not raise the bed or step the
 * water plane (the sampler's, {@code RiverNetwork} / {@code PlanetModel}). The step crest's boulders stand up through
 * {@code RiverBoulderLayout.Kind.STEP_LINE}; the one-block fall of the water over a crest is {@link MountainBedLaw#waterDrop}'s
 * answer, kept as the line's {@code drop} (two blocks of rock where it is 1), not a stepped water surface.
 */
final class GorgeBedPainters {
    private GorgeBedPainters() {}

    /** True: this family lays its own bed. */
    static final boolean INSTALLED = true;


    private static final RiverBedPainters.Painter GORGE = GorgeBedPainters::paintGorge;
    private static final RiverBedPainters.Painter STEP_POOL = GorgeBedPainters::paintStepPool;
    private static final RiverBedPainters.Painter CASCADE = GorgeBedPainters::paintCascade;

    /** The painter of a type of this family. */
    static RiverBedPainters.Painter of(RiverType type) {
        return switch (type) {
            case GORGE -> GORGE;
            case STEP_POOL -> STEP_POOL;
            case CASCADE -> CASCADE;
            default -> RiverBedPainters.LEGACY;
        };
    }

    /** Blocks of pothole at a wet river column (0 unless a GORGE bed with a pothole under it): the generator's layer count. */
    static int cutDepth(PlanetModel model, PlanetModel.Sample sample, int x, int z) {
        return MountainBeds.cut(model, sample, x, z);
    }

    /** One column's reading, kept per thread so the blocks of a column ask the law once. */
    private static final class Memo {
        RiverBedPainters.Column column;
        MountainBeds.Reading reading = MountainBeds.Reading.NONE;
    }

    private static final ThreadLocal<Memo> MEMO = ThreadLocal.withInitial(Memo::new);

    private static MountainBeds.Reading reading(RiverBedPainters.Column c, RiverType type) {
        Memo m = MEMO.get();
        if (m.column != c) {
            m.column = c;
            var at = c.where();
            m.reading = at == null ? MountainBeds.Reading.NONE : MountainBeds.read(c.model, at, type, c.x, c.z);
        }
        return m.reading;
    }

    private static BlockState rock(RiverBedPainters.Column c) {
        return c.materials.lithology(c.profile.at(c.y), c.province, c.rockStrata && RockFamily.expandedBed(c.profile, c.y), c.marble, c.model.seed, c.x, c.y, c.z);
    }

    private static BlockState lay(RiverBedPainters.Column c, Lay lay) {
        return switch (lay) {
            case WATER_CUT -> Blocks.WATER.defaultBlockState();
            case ROCK -> rock(c);
            case LEGACY -> RiverBedPainters.legacy(c);
        };
    }

    static BlockState paintGorge(RiverBedPainters.Column c) {
        return lay(c, MountainBedLaw.gorge(reading(c, RiverType.GORGE).cut(), c.depth));
    }

    static BlockState paintStepPool(RiverBedPainters.Column c) {
        var r = reading(c, RiverType.STEP_POOL);
        return lay(c, MountainBedLaw.stepPool(r.line() >= 0, r.drop(), c.depth));
    }

    static BlockState paintCascade(RiverBedPainters.Column c) {
        return lay(c, MountainBedLaw.cascade(MountainBeds.cascadeField(c.model, c.x, c.z), c.depth));
    }
}
