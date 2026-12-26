package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ColorRGBA;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import org.realisticworldgen.planet.RockFamily;
import java.util.EnumMap;
import java.util.Map;

public final class RockContent {
    private RockContent() {}
    public static final net.minecraft.tags.TagKey<Block> GRAVELS_TAG=net.minecraft.tags.TagKey.create(Registries.BLOCK,id("gravels"));
    public static final net.minecraft.tags.TagKey<Block> ROCKS_TAG=net.minecraft.tags.TagKey.create(Registries.BLOCK,id("rocks"));
    /** This mod's own sands, beside its rocks and gravels: what a river lays on its bed where vanilla would lay sand. */
    public static final net.minecraft.tags.TagKey<Block> SANDS_TAG=net.minecraft.tags.TagKey.create(Registries.BLOCK,id("sands"));
    // NO-18a. A mineral face in the wall. Picking it gives the existing sample, never a placeable ore.
    static final Block SALTPETER_CRUST=new Block(properties("saltpeter_crust").mapColor(MapColor.SAND)
            .sound(BlockSoundSets.CALCITE).strength(.8F,3F).requiresCorrectToolForDrops()) {
        @Override protected ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean includeData) {
            return new ItemStack(NewOreItems.SALTPETER);
        }
    };
    private static final Map<RockFamily,Block> ROCKS=new EnumMap<>(RockFamily.class);
    private static final Map<RockFamily,Block> GRAVELS=new EnumMap<>(RockFamily.class);
    static {
        for(var family:RockFamily.values()) {
            var color=color(family);
            if(family.newRock) ROCKS.put(family,new Block(properties(family.id()).sound(BlockSoundSets.STONE)
                    .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM)
                    .mapColor(color).strength(hardness(family),6).requiresCorrectToolForDrops()));
            GRAVELS.put(family,new ColoredFallingBlock(new ColorRGBA(0xFF000000|color.col),
                    properties(family.id()+"_gravel").strength(.6F).sound(BlockSoundSets.GRAVEL).mapColor(color)
                            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.SNARE)));
        }
    }
    private static Identifier id(String name) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,name);}
    private static BlockBehaviour.Properties properties(String name) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id(name)));
    }
    private static float hardness(RockFamily family) {
        return switch(family) {case SHALE,LIMESTONE->1.2F;case GNEISS,DOLERITE->1.8F;default->1.5F;};
    }
    private static MapColor color(RockFamily family) {
        return switch(family) {
            case GRANITE->MapColor.TERRACOTTA_WHITE;
            case DIORITE,CALCITE,MARBLE->MapColor.QUARTZ;
            case LIMESTONE->MapColor.SAND;
            case SLATE,DEEPSLATE,BASALT,DOLERITE->MapColor.DEEPSLATE;
            case SHALE->MapColor.TERRACOTTA_CYAN;
            case TUFF->MapColor.TERRACOTTA_GRAY;
            default->MapColor.STONE;
        };
    }
    public static Block rock(RockFamily family) {
        var block=ROCKS.get(family);
        if(block==null) throw new IllegalArgumentException("Not a new rock: "+family);
        return block;
    }
    public static Block gravel(RockFamily family) {return GRAVELS.get(family);}
    private static void register(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);
        item.registerBlocks(Item.BY_BLOCK,item);
    }
    public static void register() {
        Registry.register(BuiltInRegistries.BLOCK,id("saltpeter_crust"),SALTPETER_CRUST);
        for(var family:RockFamily.values()) {
            if(family.newRock) register(family.id(),rock(family));
            register(family.id()+"_gravel",gravel(family));
        }
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            for(var family:RockFamily.values()) {
                if(family.newRock) entries.accept(rock(family));
                entries.accept(gravel(family));
            }
        });
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries->{
            for(var family:RockFamily.values()) if(family.newRock) entries.accept(rock(family));
        });
    }
}
