package org.realisticworldgen.mixin;

import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.animal.fish.Salmon;
import org.realisticworldgen.fabric.mob.SalmonRunGoal;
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
 *  {@link SalmonRunGoal} at priority 2: below vanilla's panic (0) and its swim (1), above its random swimming and its
 *  flock-following. A running fish yields to being hurt, which is right -- a salmon that ignored a drowned because it
 *  was busy running would be a worse animal, not a better one.
 *
 *  <h2>What is NOT added, and why that matters more</h2>
 *  Nothing is removed and nothing is replaced. The salmon keeps its drops, its bucket, its spawn egg, its breeding, its
 *  schooling, its size variants and its own spawn rules. No farm a player has built on vanilla salmon behaviour changes
 *  in any way. The goal itself refuses to do anything unless all three of these hold at once:
 *
 *  <ol>
 *  <li>it is the server side of a world this mod generated (any other dimension, a superflat, another mod's world, and
 *      the model lookup returns null);</li>
 *  <li>the run's window of days is open -- eight days of a thirty-two day year;</li>
 *  <li>this fish is standing in a river the drainage says runs to the sea, is cold enough and is not frozen.</li>
 *  </ol>
 *
 *  Outside all three, {@code canUse} is false at its first or second question and this feature costs a field read and a
 *  modulo. That is what "everywhere else the animal behaves exactly as vanilla does" means when it is enforced rather
 *  than promised.
 *
 *  Listed in {@code docs/COMPATIBILITY.md}, as R335 requires, because a mod that also touches Salmon is where the
 *  conflict will be. */
@Mixin(Salmon.class)
public abstract class PlanetSalmonMixin {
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
