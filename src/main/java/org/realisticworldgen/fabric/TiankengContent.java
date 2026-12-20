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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/** R268: what a tiankeng has that vanilla does not. Its walls are the region's own limestone, its floor is fallen roof of
 *  the same, and its moss, ferns, large ferns, bushes, vines, glow lichen, mud, podzol and grass are all vanilla blocks,
 *  honest as they are; the beards of moss under its overhangs are the tepui's {@code realistic_worldgen:hanging_moss} ({@link TepuiContent#HANGING_MOSS}), which is
 *  already the right block in the right green. The one thing nothing stands in for is the fern rooted in a vertical face
 *  (R225), so that is the only block added here. */
public final class TiankengContent {
    private TiankengContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** A fern rooted in a crack of the pit's wall. */
    public static final WallFernBlock WALL_FERN=new WallFernBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("wall_fern"))).mapColor(MapColor.PLANT).replaceable()
            .noCollision().instabreak().sound(BlockSoundSets.GRASS).ignitedByLava().pushReaction(PushReaction.POPPED));
    /** The tiankeng floor's biome, for what has to know one from its biome rather than from the model. */
    public static final ResourceKey<Biome> TIANKENG_BIOME=ResourceKey.create(Registries.BIOME,id("tiankeng"));

    static void register() {
        var fern=block("wall_fern",WALL_FERN);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(fern));
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
