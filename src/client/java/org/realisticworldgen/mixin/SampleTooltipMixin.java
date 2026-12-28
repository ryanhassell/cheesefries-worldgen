package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.TooltipDisplay;
import org.realisticworldgen.client.SampleDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only a local UI request. Null-viewer indexes, integrated server and ordinary stack queries stay vanilla. */
@Mixin(ItemStack.class)
abstract class SampleTooltipMixin {
    @Inject(method = "getTooltipLines", at = @At("HEAD"), cancellable = true)
    private void realistic_worldgen$sampleTooltip(Item.TooltipContext context, Player viewer, TooltipFlag flag,
                                                  CallbackInfoReturnable<List<Component>> result) {
        if (!realistic_worldgen$localReader(viewer)) return;
        var stack = (ItemStack)(Object)this;
        // Skip the entire build, including lore, advanced ID and the RETURN callback for ore descriptions.
        if (SampleDisplay.hidden(stack)) result.setReturnValue(SampleDisplay.lines(stack, flag));
    }

    @Unique
    private static boolean realistic_worldgen$localReader(Player viewer) {
        if (!(viewer instanceof LocalPlayer)) return false;
        var client = Minecraft.getInstance();
        return client.isSameThread() && viewer == client.player;
    }

    @WrapOperation(method = "getTooltipLines", require = 1, allow = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;addDetailsToTooltip(Lnet/minecraft/world/item/Item$TooltipContext;"
                    + "Lnet/minecraft/world/item/component/TooltipDisplay;Lnet/minecraft/world/entity/player/Player;"
                    + "Lnet/minecraft/world/item/TooltipFlag;Ljava/util/function/Consumer;)V"))
    private void realistic_worldgen$containerReader(ItemStack stack, Item.TooltipContext context, TooltipDisplay display,
                                                     Player viewer, TooltipFlag flag, Consumer<Component> lines,
                                                     Operation<Void> original) {
        if (stack.has(DataComponents.CONTAINER) && realistic_worldgen$localReader(viewer)) {
            SampleDisplay.withContainerReader(SampleDisplay::hidden,
                    () -> original.call(stack, context, display, viewer, flag, lines));
        } else {
            original.call(stack, context, display, viewer, flag, lines);
        }
    }
}

@Mixin(ItemContainerContents.class)
abstract class SampleContainerMixin {
    @WrapOperation(method = "addToTooltip", require = 1, allow = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;getHoverName()Lnet/minecraft/network/chat/Component;"))
    private Component realistic_worldgen$childName(ItemStack child, Operation<Component> original) {
        return SampleDisplay.hiddenInContainer(child) ? SampleDisplay.label() : original.call(child);
    }
}
