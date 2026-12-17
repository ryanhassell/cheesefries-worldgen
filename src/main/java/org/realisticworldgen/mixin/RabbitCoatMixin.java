package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.rabbit.Rabbit;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.realisticworldgen.fabric.season.RabbitCoats;
import org.realisticworldgen.planet.season.RabbitCoatRule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** SN-16c (SEASONS 4.9 E11). A rabbit in snow country wears the white coat through winter. Once per
 *  {@link RabbitCoatRule#CHECK_TICKS} ticks (staggered by the entity id) the server asks {@link RabbitCoats} whether it should,
 *  and switches the vanilla variant BROWN to WHITE and back; the coat it was born with is kept in
 *  {@code realistic_worldgen:coat}. Nothing of vanilla is removed or reordered: the check is added at the tail of the server AI
 *  step, and the tag rides on the save and load. Other variants (black, gold, salt, splotched, the killer bunny) are never
 *  read or written. */
@Mixin(Rabbit.class)
public abstract class RabbitCoatMixin {
    @Shadow
    private void setVariant(Rabbit.Variant variant) {}

    /** The coat before this mod whitened the rabbit; empty when it never did. */
    @Unique
    private String realisticWorldgen$coat = "";

    @Inject(method = "customServerAiStep", at = @At("TAIL"))
    private void realisticWorldgen$winterCoat(ServerLevel level, CallbackInfo callback) {
        var rabbit = (Rabbit) (Object) this;
        if ((rabbit.tickCount + rabbit.getId()) % RabbitCoatRule.CHECK_TICKS != 0) return;
        var uuid = rabbit.getUUID();
        realisticWorldgen$coat = RabbitCoats.check(level, rabbit.blockPosition(), rabbit.getVariant(), realisticWorldgen$coat,
                uuid.getMostSignificantBits() ^ uuid.getLeastSignificantBits(), this::setVariant);
    }

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void realisticWorldgen$saveCoat(ValueOutput output, CallbackInfo callback) {
        if (!realisticWorldgen$coat.isEmpty()) output.putString(RabbitCoats.COAT_TAG, realisticWorldgen$coat);
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void realisticWorldgen$loadCoat(ValueInput input, CallbackInfo callback) {
        realisticWorldgen$coat = input.getStringOr(RabbitCoats.COAT_TAG, "");
    }
}
