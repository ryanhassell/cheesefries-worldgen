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
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/** R215: what a kelp forest has that vanilla does not. The forest itself is vanilla kelp, laid by KelpForestDecoration from
 *  its holdfast on the rock to the surface; the understory's red seaweed ({@link RedSeaweedBlock}) and the barrens' urchins
 *  ({@link SeaUrchinBlock}) are these two blocks, because nothing vanilla is either. */
public final class KelpForestContent {
    private KelpForestContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** Red seaweed, with seagrass's properties: water's map colour, replaceable, no collision, instant to break, wet grass sounds. */
    public static final RedSeaweedBlock RED_SEAWEED=new RedSeaweedBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("red_seaweed")))
            .mapColor(MapColor.WATER).replaceable().noCollision().instabreak().sound(BlockSoundSets.WET_GRASS).pushReaction(PushReaction.POPPED));
    /** A sea urchin, with a sea pickle's properties but for its colour and its sound: it breaks at once and a piston pops it off. */
    public static final SeaUrchinBlock SEA_URCHIN=new SeaUrchinBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("sea_urchin")))
            .mapColor(MapColor.COLOR_PURPLE).instabreak().sound(BlockSoundSets.CORAL_BLOCK).noOcclusion().pushReaction(PushReaction.POPPED));
    /** The kelp forest's biome, for what has to know a forest from its biome rather than from the model. */
    public static final ResourceKey<Biome> KELP_FOREST_BIOME=ResourceKey.create(Registries.BIOME,id("kelp_forest"));

    static void register() {
        var seaweed=block("red_seaweed",RED_SEAWEED);
        var urchin=block("sea_urchin",SEA_URCHIN);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{entries.accept(seaweed);entries.accept(urchin);});
    }
    private static BlockItem block(String name,net.minecraft.world.level.block.Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
