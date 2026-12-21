package org.realisticworldgen.client;

import org.realisticworldgen.fabric.VolcanoStatesPayload;
import org.realisticworldgen.planet.VolcanoClock.State;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * VOLCANOES-V2 2.9, card VO-30: when vanilla lava shows the cooling-crust look (the picked look A: black plates with thin
 * glowing cracks) and when it keeps vanilla's own sprites. Lava is never a new block or fluid: light, damage and flow stay
 * vanilla's, only the sprite the chunk mesh draws changes.
 *
 * <p>Pure and thread-free on purpose. The renderer ({@link LavaLookRender}) calls {@link #cooling} from chunk-mesh threads
 * with values it has read from the immutable {@link VolcanoStates} snapshot and the chunk's biome; nothing here touches
 * Minecraft.
 */
public final class LavaLook {
    private LavaLook() {}

    /** The biomes that are volcanic ground, as full ids: ONE key set (cinder_cones is gone with VO-13). */
    public static final Set<String> VOLCANIC_BIOMES = Set.of(
            "realistic_worldgen:volcano", "realistic_worldgen:caldera", "realistic_worldgen:obsidian_flow");
    /** Lava whose flow vector is shorter than this counts as still (a pool; vanilla's flow vector is 0 or unit length). */
    public static final double SLOW_FLOW = .3;
    /** Lava within this many blocks of an ERUPTING vent keeps vanilla's bright look. */
    public static final double VENT_RADIUS = 24;
    /** The look-A strips cooling_lava_a_0 .. cooling_lava_a_4. */
    public static final int VARIANTS = 5;
    /** The sprite can only change inside the vent's horizontal footprint. */
    public static final int DIRTY_CAP = (int)Math.ceil(VENT_RADIUS);

    public static boolean isVolcanicBiome(String biomeId) {return biomeId != null && VOLCANIC_BIOMES.contains(biomeId);}

    /**
     * The rule. Cooling crust shows only on lava in a volcanic biome that is a source or a slow cell, and only away from an
     * erupting vent. {@code distToEruptingVent} is the horizontal distance in blocks to the nearest ERUPTING vent
     * ({@link Double#POSITIVE_INFINITY} when none erupts).
     */
    public static boolean cooling(boolean volcanicBiome, double distToEruptingVent, boolean isSource, double flowLength) {
        if(!volcanicBiome) return false;
        if(!(isSource || flowLength < SLOW_FLOW)) return false;
        return distToEruptingVent > VENT_RADIUS;
    }

    /** Horizontal distance from (x, z) to the nearest ERUPTING summit in the snapshot, or infinity when none erupts. */
    public static double ventDistance(VolcanoStates.Snapshot snapshot, double x, double z) {
        double best = Double.POSITIVE_INFINITY;
        for(var e : snapshot.entries()) {
            if(e.state() != State.ERUPTING) continue;
            double dx = e.x() - x, dz = e.z() - z, d = Math.sqrt(dx * dx + dz * dz);
            if(d < best) best = d;
        }
        return best;
    }

    /** The look-A variant of a block position: a position hash, so a pool is a patchwork of the five, never a visible grid. */
    public static int variant(int x, int y, int z) {
        long h = x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x165667B19E3779F9L;
        h ^= h >>> 32; h *= 0xD6E8FEB86659FD93L; h ^= h >>> 32;
        return (int)Math.floorMod(h, (long)VARIANTS);
    }

    /** The edifices whose look may have changed between two snapshots: new, gone, or in a different state. */
    public static List<VolcanoStatesPayload.Entry> changed(VolcanoStates.Snapshot before, VolcanoStates.Snapshot after) {
        var out = new ArrayList<VolcanoStatesPayload.Entry>();
        boolean sameDimension = before.dimension().equals(after.dimension());
        for(var e : after.entries()) {
            var was = sameDimension ? before.byId(e.id()) : null;
            if(was == null || was.state() != e.state()) out.add(e);
        }
        if(sameDimension) for(var e : before.entries()) if(after.byId(e.id()) == null) out.add(e);
        return out;
    }

    /** Only the presence of an erupting vent at (x,z) can change cooling. Compare both
     *  ways so a stopped or relocated vent also restores the old footprint, even
     *  when the server sent the same id at a different wrapped image. */
    static List<VolcanoStatesPayload.Entry> changedVents(VolcanoStates.Snapshot before, VolcanoStates.Snapshot after) {
        var out = new ArrayList<VolcanoStatesPayload.Entry>();
        boolean same = before.dimension().equals(after.dimension());
        for(var e : after.entries())
            if(e.state() == State.ERUPTING && (!same || !eruptingAt(before, e.x(), e.z()))) out.add(e);
        for(var e : before.entries())
            if(e.state() == State.ERUPTING && (!same || !eruptingAt(after, e.x(), e.z()))) out.add(e);
        return out;
    }

    private static boolean eruptingAt(VolcanoStates.Snapshot snapshot, int x, int z) {
        for(var e : snapshot.entries())
            if(e.state() == State.ERUPTING && e.x() == x && e.z() == z) return true;
        return false;
    }

    /** Same radius as cooling(), at every height. The wider terrain plan is static. */
    public static int dirtyReach(VolcanoStatesPayload.Entry e) {
        return DIRTY_CAP;
    }
}
