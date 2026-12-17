package org.realisticworldgen.mixin;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import org.realisticworldgen.fabric.VolcanicGasMobs;
import org.realisticworldgen.planet.VolcanicGas;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** VOLCANOES-V2 2.16 (VO-7): path finding keeps out of the volcanic gas. Every node's type comes from this one method, for
 *  walkers, swimmers and flyers alike, so the rule lives here: a block in gas of c >= .3 reads as {@code DAMAGING}
 *  (impassable) and from .05 as {@code DAMAGING_IN_NEIGHBOR} (malus 8); see {@link VolcanicGasMobs#pathType}. The planet's
 *  gas is read once when the context is made (a context is made per path), and is null off a planet of this mod. */
@Mixin(PathfindingContext.class)
public abstract class PathfindingContextGasMixin {
    @Unique private VolcanicGas realisticWorldgen$gas;
    @Unique private Level realisticWorldgen$level;

    @Inject(method="<init>",at=@At("TAIL"))
    private void realisticWorldgen$gas(CollisionGetter level,Mob mob,CallbackInfo ci) {
        realisticWorldgen$level=mob.level();
        realisticWorldgen$gas=VolcanicGasMobs.gasOf(mob.level());
    }

    @Inject(method="getPathTypeFromState",at=@At("RETURN"),cancellable=true)
    private void realisticWorldgen$keepOutOfGas(int x,int y,int z,CallbackInfoReturnable<PathType> cir) {
        var gas=realisticWorldgen$gas;
        if(gas==null) return;
        PathType was=cir.getReturnValue(),now=VolcanicGasMobs.pathType(was,realisticWorldgen$level,gas,x,y,z);
        if(now!=was) cir.setReturnValue(now);
    }
}
