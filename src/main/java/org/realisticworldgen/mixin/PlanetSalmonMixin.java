package org.realisticworldgen.mixin;

import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.animal.fish.Salmon;
import org.realisticworldgen.fabric.mob.SalmonRunGoal;
import org.realisticworldgen.fabric.mob.SalmonStation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** R310, R335. Vanilla's salmon, EXTENDED.
 *
 *  R335 is precise about how: "a mixin or an added goal on the vanilla entity, never a second copy of the mob
 *  registered alongside it, and never a replacement entity type that breaks spawn eggs, existing worlds or other mods'
 *  expectations". This is exactly that, and it is the whole of what this mod does to a salmon: ONE goal, added at the
 *  tail of the constructor -- after {@code Mob}'s own {@code registerGoals} has run, so nothing vanilla registered is
 *  displaced and every vanilla goal keeps the priority it was given.
 *
 *  <h2>What is added</h2>
 *  {@link SalmonRunGoal} at priority 2. Vanilla panic remains above it and random swimming
 *  and flock following below it. Fry use their own goal. A run needs an eligible planet
 *  river, year round. Season affects supplemental density only.
 *
 *  Listed in {@code docs/COMPATIBILITY.md}, as R335 requires, because a mod that also touches Salmon is where the
 *  conflict will be. */
@Mixin(Salmon.class)
public abstract class PlanetSalmonMixin implements SalmonStation {
    @Override public SalmonStation.Motion realisticWorldgen$station() {
        return SalmonRunGoal.station((AbstractFish)(Object)this);
    }

    @Inject(method="<init>",at=@At("TAIL"))
    private void realisticWorldgen$theRun(CallbackInfo callback) {
        var fish=(AbstractFish)(Object)this;
        // Mob.registerGoals has already run by the time a subclass constructor reaches its tail, so this is an ADDITION
        // to a complete vanilla goal list rather than a race with it.
        var goals=((net.minecraft.world.entity.Mob)fish).getGoalSelector();
        // R397. The fry goal goes in FIRST at the same priority, so a fish that came out of a redd is a fry before it
        // is anything else; and the run goal refuses a tagged fry anyway, so the two can never both be true.
        goals.addGoal(2,new org.realisticworldgen.fabric.mob.FryGoal(fish));
        goals.addGoal(2,new SalmonRunGoal(fish));
    }
}
