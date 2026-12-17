package org.realisticworldgen.mixin;

import net.minecraft.world.entity.animal.fish.AbstractSchoolingFish;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Reads the private {@code AbstractSchoolingFish.leader} (javap, 26.3: {@code private AbstractSchoolingFish leader}, with
 * {@code isFollower()}, {@code startFollowing} and {@code stopFollowing} public but no getter), so a pod follower of the
 * salmon run (RL-20) can steer to its leader's slot and read the leader's stage.
 */
@Mixin(AbstractSchoolingFish.class)
public interface SchoolingFishLeaderAccessor {
    @Accessor("leader") AbstractSchoolingFish realisticWorldgen$leader();
}
