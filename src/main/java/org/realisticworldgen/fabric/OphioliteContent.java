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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;

/** R176, R225. The ophiolite's two rocks: the lithology's ULTRAMAFIC units, the mantle rock a suture has pushed up.
 *
 *  THEY ARE REGISTERED HERE RATHER THAN BEING BORROWED because R176 requires one block per rock unit and vanilla has
 *  neither. There is no green rock in Minecraft at all -- moss is a plant and emerald is a gem -- and there is no
 *  granular olive-brown one either; painting serpentinite as deepslate would make an ophiolite invisible. Both go into
 *  the {@code lithology/*} tags, so they are ordinary rock units from the surface builder's point of view and a player
 *  cutting down through a body meets them in order. */
public final class OphioliteContent {
    private OphioliteContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** Sheared, waxy, dark green: most of what is left at the surface of an ophiolite. */
    public static final Block SERPENTINITE=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("serpentinite"))).mapColor(MapColor.COLOR_GREEN)
            .sound(BlockSoundSets.TUFF).strength(1.3F,5F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));
    /** Coarse, granular, olive-brown: the unaltered mantle rock in the core of a body. */
    public static final Block PERIDOTITE=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("peridotite"))).mapColor(MapColor.TERRACOTTA_GREEN)
            .sound(BlockSoundSets.DEEPSLATE).strength(2.2F,7F).requiresCorrectToolForDrops()
            .instrument(NoteBlockInstrument.BASEDRUM));

    static void register() {
        var serpentinite=block("serpentinite",SERPENTINITE);
        var peridotite=block("peridotite",PERIDOTITE);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(serpentinite);entries.accept(peridotite);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
