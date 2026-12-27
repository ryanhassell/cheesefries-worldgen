package org.realisticworldgen.mixin;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.realisticworldgen.client.SampleDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only a local UI request. Null-viewer indexes, integrated server and ordinary stack queries stay vanilla. */
@Mixin(ItemStack.class)
abstract class SampleTooltipMixin {
    @Inject(method = "getTooltipLines", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$sampleTooltip(Item.TooltipContext context, Player viewer, TooltipFlag flag,
                                                  CallbackInfoReturnable<List<Component>> result) {
        if (!(viewer instanceof LocalPlayer)) return;
        var client = Minecraft.getInstance();
        if (!client.isSameThread() || viewer != client.player) return;
        var stack = (ItemStack)(Object)this;
        // Skip the entire build, including lore, advanced ID and the RETURN callback for ore descriptions.
        if (SampleDisplay.hidden(stack)) result.setReturnValue(SampleDisplay.lines(stack, flag));
    }
}
