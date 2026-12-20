package org.realisticworldgen.fabric.volcanic;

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
import net.minecraft.world.level.block.LeafLitterBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import org.realisticworldgen.fabric.HostOreContent;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** VOLCANIC-UNDERWORLD VU-K1 (user pick 2026-10-27, "Ore C hair B"). The two blocks the Volcanic Depths could not make of
 *  vanilla: the diamond ore of its own chilled basalt, and the glass threads a lava lake spins. The tiles are the picked
 *  candidates, byte for byte.
 *
 *  <p>{@link #BASALT_DIAMOND_ORE} is one of the host ores (ORES-EVERY-ROCK OR-3): {@link HostOreContent} makes, registers and
 *  lists it, and it is vanilla diamond ore (strength 3, iron tool, 3 to 7 experience) with smooth basalt's sound and map
 *  colour. This class only keeps the old name for it.
 *
 *  <p>{@link #PELES_HAIR} IS vanilla's {@link LeafLitterBlock} (flat, no collision, one to four segments, a facing,
 *  replaceable, needs a sturdy face below): the strands are baked amber, so its models carry no tint index and nothing
 *  registers a colour provider for it. Glass sound, broken at once, drops only to shears or silk touch (its loot table). */
public final class VolcanicDepthsBlockContent {
    public static final ResourceKey<net.minecraft.world.level.biome.Biome> VOLCANIC_DEPTHS_BIOME=
            ResourceKey.create(Registries.BIOME,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"volcanic_depths"));
    private VolcanicDepthsBlockContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** The table's (diamond, smooth basalt) pair under its own id: {@link HostOreContent} builds, registers and lists it. */
    public static final Block BASALT_DIAMOND_ORE=HostOreContent.block("realistic_worldgen:basalt_diamond_ore");
    public static final Block PELES_HAIR=new LeafLitterBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("peles_hair")))
            .mapColor(MapColor.GOLD).replaceable().noCollision().instabreak().sound(BlockSoundSets.GLASS)
            .pushReaction(PushReaction.POPPED));

    /** Called from WorldgenContent.register so the in-memory tests, which have no mixins, register the same way the game does. */
    public static void register() {
        var hair=block("peles_hair",PELES_HAIR);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(hair);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
