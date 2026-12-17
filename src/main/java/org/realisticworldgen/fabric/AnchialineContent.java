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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HangingMossBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/** R275: what an anchialine cave has that vanilla does not.
 *
 *  Its walls and its breakdown are the region's own limestone, its silt is clay, its crusts calcite, its chips gravel, its
 *  drowned stalactites vanilla dripstone, its glow lichen, moss, mud and vines vanilla's: all honest, all reused (R225).
 *  Three things nothing vanilla stands in for:
 *  <ul>
 *  <li>{@link #SALT_WATER}, the heavier sea water standing under the fresh lens. Vanilla has one water, and the whole
 *      subject of R275 is that there are two of them in the same cave with a boundary between;</li>
 *  <li>{@link #HALOCLINE}, that boundary. There is no vanilla block for a layer inside a body of water;</li>
 *  <li>{@link #CAVE_ROOTS}, the curtain of tree roots that comes down through the roof to drink at the fresh water.
 *      Vanilla's hanging roots are a single block stuck to a ceiling and do not hang; a vine is a leaf curtain that climbs
 *      a wall; weeping vines are a Nether plant. Nothing vanilla is a root three to ten blocks long dangling into water.
 *      Its RULE is vanilla's hanging moss, which is exactly a strand that hangs from a ceiling with a tip at its end, so
 *      the rule is reused and only the art is new.</li>
 *  </ul> */
public final class AnchialineContent {
    private AnchialineContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** The heavier salt water under the halocline. Water in every way that matters; replaced like water, swum through,
     *  dropping nothing, and moved by nothing but a bucket. No item, as water has none. */
    public static final SaltWaterBlock SALT_WATER=new SaltWaterBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("salt_water")))
            .mapColor(MapColor.WATER).replaceable().noCollision().noOcclusion().strength(100F).pushReaction(PushReaction.POPPED)
            .noLootTable().liquid().sound(SoundType.EMPTY).isValidSpawn(Blocks::never).isRedstoneConductor(Blocks::never)
            .isSuffocating(Blocks::never).isViewBlocking((state,level,pos,box)->false));
    /** The layer between the fresh water and the salt. */
    public static final HaloclineBlock HALOCLINE=new HaloclineBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("halocline")))
            .mapColor(MapColor.WATER).replaceable().noCollision().noOcclusion().strength(100F).pushReaction(PushReaction.POPPED)
            .noLootTable().liquid().sound(SoundType.EMPTY).isValidSpawn(Blocks::never).isRedstoneConductor(Blocks::never)
            .isSuffocating(Blocks::never).isViewBlocking((state,level,pos,box)->false));
    /** A curtain of tree roots hanging from a cave roof to the water. */
    public static final HangingMossBlock CAVE_ROOTS=new HangingMossBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("cave_roots"))).mapColor(MapColor.TERRACOTTA_BROWN).replaceable()
            .noCollision().instabreak().sound(SoundType.HANGING_ROOTS).ignitedByLava().pushReaction(PushReaction.POPPED));
    /** The anchialine cave's biome, for what has to know one from its biome rather than from the model -- including the
     *  blind cave fish and the cave olm (R291, R292), whose spawner is its {@code underground_water_creature} list. */
    public static final ResourceKey<Biome> ANCHIALINE_CAVE_BIOME=ResourceKey.create(Registries.BIOME,id("anchialine_cave"));

    static void register() {
        Registry.register(BuiltInRegistries.BLOCK,id("salt_water"),SALT_WATER);
        Registry.register(BuiltInRegistries.BLOCK,id("halocline"),HALOCLINE);
        var roots=block("cave_roots",CAVE_ROOTS);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(roots));
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
