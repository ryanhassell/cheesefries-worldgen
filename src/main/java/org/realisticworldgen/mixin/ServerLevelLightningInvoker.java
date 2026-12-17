package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** F15. Vanilla's own choice of where a thunderstorm's bolt comes down, opened for calling and nothing else.
 *
 *  {@code ServerLevel.findLightningTargetAround} is protected, so the planet's bolts cannot reach it directly. It is
 *  the method that makes a lightning rod, and a living thing standing under open sky, draw a strike to themselves.
 *  Without it a rod beside a base does nothing and the bolt lands on the roof, and a bolt is the one thing in this
 *  feature that starts fires. The invoker runs that same vanilla lookup; {@link org.realisticworldgen.fabric.LocalLightningService}
 *  checks loading and rain on whatever it returns.
 *
 *  INVOKER, not an injection: there is no callback and no body is replaced, so this cannot change anything on its
 *  own. The method takes a column and returns a block, and nothing else is read. */
@Mixin(ServerLevel.class)
public interface ServerLevelLightningInvoker {
    @Invoker("findLightningTargetAround") BlockPos realisticWorldgen$findLightningTargetAround(BlockPos pos);
}
