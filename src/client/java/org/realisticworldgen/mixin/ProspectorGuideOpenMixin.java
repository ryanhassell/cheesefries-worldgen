package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.realisticworldgen.client.ProspectorGuideScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(ClientPacketListener.class)
abstract class ProspectorGuideOpenMixin {
    // Vanilla has already accepted this hand's book. Keep its exact reader on any miss.
    @ModifyArg(method = "handleOpenBook(Lnet/minecraft/network/protocol/game/ClientboundOpenBookPacket;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"),
            index = 0, require = 1, allow = 1)
    private Screen realistic_worldgen$openGuide(Screen vanilla, @Local ItemStack book) {
        if (vanilla == null || vanilla.getClass() != BookViewScreen.class || book.getCount() != 1
                || !book.is(Items.WRITTEN_BOOK) || !book.has(DataComponents.WRITTEN_BOOK_CONTENT)
                || !book.has(DataComponents.CUSTOM_DATA)) return vanilla;
        Screen guide = ProspectorGuideScreen.open(book.copy());
        return guide == null ? vanilla : guide;
    }
}
