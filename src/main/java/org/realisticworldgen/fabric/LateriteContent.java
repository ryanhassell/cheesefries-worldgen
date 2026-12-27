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

public final class LateriteContent {
    private LateriteContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    public static final Block LATERITE=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("laterite"))).mapColor(MapColor.COLOR_RED)
            .sound(BlockSoundSets.STONE).strength(1.2F,4F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));

    static final Block BAUXITE=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("bauxite"))).mapColor(MapColor.TERRACOTTA_ORANGE)
            .sound(BlockSoundSets.STONE).strength(1.2F,4F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));

    static void register() {
        register("laterite",LATERITE);
        register("bauxite",BAUXITE);
    }
    private static void register(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(item));
    }
}
