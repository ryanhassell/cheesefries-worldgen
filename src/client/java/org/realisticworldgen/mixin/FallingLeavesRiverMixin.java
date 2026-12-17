package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FallingParticlesLeavesBlock;
import org.realisticworldgen.client.FallingLeavesRiver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * RIVER-LIFE design 3.8 (RL-18). The one place vanilla's leaf blocks ask a subclass to drop a leaf is the call to the
 * abstract {@code spawnFallingLeavesParticle} inside the private {@code makeFallingLeavesParticles} (which
 * {@code animateTick} runs), so wrapping that call covers {@code TintedParticleLeavesBlock},
 * {@code UntintedParticleLeavesBlock} and any subclass. A leaf over a river drops a {@code river_leaf} instead (in every
 * season, not only autumn); everything else calls the original.
 */
@Mixin(FallingParticlesLeavesBlock.class)
public abstract class FallingLeavesRiverMixin {
    @WrapOperation(method="makeFallingLeavesParticles",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/block/FallingParticlesLeavesBlock;spawnFallingLeavesParticle(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"))
    private void realistic_worldgen$riverLeaf(FallingParticlesLeavesBlock block,Level level,BlockPos pos,RandomSource random,
                                              Operation<Void> original) {
        if(!FallingLeavesRiver.spawn(level,pos,random))original.call(block,level,pos,random);
    }
}
