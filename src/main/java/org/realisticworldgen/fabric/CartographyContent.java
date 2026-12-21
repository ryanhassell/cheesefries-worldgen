package org.realisticworldgen.fabric;

import java.util.function.Consumer;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

public final class CartographyContent {
    private CartographyContent() {}

    /** The client installs a screen opener here. True selects the Atlas, false the Globe. */
    public static Consumer<Boolean> open = atlas -> {};

    static void register() {
        Item atlas = register("atlas", true);
        Item globe = register("globe", false);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries -> {
            entries.accept(atlas);
            entries.accept(globe);
        });
    }

    private static Item register(String path, boolean atlas) {
        var id = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, path);
        var properties = new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).stacksTo(1);
        return Registry.register(BuiltInRegistries.ITEM, id, new Item(properties) {
            @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
                if (level.isClientSide() && player.isLocalPlayer()) open.accept(atlas);
                return InteractionResult.SUCCESS;
            }

            @Override public InteractionResult useOn(UseOnContext context) {
                var player = context.getPlayer();
                return player == null ? InteractionResult.PASS : use(context.getLevel(), player, context.getHand());
            }
        });
    }
}
