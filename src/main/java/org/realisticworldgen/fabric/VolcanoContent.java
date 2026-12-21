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
import net.minecraft.util.ColorRGBA;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ColoredFallingBlock;
import net.minecraft.world.level.block.TallFlowerBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

public final class VolcanoContent {
    private VolcanoContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** The glassy ropy surface of a fresh pahoehoe flow: smooth basalt on every side but the top, which carries a rope band. */
    public static final Block PAHOEHOE_BASALT=new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("pahoehoe_basalt")))
            .mapColor(MapColor.COLOR_BLACK).sound(BlockSoundSets.BASALT).strength(1.25F,4.2F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));
    /** Volcanic ash on the ground, one to eight layers. */
    public static final AshLayerBlock ASH_LAYER=new AshLayerBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("ash_layer")))
            .mapColor(MapColor.COLOR_GRAY).sound(BlockSoundSets.SAND).strength(.2F).replaceable().forceSolidOff()
            .isViewBlocking((state,level,pos,box)->state.getValue(AshLayerBlock.LAYERS)>=AshLayerBlock.MAX_LAYERS)
            .pushReaction(PushReaction.POPPED));
    /** Weathered, iron-stained volcanic rock. */
    public static final Block OXIDE_ROCK=new OxideRockBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("oxide_rock")))
            .mapColor(MapColor.TERRACOTTA_ORANGE).sound(BlockSoundSets.STONE).strength(1.2F,3F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));
    /** VO-16c. Cinder: the dark loose lapilli of cones, rims and summits, a gravel that falls (the r2 FINAL tile, derived from
     *  vanilla gravel). Its dust colour is the tile's mean, 0x3B2D2B. It drops itself; there is no red in it. */
    public static final ColoredFallingBlock CINDER=new ColoredFallingBlock(new ColorRGBA(0xFF3B2D2B),
            BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("cinder"))).mapColor(MapColor.COLOR_BLACK)
                    .sound(BlockSoundSets.GRAVEL).strength(.6F).instrument(NoteBlockInstrument.SNARE));
    /** VO-16c. Fireweed: a two-tall pink flower of burnt and ashed ground, a vanilla {@link TallFlowerBlock} like the lilac. */
    public static final TallFlowerBlock FIREWEED=new TallFlowerBlock(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK,id("fireweed")))
            .mapColor(MapColor.PLANT).noCollision().instabreak().sound(BlockSoundSets.GRASS).offsetType(BlockBehaviour.OffsetType.XZ)
            .ignitedByLava().pushReaction(PushReaction.POPPED));
    /** The volcano biomes, for what has to know one from its biome rather than from the model: the client's steam. */
    public static final ResourceKey<Biome> VOLCANO_BIOME=ResourceKey.create(Registries.BIOME,id("volcano"));
    public static final ResourceKey<Biome> CALDERA_BIOME=ResourceKey.create(Registries.BIOME,id("caldera"));
    /** VO-18. The acid crater lake's biome: a stratovolcano's lake crater, turquoise water the player is hurt in ({@link AcidLakeService}). */
    public static final ResourceKey<Biome> CRATER_LAKE_BIOME=ResourceKey.create(Registries.BIOME,id("crater_lake"));

    /** The block a loose cover is laid as where it would hang over a cave's air: black cinder welded into basalt, ash into tuff. A falling block on a cave's roof pours into the cave the
     *  first time anything beside it changes; vanilla lays sandstone, not sand, on a roof for the same reason. Solid covers
     *  are themselves. */
    public static net.minecraft.world.level.block.state.BlockState welded(net.minecraft.world.level.block.state.BlockState laid) {
        if(!(laid.getBlock() instanceof net.minecraft.world.level.block.FallingBlock)) return laid;
        if(laid.is(CINDER)) return net.minecraft.world.level.block.Blocks.BASALT.defaultBlockState();
        return net.minecraft.world.level.block.Blocks.TUFF.defaultBlockState();
    }
    static void register() {
        var pahoehoe=block("pahoehoe_basalt",PAHOEHOE_BASALT);
        var ash=block("ash_layer",ASH_LAYER);
        var oxide=block("oxide_rock",OXIDE_ROCK);
        var cinder=block("cinder",CINDER);
        var fireweed=block("fireweed",FIREWEED);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(pahoehoe);entries.accept(ash);entries.accept(oxide);entries.accept(cinder);entries.accept(fireweed);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
