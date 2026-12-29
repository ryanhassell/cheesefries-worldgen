package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import org.realisticworldgen.fabric.SurveyNotes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MapItem.class)
abstract class SurveyNoteLockMixin {
    // Both taking the result and quick-moving it reach this server-only branch.
    @WrapOperation(method="onCraftedPostProcess",require=1,allow=1,at=@At(value="INVOKE",
            target="Lnet/minecraft/world/item/MapItem;lockMap(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/server/level/ServerLevel;)V"))
    private void realistic_worldgen$lockSurvey(ItemStack chart,ServerLevel level,Operation<Void> lock) {
        SurveyNotes.lock(chart,level,()->lock.call(chart,level));
    }
}
