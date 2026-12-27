package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;

/** Three building stones and four natural faces. Only the stones have BlockItems. */
public final class FieldMinerals {
    private FieldMinerals() {}

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);
    }

    private static Item.Properties item(String path) {
        return new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(path)));
    }

    public static final Item PENTLANDITE=new Item(item("pentlandite"));
    public static final Item ILMENITE=new Item(FieldMineralTrims.trim(item("ilmenite"),"ilmenite"));
    // Delegate plant use to vanilla, without giving the mineral any other bone meal recipes.
    public static final Item APATITE=new BoneMealItem(FieldMineralTrims.trim(item("apatite"),"apatite"));
    public static final Item SCHEELITE=new Item(FieldMineralTrims.trim(item("scheelite"),"scheelite"));
    public static final Item NICKEL_INGOT=new Item(FieldMineralTrims.trim(item("nickel_ingot"),"nickel"));

    private static BlockBehaviour.Properties stone(String path,MapColor color) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id(path)))
                .mapColor(color).sound(BlockSoundSets.STONE).instrument(NoteBlockInstrument.BASEDRUM)
                .requiresCorrectToolForDrops();
    }

    private static Block face(String path,MapColor color,Item sample) {
        return new Block(stone(path,color).strength(3,3)) {
            @Override protected ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean data) {
                return new ItemStack(sample);
            }
        };
    }

    public static final Block GABBRO=new Block(stone("gabbro",MapColor.DEEPSLATE).strength(1.8F,6));
    public static final Block ANORTHOSITE=new Block(stone("anorthosite",MapColor.QUARTZ).strength(1.8F,6));
    public static final Block PHOSPHORITE=new Block(stone("phosphorite",MapColor.TERRACOTTA_GRAY).strength(1.5F,6));
    public static final Block GABBRO_NICKEL_ORE=face("gabbro_nickel_ore",MapColor.DEEPSLATE,PENTLANDITE);
    public static final Block ANORTHOSITE_TITANIUM_ORE=face("anorthosite_titanium_ore",MapColor.QUARTZ,ILMENITE);
    public static final Block PHOSPHORITE_APATITE_ORE=face("phosphorite_apatite_ore",MapColor.TERRACOTTA_GRAY,APATITE);
    public static final Block SKARN_TUNGSTEN_ORE=face("skarn_tungsten_ore",MapColor.TERRACOTTA_BROWN,SCHEELITE);

    private static void rock(String path,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(path),block);
        var item=new BlockItem(block,item(path).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(path),item);
        item.registerBlocks(Item.BY_BLOCK,item);
    }

    private static boolean registered;
    static synchronized void register() {
        if(registered) return;
        registered=true;
        rock("gabbro",GABBRO);
        rock("anorthosite",ANORTHOSITE);
        rock("phosphorite",PHOSPHORITE);
        Registry.register(BuiltInRegistries.BLOCK,id("gabbro_nickel_ore"),GABBRO_NICKEL_ORE);
        Registry.register(BuiltInRegistries.BLOCK,id("anorthosite_titanium_ore"),ANORTHOSITE_TITANIUM_ORE);
        Registry.register(BuiltInRegistries.BLOCK,id("phosphorite_apatite_ore"),PHOSPHORITE_APATITE_ORE);
        Registry.register(BuiltInRegistries.BLOCK,id("skarn_tungsten_ore"),SKARN_TUNGSTEN_ORE);
        Registry.register(BuiltInRegistries.ITEM,id("pentlandite"),PENTLANDITE);
        Registry.register(BuiltInRegistries.ITEM,id("ilmenite"),ILMENITE);
        Registry.register(BuiltInRegistries.ITEM,id("apatite"),APATITE);
        Registry.register(BuiltInRegistries.ITEM,id("scheelite"),SCHEELITE);
        Registry.register(BuiltInRegistries.ITEM,id("nickel_ingot"),NICKEL_INGOT);
        for(var tab:java.util.List.of(CreativeModeTabs.NATURAL_BLOCKS,CreativeModeTabs.BUILDING_BLOCKS)) {
            CreativeModeTabEvents.modifyOutputEvent(tab).register(entries->{
                entries.accept(GABBRO);
                entries.accept(ANORTHOSITE);
                entries.accept(PHOSPHORITE);
            });
        }
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(entries->{
            entries.accept(PENTLANDITE);
            entries.accept(ILMENITE);
            entries.accept(APATITE);
            entries.accept(SCHEELITE);
            entries.accept(NICKEL_INGOT);
        });
    }
}
