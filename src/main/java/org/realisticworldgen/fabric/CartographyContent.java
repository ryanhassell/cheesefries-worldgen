package org.realisticworldgen.fabric;

import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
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
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.SpyglassItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

public final class CartographyContent {
    private CartographyContent() {}

    /** The client installs a screen opener here. True selects the Atlas, false the Globe. */
    public static Consumer<Boolean> open = atlas -> {};
    public static Consumer<net.minecraft.world.item.ItemStack> openAtlas = stack -> open.accept(true);

    public static Consumer<BlockPos> aim = pos -> {};
    public static Predicate<Player> onStand = player -> false;

    private static void instrument(Identifier id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        var item = new BlockItem(block, new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id))
                .useBlockDescriptionPrefix().stacksTo(1));
        Registry.register(BuiltInRegistries.ITEM, id, item);
        item.registerBlocks(Item.BY_BLOCK, item);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(tab -> tab.accept(item));
    }

    static void register() {
        Item atlas = registerAtlas();
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"globe");
        instrument(id, new GlobeBlock(id));
        var standId = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "telescope_stand");
        var stand = new TelescopeStand(standId);
        instrument(standId, stand);
        stand.registerMount(standId);
        var lens=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"telescope");
        var telescope=Registry.register(BuiltInRegistries.ITEM,lens,new TelescopeItem(new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM,lens)).stacksTo(1)));
        var mirrorId = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "magic_mirror");
        var mirror = Registry.register(BuiltInRegistries.ITEM, mirrorId, new MagicMirrorItem(new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, mirrorId)).stacksTo(1).rarity(net.minecraft.world.item.Rarity.RARE)));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries -> {
            entries.accept(atlas);
            entries.accept(telescope);
            entries.accept(mirror);
        });
    }

    public static final class TelescopeItem extends SpyglassItem {
        TelescopeItem(Item.Properties settings) {super(settings);}
    }

    private static Item registerAtlas() {
        var id = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "atlas");
        var properties = new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).stacksTo(1);
        return Registry.register(BuiltInRegistries.ITEM, id, new Item(properties) {
            @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
                if (level.isClientSide() && player.isLocalPlayer()) openAtlas.accept(player.getItemInHand(hand));
                return InteractionResult.SUCCESS;
            }

            @Override public InteractionResult useOn(UseOnContext context) {
                var player = context.getPlayer();
                return player == null ? InteractionResult.PASS : use(context.getLevel(), player, context.getHand());
            }
        });
    }
}
