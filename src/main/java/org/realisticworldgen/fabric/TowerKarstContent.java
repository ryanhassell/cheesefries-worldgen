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
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;

/** R382: what tower karst has that vanilla and this mod do not (R225).
 *
 *  ONE BLOCK, and only one, because almost everything a tower karst plain is made of already exists and is honest. The
 *  towers are the region's OWN limestone, bed for bed, so a wall shows the same partings the cliff beside it does (R177);
 *  the plain is dirt, grass, mud and clay, which is what an alluvial plain is; the caves under it take the dripstone that
 *  is already there; and the summits grow the jungle the biome plants. Inventing a rock for any of that would be drawing
 *  limestone twice.
 *
 *  What does NOT exist is the BLACK BAND. A limestone tower is grey-white, and for a few blocks either side of standing
 *  water it is nearly black: a film of cyanobacteria, endolithic algae and lichen that grows only where the rock is wet
 *  often enough, and nowhere else on it. That band is the single most recognisable thing about Ha Long and about the feet
 *  of the Guilin peaks, it is what makes the undercut visible at all from any distance, and there is no vanilla block for
 *  it -- deepslate and blackstone are the wrong rock and break wrong, tuff is grey, and the mod's own crusted quartzite is
 *  a tepui's sandstone. So the rock has two faces, as quartzite does (R381): the pale limestone a player finds when the
 *  black surface is broken, and the black film over it at the waterline. */
public final class TowerKarstContent {
    private TowerKarstContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** The mod's own limestone under its film of algae and lichen: the band at the waterline and the roof of the undercut. */
    public static final Block BLACKENED_LIMESTONE=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("blackened_limestone"))).mapColor(MapColor.COLOR_BLACK)
            .instrument(NoteBlockInstrument.BASEDRUM).sound(BlockSoundSets.STONE).strength(1.2F,6).requiresCorrectToolForDrops());

    /** The two biomes, for what has to know one from its biome rather than from the model. */
    public static final ResourceKey<Biome> TOWER_KARST_BIOME=ResourceKey.create(Registries.BIOME,id("tower_karst"));
    public static final ResourceKey<Biome> DROWNED_TOWER_KARST_BIOME=ResourceKey.create(Registries.BIOME,id("drowned_tower_karst"));

    static void register() {
        var blackened=block("blackened_limestone",BLACKENED_LIMESTONE);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->entries.accept(blackened));
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries->entries.accept(blackened));
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
