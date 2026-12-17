package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.NetherPortalBlock;
import org.realisticworldgen.fabric.PlanetSeams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Folds a Nether portal's scaled destination onto a WRAPPED or CUBE planet before the engine searches for, or
 *  builds, the exit portal. There is no public hook between "scale the coordinate" and "find or create a portal
 *  here": the only adjustment vanilla applies is a world-border clamp, and a seamed planet has no border. Without
 *  this, Nether coordinates past a seam built the exit portal in ground outside the planet and the seam handler
 *  then carried the player off it. Head of one private method, planet levels only; every other level's target is
 *  returned untouched (PlanetSeams.foldPortalTarget). */
@Mixin(NetherPortalBlock.class)
public abstract class PlanetPortalMixin {
    @ModifyVariable(method="getExitPortal",at=@At("HEAD"),argsOnly=true,ordinal=1)
    private BlockPos planetFoldExitTarget(BlockPos target,@Local(argsOnly=true) ServerLevel destination) {
        return PlanetSeams.foldPortalTarget(destination,target);
    }
}
