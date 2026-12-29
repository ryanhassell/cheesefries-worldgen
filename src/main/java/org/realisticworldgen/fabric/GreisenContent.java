package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;

public final class GreisenContent {
    private GreisenContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    public static final Block GREISEN=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("greisen"))).mapColor(MapColor.COLOR_LIGHT_GRAY)
            .sound(BlockSoundSets.STONE).strength(1.8F,6F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));

    static final GreisenPocketBlock POCKET=new GreisenPocketBlock(GREISEN);

    public static final Item MICA_FLAKE = new Item(new Item.Properties()
            .setId(ResourceKey.create(Registries.ITEM, id("mica_flake"))));
    public static final MicaCapacitorBlock CAPACITOR = new MicaCapacitorBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, id("mica_capacitor"))).mapColor(MapColor.METAL)
            .sound(BlockSoundSets.METAL).strength(2F, 4F).requiresCorrectToolForDrops());

    static void register() {
        Registry.register(BuiltInRegistries.BLOCK,id("greisen"),GREISEN);
        POCKET.register();
        var item=new BlockItem(GREISEN,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id("greisen"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("greisen"),item);item.registerBlocks(Item.BY_BLOCK,item);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(item));

        Registry.register(BuiltInRegistries.ITEM, id("mica_flake"), MICA_FLAKE);
        Registry.register(BuiltInRegistries.BLOCK, id("mica_capacitor"), CAPACITOR);
        var device = new BlockItem(CAPACITOR, new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM, id("mica_capacitor"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM, id("mica_capacitor"), device);
        device.registerBlocks(Item.BY_BLOCK, device);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(e -> e.accept(MICA_FLAKE));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(e -> e.accept(device));
    }
}
