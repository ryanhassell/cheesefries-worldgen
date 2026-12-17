package org.realisticworldgen.fabric;

import net.minecraft.world.entity.Entity;

/**
 * Per-entity river state (design 3.3.4), attached to every {@link Entity} by {@code mixin/EntityRiverStateMixin} and
 * created lazily, so an entity that never touches river water never allocates one. Mutated only by the side that
 * simulates the entity (3.3.5), so it needs no synchronization; the hot path reads and writes plain fields.
 *
 * <p>RL-14a uses {@code cx}, {@code cz}, {@code tick} and {@code travel}; {@code lee}, {@code blocked} and {@code beached}
 * are the slots RL-14b (lee, blocked) and RL-30 (beaching) fill.</p>
 */
public final class RiverEntityState {
    /** Implemented by the mixin on {@code Entity}; tests and non-mixed contexts see {@code instanceof} fail and get null. */
    public interface Holder {RiverEntityState realisticWorldgen$riverState();}

    /** Last sampled water velocity in blocks per tick (before the game-rule strength), and the tick it was sampled. */
    public double cx,cz;
    public int tick=Integer.MIN_VALUE;
    /** RL-14b: lee factor in [0,1] and boxed-in flag, cached for 4 ticks. RL-30: stuck on a bank, no push. */
    public double lee;
    public boolean blocked,beached;
    /** The entity tick at which {@code lee} and {@code blocked} were last probed (RiverLee caches them for 4 ticks). */
    public int leeTick=Integer.MIN_VALUE;
    /** Total horizontal distance the push has carried this entity, in blocks (salmon, otter and danger terms read it). */
    public double travel;

    /** The entity's state, created on first use; null when the mixin is not applied (unit tests, a vanilla Entity subclass). */
    public static RiverEntityState of(Entity entity) {
        return entity instanceof Holder holder?holder.realisticWorldgen$riverState():null;
    }

    /** Records one sample and the distance the push added this tick. */
    public void record(double cx,double cz,int tick,double pushed) {
        this.cx=cx;this.cz=cz;this.tick=tick;travel+=pushed;
    }
}
