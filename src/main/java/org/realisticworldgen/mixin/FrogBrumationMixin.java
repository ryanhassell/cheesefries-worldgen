package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.frog.Frog;
import net.minecraft.world.level.LevelAccessor;
import org.realisticworldgen.fabric.season.FrogBrumation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** SN-16b (SEASONS 4.9 E11). Frogs brumate: a refusal added to the natural spawn rule, and a quiet discard in the tick of a frog
 *  nobody is near. Both answer "as vanilla" where the level has no planet or the season rule is off ({@link FrogBrumation}).
 *
 *  <p>Checked against the R335 rules: nothing of vanilla's is removed or reordered (the spawn rule only ever turns a true into a
 *  false, and only for a NATURAL spawn on the server thread; chunk generation runs off-thread and is left alone); the tick
 *  hook is at the tail and is one modulo on nearly every call; listed in docs/COMPATIBILITY.md.</p> */
@Mixin(Frog.class)
public abstract class FrogBrumationMixin {
    @Inject(method = "checkFrogSpawnRules", at = @At("RETURN"), cancellable = true)
    private static void realisticWorldgen$notInTheCold(EntityType<? extends Animal> type, LevelAccessor level, EntitySpawnReason reason,
                                                       BlockPos pos, RandomSource random, CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValueZ() || reason != EntitySpawnReason.NATURAL || !(level instanceof ServerLevel server)) return;
        if (!FrogBrumation.spawnAllowedAt(server, pos)) result.setReturnValue(false);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void realisticWorldgen$brumate(CallbackInfo callback) {
        var frog = (Frog) (Object) this;
        if (frog.level() instanceof ServerLevel server) FrogBrumation.tick(server, frog);
    }
}
