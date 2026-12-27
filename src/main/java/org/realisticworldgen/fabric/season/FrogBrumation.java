package org.realisticworldgen.fabric.season;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.frog.Frog;
import org.realisticworldgen.fabric.mob.MobSpawns;
import org.realisticworldgen.planet.PlanetModel;

/**
 * Frogs brumate (SEASONS 4.9 E11, SN-16b). A frog is a cold-blooded animal: when the week's temperature at its feet is below
 * {@link #ACTIVE_FROM_C} it does not come out of the water, and a frog nobody is watching is quietly gone until the weather
 * turns. Three rules, all on the week temperature {@code tWeek'} of {@link FaunaClimate} at the animal's own height:
 * <ul>
 * <li>NO NATURAL SPAWN below {@link #ACTIVE_FROM_C} (the mixin on {@code Frog.checkFrogSpawnRules}, natural spawns only: a
 *     spawn egg, a spawner, breeding and a command are the player's choice and are never refused);</li>
 * <li>BRUMATION: a frog that is not persistent and is farther than {@link #WATCH_RANGE} blocks from every player is
 *     discarded, without a sound or a drop, once per {@link #CHECK_EVERY} ticks of its own life (the mixin on
 *     {@code Frog.tick});</li>
 * <li>FROGSPAWN follows the warmth: the spring pass of {@code RiverMarginLife} lays no clutch where the week is below
 *     {@link #SPAWN_FROM_C}, two degrees warmer than the frogs come out at, so the spawn is laid in the first warm water.</li>
 * </ul>
 * Where nothing seasonal is known (a level without a planet, or the season rule off) nothing here changes vanilla. The
 * decisions are pure functions of numbers so they are tested without a server.
 */
public final class FrogBrumation {
    /** The week temperature (C) from which frogs are about: below it they brumate and none spawns. */
    public static final double ACTIVE_FROM_C = 4;
    /** The week temperature (C) from which frogspawn is laid. */
    public static final double SPAWN_FROM_C = 6;
    /** A frog this near a player (blocks) is never removed. */
    public static final double WATCH_RANGE = 32;
    /** A frog is looked at once per this many ticks of its own life, spread by its entity id so a pond does not blink at once. */
    public static final int CHECK_EVERY = 200;

    private FrogBrumation() {}

    // ---------------------------------------------------------------- the pure rules

    /** Whether a frog may spawn naturally where the week is {@code tWeek} degrees. */
    public static boolean spawnAllowed(double tWeek) {return tWeek >= ACTIVE_FROM_C;}

    /** Whether frogspawn may be laid where the week is {@code tWeek} degrees. */
    public static boolean frogspawnAllowed(double tWeek) {return tWeek >= SPAWN_FROM_C;}

    /** Whether a frog is in its cold season: the week is under {@link #ACTIVE_FROM_C}. */
    public static boolean brumating(double tWeek) {return tWeek < ACTIVE_FROM_C;}

    /** The rule that removes a frog: cold, free of any claim of a player's, and unwatched. */
    public static boolean discardable(double tWeek, boolean claimed, double nearestPlayerDistance) {
        return brumating(tWeek) && !claimed && nearestPlayerDistance > WATCH_RANGE;
    }

    /** Whether a frog of this age and entity id is looked at now: once every {@link #CHECK_EVERY} ticks, spread by id. */
    public static boolean due(int tickCount, int entityId) {return Math.floorMod(tickCount + entityId, CHECK_EVERY) == 0;}

    // ---------------------------------------------------------------- the server reads

    private static PlanetModel activePlanet(ServerLevel level) {
        return level != null && SeasonRules.effectsEnabled(level.getServer()) ? MobSpawns.planet(level) : null;
    }

    private static double week(ServerLevel level, PlanetModel model, BlockPos pos) {
        return FaunaClimate.currentWeek(model, pos, Seasons.tick(level), SeasonService.liveField(level));
    }

    /** The natural spawn gate at a position (server thread); true where nothing seasonal is known. */
    public static boolean spawnAllowedAt(ServerLevel level, BlockPos pos) {
        PlanetModel model = activePlanet(level);
        return model == null || spawnAllowed(week(level, model, pos));
    }

    /** The frogspawn gate at a position (server thread); true where nothing seasonal is known. */
    public static boolean frogspawnAllowedAt(ServerLevel level, BlockPos pos) {
        PlanetModel model = activePlanet(level);
        return model == null || frogspawnAllowed(week(level, model, pos));
    }

    /** A frog's tick: now and then, quietly remove one that nobody is near in the cold. Server thread only. */
    public static void tick(ServerLevel level, Frog frog) {
        if (!due(frog.tickCount, frog.getId()) || !frog.isAlive()) return;
        // A saved leash can precede its holder during vanilla restoration.
        boolean claimed = frog.isPersistenceRequired() || frog.hasCustomName() || frog.mayBeLeashed() || frog.isPassenger()
                || frog.isVehicle() || frog.isInLove();
        // The nearest-player search uses a strict radius. Include players exactly at WATCH_RANGE.
        if (claimed || level.getNearestPlayer(frog, Math.nextUp(WATCH_RANGE)) != null) return;
        PlanetModel model = activePlanet(level);
        if (model != null && brumating(week(level, model, frog.blockPosition()))) frog.discard();
    }
}
