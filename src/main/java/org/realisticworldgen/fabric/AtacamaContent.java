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

/** R387 and R388: what the two coastal-desert biomes need that nothing already has, which is exactly two blocks.
 *
 *  Everything else on this ground is reused as R225 asks. The salt-cemented crust is this mod's own halite and gypsum
 *  from R249, because that is honestly what a crust of chloride and sulfate is and a third evaporite would be inventing
 *  a difference that is not there. The wind-cut ribs are the country's OWN rock, painted by the lithology the rest of
 *  the world is painted by, because a ventifact is not a new material -- it is the rock that was already there with the
 *  softer ground taken away from round it. The herb flush of a lomas is vanilla's grass, fern and flowers, because a
 *  flush of annual herbs after fog is exactly what vanilla's grass already is. */
public final class AtacamaContent {
    private AtacamaContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** R387. Desert pavement: the ground of a hyperarid plain, and the one surface no vanilla block is honest to.
     *
     *  It is not gravel and it is not stone. Where it effectively never rains, wind takes the fines away and leaves the
     *  coarse clasts behind, and they settle into ONE close-packed interlocking layer, a mosaic a single stone thick
     *  with no loose material between, sitting on the silt the wind could not lift. Left alone for ten thousand years
     *  they blacken: manganese and iron drawn out by what little dew there is bakes onto the upper faces as desert
     *  varnish, so the surface is dark brown to near black on top of stones that are pale grey where they break. That
     *  varnish, and the fact that the stones are FITTED rather than heaped, is what a player sees and what gravel
     *  cannot say. It takes a pickaxe, because it is cemented, and it does not fall. */
    public static final Block DESERT_PAVEMENT=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("desert_pavement")))
            .mapColor(MapColor.TERRACOTTA_BROWN).sound(BlockSoundSets.TUFF).strength(1.1F,3F).requiresCorrectToolForDrops()
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
    /** R388. The rootless fog plant. See {@link TillandsiaBlock}. */
    public static final TillandsiaBlock TILLANDSIA=new TillandsiaBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("tillandsia")))
            .mapColor(MapColor.TERRACOTTA_LIGHT_GRAY).noCollision().instabreak().sound(BlockSoundSets.AZALEA_LEAVES)
            .noOcclusion().ignitedByLava().pushReaction(PushReaction.POPPED));

    /** R387. The hyperarid desert's biome, for what has to know one from its biome rather than from the model. */
    public static final ResourceKey<Biome> HYPERARID_DESERT_BIOME=ResourceKey.create(Registries.BIOME,id("hyperarid_desert"));
    /** R388. The lomas's biome, likewise. The atmosphere lane's coast fog is gated on R215's kelp rather than on this, and
     *  the census measures how often the two agree; a client that wanted the band's own mark of a fog coast would find it
     *  by this key. */
    public static final ResourceKey<Biome> LOMAS_BIOME=ResourceKey.create(Registries.BIOME,id("lomas"));

    static void register() {
        var pavement=block("desert_pavement",DESERT_PAVEMENT);
        var tillandsia=block("tillandsia",TILLANDSIA);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(pavement);entries.accept(tillandsia);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
