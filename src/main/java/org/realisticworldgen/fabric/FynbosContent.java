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

/** R392, R225. What a fynbos has that vanilla does not, which is five things and no more.
 *
 *  Three PLANTS, because the formation is named after what it is made of and vanilla has none of them: the reed-like
 *  restio that is its ground layer and is not a grass; the fine-leaved erica that is not any vanilla flower; and the
 *  king protea, whose head is the biggest flower in the game and stands two or three blocks over the ground on a woody
 *  frame, which nothing vanilla does at all.
 *
 *  Two blocks of the FIRE, which is the requirement: the rootstock a sprouting shrub comes back from and the ash a
 *  burn leaves — and burns in, because a burning column is the same block with {@link FynbosAshBlock#BURNING} set.
 *
 *  Everything else here is vanilla's and stays vanilla's. The poor sandy soil is podzol and bleached sand, which is
 *  exactly what a leached quartz-sand soil is and what a podzol is named for; the litter of an old stand is vanilla's
 *  leaf litter; the standing dead wood is its dead bush; the bunchgrass between the shrubs is its short grass. */
public final class FynbosContent {
    private FynbosContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** The reed-like ground layer, a seeder: killed outright by a fire and back from seed the fire opened. */
    public static final FynbosPlantBlock RESTIO=new FynbosPlantBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("restio"))).mapColor(MapColor.PLANT)
            .noCollision().instabreak().sound(BlockSoundSets.GRASS).noOcclusion().ignitedByLava()
            .pushReaction(PushReaction.POPPED).randomTicks(),false);
    /** The fine-leaved heath, a sprouter: the top burns off and the burl under it puts up new shoots. */
    public static final EricaBlock ERICA=new EricaBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("erica"))).mapColor(MapColor.COLOR_PINK)
            .noCollision().instabreak().sound(BlockSoundSets.SWEET_BERRY_BUSH).noOcclusion().ignitedByLava()
            .pushReaction(PushReaction.POPPED).randomTicks());
    /** The king protea: base, stem and head, two or three blocks of plant. */
    public static final ProteaBlock PROTEA=new ProteaBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("protea"))).mapColor(MapColor.TERRACOTTA_PINK)
            .noCollision().strength(.2F).sound(BlockSoundSets.AZALEA).noOcclusion().ignitedByLava()
            .pushReaction(PushReaction.POPPED).randomTicks());
    /** The lignotuber a sprouting shrub comes back from. */
    public static final FynbosRootstockBlock ROOTSTOCK=new FynbosRootstockBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("fynbos_rootstock"))).mapColor(MapColor.COLOR_BLACK)
            .strength(.6F).sound(BlockSoundSets.WOOD).noOcclusion().ignitedByLava()
            .pushReaction(PushReaction.POPPED).randomTicks());
    /** The ash a burn leaves, and the fire while it is still on the ground. */
    public static final FynbosAshBlock ASH=new FynbosAshBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("fynbos_ash"))).mapColor(MapColor.COLOR_GRAY)
            .noCollision().instabreak().sound(BlockSoundSets.SAND).noOcclusion().noLootTable()
            .lightLevel(FynbosAshBlock::light).pushReaction(PushReaction.POPPED).randomTicks());
    /** The fynbos biome, for what has to know one from its biome rather than from the model. */
    public static final ResourceKey<Biome> FYNBOS_BIOME=ResourceKey.create(Registries.BIOME,id("fynbos"));

    static void register() {
        var restio=block("restio",RESTIO);
        var erica=block("erica",ERICA);
        var protea=block("protea",PROTEA);
        var rootstock=block("fynbos_rootstock",ROOTSTOCK);
        var ash=block("fynbos_ash",ASH);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(restio);entries.accept(erica);entries.accept(protea);
            entries.accept(rootstock);entries.accept(ash);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
