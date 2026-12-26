package org.realisticworldgen.fabric.season;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.mob.MobSpawns;

/**
 * Bees stay home in the cold (SEASONS 4.9 E11, SN-16a). In 26.3 vanilla keeps bees in with ONE environment attribute,
 * {@code BEES_STAY_IN_HIVE} (night, rain), read in two places: {@code BeehiveBlockEntity.releaseOccupant} (the hive lets a bee
 * out only when the attribute is false at the hive, unless the release is an emergency) and {@code Bee.wantsToEnterHive}
 * (every bee goal that sends a bee home, {@code BeeGoToHiveGoal}, {@code BeeEnterHiveGoal}, {@code BeeLocateHiveGoal},
 * asks it at the bee). The two mixins {@code SeasonBeehiveMixin} and {@code SeasonBeeMixin} add this gate to the value those
 * two reads see, so no second goal is needed: the vanilla goals already do the going home, and a duplicate would only
 * compete for the bee's movement.
 *
 * <p>The rule has a dead band so a bee does not flap at the threshold: the hive lets bees out only at
 * {@link #RELEASE_MIN_C} and above, and a bee already outside is called home only below {@link #HOME_BELOW_C}; between the
 * two a bee in stays in and a bee out keeps foraging. The temperature is the instant {@code SurfaceAir} at the hive or at the
 * bee ({@link FaunaClimate}'s cell sample, cached 100 ticks). It applies on this mod's planet only: a vanilla or foreign
 * level keeps vanilla's rule. Server thread.
 */
public final class BeeColdGate {
    /** The hive releases a bee only at this air temperature or warmer, degrees C. */
    public static final double RELEASE_MIN_C = 10.0;
    /** A bee outside is called home below this air temperature, degrees C. */
    public static final double HOME_BELOW_C = 6.0;

    private BeeColdGate() {}

    // ---------------------------------------------------------------- the pure rules

    /** True when the hive must keep its bees in: vanilla's reason, or air under {@link #RELEASE_MIN_C}. */
    public static boolean holdsInHive(boolean vanillaStayInHive, double airCelsius) {
        return vanillaStayInHive || airCelsius < RELEASE_MIN_C;
    }

    /** True when a bee outside should head home: vanilla's reason, or air under {@link #HOME_BELOW_C}. */
    public static boolean callsHome(boolean vanillaStayInHive, double airCelsius) {
        return vanillaStayInHive || airCelsius < HOME_BELOW_C;
    }

    // ---------------------------------------------------------------- the server reads (called by the mixins)

    /** The value the hive's release check sees at {@code hivePos}: vanilla's, or true where it is too cold for bees. */
    public static boolean hiveHolds(Level level, BlockPos hivePos, boolean vanillaStayInHive) {
        if (vanillaStayInHive) return true;
        Double air = airAt(level, hivePos);
        return air != null && holdsInHive(false, air);
    }

    /** The value a bee's {@code wantsToEnterHive} sees at its position: vanilla's, or true where it is too cold for bees. */
    public static boolean beeGoesHome(Level level, Vec3 beePos, boolean vanillaStayInHive) {
        if (vanillaStayInHive) return true;
        Double air = airAt(level, BlockPos.containing(beePos));
        return air != null && callsHome(false, air);
    }

    /** The instant air at a block on a planet level, or null where nothing seasonal is known (client, vanilla or foreign level). */
    private static Double airAt(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server) || !Seasons.serviceEnabled()) return null;
        // The climate remains available when effects are off. Check the live rule before reading it.
        if (MobSpawns.planet(server) == null || !SeasonRules.effectsEnabled(server.getServer())) return null;
        return FaunaClimate.at(server, pos).surfaceAirC();
    }
}
