package org.realisticworldgen.mixin;

import net.minecraft.world.entity.npc.villager.Villager;
import org.realisticworldgen.fabric.ProspectorRestock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Villager.class)
abstract class ProspectorRestockMixin {
    @Inject(method="restock",at=@At("TAIL"))
    private void realisticWorldgen$checkSurvey(CallbackInfo ci) {
        ProspectorRestock.check((Villager)(Object)this);
    }
}
