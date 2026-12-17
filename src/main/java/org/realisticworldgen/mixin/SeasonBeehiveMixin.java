package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import org.realisticworldgen.fabric.season.BeeColdGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** SN-16a, R335. The hive's release decision: vanilla lets a bee out unless {@code BEES_STAY_IN_HIVE} is true at the hive
 *  (night, rain); the gate adds "air under 10 C" to that value ({@link BeeColdGate}). An addition to one read: the emergency
 *  release (a broken or smoked hive), the honey, the exit position and everything else in the method are untouched. */
@Mixin(BeehiveBlockEntity.class)
public abstract class SeasonBeehiveMixin {
    @ModifyExpressionValue(method="releaseOccupant",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/attribute/EnvironmentAttributeSystem;getValue(Lnet/minecraft/world/attribute/EnvironmentAttribute;Lnet/minecraft/core/BlockPos;)Ljava/lang/Object;"))
    private static Object realisticWorldgen$coldKeepsBeesIn(Object stay,@Local(argsOnly=true) Level level,
                                                            @Local(argsOnly=true,ordinal=0) BlockPos pos) {
        return BeeColdGate.hiveHolds(level,pos,(Boolean)stay);
    }
}
