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
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

public final class SurfaceSixContent {
    private SurfaceSixContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** The moor shrub: green, flowering or old by {@link HeatherBlock#STAGE}. */
    public static final HeatherBlock HEATHER=new HeatherBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("heather"))).mapColor(MapColor.COLOR_PURPLE)
            .noCollision().instabreak().sound(BlockSoundSets.SWEET_BERRY_BUSH).noOcclusion().ignitedByLava()
            .offsetType(BlockBehaviour.OffsetType.XZ).pushReaction(PushReaction.POPPED));
    /** Vanilla's dry tall grass leaning downwind: one of eight headings by {@link WindCombedGrassBlock#HEADING}. */
    public static final WindCombedGrassBlock WIND_COMBED_GRASS=new WindCombedGrassBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("wind_combed_grass"))).mapColor(MapColor.COLOR_YELLOW)
            .noCollision().instabreak().sound(BlockSoundSets.GRASS).noOcclusion().ignitedByLava()
            .offsetType(BlockBehaviour.OffsetType.XZ).pushReaction(PushReaction.POPPED));

    static void register() {
        var heather=block("heather",HEATHER);
        var grass=block("wind_combed_grass",WIND_COMBED_GRASS);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(heather);entries.accept(grass);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
