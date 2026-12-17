package org.realisticworldgen.mixin;

import net.minecraft.world.entity.animal.fish.AbstractSchoolingFish;
import org.realisticworldgen.fabric.mob.FishRheotaxisGoal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds ONE goal to vanilla's schooling fish after their own goals are registered (RL-20, 3.10 rheotaxis): river fish with no
 * other task face upstream. Nothing is removed or replaced. The goal itself refuses everything but salmon and cod in river
 * water, so a tropical fish or a cod in the sea pays one type check per goal-selector pass.
 */
@Mixin(AbstractSchoolingFish.class)
public abstract class FishRheotaxisMixin {
    @Inject(method="registerGoals",at=@At("TAIL"))
    private void realisticWorldgen$rheotaxis(CallbackInfo callback) {
        var fish=(AbstractSchoolingFish)(Object)this;
        fish.getGoalSelector().addGoal(6,new FishRheotaxisGoal(fish));
    }
}
