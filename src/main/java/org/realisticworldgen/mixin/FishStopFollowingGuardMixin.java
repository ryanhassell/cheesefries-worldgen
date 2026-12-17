package org.realisticworldgen.mixin;

import net.minecraft.world.entity.animal.fish.AbstractSchoolingFish;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Makes {@code AbstractSchoolingFish.stopFollowing()} a no-op for a fish that follows nobody (RL-20 crash fix). Vanilla's
 * method is {@code leader.removeFollower(); leader = null;}, and vanilla's {@code FollowFlockLeaderGoal.stop()} calls it
 * unconditionally: so when anything else (the salmon run's pod logic, another mod) has already dropped the leader while that
 * goal is running, the goal's own {@code stop()} dereferences a null and the ticking entity kills the server thread.
 * A fish that has no leader has nothing to stop following, so doing nothing is exactly right for every caller. The first
 * call still removes the follower from the leader's count once, so a double stop cannot decrement it twice either.
 */
@Mixin(AbstractSchoolingFish.class)
public abstract class FishStopFollowingGuardMixin {
    @Shadow private AbstractSchoolingFish leader;

    @Inject(method="stopFollowing",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$noLeaderNothingToStop(CallbackInfo callback) {
        if(leader==null) callback.cancel();
    }
}
