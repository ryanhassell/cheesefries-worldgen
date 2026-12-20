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

    static void register() {
        Registry.register(BuiltInRegistries.BLOCK,id("greisen"),GREISEN);
        var item=new BlockItem(GREISEN,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id("greisen"))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id("greisen"),item);item.registerBlocks(Item.BY_BLOCK,item);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(item));
    }
}
