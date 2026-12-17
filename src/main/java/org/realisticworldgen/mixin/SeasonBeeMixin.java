package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.season.BeeColdGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** SN-16a, R335. A bee's own wish to go home: vanilla's {@code wantsToEnterHive} reads {@code BEES_STAY_IN_HIVE} at the bee
 *  (night, rain) and every go-home goal asks it; the gate adds "air under 6 C" to that value ({@link BeeColdGate}). No goal
 *  is added: the vanilla goals already do the going home. */
@Mixin(Bee.class)
public abstract class SeasonBeeMixin {
    @ModifyExpressionValue(method="wantsToEnterHive",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/attribute/EnvironmentAttributeSystem;getValue(Lnet/minecraft/world/attribute/EnvironmentAttribute;Lnet/minecraft/world/phys/Vec3;)Ljava/lang/Object;"))
    private Object realisticWorldgen$coldCallsBeesHome(Object stay) {
        var bee=(Bee)(Object)this;
        return BeeColdGate.beeGoesHome(bee.level(),bee.position(),(Boolean)stay);
    }
}
