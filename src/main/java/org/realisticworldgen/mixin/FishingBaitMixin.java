package org.realisticworldgen.mixin;

import net.minecraft.world.entity.projectile.FishingHook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** R397. The two clocks a fishing hook counts down, opened for reading and writing, and nothing else.
 *
 *  R397 asks that salmon roe be "the best bait in the game for line fishing". Vanilla's fishing IS those two clocks --
 *  {@code timeUntilLured}, the wait for a fish to take an interest, and {@code timeUntilHooked}, the approach -- and
 *  bait is a thing that makes them run down faster. {@link org.realisticworldgen.fabric.Roe} ticks them a second time
 *  while an egg is on the hook.
 *
 *  ACCESSORS, not injections: there is no callback, no target method body and no injection point, so a mod that
 *  rewrites how fishing works cannot collide with this, and this cannot change anything on its own. */
@Mixin(FishingHook.class)
public interface FishingBaitMixin {
    @Accessor("timeUntilLured") int realisticWorldgen$lured();
    @Accessor("timeUntilLured") void realisticWorldgen$lured(int ticks);
    @Accessor("timeUntilHooked") int realisticWorldgen$hooked();
    @Accessor("timeUntilHooked") void realisticWorldgen$hooked(int ticks);
}
